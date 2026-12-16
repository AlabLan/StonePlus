package io.github.alablan.stoneplus.ssh.core;

import java.net.SocketTimeoutException;

/**
 * SSH 任务失败分类 - 传输层错误归类, 用于运维告警 / 聚合 / 趋势分析.
 * <p>
 * 适用范围: 所有 host-targeting 的 SSH Operation (checkSsh / changePassword / distribute / runCommand 等).
 * 非 host-targeting 任务 (DB / API) 不适用, 对应 {@code TaskResult.category()} 应保持 {@link #UNKNOWN} 或空.
 * <p>
 * 分类来源: 异常类型 + 错误消息文本匹配. SSH 客户端升级若改变错误文案, 需同步更新 {@link #classify}.
 *
 * @author Yanglf
 */
public enum FailureCategory {

    /** 连接超时 (SocketTimeoutException / "timeout" / "连接超时") */
    CONNECT_TIMEOUT,
    /** 命令执行超时 (连接已建立, 但命令在 timeout 内未完成: "命令执行超时" / "命令执行被中断") */
    COMMAND_TIMEOUT,
    /** 认证失败 (多为密码错误: "Auth fail" / "Permission denied") */
    AUTH_FAIL,
    /** 密码过期 ("password has expired") */
    PASSWORD_EXPIRED,
    /** 认证失败次数过多 ("Too many authentication failures") */
    TOO_MANY_AUTH_FAILURES,
    /** 网络层错误 (Connect refused / Unknown host / No route to host) */
    NETWORK_ERROR,
    /** 目标主机无可用特权账号 (ROOT/SUDO_NOPASS/SUDO_PASS), 无法执行 chage -d */
    NO_PRIVILEGED_ACCOUNT,
    /** 命令执行失败 (exitCode != 0, 非认证/网络/超时类) */
    COMMAND_FAILED,
    /**
     * 未执行 — 全局死线打穿 / 任务取消时仍未轮到执行.
     * <p>
     * 语义: 目标主机无过错, 账号根本没被尝试. 与 {@link #CONNECT_TIMEOUT} (试了但超时) 严格区分:
     * ResultHandler 对本分类 <b>不写</b> {@code host_account.last_check_*} (避免假失败污染),
     * item 表照写用于审计. 由 Pipeline 死线分支显式赋值, 不经 {@link #classify} 文本匹配.
     */
    NOT_EXECUTED,
    /**
     * 结果未知 — 命令自称成功但无法证明副作用已发生 (矛盾态).
     * <p>
     * 目前唯一产者: {@code changePassword} 的 L1 证据链 — {@code chpasswd} exit 0, 但
     * {@code /etc/shadow} 前后指纹**未变化** (极罕见: 窗口内并发写 shadow). 语义:
     * "命令说改了, 但拿不出改了" — 既不能判成功 (密码可能还是旧的), 也不能判普通失败
     * (下次重试前得先确认现状).
     * <p>
     * 处理对齐 {@link #NOT_EXECUTED}: ResultHandler <b>不写</b> {@code host_account.last_check_*}
     * (避免矛盾态污染凭据状态), 业务日志表照写 (审计不丢).
     */
    STATE_UNKNOWN,
    /** 无法识别的失败 (catch-all) */
    UNKNOWN;

    /** 防止 cause 链过深栈溢出 (防御性, 实际无 100 层 wrapper) */
    private static final int MAX_CAUSE_DEPTH = 32;

    /**
     * 根据异常类型 + 错误消息归类.
     *
     * @param t       抛出异常 (可为 null)
     * @param message 错误消息 (可为 null)
     * @return 分类结果; 无法识别返回 {@link #UNKNOWN}
     */
    public static FailureCategory classify(Throwable t, String message) {
        String m = message == null ? "" : message.toLowerCase();

        // 命令阶段超时 (更具体的关键词, 必须先于通用 "timeout" 匹配)
        // 语义: SSH 连接已建好, 但命令没在 timeout 内完成 -> 目标机器卡死, 不是网络层问题
        if (m.contains("命令执行超时")
                || m.contains("命令执行被中断")) {
            return COMMAND_TIMEOUT;
        }
        // 连接阶段超时 (SocketTimeoutException 是 JSch socket 层超时, 必是连接未完成)
        if (t instanceof SocketTimeoutException
                || m.contains("timeout")
                || m.contains("连接超时")) {
            return CONNECT_TIMEOUT;
        }
        if (m.contains("password has expired")
                // OpenSSH 无 TTY 时强制改密的另一常见文案 (常与上一条同现, 单独出现时也能命中)
                || m.contains("password change required")) {
            return PASSWORD_EXPIRED;
        }
        if (m.contains("too many authentication")) {
            return TOO_MANY_AUTH_FAILURES;
        }
        if (m.contains("auth fail")
                || m.contains("auth failed")
                || m.contains("permission denied")) {
            return AUTH_FAIL;
        }
        if (m.contains("connection refused")
                || m.contains("unknown host")
                || m.contains("unknownhost")        // Java 类名 lowercased 后是 "unknownhostexception", 关键词按空格分词匹配不到, 加短词兜底
                || m.contains("no route to host")) {
            return NETWORK_ERROR;
        }
        return UNKNOWN;
    }

    /**
     * 根据命令输出 (stdout + stderr) 归类 exec 失败 — 无 Throwable 场景
     * (远端命令 exit != 0, 命令本身"成功执行"但业务失败, e.g. 密码过期时 sshd 把
     * "WARNING: Your password has expired" 写进 stderr 且 exit=1).
     * <p>
     * 典型案例 (2026-09-11 生产): 账号密码过期后 SSH 认证虽通过, 但会话被强制改密拦截,
     * {@code echo OK} / {@code chage -l} 全部 exit=1 + 该 WARNING — 应归
     * {@link #PASSWORD_EXPIRED} 而非 UNKNOWN.
     * <p>
     * 内部复用 {@link #classify} 关键词表; 无法识别仍返回 {@link #UNKNOWN}.
     *
     * @param stdout 命令标准输出 (可 null)
     * @param stderr 命令标准错误 (可 null)
     * @return 分类结果
     */
    public static FailureCategory classifyCommandOutput(String stdout, String stderr) {
        String combined = (stdout == null ? "" : stdout) + " " + (stderr == null ? "" : stderr);
        return classify(null, combined);
    }

    /**
     * 推荐入口: 直接根据异常归类. 内部会合并 {@link Throwable#getMessage()} 整个 cause 链的
     * 所有非空 message 后喂给 {@link #classify}. 解决 {@code e.getMessage()} 只看到最外层 wrapper
     * (例如 {@code SshException("SSH 连接失败: ...")}) 看不到 cause (例如 {@code JSchException("Auth fail")})
     * 的问题.
     * <p>
     * 调用方应统一改用本方法, 而不是手动 {@code classify(e, e.getMessage())}.
     *
     * @param t 抛出异常 (可为 null)
     * @return 分类结果; 无法识别返回 {@link #UNKNOWN}
     */
    // TODO(独立 Session): 当前 joinCauseMessages + MAX_CAUSE_DEPTH=32 已覆盖 JSch 包装层;
    //   但以下场景未做端到端验证:
    //     1. SSH 客户端切换 (非 JSch, 如 Apache MINA SSHD) 后 cause 链形态变化
     //     2. 多层同构异常包装 (e.g. SshException -> RuntimeException -> JSchException)
     //     3. 异常 message 含 Unicode / 控制字符 / 超长 (>4KB) 时的关键词匹配鲁棒性
     //   建议下一步: 在 CheckSshInJvmIT 加 1-2 个负向回归测试, 用人工构造的多层包装异常
     //   验证 classifyFromThrowable 仍能命中预期分类; 通过后关闭本 TODO.
    public static FailureCategory classifyFromThrowable(Throwable t) {
        String joined = joinCauseMessages(t);
        return classify(t, joined);
    }

    /**
     * 把异常 cause 链上所有非空 message 用空格连接.
     * <p>
     * 为何不只取 root cause message: StonePlus 在多层包装时 (e.g. {@code SshException} 包
     * {@code JSchException} 包 {@code SocketTimeoutException}), 关键关键词可能落在中间层.
     * 全链拼接保证任意层的诊断词都能命中现有文本匹配规则.
     *
     * @param t 抛出异常 (可为 null)
     * @return 拼接消息; t 为 null 返回空串
     */
    public static String joinCauseMessages(Throwable t) {
        if (t == null) return "";
        StringBuilder sb = new StringBuilder();
        Throwable cur = t;
        int depth = 0;
        while (cur != null && depth < MAX_CAUSE_DEPTH) {
            String msg = cur.getMessage();
            if (msg != null && !msg.isBlank()) {
                if (sb.length() > 0) sb.append(' ');
                sb.append(msg);
            }
            cur = cur.getCause();
            depth++;
        }
        return sb.toString();
    }

    /**
     * 把异常 cause 链格式化成多行字符串, 模仿 JVM printStackTrace 风格, 给日志/调试用.
     * <p>
     * 输出格式: <b>倒序深度, 外层在上, 根因在最下</b> (跟 JVM stack trace 一致, 运维肌肉记忆).
     * <pre>
     * 3 | sshexception: SSH 连接失败: u@127.0.0.1:22
     * 2 | jschexception: auth fail
     * 1 | unknownhostexception: nonexistent.invalid
     * </pre>
     * <p>
     * 与 {@link #joinCauseMessages} / {@link #formatCauseChainCompact} 的区别:
     * <ul>
     *   <li>{@code joinCauseMessages} → 单行空格拼接, 给 {@link #classify} 用</li>
     *   <li>{@code formatCauseChain} → 多行 ({@code \n} 分隔), 给 {@code log.warn} 用</li>
     *   <li>{@code formatCauseChainCompact} → 单行 ({@code ->} 分隔 + 层号), 给 DB 写 / API 返回用</li>
     * </ul>
     * <p>
     * 跳过 {@code null} / 空白 message 的层, 但<b>深度号仍连续</b> (基于位置而非行数),
     * 这样运维看 "3" 就知道是第 3 层 wrapper, 即便中间有空白 message 被跳过.
     *
     * @param t 抛出异常 (可为 null)
     * @return 多行字符串; t 为 null 返回空串
     */
    public static String formatCauseChain(Throwable t) {
        if (t == null) return "";
        // 先数总深度 (用于倒序编号)
        int totalDepth = 0;
        for (Throwable c = t; c != null && totalDepth < MAX_CAUSE_DEPTH; c = c.getCause()) {
            totalDepth++;
        }
        // 倒序拼接: depth=0 (最外层) 编号 = totalDepth, 根因编号 = 1
        StringBuilder sb = new StringBuilder();
        Throwable cur = t;
        int depth = 0;
        while (cur != null && depth < MAX_CAUSE_DEPTH) {
            String msg = cur.getMessage();
            if (msg != null && !msg.isBlank()) {
                int orderNum = totalDepth - depth;
                if (sb.length() > 0) sb.append('\n');
                sb.append(orderNum).append(" | ").append(msg);
            }
            cur = cur.getCause();
            depth++;
        }
        return sb.toString();
    }

    /**
     * 把异常 cause 链格式化成单行字符串, 给 DB 写 / API 返回用.
     * <p>
     * 格式与 {@link #formatCauseChain} 一一对应 (倒序深度编号, 外层编号最大, 根因编号=1),
     * 仅分隔符不同: 多行 → {@code \n} 改为单行 {@code ->}; 前缀 {@code N | msg} 改为 {@code [N] msg}.
     * 用户一眼能看出有几层 wrapper, 且跟日志里的 {@code formatCauseChain} 输出直接对应 (数字相同).
     * <pre>
     * [3] sshexception: SSH 连接失败: u@127.0.0.1:22 -&gt; [2] jschexception: auth fail -&gt; [1] unknownhostexception: nonexistent.invalid
     * </pre>
     * <p>
     * 与 {@link #joinCauseMessages} 的区别:
     * <ul>
     *   <li>{@code joinCauseMessages} → 空格拼接, 丢失层级信息, 给 {@link #classify} 文本匹配用</li>
     *   <li>{@code formatCauseChainCompact} → 带层号 + 分隔符, 用户可读, 给 DB / API 用</li>
     * </ul>
     * <p>
     * 跳过 {@code null} / 空白 message 的层, 编号仍基于 depth 位置 (跟 {@link #formatCauseChain} 一致).
     *
     * @param t 抛出异常 (可为 null)
     * @return 单行字符串; t 为 null 返回空串
     */
    public static String formatCauseChainCompact(Throwable t) {
        if (t == null) return "";
        // 先数总深度 (用于倒序编号)
        int totalDepth = 0;
        for (Throwable c = t; c != null && totalDepth < MAX_CAUSE_DEPTH; c = c.getCause()) {
            totalDepth++;
        }
        // 倒序拼接: depth=0 (最外层) 编号 = totalDepth, 根因编号 = 1
        StringBuilder sb = new StringBuilder();
        Throwable cur = t;
        int depth = 0;
        while (cur != null && depth < MAX_CAUSE_DEPTH) {
            String msg = cur.getMessage();
            if (msg != null && !msg.isBlank()) {
                int orderNum = totalDepth - depth;
                if (sb.length() > 0) sb.append(" -> ");
                sb.append('[').append(orderNum).append("] ").append(msg);
            }
            cur = cur.getCause();
            depth++;
        }
        return sb.toString();
    }
}
