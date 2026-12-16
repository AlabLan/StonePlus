package io.github.alablan.stoneplus.permission.dto;

import com.fasterxml.jackson.annotation.JsonInclude;

import java.time.Instant;
import java.util.List;

/**
 * 快照详情视图 (GET /admin/permission/snapshots/{id} — Policy Inspector §1.1 合同, PV2/PV5/PV6).
 * <p>
 * 与 GET /policy-view 同一形状的 p 行集 (一个渲染内核); g 恒 null (PV5 语义占位 —
 * 快照不存 g 行是 D10 的根本语义, 前端据此渲染空态 + "叠加当前 g 行参考"开关).
 *
 * @param kind            快照类型 (AUTO_PRE_PUBLISH/PUBLISH_HEAD/MANUAL; V30 列)
 * @param operator        操作者 (V30 列; 推不出留 null)
 * @param g               恒 null (PV5)
 * @param diffVsPublished 快照 p 集 vs 当前 PUBLISHED p (键 sub|obj; added/removed 以快照视角:
 *                        added = 快照有而当前生效无 — 恢复并发布后即将新增)
 * @author Yanglf
 */
public record SnapshotDetailVO(
        String id,
        String name,
        String description,
        String kind,
        String operator,
        int policyCount,
        String checksum,
        boolean head,
        Instant createTime,
        List<PolicyLineView> p,
        /** 恒 null (PV5 语义占位) — 全局 non_null 序列化下显式保留键位, 前端以 g===null 渲染空态. */
        @JsonInclude(JsonInclude.Include.ALWAYS)
        List<GLineView> g,
        PolicySetDiff diffVsPublished
) {
}
