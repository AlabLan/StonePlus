package io.github.alablan.stoneplus.permission.ctx;

/**
 * 属性元数据 (declare() 返回; /admin/permission/attributes/metadata 契约化给前端).
 *
 * @param key         表达式左值键, 点分层 (如 {@code user.role} / {@code env.ip})
 * @param name        中文展示名
 * @param dataType    数据类型 (过滤算子白名单)
 * @param uiComponent 前端输入组件
 * @param dimension   维度
 * @author Yanglf
 */
public record AttributeMeta(
        String key,
        String name,
        AttributeDataType dataType,
        AttributeUiComponent uiComponent,
        AttributeDimension dimension
) {
}
