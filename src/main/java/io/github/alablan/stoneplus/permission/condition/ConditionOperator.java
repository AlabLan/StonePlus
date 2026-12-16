package io.github.alablan.stoneplus.permission.condition;

import io.github.alablan.stoneplus.permission.ctx.AttributeDataType;

import java.util.EnumSet;
import java.util.Set;

/**
 * Simple 节点比较算子白名单 (按属性数据类型过滤, 供 /attributes/metadata 契约化).
 *
 * @author Yanglf
 */
public enum ConditionOperator {

    EQ(AttributeDataType.STRING, AttributeDataType.NUMBER, AttributeDataType.BOOLEAN,
            AttributeDataType.IP, AttributeDataType.DATETIME),
    NE(AttributeDataType.STRING, AttributeDataType.NUMBER, AttributeDataType.BOOLEAN,
            AttributeDataType.IP, AttributeDataType.DATETIME),
    GT(AttributeDataType.NUMBER, AttributeDataType.DATETIME),
    GE(AttributeDataType.NUMBER, AttributeDataType.DATETIME),
    LT(AttributeDataType.NUMBER, AttributeDataType.DATETIME),
    LE(AttributeDataType.NUMBER, AttributeDataType.DATETIME),
    IN(AttributeDataType.STRING, AttributeDataType.NUMBER),
    CONTAINS(AttributeDataType.STRING),
    STARTS_WITH(AttributeDataType.STRING),
    ENDS_WITH(AttributeDataType.STRING);

    private final Set<AttributeDataType> applicableTypes;

    ConditionOperator(AttributeDataType first, AttributeDataType... rest) {
        this.applicableTypes = Set.copyOf(EnumSet.of(first, rest));
    }

    public boolean applicableTo(AttributeDataType type) {
        return applicableTypes.contains(type);
    }

    public Set<AttributeDataType> applicableTypes() {
        return applicableTypes;
    }
}
