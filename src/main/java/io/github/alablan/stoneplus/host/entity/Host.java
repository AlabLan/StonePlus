package io.github.alablan.stoneplus.host.entity;

import io.github.alablan.stoneplus.common.base.BaseEntity;
import com.baomidou.mybatisplus.annotation.FieldStrategy;
import com.baomidou.mybatisplus.annotation.TableField;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;
import lombok.EqualsAndHashCode;

import java.io.Serial;
import java.time.Instant;

/**
 * 纳管主机 (机器身份, 1 台 = 1 行).
 * <p>
 * 只承载机器级别的元数据 (IP/端口/主机名/OS 等), 凭据统一迁出到 {@link HostAccount}.
 * <p>
 * 唯一性: {@code ip} (自然键).
 *
 * @author Yanglf
 */
@Data
@EqualsAndHashCode(callSuper = true)
@TableName("host")
public class Host extends BaseEntity {

    @Serial
    private static final long serialVersionUID = 1L;

    /** 主 IP, 自然键 */
    @TableField("ip")
    private String ip;

    /** 备用 IP */
    @TableField("second_ip")
    private String secondIp;

    /** SSH 端口, 该机器所有账号共用 */
    @TableField("ssh_port")
    private Integer sshPort;

    /** 主机名 */
    @TableField("hostname")
    private String hostname;

    /** 操作系统大类: linux/windows/aix/UNKNOWN */
    @TableField("os_type")
    private String osType;

    // ===== 资产信息 (基础 10 项, 无 sudo 可采, VERIFIED 判定依赖这组) =====

    /** 发行版, 如 centos / ubuntu / windows */
    @TableField("os_distribution")
    private String osDistribution;

    /** 发行版版本, 如 7.9 / 22.04 / 2019 */
    @TableField("os_version")
    private String osVersion;

    /** 内核版本, uname -r */
    @TableField("kernel_version")
    private String kernelVersion;

    /** CPU 架构, uname -m, 如 x86_64 / aarch64 */
    @TableField("arch")
    private String arch;

    /** CPU 型号, /proc/cpuinfo model name */
    @TableField("cpu_model")
    private String cpuModel;

    /** CPU 物理核数 */
    @TableField("cpu_physical_cores")
    private Integer cpuPhysicalCores;

    /** CPU 逻辑核数 */
    @TableField("cpu_logical_cores")
    private Integer cpuLogicalCores;

    /** 物理内存总量, MB */
    @TableField("memory_total_mb")
    private Long memoryTotalMb;

    /** 磁盘总容量, GB (所有块设备 sum) */
    @TableField("disk_total_gb")
    private Long diskTotalGb;

    /** 虚拟化类型, systemd-detect-virt: kvm/vmware/docker/...; 物理机为 "none" */
    @TableField("hypervisor_type")
    private String hypervisorType;

    // ===== 资产信息 (身份识别 3 项, 通过 sysfs + /etc/machine-id 读取, 允许为 null) =====

    /** 厂商, sysfs /sys/devices/virtual/dmi/id/sys_vendor (兼容 /sys/class/dmi/id/sys_vendor) */
    @TableField("manufacturer")
    private String manufacturer;

    /** 机型, sysfs /sys/devices/virtual/dmi/id/product_name (兼容 /sys/class/dmi/id/product_name) */
    @TableField("product_name")
    private String productName;

    /**
     * 机器唯一标识, /etc/machine-id (systemd / cloud-init 首次启动写入, 32 位 hex).
     * <p>
     * 字段 DB 列名沿用 {@code serial_number}, 语义从"出厂 SN"放宽到"机器唯一标识".
     * 云 VM 上 {@code dmi/id/product_serial} 默认 Permission denied, /etc/machine-id 是
     * 无需 sudo 且跨云 / 物理机统一可用的来源.
     */
    @TableField("serial_number")
    private String serialNumber;

    /** 用途描述 */
    @TableField("description")
    private String description;

    /** 状态: 0=UNVERIFIED 1=VERIFIED 2=DISABLED 3=FAILED (见 {@link HostStatus}) */
    @TableField("status")
    private HostStatus status;

    /** 创建来源: IMPORT/MANUAL/DISCOVERY (见 {@link CreatedSource}), 创建时一次性写入 */
    @TableField("created_source")
    private CreatedSource createdSource;

    /** 最近一次采集资产信息的时间 (UTC) */
    @TableField("last_collected_at")
    private Instant lastCollectedAt;

    /** 最近一次采集所用的账号 ID (逻辑外键 -> host_account.id) */
    @TableField("last_collected_by_account_id")
    private String lastCollectedByAccountId;

    /** 最近一次采集失败的错误信息, 成功时为 NULL.
     * <p>
     * 字段策略强制 ALWAYS: 全局 {@code update-strategy: NOT_NULL} 会让 setXxx(null) 不写库,
     * 但本字段语义要求"成功 = 清空 = null", 必须用 ALWAYS 让 null 落库. */
    @TableField(value = "last_collect_error", updateStrategy = FieldStrategy.ALWAYS)
    private String lastCollectError;

    /**
     * 资产信息是否采集完整 (基础 11 项非空且非空白).
     * <p>
     * VERIFIED 状态判定依赖此方法;身份识别 3 项 (manufacturer/productName/serialNumber)
     * 通过 sysfs + /etc/machine-id 读取, 但 hardened 系统 / 极简镜像 sysfs 不可读,
     * /etc/machine-id 缺失时仍可能为 null, 不在判定范围内, 允许为 null.
     */
    public boolean isInfoComplete() {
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