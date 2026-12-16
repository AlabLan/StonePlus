package io.github.alablan.stoneplus.file.elevated;

import io.github.alablan.stoneplus.common.util.ShellQuote;
import io.github.alablan.stoneplus.host.entity.AccountType;

/**
 * sudo 高权限通道的命令字面量 (V13.5).
 * <p>
 * 与 {@code SystemdCommands} / {@code ResetExpiryCommands} 同一模式: 命令集中一处,
 * 不散落在 Service 里 —— 一是便于单测锁字面量, 二是"提权前缀"这种全局约定
 * 一旦分散就必然漂移 (systemd 那边已经用 {@code buildActionCommand} 收过一次).
 * <p>
 * <b>归口按"命令"不按"通道"</b>: 类名带 Sudo, 但个别字面量 (如 {@code #readRange})
 * 也会被普通通道复用 —— SftpFileIo 的 offset 读回落以登录身份跑同一条
 * {@code tail -c | head -c}, 字面量只允许有一份, 不抄第二份.
 *
 * <h2>三条硬约定</h2>
 * <ol>
 *   <li><b>ROOT 不加前缀</b> — 登录身份就是 uid 0, 再套 sudo 只会多一层无意义依赖
 *       (部分精简镜像根本没有 sudo)</li>
 *   <li><b>NOPASS 用 {@code -n}</b> — 禁止交互; 远端若其实要密码, 立刻失败而不是
 *       等 30 秒超时</li>
 *   <li><b>PASS 用 {@code -S} + {@code -p ''}</b> — 密码走 stdin (不占命令行, 不会进
 *       进程列表 / 审计); {@code -p ''} 把提示串清空, 否则 stderr 会被
 *       {@code [sudo] password for xxx: } 污染, 错误判定跟着变脏</li>
 * </ol>
 *
 * <h2>为什么路径全部过 {@link ShellQuote}</h2>
 * 路径来自用户输入 (且高权限下破坏力是 root 级). 本类只做"拼命令", 不安全 = 全盘皆输.
 *
 * @author Yanglf
 */
public final class SudoCommands {

    private SudoCommands() {
    }

    /**
     * {@code find -printf} 的记录格式 — 7 个字段, 全部 NUL 分隔.
     * <pre>%f 名字 / %y 类型(f/d/l/...) / %s 字节 / %u 属主名 / %g 属组名 / %T@ mtime(秒.纳秒) / %m 权限(8进制)</pre>
     * <p>
     * <b>为什么必须是 NUL 而不是换行/制表符</b>: 文件名可以包含换行符与制表符
     * (Linux 只禁止 {@code /} 与 NUL), 用换行分隔会把一个文件名劈成两条记录.
     * <p>
     * <b>为什么用 {@code %u/%g} 而不是 uid/gid</b>: find 直接给出名字, 省掉
     * "再跑一趟 awk 读 /etc/passwd" 的往返; 无对应 passwd 条目时 find 回落成数字, 
     * 与既有的 {@code ls -n} 语义一致.
     * <p>
     * 单引号包裹是必须的: 让远端 shell 原样把 {@code \0} 交给 find (由 find 解释成 NUL),
     * 不加引号会被 shell 自己先吃掉.
     */
    static final String FIND_PRINTF =
            "'%f\\0%y\\0%s\\0%u\\0%g\\0%T@\\0%m\\0'";

    /** 单个记录里的字段数 (与 {@link #FIND_PRINTF} 一一对应, 解析侧按它校验) */
    public static final int FIND_FIELD_COUNT = 7;

    /** 高权限列目录用的临时目录前缀 — 保存落盘前的暂存目录 (登录用户身份创建) */
    public static final String TEMP_DIR_TEMPLATE = "/tmp/stone-plus-sudo-XXXXXX";

    /**
     * 提权前缀.
     * <p>
     * sudo 模板前置 {@code LC_ALL=C} — 锁 <b>sudo 自身消息</b>: 中文主机上 sudo 会说"抱歉, 请重试",
     * 而 {@code SudoSession} 靠 {@code RemoteFailureKeywords.isSudoAuthFailure} 的英文关键词把它
     * 分类成 30_126 (sudo 密码错) 而不是 30_125 (不在 sudoers) / 30_123 (命令不可用).
     * 位置必须在 <b>sudo 之前</b> (放进命令名前锁不到 sudo 自己).
     * <p>
     * 子命令 (cat / head / md5sum / find / sh) 全部<b>不</b>加: 它们输出的是文件字节流或机器值
     * (NUL 分隔的 find -printf)，与 locale 无关; 失败分类以退出码为主 (127 / SFTP 状态码).
     *
     * @param accountType 账号类型 (来自 {@code host_account.account_type})
     * @return ROOT = 空串; SUDO_NOPASS = {@code sudo -n}; SUDO_PASS = {@code sudo -S};
     *         NORMAL / null = 空串 (上层已由 30_125 拦下, 这里只是不做无意义的拼接)
     */
    public static String prefix(AccountType accountType) {
        if (accountType == null) {
            return "";
        }
        return switch (accountType) {
            case ROOT -> "";
            case SUDO_NOPASS -> "LC_ALL=C sudo -n -p '' ";
            case SUDO_PASS -> "LC_ALL=C sudo -S -p '' ";
            case NORMAL -> "";
        };
    }

    /** 是否需要往 stdin 喂密码 (仅 SUDO_PASS) */
    public static boolean needsPasswordOnStdin(AccountType accountType) {
        return accountType == AccountType.SUDO_PASS;
    }

    /**
     * sudo 的 stdin 载荷 — 一行密码 + 换行.
     * <p>
     * 换行不能省: sudo 按行读密码, 没有换行它会一直等 (表现为超时).
     */
    public static String sudoStdin(String password) {
        return password + "\n";
    }

    // ============== 读 / 探测 ==============

    /**
     * canonical 解析 — 现版普通通道走 SFTP {@code canonicalPath}, 高权限下不行:
     * root 能进的可读目录 (0700) 对登录用户连 +x 都没有, SFTP 侧直接
     * {@code SSH_FX_PERMISSION_DENIED}, 根本解析不到. {@code readlink -f} 由远端
     * (提权后) 自己解析软链与 {@code ..}, 语义与 canonicalPath 对齐.
     * <p>
     * 注: 路径不存在时 GNU readlink 退出码非 0 且无输出 —— 由调用方翻成 FILE_NOT_FOUND.
     */
    public static String readlinkF(String path) {
        return "readlink -f -- " + ShellQuote.quote(path);
    }

    /** 读取文件前缀 — {@code head -c} 到上限即停, 不整文件拉回 (预览可能 5MB) */
    public static String readPrefix(String path, long maxBytes) {
        return "head -c " + maxBytes + " -- " + ShellQuote.quote(path);
    }

    /**
     * 按偏移读取一段 — {@code tail -c +N} 从第 N 字节 (1-based, N = offset+1) 读到 EOF,
     * {@code | head -c length} 把输出封顶在 length.
     * <p>
     * <b>head -c 是必须的</b>: 本通道 stdout 在 JVM 端全量缓冲 ({@code execBytes}),
     * 没有 head 截断, 一个小 offset 就能把整个 10GB 拉进堆. (首次快照的 offset
     * 贴近 EOF, 输出天然 ≤ 窗口; 但原语必须对<b>任意</b> offset 诚实 —
     * 二期增量从游标续读时同样靠它封顶.)
     * <p>
     * 管道退出码取自 head — tail 的失败被管道掩盖, 调用方 (SudoFileIo) 必须用
     * stderr 判定 tail 是否真的成功 (与 ElevatedLister 的空输出歧义消解同一族问题).
     */
    public static String readRange(String path, long offset, int length) {
        return "tail -c +" + (offset + 1) + " -- " + ShellQuote.quote(path) + " | head -c " + length;
    }

    /** 文件校验和 — 与普通通道同一格式, 由 {@code RemoteFileTransport.parseMd5} 统一解析 */
    public static String md5(String path) {
        return "md5sum -- " + ShellQuote.quote(path);
    }

    /** 文本类型 / 编码探测 — 与 {@code TextDetector} 普通通道同一命令, 只是提权 */
    public static String mimeEncoding(String path) {
        return "file -b --mime-encoding -- " + ShellQuote.quote(path);
    }

    // ============== 列目录 / 属性 ==============

    /**
     * 列目录 (一层) — {@code -P} 不跟随软链 (软链成环时不会陷进去, 且"软链本身按链接判定"
     * 与普通通道的 lstat 语义一致); {@code -mindepth 1} 排除目录自身.
     * <p>
     * {@code | head -c} 是必须的: 整个列表一次性进 JVM 内存, 没有天花板的话一个
     * 十万文件的目录就能把堆打满. 命中上限只影响"总数是否精确",
     * 语义与既有的 truncated / estimatedTotal 一致.
     * <p>
     * {@code 2>/dev/null} 只吞 find 的抱怨 (权限竞态等), 不影响 sudo 自身的报错 ——
     * sudo 的错误在管道行的左半段, 仍会写进 stderr.
     */
    public static String listDir(String dir, long maxBytes) {
        return "find -P " + ShellQuote.quote(dir) + " -mindepth 1 -maxdepth 1 -printf " + FIND_PRINTF
                + " 2>/dev/null | head -c " + maxBytes;
    }

    /** 单路径属性 (lstat 语义) — {@code -maxdepth 0} 只输出自己 */
    public static String statPath(String path) {
        return "find -P " + ShellQuote.quote(path) + " -maxdepth 0 -printf " + FIND_PRINTF
                + " 2>/dev/null";
    }

    /** 目录是否存在 (列目录输出为空时用来区分"空目录"与"命令本身失败") */
    public static String testDirectory(String path) {
        return "test -d -- " + ShellQuote.quote(path);
    }

    // ============== 写 ==============

    /**
     * 建临时目录 (登录用户身份, 不加提权前缀) — 先落 /tmp, 再由 root 侧读取覆盖目标.
     * <p>
     * {@code mktemp -d} 的 0700 + 随机名是<b>唯一</b>挡住 /tmp 预置软链攻击的东西:
     * 目录名不可预测且创建即独占, 后续 SFTP 写入的落点就不可能被抢先替换.
     */
    public static String mktempDir() {
        return "mktemp -d " + TEMP_DIR_TEMPLATE;
    }

    /**
     * 用 root 身份把临时文件内容<b>原地覆盖</b>到目标 — 编辑链路的不可协商约束:
     * "删了重建"会静默改属主与权限位 (SPEC §4.6 硬约束 1), 所以必须是
     * <b>重定向截断</b>而不是 {@code rm + touch} 或 {@code install}.
     * <p>
     * 为什么不用 {@code sudo tee} (内容走 stdin): sudo 密码也走 stdin ({@code -S}),
     * 两者会抢同一行输入 —— 密码先被读走, 文件内容首行就丢了. 所以内容走
     * "登录用户 SFTP 写临时文件 → root 侧读临时文件写目标".
     * <p>
     * 路径经 {@code $1/$2} 位置参数传入而不是拼进脚本串: 这样 ${@code ShellQuote}
     * 只需要保护参数本身, 脚本内容恒定, 不给注入留任何缝.
     */
    public static String overwriteFrom(String tempFile, String target) {
        return "sh -c 'cat -- \"$1\" > \"$2\"' stone-plus "
                + ShellQuote.quote(tempFile) + " " + ShellQuote.quote(target);
    }

    /** 清理临时目录 (登录用户身份) — 容量失败不该影响保存结果, 由调用方决定是否忽略 */
    public static String removeTree(String dir) {
        return "rm -rf -- " + ShellQuote.quote(dir);
    }
}
