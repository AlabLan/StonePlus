package io.github.alablan.stoneplus.file.transport;

import io.github.alablan.stoneplus.common.util.ShellQuote;
import org.apache.sshd.client.channel.ChannelExec;
import org.apache.sshd.client.channel.ClientChannelEvent;
import org.apache.sshd.client.session.ClientSession;
import org.apache.sshd.sftp.client.SftpClient;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.Collection;
import java.util.EnumSet;
import java.util.List;
import java.util.concurrent.atomic.AtomicReference;

/**
 * MINA SFTP 富客户端 — 交互式文件管理的传输层 (SPEC_FILE_MANAGEMENT §1.2).
 * <p>
 * <b>与 {@code SshConnection} 平级不继承</b>: 批处理"传个脚本、拿个产物"只需要 6 个字段,
 * 本类需要属性全集 (属主/组/软链/类型三态)、流式 I/O、SFTP 状态码透出与路径规范化 —
 * 把富客户端语义塞进 {@code SshConnection} 会把那个接口撑成两套语义的缝合体.
 * 这个学费项目在 {@code ssh/shell/ShellSession} 已经付过一次 (里氏替换违反 + 接口污染),
 * 直接复用结论.
 * <p>
 * 生命周期: 一个请求一个实例 (同步自建连接、跑完即关), 由 {@link RemoteFileTransportFactory}
 * 创建, {@link #close()} 先关 SFTP 子系统再关 SSH session.
 *
 * @author Yanglf
 */
public final class RemoteFileTransport implements AutoCloseable {

    private final ClientSession session;
    private final SftpClient sftp;
    private final String username;

    /** 登录用户主组名 — 权限预判定用, 懒加载一次 */
    private volatile String primaryGroup;

    /** 登录用户 uid (id -u) — 懒加载一次; 获取失败 -1 (isOwner 判定退化按名字比对) */
    private volatile Integer userIdCache;

    RemoteFileTransport(ClientSession session, SftpClient sftp, String username) {
        this.session = session;
        this.sftp = sftp;
        this.username = username;
    }

    /** SFTP 通道登录的远端用户名 (权限预判定的 user 位判据) */
    public String username() {
        return username;
    }

    // ============== 路径与属性 ==============

    /** 协议层路径规范化 — 解析 .. 与软链, 拿到真实落点 (PathGuard 的根基) */
    public String canonicalPath(String path) throws IOException {
        return sftp.canonicalPath(path);
    }

    /** 跟随软链的属性查询 */
    public SftpClient.Attributes stat(String path) throws IOException {
        return sftp.stat(path);
    }

    /** 不跟随软链的属性查询 (软链本身按链接判定) */
    public SftpClient.Attributes lstat(String path) throws IOException {
        return sftp.lstat(path);
    }

    /** 遍历目录 — DirEntry 自带 lstat 语义的 Attributes; 返回值含 "." / "..", 调用方过滤 */
    public java.util.Collection<SftpClient.DirEntry> readDir(String path) throws IOException {
        return sftp.readEntries(path);
    }

    public String readLink(String path) throws IOException {
        return sftp.readLink(path);
    }

    // ============== 流式 I/O ==============

    /** 流式读 — 下载 / 探测降级用; 关闭流即释放远端句柄 */
    public InputStream read(String path, int bufferSize) throws IOException {
        return sftp.read(path, bufferSize);
    }

    /** 流式写 — 上传 / 保存用; 调用方负责按需传 OpenMode 组合 */
    public OutputStream write(String path, int bufferSize, Collection<SftpClient.OpenMode> modes) throws IOException {
        return sftp.write(path, bufferSize, modes);
    }

    /**
     * 打开远端文件句柄 (只读) — {@link #readAt} 区间读用; 关闭句柄即释放远端句柄.
     */
    public SftpClient.CloseableHandle openHandle(String path) throws IOException {
        return sftp.open(path, List.of(SftpClient.OpenMode.Read));
    }

    /**
     * 句柄按偏移读 — SFTP 协议原生 offset 读 (SSH_FXP_READ), 只传输请求区间的字节
     * (tail 的根基: 不需要把 offset 之前的数据流一遍).
     * <p>
     * EOF 契约 (sshd-sftp 2.13.2 源码核实): 返回 <b>-1</b>; {@code eof} 标志在
     * v4+ DATA 包内指示 / STATUS SSH_FX_EOF 时置位. 判据用 {@code r <= 0} 即停 —
     * 详见 PROPOSAL_FILE_TAIL §2.3.2 校正注.
     */
    public int readAt(SftpClient.Handle handle, long fileOffset, byte[] buf, int off, int len,
                      AtomicReference<Boolean> eof) throws IOException {
        return sftp.read(handle, fileOffset, buf, off, len, eof);
    }

    // ============== 变更操作 ==============

    public void mkdir(String path) throws IOException {
        sftp.mkdir(path);
    }

    public void rename(String oldPath, String newPath) throws IOException {
        // 不带 CopyMode.Overwrite — 目标已存在时由服务端报错, 服务层先 stat 预判给出更准的文案
        sftp.rename(oldPath, newPath, java.util.Collections.emptyList());
    }

    public void remove(String path) throws IOException {
        sftp.remove(path);
    }

    public void rmdir(String path) throws IOException {
        sftp.rmdir(path);
    }

    /** 权限变更 — permissions 必须是已拼好类型位的完整 st_mode (见 PosixPermissions.withTypeBits) */
    public void setPermissions(String path, int modeWithBits) throws IOException {
        SftpClient.Attributes attrs = new SftpClient.Attributes();
        attrs.setPermissions(modeWithBits);
        sftp.setStat(path, attrs);
    }

    // ============== 远端命令 (探测 / md5 / id) ==============

    /**
     * 执行远端命令, 透出 exit code + stdout + stderr.
     * <p>
     * 用 {@code createExecChannel} 而非 {@code executeRemoteCommand}: 后者在非零
     * exit 时直接抛 IOException, 无法区分"命令不存在 (127)"与"命令说文件是二进制 (exit 0)" —
     * 探测策略 (SPEC §3.2) 必须依赖这个区分.
     * <p>
     * 文本视图: stdout 按 UTF-8 解码. <b>读文件内容请用 {@link #execBytes}</b> ——
     * GBK 等非 UTF-8 文件经这里转字符串就已经损坏了.
     */
    public ExecResult exec(String command, Duration timeout) throws IOException {
        RawExecResult raw = execBytes(command, null, timeout);
        return new ExecResult(raw.exitCode(), new String(raw.stdout(), StandardCharsets.UTF_8),
                raw.stderr(), raw.timedOut());
    }

    /**
     * 二进制安全的 exec —— stdout 按<b>原始字节</b>返回, 不做任何字符集转换.
     * <p>
     * 高权限通道 (V13.5) 专用: SFTP 无法提权, 文件内容只能经 {@code sudo cat} 之类的
     * 命令走 stdout 回来, 而"按探测编码解码 / 回写"是编辑链路不可协商的约束
     * (GBK 文件被 UTF-8 重写 = 静默损坏), 所以这条路径必须拿到字节而不是字符串.
     *
     * @param stdin 写入远端 stdin 的内容; null = 不喂 stdin.
     *              <b>唯一用途是 {@code sudo -S} 的密码行</b> —— 见
     *              {@code file/elevated/SudoSession}: 用 {@code setIn} 把密码泵进通道后
     *              流结束即发 EOF, sudo 读到的就是"一行密码 + 输入结束".
     *              <b>密码与文件内容不能共用 stdin</b>: sudo 先读走的会吃掉内容首行,
     *              所以高权限保存走"临时文件 + root 侧重定向"而不是 {@code sudo tee}.
     */
    public RawExecResult execBytes(String command, String stdin, Duration timeout) throws IOException {
        ByteArrayOutputStream stdout = new ByteArrayOutputStream();
        ByteArrayOutputStream stderr = new ByteArrayOutputStream();
        ChannelExec channel = session.createExecChannel(command);
        try {
            channel.setOut(stdout);
            channel.setErr(stderr);
            if (stdin != null) {
                channel.setIn(new java.io.ByteArrayInputStream(stdin.getBytes(StandardCharsets.UTF_8)));
            }
            channel.open().verify(timeout);
            java.util.Set<ClientChannelEvent> events = channel.waitFor(EnumSet.of(ClientChannelEvent.CLOSED), timeout);
            boolean timedOut = events.contains(ClientChannelEvent.TIMEOUT);
            Integer exit = channel.getExitStatus();
            return new RawExecResult(timedOut ? null : exit, stdout.toByteArray(),
                    stderr.toString(StandardCharsets.UTF_8), timedOut);
        } finally {
            // 正常结束 channel 已随远端 CLOSE 关闭, close 幂等回收本地资源; 超时/异常路径必须显式收
            try {
                channel.close(false);
            } catch (Exception ignored) {
                // 关闭失败不影响调用方拿到已缓冲的输出
            }
        }
    }

    /** exec 结果 record (文本视图) */
    public record ExecResult(Integer exitCode, String stdout, String stderr, boolean timedOut) {
        public boolean exitOk() {
            return !timedOut && exitCode != null && exitCode == 0;
        }
    }

    /** exec 结果 record (字节视图) — stdout 不做字符集转换 */
    public record RawExecResult(Integer exitCode, byte[] stdout, String stderr, boolean timedOut) {
        public boolean exitOk() {
            return !timedOut && exitCode != null && exitCode == 0;
        }

        /** stdout 的文本视图 (仅用于本就该是文本的输出, 如 readlink / find -printf) */
        public String stdoutText() {
            return new String(stdout, StandardCharsets.UTF_8);
        }

        /** 文本视图转换 — 让只声明了 {@link ExecResult} 的解析逻辑 (如 {@link #parseMd5}) 能复用 */
        public ExecResult asText() {
            return new ExecResult(exitCode, stdoutText(), stderr, timedOut);
        }
    }

    // ============== 身份辅助 (权限预判定) ==============

    /**
     * 远端 md5 — {@code md5sum} 首列 (hex, 小写).
     * 编辑保存 CAS 与上传结果都需要. 命令不可用 / 文件不可读时返回 null,
     * <b>调用方必须对 null 走拒绝路径</b> — CAS 校验缺失等于放弃"防静默覆盖他人修改"约束.
     */
    public String md5(String path, Duration timeout) throws IOException {
        return parseMd5(exec("md5sum -- " + ShellQuote.quote(path), timeout));
    }

    /**
     * md5sum 输出解析 — 普通通道 ({@code md5sum}) 与高权限通道 ({@code sudo md5sum})
     * <b>共用这一份</b>: 命令前缀不同, 输出格式完全一致, 解析规则没有理由存在第二份
     * (两份必然漂移). 非零退出 / 输出不是 32 位 hex → null.
     */
    public static String parseMd5(ExecResult r) {
        if (r == null || !r.exitOk()) {
            return null;
        }
        String out = r.stdout().trim();
        // 格式: "<32位hex>  <path>" — 取第一个空白分隔的 token
        int sp = out.indexOf(' ');
        String candidate = (sp > 0 ? out.substring(0, sp) : out).trim();
        return candidate.length() == 32 && candidate.chars().allMatch(c ->
                (c >= '0' && c <= '9') || (c >= 'a' && c <= 'f') || (c >= 'A' && c <= 'F')) ? candidate.toLowerCase() : null;
    }


    /**
     * 登录用户的主组名 — {@code id -gn} 懒加载.
     * 获取失败返回 null (group 位判定退化为 other 位, 只影响按钮预置灰精度).
     */
    public String primaryGroup(Duration timeout) {
        String cached = primaryGroup;
        if (cached != null) {
            return cached;
        }
        synchronized (this) {
            if (primaryGroup != null) {
                return primaryGroup;
            }
            try {
                ExecResult r = exec("id -gn", timeout);
                if (r.exitOk() && !r.stdout().isBlank()) {
                    primaryGroup = r.stdout().trim();
                }
            } catch (IOException e) {
                // 留空: 后续调用不再重试 (避免每条目一次 exec)
                primaryGroup = "";
            }
            return primaryGroup.isEmpty() ? null : primaryGroup;
        }
    }

    /**
     * 登录用户 uid — {@code id -u} 懒加载一次.
     * <p>
     * 用途: SFTP v3 (OpenSSH) 的 readdir 只带数字 uid/gid 不带名字 (getOwner() 恒空),
     * "登录用户是否属主"必须按 uid 比对, 按名字比对永远 false (实测踩坑).
     * 获取失败返回 -1 — 调用方退化为按名字比对.
     */
    public int userId(Duration timeout) {
        Integer cached = userIdCache;
        if (cached != null) {
            return cached;
        }
        synchronized (this) {
            if (userIdCache != null) {
                return userIdCache;
            }
            try {
                ExecResult r = exec("id -u", timeout);
                String out = r.exitOk() ? r.stdout().trim() : "";
                if (out.matches("\\d+")) {
                    userIdCache = Integer.parseInt(out);
                }
            } catch (IOException e) {
                // 留空: 不重试
            }
            return userIdCache == null ? -1 : userIdCache;
        }
    }

    /**
     * 把一批数字 uid/gid 解析成名字 — 主路径 {@code getent} 定向查询, 回退 {@code awk} 读文件.
     * <p>
     * SFTP v3 的 Attributes 只有数字 uid/gid (getUserId/getGroupId), 属主/组名要自己查.
     * <p>
     * <b>为什么主路径是 getent 而不是读 /etc/passwd</b> (2026-10-28 实测):
     * 企业环境大量账号只存在于 NSS 源 (SSSD/LDAP, nsswitch: files → sss …),
     * 不在 /etc/passwd 文件里 —— 终端 {@code ls -l} 走 libc getpwuid 能正常显示名字,
     * 而 awk 直接读文件查不到, 平台就回退显示数字 (同一账号 chage 也会报
     * "does not exist in /etc/passwd"). getent 与 ls 是同一套解析链, 结果必然一致.
     * <p>
     * 按收集到的去重 uid/gid <b>定向</b>查询 (单条命令, 成本与条目数无关);
     * getent 不存在 (BusyBox) 或无结果时回退 awk 读文件, 行为不劣于旧版.
     * 命令失败 / 连接异常 → 空 Map (调用方回退显示数字 uid, 参见 {@code ls -n} 语义).
     */
    public IdNames resolveIdNames(java.util.Set<Integer> uids, java.util.Set<Integer> gids, Duration timeout) {
        if (uids.isEmpty() && gids.isEmpty()) {
            return new IdNames(java.util.Map.of(), java.util.Map.of());
        }
        try {
            ExecResult r = exec(getentCommand(uids, gids), timeout);
            if (!r.stdout().isBlank()) {
                // getent 部分命中时退出码非 0 (缺 key 退出 2) — 有输出就必须解析,
                // 不能按退出码判失败
                return parseGetentMaps(r.stdout());
            }
            // stdout 空: getent 不存在 (127) 或全部未命中 → 回退 awk 读文件
            return resolveIdNamesByAwk(uids, gids, timeout);
        } catch (IOException e) {
            return new IdNames(java.util.Map.of(), java.util.Map.of());
        }
    }

    /**
     * getent 定向查询命令 — passwd 段 / group 段之间用既有 SEP 分隔;
     * 单侧为空时省略该段 (getent 无参调用会全量转储, 必须防住).
     */
    static String getentCommand(java.util.Set<Integer> uids, java.util.Set<Integer> gids) {
        if (!uids.isEmpty() && !gids.isEmpty()) {
            return "getent passwd " + joinIds(uids)
                    + "; echo STONEPLUS_ID_SEP; getent group " + joinIds(gids);
        }
        if (!gids.isEmpty()) {
            // 只有 group 段: 先打 SEP, 让解析侧把后续行归入 groups
            return "echo STONEPLUS_ID_SEP; getent group " + joinIds(gids);
        }
        return "getent passwd " + joinIds(uids);
    }

    private static String joinIds(java.util.Set<Integer> ids) {
        StringBuilder sb = new StringBuilder();
        for (Integer id : ids) {
            if (sb.length() > 0) {
                sb.append(' ');
            }
            sb.append(id);
        }
        return sb.toString();
    }

    /**
     * 旧版回退路径 — 单次 {@code awk} 读 /etc/passwd + /etc/group.
     * 仅当 getent 缺失 / 无输出时使用 (BusyBox 无 getent).
     */
    private IdNames resolveIdNamesByAwk(java.util.Set<Integer> uids, java.util.Set<Integer> gids, Duration timeout) {
        try {
            ExecResult r = exec(
                    "awk -F: '{print $3 \"\\t\" $1}' /etc/passwd; echo STONEPLUS_ID_SEP; "
                            + "awk -F: '{print $3 \"\\t\" $1}' /etc/group",
                    timeout);
            if (!r.exitOk() && r.stdout().isBlank()) {
                return new IdNames(java.util.Map.of(), java.util.Map.of());
            }
            return parseIdMaps(r.stdout());
        } catch (IOException e) {
            return new IdNames(java.util.Map.of(), java.util.Map.of());
        }
    }

    /** uid/gid → 名字 映射结果 */
    public record IdNames(java.util.Map<Integer, String> users, java.util.Map<Integer, String> groups) {
        public static final IdNames EMPTY = new IdNames(java.util.Map.of(), java.util.Map.of());
    }

    /**
     * 解析 {@code getent passwd/group} 输出 — 行格式:
     * {@code name:x:uid:gid:gecos:home:shell} / {@code name:x:gid:members},
     * "STONEPLUS_ID_SEP" 分隔 passwd 段与 group 段.
     * <p>
     * 前 3 段定长 (name / x / id), gecos 里再多的冒号不影响取值;
     * 畸形行 (段数不足 / id 非数字 / 名字空) 跳过不报错. 同 id 保留首条.
     */
    static IdNames parseGetentMaps(String stdout) {
        java.util.Map<Integer, String> users = new java.util.HashMap<>();
        java.util.Map<Integer, String> groups = new java.util.HashMap<>();
        boolean inGroups = false;
        for (String line : stdout.split("\n")) {
            String trimmed = line.trim();
            if (trimmed.isEmpty()) {
                continue;
            }
            if ("STONEPLUS_ID_SEP".equals(trimmed)) {
                inGroups = true;
                continue;
            }
            String[] fields = trimmed.split(":");
            if (fields.length < 3 || fields[0].isEmpty()) {
                continue;
            }
            int id;
            try {
                id = Integer.parseInt(fields[2].trim());
            } catch (NumberFormatException e) {
                continue;
            }
            if (inGroups) {
                groups.putIfAbsent(id, fields[0]);
            } else {
                users.putIfAbsent(id, fields[0]);
            }
        }
        return new IdNames(users, groups);
    }

    /**
     * 解析 {@code resolveIdNamesByAwk} 的输出 — 格式: "uid\\t名字" 行, "STONEPLUS_ID_SEP" 分隔
     * passwd 段与 group 段. 留给单测: 畸形行 (非数字 id / 空名字) 跳过不报错.
     */
    static IdNames parseIdMaps(String stdout) {
        java.util.Map<Integer, String> users = new java.util.HashMap<>();
        java.util.Map<Integer, String> groups = new java.util.HashMap<>();
        boolean inGroups = false;
        for (String line : stdout.split("\n")) {
            String trimmed = line.trim();
            if (trimmed.isEmpty()) {
                continue;
            }
            if ("STONEPLUS_ID_SEP".equals(trimmed)) {
                inGroups = true;
                continue;
            }
            int tab = trimmed.indexOf('\t');
            if (tab <= 0) {
                continue;
            }
            String name = trimmed.substring(tab + 1).trim();
            if (name.isEmpty()) {
                continue;
            }
            int id;
            try {
                id = Integer.parseInt(trimmed.substring(0, tab).trim());
            } catch (NumberFormatException e) {
                continue;
            }
            if (inGroups) {
                groups.putIfAbsent(id, name);
            } else {
                users.putIfAbsent(id, name);
            }
        }
        return new IdNames(users, groups);
    }

    // ============== 生命周期 ==============

    @Override
    public void close() {
        try {
            sftp.close();
        } catch (Exception e) {
            // SFTP 关闭失败仍要继续关 session — 半开连接堆积比日志难看严重
        }
        try {
            if (session != null && session.isOpen()) {
                session.close(false);
            }
        } catch (Exception e) {
            // 同上
        }
    }
}
