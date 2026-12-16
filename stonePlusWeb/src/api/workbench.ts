import { get } from '@/utils/request'
import { API } from '@/constants/api'
import type { AccountCheckStatsVO } from '@/api/account'

// =====================================================================
// 工作台聚合统计 (GET /workbench/overview) — 五域总体统计 (host/account/process/systemd/task),
// 首页各面板的数据源. 前端**投影层**: 手写, 不从 schema.d.ts 派生 (字段按必填投影, 切派生会连锁改 HomeView).
// =====================================================================

/** 按日计数 (day = 'yyyy-MM-dd' UTC), 近 7 天由后端补零保证 7 个元素 */
export interface WorkbenchDayCount {
  day: string
  count: number
}

/** 通用 (name, count) 投影 (Top N 排行 / 分布) */
export interface WorkbenchNameCount {
  name: string
  count: number
}

/**
 * 主机域: 总量 + 状态分布 + **六项采集资产维度分布** + 近 7 天新增趋势。
 *
 * 六个采集分布均来自 `collectHostInfo` 采集字段; 未采集主机 (status=FAILED) 统一落 `UNKNOWN`
 * 档 (后端 SQL 层 IFNULL 归一) —— 所以每个分布的总和恒等于 `total`, "未采集"是一档**数据**。
 *
 * 三张分桶图的档位顺序由 `constants/enums.ts` 的 `CPU_CORE_BUCKETS` / `MEMORY_BUCKETS` /
 * `DISK_BUCKETS` 数组固定 (MySQL `GROUP BY` 不保证顺序, 按数量排序会丢掉规格梯度语义)。
 */
export interface WorkbenchHostSection {
  total: number
  /** HostStatus name -> count */
  statusDistribution: Record<string, number>
  /** 厂商原值 -> count (sysfs sys_vendor, 如 Huawei / Inspur; 未采集为 UNKNOWN) */
  manufacturerDistribution: Record<string, number>
  /** 「发行版 + 版本」组合名 -> count (如 "uos 20" / "centos 7"; 未采集为 UNKNOWN) */
  osVersionDistribution: Record<string, number>
  /** CPU 架构 -> count (uname -m, 如 x86_64 / aarch64; 未采集为 UNKNOWN) */
  archDistribution: Record<string, number>
  /** 逻辑核数档位 key -> count (键见 CPU_CORE_BUCKETS) */
  coreBucketDistribution: Record<string, number>
  /** 内存容量档位 key -> count (键见 MEMORY_BUCKETS) */
  memoryBucketDistribution: Record<string, number>
  /** 磁盘总容量档位 key -> count (键见 DISK_BUCKETS, 不含使用率) */
  diskBucketDistribution: Record<string, number>
  createdTrend7d: WorkbenchDayCount[]
}

/** 临期分桶 (按剩余天数, 四者互斥) */
export interface WorkbenchExpiryBucket {
  /** 快照已过期且可信 (真实过期) */
  expired: number
  /** 快照已过期但不可信 (AUTH_FAIL 或 EXPIRE_QUERY 失败, 密码可能被改) — 疑似过期(快照陈旧) */
  stale: number
  /** 7 天内过期 */
  within7d: number
  /** 7~30 天过期 */
  within30d: number
}

/** SSH账号域: 总量 + 类型分布 + 临期 + 检测快照 + 账号密度 Top */
export interface WorkbenchAccountSection {
  total: number
  /** AccountType name -> count */
  typeDistribution: Record<string, number>
  /** 7 天内临期 (含已过期 = expired + within7d) */
  expiringWithin7d: number
  checkStats: AccountCheckStatsVO
  expiryBuckets: WorkbenchExpiryBucket
  topAccountsByHost: WorkbenchNameCount[]
}

/** 服务域: 总量 + 业务状态分布 + 按主机分布 Top + 变更原因 Top */
export interface WorkbenchProcessSection {
  total: number
  /** ProcessBusinessState name -> count */
  stateDistribution: Record<string, number>
  topByHost: WorkbenchNameCount[]
  /** LastChangeCode name -> count (Top N) */
  topChangeCodes: WorkbenchNameCount[]
}

/** systemd 服务纳管域: 总量 + 6 态分布 + 按主机分布 Top + 变更 code Top (与 process 段对称) */
export interface WorkbenchSystemdSection {
  total: number
  /** SystemdServiceState name -> count (6 态) */
  stateDistribution: Record<string, number>
  topByHost: WorkbenchNameCount[]
  /** SystemdChangeCode name -> count (Top N) */
  topChangeCodes: WorkbenchNameCount[]
}

/** 任务域: 总量 + 状态/触发类型/作业类型分布 + 近 7 天按日趋势 */
export interface WorkbenchTaskSection {
  total: number
  /** TaskStatus name -> count */
  statusDistribution: Record<string, number>
  /** TaskTriggerType name -> count */
  triggerTypeDistribution: Record<string, number>
  /** opName -> count (Top N) */
  opNameDistribution: Record<string, number>
  trend7d: WorkbenchDayCount[]
}

/** 工作台聚合统计根对象 (后端五段: host / account / process / systemd / task) */
export interface WorkbenchOverviewVO {
  host: WorkbenchHostSection
  account: WorkbenchAccountSection
  process: WorkbenchProcessSection
  systemd: WorkbenchSystemdSection
  task: WorkbenchTaskSection
}

export const getWorkbenchOverview = () => get<WorkbenchOverviewVO>(API.WORKBENCH_OVERVIEW)
