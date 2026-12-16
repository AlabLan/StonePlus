package io.github.alablan.stoneplus.host.ops.collecthostinfo;

/**
 * {@link CollectHostInfoOperation} 使用的 SSH 命令常量.
 * <p>
 * 测试代码 ({@code CannedCommands.on(...)}) 与主代码 ({@code runCmd(...)}) 共享同一份字符串,
 * 避免主代码改命令后测试静默不报错.
 * <p>
 * <b>Tier 2 (身份识别) 命令</b>:
 * <ul>
 *   <li>厂商 / 机型: 走 sysfs ({@code /sys/.../dmi/id/...}), 无需 sudo, 无外部工具依赖; 双路径 fallback 覆盖两类 sysfs 挂载点.</li>
 *   <li>序列号 (机器唯一标识): 云厂商加固机器 (腾讯云 / 阿里云 / AWS) 的
 *       {@code /sys/.../dmi/id/product_serial} 默认 Permission denied (需要 root).
 *       退而求其次, 用 {@code /etc/machine-id} — systemd / cloud-init 在系统首次启动时
 *       写入, 系统生命周期内不变, 默认 444 可读, 普通用户可读, 跨云 + 物理机统一可用.
 *       字段语义从"出厂 SN"放宽到"机器唯一标识".</li>
 * </ul>
 *
 * @author Yanglf
 */
public final class HostCollectCommands {

    private HostCollectCommands() {
    }

    public static final String OS_RELEASE = "cat /etc/os-release";
    public static final String UNAME_R = "uname -r";
    public static final String UNAME_M = "uname -m";
    public static final String HOSTNAME = "hostname 2>/dev/null || cat /proc/sys/kernel/hostname";
    public static final String LSCPU = "LC_ALL=C lscpu";
    public static final String FREE_M = "LC_ALL=C free -m";
    public static final String LSBLK = "lsblk -dbn -o SIZE";
    public static final String SYSTEMD_DETECT_VIRT = "systemd-detect-virt";
    /** 厂商: sysfs sys_vendor, 无 sudo, 无外部工具依赖 */
    public static final String DMIDECODE_MANUFACTURER =
            "cat /sys/devices/virtual/dmi/id/sys_vendor 2>/dev/null || cat /sys/class/dmi/id/sys_vendor 2>/dev/null";
    /** 机型: sysfs product_name */
    public static final String DMIDECODE_PRODUCT_NAME =
            "cat /sys/devices/virtual/dmi/id/product_name 2>/dev/null || cat /sys/class/dmi/id/product_name 2>/dev/null";
    /**
     * 机器唯一标识: {@code /etc/machine-id}.
     * <p>
     * 云厂商 (腾讯云 / 阿里云 / AWS) 对 dmi/id 节点有安全加固, product_serial 默认
     * Permission denied. {@code /etc/machine-id} 是 systemd / cloud-init 在首次启动
     * 写入的 32 位 hex, 系统生命周期内不变, 默认 444 可读, 跨云 / 物理机统一可用.
     * 字段语义从"出厂 SN"放宽到"机器唯一标识".
     */
    public static final String MACHINE_ID = "cat /etc/machine-id";
}
