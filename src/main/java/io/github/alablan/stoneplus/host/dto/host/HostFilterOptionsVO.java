package io.github.alablan.stoneplus.host.dto.host;

import java.util.List;

/**
 * 主机列表筛选下拉的候选值 (架构 / 发行版·版本).
 *
 * <p>为什么需要这个端点: 架构与发行版的取值是<b>数据驱动</b>的 (新纳管一批 loongarch 机器,
 * 下拉里就该出现), 不像 CPU/内存/磁盘档位那样是固定常量数组, 因此选项必须由后端给出。
 * 数据源是 {@code host} 表自身的 {@code DISTINCT} 取值, 不是枚举表。
 *
 * <p><b>只返回真实采集到的值</b>: {@code NULL} 一律排除 (半有半无的记录也不出现)—— "未采集主机"
 * 不属于任何架构/发行版, 想筛它们请用配置档位的 {@code UNKNOWN}, 那里是有意保留的显式档位。
 *
 * <p>返回 {@link OsVersion} 的两列而不是拼好的 {@code "uos 20"}: 前端需要拼展示文案没错,
 * 但<b>筛选参数要的是两列精确值</b> (后端走 {@code eq(distribution).eq(version)}),
 * 拼串再拆既没必要也不安全 (任一列自带空格就会拆错)。
 *
 * @param arch       出现过的 CPU 架构, 升序 (如 {@code x86_64} / {@code aarch64})
 * @param osVersions 出现过的发行版+版本组合
 * @author Yanglf
 */
public record HostFilterOptionsVO(
        List<String> arch,
        List<OsVersion> osVersions
) {

    /** 发行版 + 版本 (前端自行拼展示文案, 与列表列的 {@code osVersionText} 同口径) */
    public record OsVersion(String distribution, String version) {
    }
}
