package io.github.alablan.stoneplus.host.mapper;

import io.github.alablan.stoneplus.host.entity.Host;
import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;

import java.util.List;

@Mapper
public interface HostMapper extends BaseMapper<Host> {

    /** 通过 IP 查找 (自然键) */
    @Select("SELECT * FROM host WHERE ip = #{ip} LIMIT 1")
    Host selectByIp(@Param("ip") String ip);

    /** 工作台: 按状态分组计数 (status 为 name 字符串) */
    @Select("SELECT status AS k, COUNT(*) AS c FROM host GROUP BY status")
    List<KeyCount> countGroupByStatus();

    /**
     * 工作台: 按厂商分组计数 (SSH 采集自 sysfs {@code sys_vendor}, 如 Huawei / Inspur / VMware, Inc.).
     * <p>
     * <b>必须 IFNULL</b>: 未采集主机 (status=FAILED) 该列为 NULL, 而 MySQL 会把 NULL 归为一组
     * ⇒ {@code key = null} 会直通 Service 的 {@code map.put(null, c)}, 而 Jackson 序列化 Map 的
     * null key 不安全. 未采集是一种**显式档位**("未采集"), 不是"没有这一组".
     */
    @Select("SELECT IFNULL(manufacturer, 'UNKNOWN') AS k, COUNT(*) AS c FROM host GROUP BY k")
    List<KeyCount> countGroupByManufacturer();

    /**
     * 工作台: 按「发行版 + 版本」组合分组计数 (key 形如 {@code uos 20} / {@code centos 7} / {@code kylin V10}).
     * <p>
     * 为什么用组合值而不是"发行版"与"版本"两张图: 采集到的 {@code os_version} 是发行版自报的
     * {@code VERSION_ID} 原值 (CentOS 给大版本 "7", UOS 给 "20"), 一个发行版通常只对应一个版本
     * ⇒ 两张图在真实数据上会 1:1 重复. 组合名单值环既表达发行版又表达版本, 将来某发行版分化出
     * 多版本时会自动多出分段.
     * <p>
     * 两个字段同源于 {@code /etc/os-release} 解析, 正常"同时有或同时无"; 仍用 CASE 兜住半有半无
     * 的异常数据, 不让 key 出现 {@code "null 7"} 这种破相组合.
     */
    @Select("""
            SELECT CASE
                     WHEN os_distribution IS NULL AND os_version IS NULL THEN 'UNKNOWN'
                     ELSE CONCAT(IFNULL(os_distribution, '?'), ' ', IFNULL(os_version, '?'))
                   END AS k, COUNT(*) AS c
            FROM host GROUP BY k
            """)
    List<KeyCount> countGroupByOsVersion();

    /** 工作台: 按 CPU 架构分组计数 ({@code uname -m}, 如 x86_64 / aarch64; 未采集为 UNKNOWN) */
    @Select("SELECT IFNULL(arch, 'UNKNOWN') AS k, COUNT(*) AS c FROM host GROUP BY k")
    List<KeyCount> countGroupByArch();

    /**
     * 工作台: 逻辑核数分桶.
     * <p>
     * <b>档位定义不在此处</b> —— CASE 表达式与边界值统一放在 {@link HostBucketSql#CPU_BUCKET_CASE},
     * 与主机列表的档位筛选共用同一份 (边界若各写一份, 看板与列表会静默错位).
     * 用 {@code cpu_logical_cores} 而非 {@code cpu_physical_cores}: 后者是 {@code lscpu} 拓扑字段的
     * 多层 fallback <b>推导</b>值, 缺拓扑的虚拟化环境会退化成"等于逻辑核", 口径不纯.
     * key 为 ASCII 档位标识 (ORDER 语义由前端 {@code CPU_CORE_BUCKETS} 数组固定).
     */
    @Select("SELECT " + HostBucketSql.CPU_BUCKET_CASE + " AS k, COUNT(*) AS c FROM host GROUP BY k")
    List<KeyCount> countCoreBuckets();

    /**
     * 工作台: 内存容量分桶 (单位 MB).
     * <p>
     * <b>档位定义不在此处</b> —— 见 {@link HostBucketSql#MEMORY_BUCKET_CASE}; 边界一律取在
     * <b>标称规格之间的空隙</b>里 (采集值恒小于标称值, 详见该类 javadoc).
     */
    @Select("SELECT " + HostBucketSql.MEMORY_BUCKET_CASE + " AS k, COUNT(*) AS c FROM host GROUP BY k")
    List<KeyCount> countMemoryBuckets();

    /**
     * 工作台: 磁盘总容量分桶 (单位 GB, 所有块设备容量之和).
     * <p>
     * <b>档位定义不在此处</b> —— 见 {@link HostBucketSql#DISK_BUCKET_CASE}.
     *
     * <p>
     * ⚠️ 该值是<b>容量规格</b>, 不含使用率 ({@code lsblk -dbn -o SIZE} 求和, 见
     * {@code CollectHostInfoOperation.parseDiskTotalGb}), 因此本图答的是"机器多大的盘",
     * <b>不是</b>"哪台快满了".
     */
    @Select("SELECT " + HostBucketSql.DISK_BUCKET_CASE + " AS k, COUNT(*) AS c FROM host GROUP BY k")
    List<KeyCount> countDiskBuckets();

    /**
     * 工作台: 按 UTC 日聚合近 N 天新增主机数.
     * <p>
     * {@code fromUtc} 传 "yyyy-MM-dd HH:mm:ss" UTC 字符串 (与 UtcInstantTypeHandler 写入格式一致,
     * 避免 Instant 参数隐式时区转换 — 同 {@code HostAccountCheckLogMapper.aggregateCheckStats} 约定).
     * 返回按日升序, 缺日由 Service 端补零.
     */
    @Select("""
            SELECT DATE_FORMAT(create_time, '%Y-%m-%d') AS day, COUNT(*) AS c
            FROM host
            WHERE create_time >= #{fromUtc}
            GROUP BY day
            ORDER BY day
            """)
    List<DayCount> countCreatedByDay(@Param("fromUtc") String fromUtc);

    // ============== 列表筛选候选值 ==============

    /**
     * 列表筛选候选: 出现过的 CPU 架构 ({@code NULL} 排除), 升序.
     * <p>
     * 与 {@link #countGroupByArch()} 的区别: 那是工作台统计 (含 {@code UNKNOWN} 档 + 计数);
     * 本方法只取<b>真实存在且非空</b>的取值作为"选一个架构"的下拉选项 —— 未采集主机不属于任何架构,
     * 想让它们出现用配置档位的 {@code UNKNOWN} 筛.
     */
    @Select("SELECT DISTINCT arch FROM host WHERE arch IS NOT NULL ORDER BY arch")
    List<String> listArchOptions();

    /**
     * 列表筛选候选: 出现过的「发行版 + 版本」组合, 两列各自非空.
     * <p>
     * <b>刻意直出两列, 而不是复用 {@link #countGroupByOsVersion()} 的
     * {@code CONCAT(os_distribution, ' ', os_version)}</b>: 拼接串没有可靠的分隔标记,
     * 任一列自带空格就会拆错; 而档位筛选走的是两列精确等值
     * ({@code eq(osDistribution).eq(osVersion)}), 本来就不需要拼接 —— 少一次"拼了又拆"的往返。
     * <p>
     * 同时天然排除了"半有半无"的脏数据 (任一列为 NULL 即不出现), 与 {@code '?'} 占位符无关。
     */
    @Select("""
            SELECT DISTINCT os_distribution AS distribution, os_version AS version
            FROM host
            WHERE os_distribution IS NOT NULL AND os_version IS NOT NULL
            ORDER BY distribution, version
            """)
    List<OsVersionOption> listOsVersionOptions();

    /** 通用 (key, count) 投影 */
    record KeyCount(String k, long c) {
    }

    /** 按日 (key = 'yyyy-MM-dd' UTC) 投影 */
    record DayCount(String day, long c) {
    }

    /** 发行版 + 版本候选投影 (筛选下拉用, 两列直出可安全还原) */
    record OsVersionOption(String distribution, String version) {
    }
}