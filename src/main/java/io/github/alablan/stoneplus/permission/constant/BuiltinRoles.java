package io.github.alablan.stoneplus.permission.constant;

import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * 内置角色码常量 (角色体系 v3, SPEC_PERMISSION_SYSTEM §0.2 v3 决策).
 * <p>
 * 两层模型:
 * <ul>
 *     <li><b>顶层</b>: {@link #ADMIN} — 唯一特殊角色, 种子为单行通配
 *         {@code p(r:ADMIN, '*', allow)}; 角色定义不可删不可改, 授权在任何
 *         授权编辑 API 中拒写 ("超管授权不可编辑"), 继承链不可作为子或父被编辑</li>
 *     <li><b>平层</b>: 预设 11 角色 + 自定义角色同层 — 预设角色 {@code builtin=1}
 *         仅防删 + 徽标, <b>授权可编辑</b> (与自定义完全同权)</li>
 * </ul>
 * 预设 11 角色: {@link #BASE} 基础包被 7 个岗位角色 g 继承;
 * {@link #OPS_READONLY} / {@link #FULL_OPERATOR} / {@link #SENSITIVE_DATA} 自含不继承.
 *
 * @author Yanglf
 */
public final class BuiltinRoles {

    private BuiltinRoles() {
    }

    /** 唯一特殊角色 — 通配授权, 不可删/不可改/授权不可编辑. */
    public static final String ADMIN = "ADMIN";

    /** 基础权限包: 工作台 + 引用数据查询 + 自助两点 (被岗位角色继承). */
    public static final String BASE = "BASE";
    /** 只读运维: 全部 :view + 引用数据查询 + 自助两点 (自含, 不继承 BASE). */
    public static final String OPS_READONLY = "OPS_READONLY";
    public static final String TERMINAL_OPERATOR = "TERMINAL_OPERATOR";
    public static final String FILE_OPERATOR = "FILE_OPERATOR";
    public static final String ASSET_OPERATOR = "ASSET_OPERATOR";
    public static final String ACCOUNT_OPERATOR = "ACCOUNT_OPERATOR";
    public static final String OPS_OPERATOR = "OPS_OPERATOR";
    public static final String SERVICE_OPERATOR = "SERVICE_OPERATOR";
    public static final String TASK_OPERATOR = "TASK_OPERATOR";
    /** 全岗位并集: 8 个岗位角色的授权并集落直接 p 行 (自含). */
    public static final String FULL_OPERATOR = "FULL_OPERATOR";
    /** 涉敏数据卡: 账号导出 + 明文密码查看 + apidocs; 不预挂任何岗位. */
    public static final String SENSITIVE_DATA = "SENSITIVE_DATA";

    /** 已退役的老角色 (v3 迁移段清理对象). */
    public static final Set<String> RETIRED = Set.of("GUEST", "USER", "POWER_USER");

    /** 预设角色 code → (name, description). 不含 ADMIN. */
    public static final Map<String, String[]> PRESET = Map.ofEntries(
            Map.entry(BASE, new String[]{"基础权限包", "工作台 + 个人资料/密码自助 + 引用数据查询; 岗位角色统一继承本包"}),
            Map.entry(OPS_READONLY, new String[]{"只读运维", "全模块只读查看 + 个人自助"}),
            Map.entry(TERMINAL_OPERATOR, new String[]{"终端操作员", "WebShell 远程终端"}),
            Map.entry(FILE_OPERATOR, new String[]{"文件操作员", "文件管理与文件分发"}),
            Map.entry(ASSET_OPERATOR, new String[]{"资产操作员", "主机资产维护与信息采集"}),
            Map.entry(ACCOUNT_OPERATOR, new String[]{"账号操作员", "主机账号维护与 SSH 校验"}),
            Map.entry(OPS_OPERATOR, new String[]{"运维操作员", "批量改密/密码延期 + 定时任务"}),
            Map.entry(SERVICE_OPERATOR, new String[]{"服务操作员", "进程/systemd 纳管、服务拓扑与发版"}),
            Map.entry(TASK_OPERATOR, new String[]{"任务操作员", "异步任务查询与处置"}),
            Map.entry(FULL_OPERATOR, new String[]{"全岗位操作员", "8 个岗位角色授权并集"}),
            Map.entry(SENSITIVE_DATA, new String[]{"涉敏数据", "账号导出/明文密码查看/API 文档; 不预挂任何岗位, 按需单独授予"}));

    /** 预设角色 code → 种子授权点集 (直接 p 行; 不含经继承获得的点). */
    public static final Map<String, Set<String>> PRESET_GRANTS = Map.ofEntries(
            Map.entry(BASE, Set.of(
                    "workbench:view", "option:read", "auth:profile:edit", "auth:password:edit")),
            Map.entry(OPS_READONLY, Set.of(
                    "workbench:view", "option:read", "host:view", "account:view", "file:view", "filedist:view",
                    "process:view", "systemd:view", "task:view", "schedule:view", "topology:view",
                    "release:view", "restart:view",
                    "auth:profile:edit", "auth:password:edit")),
            Map.entry(TERMINAL_OPERATOR, Set.of("terminal:use")),
            Map.entry(FILE_OPERATOR, Set.of(
                    "file:view", "file:upload", "file:download", "file:edit",
                    "filedist:view", "filedist:operate")),
            Map.entry(ASSET_OPERATOR, Set.of(
                    "host:view", "host:edit", "host:import", "host:export", "host:collect")),
            Map.entry(ACCOUNT_OPERATOR, Set.of(
                    "account:view", "account:edit", "account:import", "account:ssh:check")),
            Map.entry(OPS_OPERATOR, Set.of(
                    "account:password:change", "account:password:reset-expiry",
                    "schedule:view", "schedule:operate")),
            Map.entry(SERVICE_OPERATOR, Set.of(
                    "process:view", "process:operate", "systemd:view", "systemd:operate",
                    "topology:view", "topology:operate",
                    "release:view", "release:operate",
                    "restart:view", "restart:operate")),
            Map.entry(TASK_OPERATOR, Set.of("task:view", "task:operate")),
            Map.entry(FULL_OPERATOR, Set.of(
                    // BASE 并 (含引用数据查询 option:read)
                    "workbench:view", "option:read", "auth:profile:edit", "auth:password:edit",
                    // TERMINAL_OPERATOR
                    "terminal:use",
                    // FILE_OPERATOR
                    "file:view", "file:upload", "file:download", "file:edit",
                    "filedist:view", "filedist:operate",
                    // ASSET_OPERATOR
                    "host:view", "host:edit", "host:import", "host:export", "host:collect",
                    // ACCOUNT_OPERATOR
                    "account:view", "account:edit", "account:import", "account:ssh:check",
                    // OPS_OPERATOR
                    "account:password:change", "account:password:reset-expiry",
                    "schedule:view", "schedule:operate",
                    // SERVICE_OPERATOR
                    "process:view", "process:operate", "systemd:view", "systemd:operate",
                    "topology:view", "topology:operate",
                    "release:view", "release:operate",
                    "restart:view", "restart:operate",
                    // TASK_OPERATOR
                    "task:view", "task:operate")),
            Map.entry(SENSITIVE_DATA, Set.of(
                    "account:export", "account:password:view", "system:apidocs")));

    /** g 继承链 (子 → 父): 7 个岗位角色统一继承 BASE. */
    public static final List<String[]> INHERITANCE = List.of(
            new String[]{TERMINAL_OPERATOR, BASE},
            new String[]{FILE_OPERATOR, BASE},
            new String[]{ASSET_OPERATOR, BASE},
            new String[]{ACCOUNT_OPERATOR, BASE},
            new String[]{OPS_OPERATOR, BASE},
            new String[]{SERVICE_OPERATOR, BASE},
            new String[]{TASK_OPERATOR, BASE});

    public static boolean isAdmin(String roleCode) {
        return ADMIN.equals(roleCode);
    }
}
