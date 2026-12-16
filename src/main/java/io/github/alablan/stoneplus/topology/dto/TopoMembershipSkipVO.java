package io.github.alablan.stoneplus.topology.dto;

/**
 * 批量加入集群行级跳过明细 (镜像 {@link TopoBindSkipVO}: reason 为用户可读文案).
 * <p>
 * processName 为空 = 纳管 id 本身不存在 (拿不到名字); reason 例: 「目标集群均已存在」.
 *
 * @author Yanglf
 */
public record TopoMembershipSkipVO(String instanceId, String processName, String reason) {
}
