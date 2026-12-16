package io.github.alablan.stoneplus.host.dto.operation;

import io.github.alablan.stoneplus.host.entity.HostStatus;

import java.util.List;

/**
 * 账号 ID 列表与主机状态过滤请求.
 * <p>
 * 用于批量 checkSsh / getExpireTime / resetExpiry 接口入参.
 * <p>
 * <b>目标解析语义</b> (Service 层统一处理):
 * <ul>
 *   <li>非空 {@code accountIds} → 单/批 (size=1 是单, size>1 是批); Service 层负责存在性 + DISABLED 校验</li>
 *   <li>非空 {@code labelIds} → 按账号标签选目标 (OR 语义, 命中任一标签的账号); 与 {@code accountIds} 取<b>并集</b></li>
 *   <li>两者皆空 + 非 null {@code hostStatusFilter} → 全集 (按 hostStatusFilter 单值过滤)</li>
 *   <li>两者皆空 + null {@code hostStatusFilter} → 全集 (走 op 默认 filter)</li>
 * </ul>
 * 组合参数的业务校验由 Service 层统一完成.
 * <p>
 * <b>契约</b>: {@code hostStatusFilter} 是<b>单值</b> {@link HostStatus}; 前端通过 {@code el-select} 单选传入,
 * 后端无需 {@code Set<HostStatus>} 的 OR 组合语义 (历史版本曾用 {@code Set}, 已 hard-break 改为单值).
 *
 * @author Yanglf
 */
public record AccountIdListFilterRequest(
        List<String> accountIds,
        List<String> labelIds,
        HostStatus hostStatusFilter
) {}
