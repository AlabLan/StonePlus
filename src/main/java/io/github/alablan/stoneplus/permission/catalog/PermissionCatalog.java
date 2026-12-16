package io.github.alablan.stoneplus.permission.catalog;

import io.github.alablan.stoneplus.permission.catalog.PermissionPoint.Kind;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/**
 * 权限点目录 (SPEC_PERMISSION_SYSTEM §1 D5 + SPEC_OPTION_CHANNEL §2 + SPEC_SERVICE_TOPOLOGY + SPEC_RELEASE_ROLLBACK + SPEC_RESTART) — 静态注册 43 点,
 * 启动期 {@link CatalogValidator} 校验全部 {@code @RequiresPermission} 引用 ⊆ 目录, 否则启动失败.
 * <p>
 * <b>不建权限点表</b>: 目录是代码注册的真相源, 与 {@code catalog} 分组树一起供前端渲染.
 *
 * @author Yanglf
 */
public final class PermissionCatalog {

    private PermissionCatalog() {
    }

    private static final List<PermissionPoint> ALL;
    private static final Map<String, PermissionPoint> BY_CODE;

    static {
        List<PermissionPoint> points = new ArrayList<>();
        // ============ 工作台 ============
        add(points, "workbench:view", "工作台统计", "工作台");
        // ============ 引用数据 (SPEC_OPTION_CHANNEL: 跨域引用统一查询通道 /options/{type}) ============
        add(points, "option:read", "引用数据查询", "引用数据");
        // ============ 主机 ============
        add(points, "host:view", "主机查询", "主机");
        add(points, "host:edit", "主机编辑/删除", "主机");
        add(points, "host:import", "主机导入", "主机");
        add(points, "host:export", "主机导出", "主机");
        add(points, "host:collect", "主机信息采集", "主机");
        // ============ 账号 ============
        add(points, "account:view", "账号查询", "账号");
        add(points, "account:edit", "账号编辑/删除/标签维护", "账号");
        add(points, "account:import", "账号导入", "账号");
        add(points, "account:export", "账号导出", "账号");
        add(points, "account:password:view", "明文密码查看", "账号");
        add(points, "account:password:change", "批量改密", "账号");
        add(points, "account:password:reset-expiry", "密码延期", "账号");
        add(points, "account:ssh:check", "SSH 校验/到期检测", "账号");
        // ============ 终端 ============
        add(points, "terminal:use", "WebShell 使用", "终端");
        // ============ 文件 ============
        add(points, "file:view", "文件浏览/预览", "文件");
        add(points, "file:upload", "文件上传", "文件");
        add(points, "file:download", "文件下载", "文件");
        add(points, "file:edit", "文件编辑/删除/建目录", "文件");
        // ============ 文件分发 ============
        add(points, "filedist:view", "文件分发查询", "文件分发");
        add(points, "filedist:operate", "文件分发创建/取消", "文件分发");
        // ============ 进程 ============
        add(points, "process:view", "进程纳管查询", "进程");
        add(points, "process:operate", "进程启停/确认绑定/探活", "进程");
        // ============ 服务拓扑 (SPEC_SERVICE_TOPOLOGY: 集群/逻辑服务/实例归属) ============
        add(points, "topology:view", "服务拓扑查询", "服务拓扑");
        add(points, "topology:operate", "拓扑集群/服务维护与实例绑定", "服务拓扑");
        // ============ 服务发版 (SPEC_RELEASE_ROLLBACK: 制品库/发布单/回滚) ============
        add(points, "release:view", "发版查看", "发版");
        add(points, "release:operate", "发版操作", "发版");
        // ============ 服务重启 (SPEC_RESTART: 发版重启段的独立入口) ============
        add(points, "restart:view", "重启查看", "重启");
        add(points, "restart:operate", "重启操作", "重启");
        // ============ systemd ============
        add(points, "systemd:view", "systemd 查询", "systemd");
        add(points, "systemd:operate", "systemd 启停", "systemd");
        // ============ 任务 ============
        add(points, "task:view", "任务查询", "任务");
        add(points, "task:operate", "任务重试/取消", "任务");
        // ============ 调度 ============
        add(points, "schedule:view", "定时任务查询", "调度");
        add(points, "schedule:operate", "定时任务增删改/启停", "调度");
        // ============ 自助 ============
        add(points, "auth:profile:edit", "修改个人资料", "自助");
        add(points, "auth:password:edit", "修改个人密码", "自助");
        // ============ 系统 ============
        add(points, "admin:user:manage", "用户管理", "系统");
        add(points, "admin:session:manage", "会话管理", "系统");
        add(points, "admin:log:view", "登录审计查看", "系统");
        add(points, "admin:role:manage", "角色与授权管理", "系统");
        add(points, "system:apidocs", "API 文档", "系统");

        if (points.size() != 43) {
            throw new IllegalStateException("权限点目录必须恰好 43 点 (SPEC §1 + SPEC_OPTION_CHANNEL §2 + SPEC_SERVICE_TOPOLOGY + SPEC_RELEASE_ROLLBACK + SPEC_RESTART), 当前=" + points.size());
        }
        Map<String, PermissionPoint> byCode = new LinkedHashMap<>();
        for (PermissionPoint p : points) {
            if (byCode.put(p.code(), p) != null) {
                throw new IllegalStateException("权限点编码重复: " + p.code());
            }
        }
        ALL = List.copyOf(points);
        BY_CODE = Map.copyOf(byCode);
    }

    private static void add(List<PermissionPoint> points, String code, String name, String group) {
        points.add(new PermissionPoint(code, name, group, Kind.API));
    }

    /** 全量权限点 (注册顺序 = SPEC §1 表序). */
    public static List<PermissionPoint> all() {
        return ALL;
    }

    public static Optional<PermissionPoint> find(String code) {
        return Optional.ofNullable(BY_CODE.get(code));
    }

    public static boolean contains(String code) {
        return BY_CODE.containsKey(code);
    }

    /**
     * 分组树 (保持注册顺序): group → 该组权限点列表.
     */
    public static Map<String, List<PermissionPoint>> findTree() {
        Map<String, List<PermissionPoint>> tree = new LinkedHashMap<>();
        for (PermissionPoint p : ALL) {
            tree.computeIfAbsent(p.group(), g -> new ArrayList<>()).add(p);
        }
        return tree;
    }
}
