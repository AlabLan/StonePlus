package io.github.alablan.stoneplus.distribution.support;

import io.github.alablan.stoneplus.common.util.JsonUtils;

import java.util.ArrayList;
import java.util.List;
import java.util.regex.Pattern;

/**
 * 行命令日志收集器 (SPEC_FILE_DISTRIBUTION §4.1).
 * <p>
 * 写入模型: 行 runner 在内存累积自己经历的命令记录 (用户命令 + 平台命令全记),
 * <b>行终态时一次性写 command_log</b> — 不逐条落库 (执行中已有状态机推进的
 * UPDATE 路径, 命令日志合并进行终态写不增加 DB 写入路径).
 * <p>
 * <b>脱敏只作用于 USER 命令</b>: 平台命令 (mkdir -p / tar -cf / md5sum / mv / cp)
 * 由平台用路径拼装, 结构上不含凭据; 若套用 terminal 的 {@code -p} 家族规则,
 * 平台自己的 {@code mkdir -p /data/app} 会被抹成 {@code mkdir -p ******},
 * 平台命令日志反而失去排障价值 (terminal 链的"已知误伤"在无凭据侧不成立).
 * 用户 pre/post 命令可能携带 {@code sshpass -p 'xxx'} / {@code mysql -pXXX},
 * 明文进库 = 凭据外泄, 落库前必须脱敏 (模式与 terminal 包一致的最小复制 —
 * 不 import terminal/ 业务包, 规则量级小, 漂移由各自单测锁定).
 *
 * @author Yanglf
 */
public class DistCommandLog {

    /** 命令来源: USER = 用户填的传输前/后命令; PLATFORM = 平台内部命令 */
    public static final String SOURCE_USER = "USER";
    public static final String SOURCE_PLATFORM = "PLATFORM";

    /** 单条命令记录 */
    public record Entry(String stage, String command, Integer exitCode,
                        String stdoutTail, String stderrTail, long durationMs, String source) {
    }

    /** stdout/stderr 尾部截断上限 (对齐进程纳管 tail 手法) */
    private static final int TAIL_LIMIT = 8 * 1024;
    private static final String TAIL_MARK = "\n... (输出过长, 已截断保留尾部)";

    // ---- 脱敏模式 (terminal/redact 包同款 + 引号值增强: --password='x y' 整值抹掉) ----
    private static final Pattern LONG_OPT = Pattern.compile("(--password)(?:=|\\s+)(\"[^\"]*\"|'[^']*'|\\S+)");
    private static final Pattern SHORT_GLUED = Pattern.compile("(\\s-p)(\\S+)");
    private static final Pattern SHORT_SPACED = Pattern.compile("(\\s-p\\s+)(\\S+)");
    private static final Pattern SSHPASS = Pattern.compile("(\\bsshpass\\s+-p\\s+)(\\S+)");
    private static final String MASK = "******";

    private final List<Entry> entries = new ArrayList<>();

    public synchronized void add(String stage, String command, Integer exitCode,
                                 String stdout, String stderr, long durationMs, String source) {
        String literal = SOURCE_USER.equals(source) ? redact(command) : command;
        entries.add(new Entry(stage, literal, exitCode, tail(stdout), tail(stderr), durationMs, source));
    }

    /** 序列化为 JSON (行终态一次性写入 command_log 列); 无命令时返回 null */
    public synchronized String toJson() {
        if (entries.isEmpty()) {
            return null;
        }
        return JsonUtils.toJson(entries);
    }

    private static String tail(String s) {
        if (s == null || s.length() <= TAIL_LIMIT) {
            return s;
        }
        return s.substring(s.length() - TAIL_LIMIT) + TAIL_MARK;
    }

    /**
     * 命令字面量脱敏 — 只抹密码本身, 保留命令骨架 (整行抹掉会让审计失去排障价值);
     * 误脱敏 (端口被抹) 代价小, 漏脱敏 (明文密码进库) 代价大, 与 terminal 链同一取舍.
     */
    public static String redact(String command) {
        if (command == null || command.isEmpty()) {
            return command;
        }
        String masked = SSHPASS.matcher(command).replaceAll("$1" + MASK);
        masked = LONG_OPT.matcher(masked).replaceAll("$1=" + MASK);
        masked = SHORT_GLUED.matcher(masked).replaceAll("$1" + MASK);
        masked = SHORT_SPACED.matcher(masked).replaceAll("$1" + MASK);
        return masked;
    }
}
