package io.github.alablan.stoneplus.permission.dto;

import io.github.alablan.stoneplus.permission.condition.ConditionCodecEngine;
import io.github.alablan.stoneplus.permission.ctx.AttributeMeta;

import java.util.List;
import java.util.Map;

/**
 * ABAC 条件编辑器元数据 (GET /admin/permission/attributes/metadata).
 *
 * @param attributes      三维属性全集 (key/name/dataType/uiComponent/dimension)
 * @param operatorsByType 数据类型 → 可用算子白名单 (前端按属性类型过滤)
 * @param functions       函数白名单 (签名 + 说明)
 * @author Yanglf
 */
public record AttributeMetadataVO(
        List<AttributeMeta> attributes,
        Map<String, List<String>> operatorsByType,
        List<ConditionCodecEngine.FunctionMeta> functions
) {
    public AttributeMetadataVO {
        attributes = attributes == null ? List.of() : List.copyOf(attributes);
        operatorsByType = operatorsByType == null ? Map.of() : Map.copyOf(operatorsByType);
        functions = functions == null ? List.of() : List.copyOf(functions);
    }
}
