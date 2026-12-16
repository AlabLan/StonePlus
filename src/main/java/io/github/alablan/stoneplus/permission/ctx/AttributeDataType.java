package io.github.alablan.stoneplus.permission.ctx;

/**
 * ABAC 属性数据类型 (决定可用算子白名单与前端输入组件).
 *
 * @author Yanglf
 */
public enum AttributeDataType {
    STRING,
    NUMBER,
    BOOLEAN,
    DATETIME,
    IP
}
