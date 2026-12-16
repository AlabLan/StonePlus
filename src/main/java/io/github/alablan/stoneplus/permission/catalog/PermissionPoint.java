package io.github.alablan.stoneplus.permission.catalog;

/**
 * 权限点 (SPEC_PERMISSION_SYSTEM §1, D5).
 * <p>
 * 权限点是<b>代码注册</b>的数据, 不入库: 新功能必然伴随代码提交,
 * 目录入库只会制造代码-库漂移. 每个点含中文名 / 分组 / 形态.
 * <p>
 * v3 起目录不再携带"种子授权最低角色"列 — 种子授权改由
 * {@link io.github.alablan.stoneplus.permission.constant.BuiltinRoles#PRESET_GRANTS}
 * 按角色显式声明 (两层模型: ADMIN 通配 + 预设 11 角色直接授权).
 *
 * @param code  权限点编码, {@code 模块:子模块:操作} 冒号分级 (如 {@code account:password:view})
 * @param name  中文展示名
 * @param group 分组名 (前端树渲染的一级节点)
 * @param kind  形态: MENU 菜单 / API 接口
 * @author Yanglf
 */
public record PermissionPoint(
        String code,
        String name,
        String group,
        Kind kind
) {
    /** 权限点形态. */
    public enum Kind {
        MENU, API
    }
}
