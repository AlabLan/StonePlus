package io.github.alablan.stoneplus.file.elevated;

import io.github.alablan.stoneplus.common.exception.BusinessException;
import io.github.alablan.stoneplus.common.response.ResultCode;
import io.github.alablan.stoneplus.file.io.RemoteFileStat;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;

/**
 * 高权限通道的 {@code find -printf} 输出解析 (V13.5) — 纯函数, 可单测.
 * <p>
 * 列目录与取单路径属性<b>共用这一份解析</b> (同一份 {@link SudoCommands#FIND_PRINTF} 格式),
 * 差别只在 find 的 {@code -maxdepth}.
 *
 * <h2>为什么解析要这么严格</h2>
 * 远端不一定是 GNU findutils (BusyBox 的 find 没有 {@code -printf}). 那种情况下
 * 远端会把 {@code \0} 当成字面文本原样输出 —— 解析出来会是<b>一条超长记录</b>,
 * 而不是"看起来像空目录". 所以本类不去猜, 直接判定为不支持并报错:
 * 高权限浏览是"看得见 root 的文件"这个能力本身, 悄悄降级成"目录为空"是最坏的失败方式.
 *
 * <h2>截断的两种来源</h2>
 * <ol>
 *   <li>{@code head -c} 命中字节上限 → 末尾可能留下半条记录 → <b>丢弃半条</b>并标 truncated</li>
 *   <li>解析出的记录数超过单目录上限 → 由调用方裁剪, 同普通通道</li>
 * </ol>
 *
 * @author Yanglf
 */
public final class ElevatedListing {

    private ElevatedListing() {
    }

    /** 解析结果: 条目 + 是否被字节上限截断 */
    public record Listing(List<Entry> entries, boolean truncated) {
    }

    /** 单条: 名字 + 属性 (名字单独放, 因为 {@code RemoteFileStat} 是两条通道的共同出参) */
    public record Entry(String name, RemoteFileStat stat) {
    }

    private static final int FIELD_COUNT = SudoCommands.FIND_FIELD_COUNT;

    /**
     * 解析 {@code find -printf} 的 NUL 分隔输出.
     *
     * @param stdout  stdout 文本视图 (NUL 在 Java 字符串里就是 {@code \0} 字符)
     * @param capBytes 命令侧使用的 {@code head -c} 上限 — 用于判定"输出是否已顶到天花板"
     * @throws BusinessException FILE_OP_UNSUPPORTED 输出形态不像 {@code -printf} 的产物
     */
    public static Listing parse(String stdout, long capBytes) {
        if (stdout == null || stdout.isEmpty()) {
            return new Listing(List.of(), false);
        }
        boolean hasNul = stdout.indexOf('\0') >= 0;
        if (!hasNul) {
            // 有内容却一个 NUL 都没有: 远端把 \0 当字面量输出了 (BusyBox find / 不认识 -printf 的
            // 其它实现), 或 format 被 shell 提前吃掉了反斜杠.
            throw new BusinessException(ResultCode.FILE_OP_UNSUPPORTED,
                    "远端命令不支持高权限列目录 (find -printf 输出格式异常), 请使用远程终端查看该目录");
        }

        String[] fields = stdout.split("\0", -1);
        int usable = fields.length;
        // 完整输出必然以 NUL 收尾 → split 会多出一个尾元素
        if (usable > 0 && fields[usable - 1].isEmpty()) {
            usable--;
        }
        int complete = usable / FIELD_COUNT;
        boolean partialTail = usable % FIELD_COUNT != 0;
        boolean capHit = capBytes > 0 && stdout.getBytes(java.nio.charset.StandardCharsets.UTF_8).length >= capBytes;

        List<Entry> entries = new ArrayList<>(complete);
        for (int i = 0; i < complete; i++) {
            int base = i * FIELD_COUNT;
            entries.add(new Entry(fields[base], toStat(fields[base + 1], fields[base + 2],
                    fields[base + 3], fields[base + 4], fields[base + 5], fields[base + 6])));
        }
        return new Listing(entries, partialTail || capHit);
    }

    private static RemoteFileStat toStat(String type, String size, String owner, String group,
                                         String mtime, String mode) {
        String t = type == null ? "" : type.trim();
        return new RemoteFileStat(
                "f".equals(t),
                "d".equals(t),
                "l".equals(t),
                parseLong(size),
                blankToNull(owner),
                blankToNull(group),
                parseEpochSeconds(mtime),
                parseMode(mode));
    }

    private static long parseLong(String raw) {
        try {
            return raw == null || raw.isBlank() ? 0L : Long.parseLong(raw.trim());
        } catch (NumberFormatException e) {
            return 0L;
        }
    }

    /**
     * {@code %T@} = "秒.纳秒" → Instant.
     * <p>
     * 纳秒部分不足 9 位要右补零 (find 会去掉末尾零, 如 {@code 1758000000.5} = 500ms),
     * 超过 9 位则截断.
     */
    static Instant parseEpochSeconds(String raw) {
        if (raw == null || raw.isBlank()) {
            return null;
        }
        String trimmed = raw.trim();
        try {
            int dot = trimmed.indexOf('.');
            if (dot < 0) {
                return Instant.ofEpochSecond(Long.parseLong(trimmed));
            }
            long seconds = Long.parseLong(trimmed.substring(0, dot));
            StringBuilder frac = new StringBuilder(trimmed.substring(dot + 1).trim());
            if (frac.length() == 0) {
                return Instant.ofEpochSecond(seconds);
            }
            while (frac.length() < 9) {
                frac.append('0');
            }
            return Instant.ofEpochSecond(seconds, Integer.parseInt(frac.substring(0, 9)));
        } catch (NumberFormatException e) {
            return null;
        }
    }

    /**
     * {@code %m} → 9 位权限 int.
     * <p>
     * GNU find 的 {@code %m} 给的是"不带前导零的 8 进制权限", 含 setuid/setgid/sticky 位
     * (如 {@code 4755} / {@code 1777}), 所以要按 8 进制解析后剥到低 9 位 ——
     * 这正是 {@code PosixPermissions.PERM_MASK} 的口径, 不多不少.
     */
    static int parseMode(String raw) {
        if (raw == null || raw.isBlank()) {
            return 0;
        }
        try {
            return Integer.parseInt(raw.trim(), 8) & 0777;
        } catch (NumberFormatException e) {
            return 0;
        }
    }

    private static String blankToNull(String v) {
        return v == null || v.isEmpty() ? null : v;
    }
}
