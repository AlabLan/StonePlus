package io.github.alablan.stoneplus.permission.dto;

import com.fasterxml.jackson.annotation.JsonInclude;

import java.util.List;

/**
 * 策略检视视图 (GET /admin/permission/policy-view — Policy Inspector §1.1 合同).
 * <p>
 * PV2 一个渲染内核 × 实时双口径; PV4 draft 语义诚实 (hasDraft=false 时 p=null,
 * 不回退 PUBLISHED); PV5 g 恒 PUBLISHED; PV6 diff 后端预计算 (无草稿时为 null).
 *
 * @author Yanglf
 */
public record PolicyViewVO(
        ModelInfoVO model,
        PublishedPSection published,
        DraftPSection draft,
        List<GLineView> g,
        PolicySetDiff diff
) {
    /** 生效口径 p 行 (全量). */
    public record PublishedPSection(List<PolicyLineView> p) {
    }

    /**
     * 草稿口径 (PV4 二态).
     *
     * @param hasDraft  草稿区是否非空
     * @param diffToken 草稿乐观锁 token (与 draftDiff 同口径; 无草稿 = "EMPTY")
     * @param p         hasDraft=false 时恒 null — 前端空态"草稿区为空, 无未发布变更";
     *                  全局 non_null 序列化下显式保留键位 (PV4 合同字段)
     */
    public record DraftPSection(boolean hasDraft, String diffToken,
                                @JsonInclude(JsonInclude.Include.ALWAYS)
                                List<PolicyLineView> p) {
    }
}
