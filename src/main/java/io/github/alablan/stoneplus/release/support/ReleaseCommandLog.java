package io.github.alablan.stoneplus.release.support;

import io.github.alablan.stoneplus.common.util.JsonUtils;

import java.util.ArrayList;
import java.util.List;
import java.util.regex.Pattern;

/**
 * 发版行命令日志收集器 (SPEC_RELEASE_ROLLBACK §6.2, 镜像 {@code DistCommandLog} 同构).
 * <p>
 * 写入模型: 行 runner 在内存累积自己经历的命令记录 (启停/探活的 SSH 命令 + transport
 * 通道的 sha256sum/df/cp/mv/tar 全记), <b>行终态时一次性写 command_log</b> —
 * 不逐条落库 (执行中已有状态机推进的 UPDATE 路径, 命令日志合并进行终态写不增加 DB 写入路径).
 * <p>
 * <b>脱敏只作用于 USER 命令</b>: 发版行当前没有用户自定义命令入口 (placement 计划冻结,
 * 全部命令由平台拼装 = PLATFORM), USER 来源与脱敏规则保留 — 回滚/后续扩展引入用户命令时
 * 规则已就位, 与 terminal/file-dist 三域各自单测锁定不漂移.
 *
 * @author Yanglf
 */
public class ReleaseCommandLog {

    /** 命令来源: USER = 用户提供的命令; PLATFORM = 平台内部命令 */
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

    /**
     * 续写模式 (v2 两阶段): 从既有 JSON 载入前一段日志后继续累积 — 重启段以此
     * 续写分发段, 行终态一次写回 = 两段完整命令历史同时保留 (2026-11-26 之前
     * 重启段 new 收集器直接覆盖, 分发段日志丢失)。
     * <p>
     * 载入的 USER 条目在首次写入时已脱敏, 原样保留不再二次脱敏 (二次脱敏对
     * 已掩码值无害但无意义)。existingJson 为 null/空/解析失败 → 等价空收集器
     * (回滚行无分发段即此路径)。崩溃恢复重入重启段时, 前一段已写的重启段
     * 条目会被重复载入 — 命令日志只增不改, 重复追加可接受, 由人工排障识别。
     */
    public static ReleaseCommandLog continuingFrom(String existingJson) {
        ReleaseCommandLog log = new ReleaseCommandLog();
        if (existingJson == null || existingJson.isBlank()) {
            return log;
        }
        try {
            List<Entry> parsed = JsonUtils.fromJson(existingJson,
                    new com.fasterxml.jackson.core.type.TypeReference<List<Entry>>() {
                    });
            if (parsed != null) {
                log.entries.addAll(parsed);
            }
        } catch (Exception ignore) {
            // 前段日志损坏不阻塞本段执行 — 退化为仅记本段
        }
        return log;
    }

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
