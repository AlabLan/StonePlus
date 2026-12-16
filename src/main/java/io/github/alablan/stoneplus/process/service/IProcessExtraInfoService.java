package io.github.alablan.stoneplus.process.service;

import io.github.alablan.stoneplus.process.dto.ProcessDetailSnapshot;
import io.github.alablan.stoneplus.process.dto.ProcessExtraInfoVO;

import java.util.List;

/**
 * 进程扩展信息服务 — 展示专用快照的采集/落库/读取/级联清理.
 * <p>
 * 双入口共用一套逻辑 (镜像探活的"同步端点 + 定时批量 op"双通道):
 * <ul>
 *     <li>{@link #collectNow} — {@code POST /process/{id}/collect-detail} 同步路径,
 *     自建 SSH 连接采集 → 差分 → 落库 → 返回 VO (前端详情页"刷新"按钮)</li>
 *     <li>{@link #applyCollected} — {@code processDetailCollect} op 的
 *     ResultHandler 落库路径 (Pipeline 已完成 SSH 采集, 传入原始快照)</li>
 * </ul>
 * 差分派生 (CPU 占用率等) 统一在落库前用上一次快照现算 — 两个入口行为一致.
 * <p>
 * <strong>只展示, 不参与判定</strong>: 本服务不触碰 process_managed 的业务态与身份字段;
 * 级联清理由纳管删除链调用 {@link #deleteByProcessIds}.
 *
 * @author Yanglf
 */
public interface IProcessExtraInfoService {

    /**
     * 同步采集 (详情页手动刷新入口) — 自建 SSH 连接, 用完即关.
     *
     * @param processId 纳管 ID
     * @return 采集结果 VO (已落库)
     * @throws BusinessException 纳管不存在 / 非 ACTIVE 或未绑 PID / SSH 失败 / 三条命令全无输出
     */
    ProcessExtraInfoVO collectNow(String processId);

    /**
     * 落库 (op ResultHandler 入口) — 对原始快照做差分派生后 upsert.
     *
     * @param processId 纳管 ID
     * @param raw       采集器产出的原始快照 (派生字段未填)
     * @return 差分后的落库结果 VO
     */
    ProcessExtraInfoVO applyCollected(String processId, ProcessDetailSnapshot raw);

    /**
     * 读存量快照 (详情页展示端点).
     *
     * @return VO; 从未采集 / JSON 损坏 → null (前端显示"暂无")
     */
    ProcessExtraInfoVO getByProcessId(String processId);

    /**
     * 级联清理 (纳管删除 / host 删除 / account 删除链调用).
     *
     * @param processIds 待清理的纳管 ID 列表 (空列表直接返回)
     */
    void deleteByProcessIds(List<String> processIds);
}
