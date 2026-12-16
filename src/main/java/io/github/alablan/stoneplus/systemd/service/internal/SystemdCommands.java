package io.github.alablan.stoneplus.systemd.service.internal;

import io.github.alablan.stoneplus.systemd.dto.SystemdUnitEntry;
import io.github.alablan.stoneplus.systemd.entity.SystemdServiceState;

import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;

/**
 * systemd 纳管命令构建 + {@code systemctl show} 输出解析.
 * <p>
 * 集中管理 systemctl 命令字面量与解析逻辑, 避免散落在 Operation / Task 内部
 * (同 {@code ResetExpiryCommands} / {@code ProcessMatchCommandBuilder} 模式).
 *
 * <h2>命令约定</h2>
 * <ul>
 *   <li>探测 ({@code systemctl show}) <strong>永远无 sudo</strong> — show 无需特权, NORMAL 账号可执行</li>
 *   <li>变更 (start/stop/restart) 按账号类型构建:
 *       ROOT 直接执行 / SUDO_NOPASS {@code sudo} 前缀 / SUDO_PASS {@code sudo -S} + exec stdin 喂密码</li>
 *   <li>unit 名经 {@link #isValidUnitName(String)} 字符集校验后直接拼接, 不 shellQuote
 *       (同 deploy_path 约定)</li>
 * </ul>
 *
 * <h2>解析约定</h2>
 * {@code systemctl show -p ...} 输出 key=value 逐行, 机器友好且跨发行版稳定;
 * 按行切分、首个 {@code '='} 分割 (Description 可能含 {@code '='});
 * {@code LoadState=not-found} 时命令仍 exit 0 — 探测照常落库, 由提交门禁拦截变更操作.
 *
 * @author Yanglf
 */
public final class SystemdCommands {

    private SystemdCommands() {}

    /** systemctl show 命令超时 (ms) — 本地 DBus 查询, 应远低于此 */
    public static final long SHOW_TIMEOUT_MS = 10_000L;

    /**
     * systemctl list-units / list-unit-files 命令超时 (ms).
     * <p>
     * 主机上 service unit 数量可能上百 (DBus 枚举 + 属性读取), 给足 15s;
     * 纳管创建页是低频操作, 阻塞一秒级可接受.
     */
    public static final long LIST_UNITS_TIMEOUT_MS = 15_000L;

    /**
     * systemctl start/stop/restart 命令超时 (ms).
     * <p>
     * systemctl start 阻塞到 job 完成 (Type=notify 服务可能等待就绪探针), 给足 60s;
     * 之后的轮询只是瞬态收尾, 不是主要等待手段.
     */
    public static final long ACTION_TIMEOUT_MS = 60_000L;

    /** 操作后瞬态轮询间隔 (ms) */
    public static final long POLL_INTERVAL_MS = 1_500L;

    /** 操作后瞬态轮询最大轮数 (4 × 1.5s = 6s 收尾窗口) */
    public static final int POLL_MAX_ROUNDS = 4;

    /** 探测属性集 (机器友好, 跨发行版稳定) */
    public static final String SHOW_PROPERTIES =
            "LoadState,ActiveState,SubState,MainPID,UnitFileState,Description";

    /** 轮询收敛判据: ActiveState 命中即视为脱离瞬态 */
    public static final Set<String> CONVERGED_ACTIVE_STATES = Set.of("active", "inactive", "failed");

    // sudo 密码错误的 stderr 关键词已收口到 support.RemoteFailureKeywords.isSudoAuthFailure
    // (原实现此处 / ResetExpiryCommands / file SudoSession 三份重复)

    /** unit 合法字符集 (含 @ 支持模板实例, e.g. getty@tty1.service) */
    private static final Pattern UNIT_NAME_PATTERN = Pattern.compile("^[A-Za-z0-9@:_.\\-]+$");

    /** unit 名长度上限 */
    public static final int UNIT_NAME_MAX_LENGTH = 255;

    /** 不可管理的 LoadState (unit 不存在 / 被屏蔽) */
    public static final Set<String> UNMANAGEABLE_LOAD_STATES = Set.of("not-found", "masked");

    // ============== 命令构建 ==============

    /**
     * 构建探测命令 (永远无 sudo).
     * <pre>systemctl show &lt;unit&gt; -p LoadState,ActiveState,...</pre>
     */
    public static String buildShowCommand(String unitName) {
        return "systemctl show " + unitName + " -p " + SHOW_PROPERTIES;
    }

    /**
     * 构建 unit 枚举命令 (永远无 sudo) — 列全部 service unit, 含未激活的.
     * <p>
     * {@code --all} 必须带, 否则只列 active 的 (纳管已停止的服务就成了盲区);
     * {@code --no-legend} 去掉表头与底部图例; 老版本 systemd 无 {@code --plain}, 故不加.
     * <pre>systemctl list-units --type=service --all --no-legend --no-pager</pre>
     * <p>
     * 输出列: {@code UNIT LOAD ACTIVE SUB DESCRIPTION} (DESCRIPTION 含空格, 需 limit 切分).
     */
    public static String buildListUnitsCommand() {
        return "systemctl list-units --type=service --all --no-legend --no-pager";
    }

    /**
     * 构建 unit 文件枚举命令 (永远无 sudo) — 补 list-units 的漏: 已安装但从未加载的 unit.
     * <pre>systemctl list-unit-files --type=service --no-legend --no-pager</pre>
     * <p>
     * 输出列: {@code UNIT FILE STATE} (enabled / disabled / static / masked / ...).
     */
    public static String buildListUnitFilesCommand() {
        return "systemctl list-unit-files --type=service --no-legend --no-pager";
    }

    /**
     * 按账号类型构建变更命令 (start / stop / restart).
     * <p>
     * sudo 模板前置 {@code LC_ALL=C} — 锁的是 <b>sudo 自身消息</b>: 中文主机上 sudo 会用本地化
     * 文案报"密码错 / 请重试", 而 {@code SystemdOpSupport} 靠
     * {@link io.github.alablan.stoneplus.support.RemoteFailureKeywords#isSudoAuthFailure(String)}
     * 的英文关键词判定"认证失败"还是"命令失败". 位置必须在 <b>sudo 之前</b>
     * (写进命令名前只锁子命令, 锁不到 sudo 自己).
     * <p>
     * 子命令 (systemctl) 本身<b>不</b>加: 它的状态/属性输出是机器值 ({@code ActiveState=active}),
     * 与 locale 无关; 中文 locale 影响 systemctl 失败文案进而影响失败分类, 属独立议题, 未在本轮范围.
     *
     * @param action     systemctl 子命令 (start / stop / restart)
     * @param unitName   unit 名 (已校验字符集)
     * @param isRoot     执行账号是否 ROOT (无前缀)
     * @param isSudoPass 执行账号是否 SUDO_PASS (需 -S + stdin 喂密码)
     */
    public static String buildActionCommand(String action, String unitName,
                                            boolean isRoot, boolean isSudoPass) {
        if (isRoot) {
            return String.format("systemctl %s %s", action, unitName);
        }
        if (isSudoPass) {
            return String.format("LC_ALL=C sudo -S systemctl %s %s", action, unitName);
        }
        return String.format("LC_ALL=C sudo systemctl %s %s", action, unitName);
    }

    // ============== 输出解析 ==============

    /**
     * 解析 {@code systemctl show -p ...} 输出为快照.
     * <p>
     * 按行切分、首个 {@code '='} 分割; 空值归一为 {@code null}; MainPID=0 归一为 {@code null}
     * (0 = 无主进程, 非有效 PID). 输入为 null / 空 → 全 null 快照.
     */
    public static SystemdUnitSnapshot parseShowOutput(String stdout) {
        String loadState = null;
        String activeState = null;
        String subState = null;
        String unitFileState = null;
        String description = null;
        Integer mainPid = null;

        if (stdout != null) {
            for (String line : stdout.split("\n")) {
                if (line.isBlank()) {
                    continue;
                }
                int eq = line.indexOf('=');
                if (eq <= 0) {
                    continue;
                }
                String key = line.substring(0, eq).trim();
                String value = line.substring(eq + 1).trim();
                if (value.isEmpty()) {
                    value = null;
                }
                switch (key) {
                    case "LoadState" -> loadState = value;
                    case "ActiveState" -> activeState = value;
                    case "SubState" -> subState = value;
                    case "UnitFileState" -> unitFileState = value;
                    case "Description" -> description = value;
                    case "MainPID" -> mainPid = parseMainPid(value);
                    default -> {
                        // -p 之外的属性忽略 (防御: 未来扩展属性集时向后兼容)
                    }
                }
            }
        }
        return new SystemdUnitSnapshot(loadState, activeState, subState, unitFileState, mainPid, description);
    }

    /**
     * 解析 {@code systemctl list-units --all} 输出 (列: UNIT LOAD ACTIVE SUB DESCRIPTION).
     * <p>
     * 按行 trim 后以空白切分, {@code limit=5} 保证 DESCRIPTION 内部的空格被保留.
     * 防御性跳过: 空行 / 字段数不足 4 / unit 名不合法 (见 {@link #isValidUnitName}).
     *
     * @return unit 名 → 条目 (含 load/active/sub/description, 无 unitFileState); 输入空返回空 map
     */
    public static Map<String, SystemdUnitEntry> parseListUnits(String stdout) {
        Map<String, SystemdUnitEntry> result = new LinkedHashMap<>();
        if (stdout == null || stdout.isBlank()) {
            return result;
        }
        for (String line : stdout.split("\n")) {
            if (line.isBlank()) {
                continue;
            }
            // limit=5: 前 4 列固定, 第 5 段是 DESCRIPTION (可能含空格)
            String[] cols = line.trim().split("\\s+", 5);
            if (cols.length < 4) {
                continue;
            }
            String unit = cols[0];
            if (!isValidUnitName(unit)) {
                // 防御: 远端输出不应含非法 unit 名; 真出现了也不能让它进纳管候选
                continue;
            }
            String description = cols.length > 4 ? blankToNull(cols[4]) : null;
            result.put(unit, new SystemdUnitEntry(unit, blankToNull(cols[1]),
                    blankToNull(cols[2]), blankToNull(cols[3]), null, description));
        }
        return result;
    }

    /**
     * 解析 {@code systemctl list-unit-files} 输出 (列: UNIT FILE STATE).
     * <p>
     * 用于把 {@link #parseListUnits(String)} 漏掉的"已安装但从未加载"的 unit 补进候选,
     * 并给已有条目补上 {@code unitFileState} (enabled / disabled / masked / static).
     *
     * @return unit 名 → UnitFileState 原值
     */
    public static Map<String, String> parseListUnitFiles(String stdout) {
        Map<String, String> result = new LinkedHashMap<>();
        if (stdout == null || stdout.isBlank()) {
            return result;
        }
        for (String line : stdout.split("\n")) {
            if (line.isBlank()) {
                continue;
            }
            String[] cols = line.trim().split("\\s+");
            if (cols.length < 2) {
                continue;
            }
            String unit = cols[0];
            if (!isValidUnitName(unit)) {
                continue;
            }
            result.put(unit, blankToNull(cols[1]));
        }
        return result;
    }

    /**
     * (LoadState, ActiveState, SubState) → 业务态映射.
     * <p>
     * <strong>必须先判 LoadState</strong>: {@code systemctl show} 对不存在的 unit
     * 仍返回 exit 0 且 {@code ActiveState=inactive}, 只看 ActiveState 会把"unit 被删"
     * 静默映射成 STOPPED — 用户看到"已停止"会误判为正常停止. 故:
     * <ul>
     *     <li><strong>LoadState ∈ {not-found, masked} → UNTRACKED</strong> (优先, 短路返回)</li>
     *     <li><strong>activating + SubState=auto-restart → AUTO_RESTARTING</strong> (自动重启循环,
     *     永不收敛需人工干预; 与普通 TRANSIENT 严格区分 — 见 {@link SystemdServiceState#AUTO_RESTARTING})</li>
     *     <li>active → RUNNING</li>
     *     <li>inactive → STOPPED</li>
     *     <li>failed → FAILED (systemd failed 态: 进程崩溃/启动失败)</li>
     *     <li>activating / deactivating / reloading → TRANSIENT (下次同步收敛)</li>
     *     <li>null / 未知值 → UNKNOWN</li>
     * </ul>
     * <p>
     * 刻意<strong>不提供</strong>单参 {@code mapState(activeState)} 重载: 强制调用方
     * 显式传 LoadState, 避免漏传导致上述误判在别处复现.
     *
     * @param loadState   LoadState 原值 (可为 null — 从未探测)
     * @param activeState ActiveState 原值 (可为 null)
     * @param subState    SubState 原值 (可为 null; 仅用于识别 auto-restart 循环)
     */
    public static SystemdServiceState mapState(String loadState, String activeState, String subState) {
        if (loadState != null
                && UNMANAGEABLE_LOAD_STATES.contains(loadState.toLowerCase(Locale.ROOT))) {
            return SystemdServiceState.UNTRACKED;
        }
        if (activeState == null) {
            return SystemdServiceState.UNKNOWN;
        }
        String active = activeState.toLowerCase(Locale.ROOT);
        if ("activating".equals(active) && "auto-restart".equalsIgnoreCase(subState)) {
            // 自动重启循环: systemd 反复拉起崩溃进程, 与普通启动中(会收敛)严格区分
            return SystemdServiceState.AUTO_RESTARTING;
        }
        return switch (active) {
            case "active" -> SystemdServiceState.RUNNING;
            case "inactive" -> SystemdServiceState.STOPPED;
            case "failed" -> SystemdServiceState.FAILED;
            case "activating", "deactivating", "reloading" -> SystemdServiceState.TRANSIENT;
            default -> SystemdServiceState.UNKNOWN;
        };
    }

    /**
     * 二参便捷重载 (subState=null) — 兼容不关心 SubState 的调用方.
     */
    public static SystemdServiceState mapState(String loadState, String activeState) {
        return mapState(loadState, activeState, null);
    }

    /**
     * 判定快照是否表示"不可管理" (提交门禁拒变更操作).
     * <p>
     * LoadState=not-found (unit 不存在) / masked (LoadState 或 UnitFileState 任一为 masked).
     */
    public static boolean isUnitUnmanageable(SystemdUnitSnapshot snapshot) {
        if (snapshot == null) {
            return false;
        }
        if (snapshot.loadState() != null
                && UNMANAGEABLE_LOAD_STATES.contains(snapshot.loadState().toLowerCase(Locale.ROOT))) {
            return true;
        }
        return "masked".equalsIgnoreCase(snapshot.unitFileState());
    }

    /**
     * unit 名合法性校验 (防命令注入).
     * <p>
     * 规则: 非空 + 长度 ≤ {@link #UNIT_NAME_MAX_LENGTH} + 字符集
     * {@code [A-Za-z0-9@:_.-]} + 不以 {@code '-'} / {@code '.'} 开头
     * (防 systemctl 参数注入). 校验通过后直接拼命令, 不 shellQuote.
     */
    public static boolean isValidUnitName(String unitName) {
        if (unitName == null || unitName.isEmpty() || unitName.length() > UNIT_NAME_MAX_LENGTH) {
            return false;
        }
        if (unitName.charAt(0) == '-' || unitName.charAt(0) == '.') {
            return false;
        }
        return UNIT_NAME_PATTERN.matcher(unitName).matches();
    }

    /** 空串 / 全空白 → null (远端输出里空列常表现为连续空格) */
    private static String blankToNull(String value) {
        return (value == null || value.isBlank()) ? null : value;
    }

    /** MainPID 解析: "0" → null (无主进程), 非法值 → null */
    private static Integer parseMainPid(String value) {
        if (value == null) {
            return null;
        }
        try {
            int pid = Integer.parseInt(value);
            return pid == 0 ? null : pid;
        } catch (NumberFormatException e) {
            return null;
        }
    }
}
