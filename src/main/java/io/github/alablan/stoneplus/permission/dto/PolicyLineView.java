package io.github.alablan.stoneplus.permission.dto;

import io.github.alablan.stoneplus.permission.condition.ConditionNode;

/**
 * 策略 p 行视图 (Policy Inspector §1.1 合同).
 * <p>
 * token 键 (sub/obj/rule/eft) = casbin 原值照抄; 一切"人话"富化落在独立子对象
 * {@code _display} 中, token 键永不混入派生数据 (PV3).
 *
 * @author Yanglf
 */
public record PolicyLineView(
        /** r:{roleCode} 或 u:{userId} (前向兼容直接授权用户). */
        String sub,
        /** 权限点编码 / xxx:* / *. */
        String obj,
        /** no_rule 或 Aviator 表达式. */
        String rule,
        /** allow / deny. */
        String eft,
        PolicyDisplay _display
) {
    public enum SubKind {
        ROLE, USER
    }

    public enum Wildcard {
        NONE, TAIL, GLOBAL
    }

    /**
     * 富化子对象 (全部派生数据的唯一去处).
     *
     * @param subKind     ROLE / USER
     * @param subName     角色名 / username; 主体已删除或前向兼容残缺 → null (前端标"已删除")
     * @param objName     权限点中文名 (命中目录); 通配 obj → null
     * @param objWildcard NONE / TAIL (xxx:*) / GLOBAL (*)
     * @param condition   D11 编辑态 conditionJson 原文 (Jackson 多态契约同 listDraftLines)
     */
    public record PolicyDisplay(
            SubKind subKind,
            String subName,
            String objName,
            Wildcard objWildcard,
            ConditionNode condition
    ) {
    }
}
