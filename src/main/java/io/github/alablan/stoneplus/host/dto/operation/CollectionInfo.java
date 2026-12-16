package io.github.alablan.stoneplus.host.dto.operation;

import java.time.Instant;

/**
 * 单台主机资产采集结果 (collectHostInfo Operation 输出).
 * <p>
 * 14 个字段对应 {@code host} 表基础 11 项 + 身份识别 3 项; 由 {@code CollectHostInfoTask.parseAndFill}
 * 产出, 由 {@code IHostService.markVerified} 写入 DB. 任何字段允许为 null (采集失败的命令对应字段为 null).
 * <p>
 * 不重复 {@link io.github.alablan.stoneplus.host.entity.Host} 字段以避免双向同步负担 —
 * 写库由 Service 完成, record 只承担"传值"职责.
 * <p>
 * {@link #isComplete()} 复用 {@link io.github.alablan.stoneplus.host.entity.Host#isInfoComplete()}
 * 判定 (基础 11 项非空). 身份识别 3 项 (manufacturer/productName/serialNumber)
 * 通过 sysfs 读取, 无需 sudo, 但同样不计入"基础完整"判定, 避免部分目标机器永远停留在 FAILED.
 *
 * @author Yanglf
 */
public record CollectionInfo(
        String hostname,
        String osDistribution,
        String osVersion,
        String kernelVersion,
        String arch,
        String cpuModel,
        Integer cpuPhysicalCores,
        Integer cpuLogicalCores,
        Long memoryTotalMb,
        Long diskTotalGb,
        String hypervisorType,
        String manufacturer,
        String productName,
        String serialNumber,
        Instant lastCollectedAt,
        String lastCollectedByAccountId
) {
    /**
     * 基础 11 项是否全部非空非空白 (Tier 1 命令全成功).
     * <p>
     * 决策方: {@code CollectHostInfoResultHandler.onSuccess} 调用本方法决定
     * 是 {@code markVerified} 还是 {@code markFailed}.
     */
    public boolean isComplete() {
        return notBlank(hostname)
                && notBlank(osDistribution)
                && notBlank(osVersion)
                && notBlank(kernelVersion)
                && notBlank(arch)
                && notBlank(cpuModel)
                && cpuPhysicalCores != null
                && cpuLogicalCores != null
                && memoryTotalMb != null
                && diskTotalGb != null
                && notBlank(hypervisorType);
    }

    private static boolean notBlank(String s) {
        return s != null && !s.isBlank();
    }
}