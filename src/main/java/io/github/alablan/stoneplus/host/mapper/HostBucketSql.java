package io.github.alablan.stoneplus.host.mapper;

/**
 * 主机资产档位的 SQL 表达式 —— 工作台分桶聚合与主机列表档位筛选共用的<b>单一真相源</b>。
 *
 * <h2>为什么必须共享</h2>
 * 档位定义同时被两处消费:
 * <ol>
 *   <li><b>工作台分桶聚合</b> —— {@link HostMapper#countCoreBuckets} / {@link HostMapper#countMemoryBuckets}
 *       / {@link HostMapper#countDiskBuckets} 的 {@code GROUP BY CASE ... END}</li>
 *   <li><b>主机列表档位筛选</b> —— {@code HostServiceImpl#page} 的 {@code WHERE CASE ... END = ?}</li>
 * </ol>
 * 若各写一份, 边界值一旦改动就会出现"看板上这台在 100-200G 档、列表筛 100-200G 却查不到它"的
 * <b>静默错位</b> —— 两端都不报错, 只是结果对不上, 排查成本极高。故三段 CASE 表达式在此只定义一份,
 * 聚合 SQL 拼它、筛选条件也拼它。
 * <p>
 * key 字符串 ({@code LE16} / {@code 100_200G} / {@code LT1T} 等) 同时被前端 {@code constants/enums.ts}
 * 的三组 {@code *_BUCKETS} <b>逐字</b>引用, 且该接缝两端都是裸字符串、<b>无任何类型约束</b>
 * (写歪一个字只会让那一档静默消失) —— 改动需同步前端并由 {@code enums.test.ts} 锁定。
 *
 * <h2>边界取法 (改这里之前先读)</h2>
 * 边界一律取在<b>生产实测值的空隙里</b>, 不取标称规格值:
 * <ul>
 *   <li>{@code free -m} 的 MemTotal 是内核可用内存, 恒为标称值的 <b>97.6%~98.2%</b>
 *       (64G→64265MB / 128G→127989MB), 边界若写 65536 会把 64G 机器错分进下一档</li>
 *   <li>磁盘"标称 TB"是 10¹² 字节, 折成 GiB 只有标称的 ~93% (8TB 盘实测 7450~7600 GiB),
 *       故 1T 档边界取 10240 而非 8192</li>
 *   <li>核数按生产实测值域 16~128 取档 (最小 16 核, <b>没有小规格机</b>) —— 照
 *       1/2/4/8/16 分会让绝大多数机器挤进最后一档, 整张图失效</li>
 * </ul>
 *
 * <h2>CPU 档位用逻辑核而非物理核</h2>
 * {@code cpu_physical_cores} 是 {@code lscpu} 拓扑字段的多层 fallback <b>推导</b>值, 缺拓扑的虚拟化
 * 环境会退化成"等于逻辑核", 口径不纯; 工作台分桶与列表筛选统一用 {@code cpu_logical_cores}, 保证
 * 列表上看到的核数与看板上那一档是同一个定义。
 *
 * <h2>UNKNOWN 是一档真实数据</h2>
 * 未采集主机 (status=FAILED) 的采集列全为 NULL, 而 MySQL 把 NULL 归为一组 ⇒
 * {@code IFNULL}/{@code CASE WHEN ... IS NULL} 把它归一成 {@code 'UNKNOWN'}。它<b>不是"缺组"</b>,
 * 少这一档分布之和就 ≠ total; 列表筛选选它即"只看未采集", 是有效查询。
 *
 * @author Yanglf
 */
public final class HostBucketSql {

    private HostBucketSql() {
    }

    /**
     * CPU 逻辑核数档位 —— 边界按实测值域 (16~128 核) 取, 不按"常见云主机规格"的 1/2/4/8/16。
     */
    public static final String CPU_BUCKET_CASE = """
            CASE
              WHEN cpu_logical_cores IS NULL THEN 'UNKNOWN'
              WHEN cpu_logical_cores <= 16 THEN 'LE16'
              WHEN cpu_logical_cores <= 32 THEN '17_32'
              WHEN cpu_logical_cores <= 48 THEN '33_48'
              WHEN cpu_logical_cores <= 72 THEN '49_72'
              ELSE 'GT72'
            END""";

    /**
     * 内存容量档位 (单位 MB) —— 边界落在实测值空隙 (100G/200G/320G/450G), 不取标称 64G/128G/...
     */
    public static final String MEMORY_BUCKET_CASE = """
            CASE
              WHEN memory_total_mb IS NULL THEN 'UNKNOWN'
              WHEN memory_total_mb < 102400 THEN 'LT100G'
              WHEN memory_total_mb < 204800 THEN '100_200G'
              WHEN memory_total_mb < 327680 THEN '200_320G'
              WHEN memory_total_mb < 460800 THEN '320_450G'
              ELSE 'GT450G'
            END""";

    /**
     * 磁盘总容量档位 (单位 GB, 所有块设备容量之和)。
     * <p>
     * ⚠️ 该值是<b>容量规格</b>而非使用率 ({@code lsblk -dbn -o SIZE} 求和), 本档位答的是"机器多大的盘",
     * <b>不是</b>"哪台快满了"。
     */
    public static final String DISK_BUCKET_CASE = """
            CASE
              WHEN disk_total_gb IS NULL THEN 'UNKNOWN'
              WHEN disk_total_gb < 1024 THEN 'LT1T'
              WHEN disk_total_gb < 10240 THEN '1_10T'
              WHEN disk_total_gb < 32768 THEN '10_32T'
              WHEN disk_total_gb < 65536 THEN '32_64T'
              ELSE 'GT64T'
            END""";
}
