package io.github.alablan.stoneplus.host.service;

import io.github.alablan.stoneplus.host.entity.CreatedSource;
import io.github.alablan.stoneplus.host.entity.Host;
import io.github.alablan.stoneplus.host.entity.HostStatus;

/**
 * Host 字段默认值填充器.
 * <p>
 * 所有写入 Host 的渠道 (手动创建 / 批量导入 / 自动发现) <strong>必须</strong>在 save 前调用
 * {@link #apply(Host, CreatedSource)}, 由 Service 层兜底默认值.
 * <p>
 * 为什么不依赖 DB 列默认值:
 * <ul>
 *     <li>in-memory 实体需与持久化状态一致, 返回值可直接用 (无需 reload)</li>
 *     <li>所有渠道共用同一份默认规则, 避免分散维护</li>
 *     <li>DB DEFAULT 隐藏了"忘记设置"的 bug, Service 层显式填充能强制思考字段语义</li>
 * </ul>
 * 字段分类:
 * <ul>
 *     <li><strong>有默认值</strong> (本类处理):
 *     <ul>
 *         <li>{@code sshPort} = 22 (业务约定, 端口探测失败时 SSH 默认连 22)</li>
 *         <li>{@code osType} = "Linux" (95% 以上为 Linux 机器, 避免空值干扰前端筛选; SSH 采集到真实值后会覆盖)</li>
 *         <li>{@code status} = {@link HostStatus#UNVERIFIED} (新建主机初始状态, 由 SSH 采集后变 VERIFIED)</li>
 *         <li>{@code createdSource} 按渠道显式传入 (MANUAL / IMPORT / DISCOVERY)</li>
 *     </ul>
 *     </li>
 *     <li><strong>无默认值</strong> (允许 NULL, 由后续 SSH 采集回填):
 *     {@code secondIp / hostname / osDistribution / osVersion / kernelVersion / arch / cpuModel /
 *     cpuPhysicalCores / cpuLogicalCores / memoryTotalMb / diskTotalGb / hypervisorType /
 *     manufacturer / productName / serialNumber / lastCollected*}
 *     <br>"是否已采集" 由 {@code status} 表达 (UNVERIFIED = 未采, VERIFIED = 已采),
 *     无需在每个字段上用 {@code "UNKNOWN"} / {@code -1} 等哨兵值占位</li>
 * </ul>
 *
 * @author Yanglf
 */
public final class HostDefaults {

    /** SSH 端口缺省值 */
    public static final int DEFAULT_SSH_PORT = 22;

    /** OS 类型缺省值: 95%+ 为 Linux 机器, 避免空值干扰前端筛选; SSH 采集到真实值后会覆盖 */
    public static final String DEFAULT_OS_TYPE = "Linux";

    private HostDefaults() {}

    /**
     * 给 host 实体填充业务默认值. 已显式设置的非空字段不会被覆盖.
     *
     * @param host   待写入的 host 实体
     * @param source 创建来源 (null 时按 MANUAL 处理)
     */
    public static void apply(Host host, CreatedSource source) {
        if (host == null) {
            throw new IllegalArgumentException("host 不能为 null");
        }
        if (host.getSshPort() == null) {
            host.setSshPort(DEFAULT_SSH_PORT);
        }
        if (host.getOsType() == null || host.getOsType().isBlank()) {
            host.setOsType(DEFAULT_OS_TYPE);
        }
        if (host.getStatus() == null) {
            host.setStatus(HostStatus.UNVERIFIED);
        }
        host.setCreatedSource(source != null ? source : CreatedSource.MANUAL);
    }
}
