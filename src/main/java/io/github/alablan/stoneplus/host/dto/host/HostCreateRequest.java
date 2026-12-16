package io.github.alablan.stoneplus.host.dto.host;

import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

/**
 * 创建主机 Request.
 * <p>
 * 字段白名单: 仅允许 {@code ip} (必填), {@code sshPort} (可选, 不传则默认 22),
 * {@code osType} (可选, 不传则默认 "Linux") 和 {@code description} (可空).
 * 其他字段 (hostname/资产信息/lastCollected* 等) 一律不接受用户输入, 由后续 SSH
 * 探测到可用账号后回填:
 * <ul>
 *     <li>{@code sshPort} 默认值 22 由 {@link io.github.alablan.stoneplus.host.service.HostDefaults} 在 Service 层兜底</li>
 *     <li>{@code osType} 默认值 "Linux" 由 Service 层兜底; SSH 采集到真实值后会被覆盖</li>
 *     <li>{@code status} 默认 UNVERIFIED, SSH 采集后变为 VERIFIED</li>
 *     <li>{@code createdSource} 默认 MANUAL, 由 Service 层写入</li>
 *     <li>{@code hostname / osDistribution / osVersion / kernelVersion / arch / cpuModel /
 *     cpuPhysicalCores / cpuLogicalCores / memoryTotalMb / diskTotalGb / hypervisorType /
 *     manufacturer / productName / serialNumber / lastCollected*} 一律留 NULL, 由 SSH 采集写入
 *     (采集状态由 {@code status} 表达, 不需要 UNKNOWN 哨兵)</li>
 * </ul>
 * 标签通过 query param {@code labelIds} 传递, 与本 DTO 解耦.
 *
 * @author Yanglf
 */
public record HostCreateRequest(
        @NotBlank @Size(max = 64) String ip,
        @Min(1) @Max(65535) Integer sshPort,
        @Size(max = 20) String osType,
        @Size(max = 255) String description
) {}
