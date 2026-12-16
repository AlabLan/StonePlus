package io.github.alablan.stoneplus.permission.service;

import io.github.alablan.stoneplus.permission.dto.PolicyViewVO;
import io.github.alablan.stoneplus.permission.dto.SnapshotDetailVO;

/**
 * 策略检视服务 (Policy Inspector PV1 纯只读观察层) — 高级预览/快照预览一律不提供编辑,
 * 写通道唯一 (草稿→发布).
 *
 * @author Yanglf
 */
public interface IPolicyViewService {

    /**
     * 策略视图 (GET /admin/permission/policy-view, PV2-6):
     * model (model.conf 解析, PV3 模型驱动列) + published.p 全量 +
     * draft 二态 (PV4: hasDraft=false 时 p=null, 不回退 PUBLISHED) +
     * g 恒 PUBLISHED (PV5) + diff (草稿↔生效, sub|obj 键三态, 无草稿时 null).
     */
    PolicyViewVO policyView();

    /**
     * 快照详情 (GET /admin/permission/snapshots/{id}, PV2/PV5/PV6):
     * 元信息全量 + 解析 snapshot_data 为富化 p 行集 + g 恒 null (语义占位) +
     * diffVsPublished (快照 p vs 当前 PUBLISHED p, sub|obj 键三态).
     *
     * @param snapshotId 快照 id; 不存在 → SNAPSHOT_NOT_FOUND (43_057)
     */
    SnapshotDetailVO snapshotDetail(String snapshotId);
}
