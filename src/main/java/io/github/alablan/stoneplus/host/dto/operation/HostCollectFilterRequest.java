package io.github.alablan.stoneplus.host.dto.operation;

import io.github.alablan.stoneplus.host.entity.HostStatus;

import java.util.List;

/**
 * 主机采集范围与账号选择请求.
 * <p>
 * 用于 {@code POST /host/collect-info/batch} (body 必填) 与 {@code POST /host/collect-info/all} (body 可选) 接口入参.
 * <p>
 * <b>字段语义</b>:
 * <ul>
 *   <li>{@code hostIds} 非空 → 单/批 (size=1 时 {@code accountId} 生效; size>1 时忽略 accountId 自动选)</li>
 *   <li>{@code labelIds} 非空 → 按主机标签选目标 (OR 语义); 与 {@code hostIds} 取<b>并集</b></li>
 *   <li>两者皆空 → 全量; 由 {@code hostStatusFilter} 单值决定是否扩展含 VERIFIED</li>
 *   <li>{@code accountId} 仅在 {@code hostIds.size() == 1} 时生效 (单台覆盖账号)</li>
 *   <li>{@code hostStatusFilter} null → op 默认 UNVERIFIED+FAILED; {@code hostStatusFilter == VERIFIED} → 扩展含 VERIFIED;
 *       其他取值与 null 等价</li>
 * </ul>
 * 组合参数的业务校验由 Service 层统一完成.
 * <p>
 * <b>契约</b>: {@code hostStatusFilter} 是<b>单值</b> {@link HostStatus}; 前端通过 {@code el-select} 单选传入,
 * 后端无需 {@code Set<HostStatus>} 的 OR 组合语义 (历史版本曾用 {@code Set}, 已 hard-break 改为单值).
 *
 * @author Yanglf
 */
public record HostCollectFilterRequest(
        List<String> hostIds,
        List<String> labelIds,
        String accountId,
        HostStatus hostStatusFilter
) {}
