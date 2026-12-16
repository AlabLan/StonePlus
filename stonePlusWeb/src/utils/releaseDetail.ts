/**
 * 发布单详情页纯逻辑 (SPEC_RELEASE_ROLLBACK §10.3/§10.4) — 从 ReleaseDetailView /
 * ReleaseRollbackDrawer 抽出的可测核心, 与后端 release/ 域约定一一镜像 (改规则两端同步):
 *
 * - {@link parseScopeSpec} / {@link buildScopeSummary} — scopeJson (ScopeSpec 冻结快照,
 *   形状见后端 `ReleasePreviewRequest.ScopeSpec`: {type, clusterIds, processIds}) →
 *   摘要文案「服务全量 (N 台) / 发布单元 (集群名, N 台) / 自定义 (N 台)」;
 *   CLUSTER 档只有 id, 集群名由调用方经 options 通道 (`topo-cluster`) 注入.
 * - {@link computeBatchProgress} — 批次行级进度 (success/total 从 items 实时统计),
 *   供批次进度 chip 与「当前批」进度展示.
 * - {@link summarizeRollbackRows} / {@link summarizeRollbackPrefill} — 回滚确认抽屉
 *   底部汇总「将回滚 X 台 · 无法回滚 Z 台」两处口径:
 *   预填 (调接口前, 来自 RollbackSummary) 与终表 (调接口后, 逐行 method 归档)。
 *   机械回放语义: 全部候选行 = 按发版账本逐文件逆放, 不再有「尽力恢复」档。
 * - {@link buildRollbackConfirmMessage} — 回滚确认文案, 含 SPEC §10.6 红线:
 *   停止进程窗口说明; 机械回放说明 (恢复被覆盖旧文件 + 删除本次新增)。
 * - {@link findInFlightReleaseTask} / {@link formatInFlightBatchText} — 服务集详情页
 *   在途发布单 alert (SPEC §10.5 台账联动): 命中口径与「当前批 N/M」文案.
 *
 * 全部纯函数无 I/O、不依赖组件 — 单测见 releaseDetail.test.ts.
 */

import type { RowRollback, ScopeSpec } from '@/api/release'
import { RELEASE_TASK_IN_FLIGHT_STATUSES, type ReleaseTaskStatus as ReleaseTaskStatusEnum } from '@/constants/enums'

// ============== scopeJson 解析 (冻结快照 → 摘要文案) ==============

/** 解析 scopeJson (ScopeSpec JSON 串); 空串 / 坏 JSON / 非对象 → null (调用方兜底灰字) */
export function parseScopeSpec(scopeJson: string | null | undefined): ScopeSpec | null {
  if (!scopeJson || !scopeJson.trim()) return null
  try {
    const parsed = JSON.parse(scopeJson) as unknown
    if (!parsed || typeof parsed !== 'object' || Array.isArray(parsed)) return null
    return parsed as ScopeSpec
  } catch {
    return null
  }
}

/**
 * 范围摘要文案 — scopeType 与 scopeJson 同源于冻结时刻, 以 scopeType 为准、
 * scopeJson 只取明细 (clusterIds); N 台 = 冻结实例数 (items 实时数, 不是 scopeJson 里的).
 * CLUSTER 档集群名缺失 (options 通道没查到 / 已删) 时退化为「发布单元」不带名.
 */
export function buildScopeSummary(
  scopeType: string | null | undefined,
  scopeJson: string | null | undefined,
  itemCount: number,
  clusterNameOf: (id: string) => string | null
): string {
  const count = `(${itemCount} 台)`
  if (scopeType === 'ALL') return `服务全量 ${count}`
  if (scopeType === 'CUSTOM') return `自定义 ${count}`
  if (scopeType === 'CLUSTER') {
    const scope = parseScopeSpec(scopeJson)
    const names = (scope?.clusterIds ?? [])
      .map(clusterNameOf)
      .filter((n): n is string => !!n)
    const label = names.length > 0 ? `(${names.join('、')}, ${itemCount} 台)` : count
    return `发布单元 ${label}`
  }
  return scopeType || '-'
}

// ============== 批次行级进度 (从 items 实时统计) ==============

export interface BatchProgress {
  /** SUCCESS 行数 */
  success: number
  /** FAILED 行数 */
  failed: number
  /** 批内全部行数 */
  total: number
}

/** batchId → (success/failed/total); batchId 缺席的行不计入任何批 */
export function computeBatchProgress(
  items: readonly { batchId?: string; status?: string | null }[]
): Map<string, BatchProgress> {
  const map = new Map<string, BatchProgress>()
  for (const item of items) {
    if (!item.batchId) continue
    const p = map.get(item.batchId) ?? { success: 0, failed: 0, total: 0 }
    p.total++
    if (item.status === 'SUCCESS') p.success++
    if (item.status === 'FAILED') p.failed++
    map.set(item.batchId, p)
  }
  return map
}

// ============== 回滚汇总 (预填与终表两个口径, 机械回放两档) ==============

export interface RollbackCounts {
  /** 机械回放台数 (X) */
  rollback: number
  /** 无法回滚台数 (Z) */
  none: number
}

/** 回滚终表口径: candidates 全部为机械回放 (RESTORE_MANIFEST), excluded 计入无法回滚 */
export function summarizeRollbackRows(
  candidates: readonly RowRollback[],
  excluded: readonly RowRollback[]
): RollbackCounts {
  return {
    // 防御: method=NONE 理论上只出现在 excluded; 若 candidates 里混入也归「无法回滚」
    rollback: candidates.filter((c) => c.method === 'RESTORE_MANIFEST').length,
    none:
      excluded.length + candidates.filter((c) => c.method !== 'RESTORE_MANIFEST').length
  }
}

/**
 * 回滚预填口径 (调接口前, 仅 RollbackSummary 汇总数):
 * X = rollbackCount, Z = excludedCount。
 */
export function summarizeRollbackPrefill(summary: {
  rollbackCount?: number
  excludedCount?: number
}): RollbackCounts {
  return {
    rollback: summary.rollbackCount ?? 0,
    none: summary.excludedCount ?? 0
  }
}

/** 汇总行文案 —「将回滚 X 台 · 无法回滚 Z 台」 */
export function formatRollbackCounts(counts: RollbackCounts): string {
  return `将回滚 ${counts.rollback} 台 · 无法回滚 ${counts.none} 台`
}

// ============== 在途发布单提示 (服务集详情页, SPEC §10.5) ==============

/**
 * 在途发布单查找 — 服务集详情页在途 alert 的命中口径: DISTRIBUTING/DISTRIBUTED/RESTARTING
 * (与 RELEASE_TASK_IN_FLIGHT_STATUSES 同集, 亦即后端 I3 互斥三态), 取命中第一张。
 * 后端互斥保证同服务集最多一张在途单, 调用方应传已按 serviceId 过滤的列表。
 */
export function findInFlightReleaseTask(
  records: readonly { id: string; status?: string | null }[]
): { id: string } | null {
  const hit = records.find((t) => RELEASE_TASK_IN_FLIGHT_STATUSES.has(t.status as ReleaseTaskStatusEnum))
  return hit ? { id: hit.id } : null
}

/**
 * 「当前批 N/M」文案: RUNNING 批 (进行中) 的 seq / task.batchCount;
 * 拉不到 (排队中无活动批 / 批次信息缺失) → 空串, 调用方省略括号段。
 */
export function formatInFlightBatchText(
  task: { batchCount?: number | null },
  batches: readonly { seq?: number | null; status?: string | null }[]
): string {
  const cur = batches.find((b) => b.status === 'RUNNING')
  if (cur?.seq == null || task.batchCount == null) return ''
  return `${cur.seq}/${task.batchCount}`
}

// ============== 行详情抽屉缓存口径 (彻底修 2026-11-27) ==============

/**
 * 行详情缓存判定 — 抽屉明细 (阶段时间线/备份清单/命令日志) 是否需要重新拉取。
 *
 * 缓存记录「取数时的行状态」而非只记行 id: 行明细大列 (backup_manifest_json /
 * commandLog) 随执行推进持续增长, DISTRIBUTED 时取的明细到 SUCCESS 后就是
 * 陈旧快照 — 只认 id 的缓存会把「无备份记录」冻结到终态页 (2026-11-27 实证)。
 *
 * 口径:
 * - 无缓存 → 取;
 * - 行在途 (RUNNING) → 总取 (明细在增长, 幂等覆盖);
 * - 缓存时状态 ≠ 当前状态 (如 DISTRIBUTED → SUCCESS) → 取 (状态推进 = 明细已变);
 * - 同一终态 → 用缓存 (终态明细不可变)。
 */
export function shouldRefetchRowDetail(
  statusAtFetch: string | null | undefined,
  rowStatus: string | null | undefined
): boolean {
  if (rowStatus === 'RUNNING') return true
  if (statusAtFetch == null) return true   // 无缓存记录 → 取
  return statusAtFetch !== rowStatus
}

// ============== 回滚确认文案 (SPEC §10.6 红线) ==============

/**
 * 回滚确认框正文 — 红线 (机械回放语义):
 * - 所有回滚: 必须带「回滚同样会先停止现有进程再启动旧版本, 期间服务不可用约几十秒」;
 * - 机械回放 = 按发版账本逐文件逆放 (恢复被覆盖旧文件 + 删除本次新增), 精确到本次发版触碰过的文件。
 */
export function buildRollbackConfirmMessage(input: { counts: RollbackCounts }): string {
  const parts: string[] = []
  if (input.counts.rollback > 0) {
    parts.push('回滚按发版记录逐文件机械回放: 被覆盖的旧文件恢复原样, 本次新放的文件将被删除。')
  }
  parts.push('回滚同样会先停止现有进程再启动旧版本, 期间服务不可用约几十秒。')
  return parts.join('\n')
}
