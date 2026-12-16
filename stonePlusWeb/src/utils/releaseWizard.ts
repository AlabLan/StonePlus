/**
 * 发布向导纯逻辑 (SPEC_RELEASE_ROLLBACK_V2 §4/§6/§9) — 从 ReleaseWizardView 抽出的可测核心,
 * 与后端 release/ 域约定一一镜像 (规则两端同步 + 单测锁语义):
 *
 * - {@link fnmatch} / {@link joinDeployPath} — 本地 fnmatch 实时预演与相对路径拼绝对路径;
 * - {@link buildPlacementSpec} / {@link buildFileConfirms} — v2 两级落位计划出参;
 * - {@link buildUnitBatches} — 批次 = 发布单元 (服务集×集群) 自动划分;
 * - {@link classifyPreviewItem} — 试算四分组 (逐文件命中归因);
 * - {@link suggestPattern} — 识别特征灰显建议 (D6 缺省精确名, 建议一键采用不自动生效);
 * - {@link dirOfInstance} / {@link relDirLabel} — 逐实例生效目录 / 侦察位置相对展示;
 * - {@link step3BlockCounts} / {@link step3BlockReasons} — 门控三项 (§2.3, 纯新增不进阻断);
 * - {@link revalidateConfirms} — 探测后只清失效勾选 (命中子集保留, §2.2④);
 * - {@link parseStageStates} / {@link computePhaseProgress} — 详情阶段胶囊链与总进度带;
 * - {@link buildCreateConfirmMessage} — 生成发布单确认文案 (停止+启动窗口红线)。
 *
 * 全部纯函数无 I/O、不依赖组件 — 单测见 releaseWizard.test.ts.
 */

import type {
  FileConfirm,
  FilePlacement,
  ReleaseItemVO,
  ReleaseManifestFile,
  ReleasePreviewItem,
  StageStates
} from '@/api/release'
import {
  RELEASE_DISTRIBUTION_STAGES,
  RELEASE_RESTART_STAGES,
  RELEASE_ROLLING_INTERVAL_CHOICES,
  type ReleaseStage
} from '@/constants/enums'

// ============== 本地 fnmatch / 路径拼接 ==============

/** 转义正则元字符 (pattern 里只有 * / ? 是通配符, 其余按字面) */
function escapeRegExp(s: string): string {
  return s.replace(/[.+^${}()|[\]\\]/g, '\\$&')
}

/**
 * 文件名匹配式 (镜像后端 PlacementResolver 的 `* 任意串 / ? 单字符`):
 * 只支持文件名层, pattern 含 `/` 视为非法 (调用方校验) 且返回 false。
 */
export function fnmatch(name: string, pattern: string): boolean {
  if (!pattern || pattern.includes('/')) return false
  const regex = '^' + escapeRegExp(pattern).replace(/\*/g, '.*').replace(/\?/g, '.') + '$'
  try {
    return new RegExp(regex).test(name)
  } catch {
    return false
  }
}

/**
 * 相对落位目录拼到 deploy_path 得绝对路径 (纯前端预演, 不发请求):
 * - 绝对路径原样返回 (已归一尾部 `/`);
 * - `.` = 部署路径根;
 * - 相对条目以 `/` 连接; 已带尾部 `/` 的 deploy_path 不重复拼。
 */
export function joinDeployPath(deployPath: string, dir: string): string {
  const base = (deployPath || '').replace(/\/+$/, '')
  if (!dir) return base
  if (dir.startsWith('/')) return dir.replace(/\/+$/, '') || '/'
  if (dir === '.') return base || '.'
  return base ? `${base}/${dir}` : dir
}

/** 用 patterns 在目录清单里筛选命中文件名 (任一 pattern 命中即算, 去重保序) */
export function matchNames(names: readonly string[], patterns: readonly string[]): string[] {
  if (!patterns.length) return []
  const out: string[] = []
  const seen = new Set<string>()
  for (const name of names) {
    if (patterns.some(p => fnmatch(name, p)) && !seen.has(name)) {
      seen.add(name)
      out.push(name)
    }
  }
  return out
}

// ============== 逐文件计划 v2 (D2 单值化) ==============

/**
 * UI 输入便利: 由包内文件名生成「识别特征」灰显建议 (DESIGN_RELEASE_PLACEMENT_UX §2.2) —
 * 找文件名里第一个「连字符/点号 + 数字」处, 剥掉整个版本尾巴, 拼 `前缀*扩展名`:
 * - `app-1123.2.0.jar → app-*.jar` · `app.1023.1.0.jar → app.*.jar` · `app.jar → null`;
 * - 点号版本与后端 coExistWarn 的 baseName (只认连字符边界) 刻意不一致 —
 *   这只是输入便利, 不是落位/共存判定规则, 两端单测各锁各的边界。
 */
export function suggestPattern(fileName: string | null | undefined): string | null {
  if (!fileName || !fileName.trim()) return null
  const dot = fileName.lastIndexOf('.')
  const hasExt = dot > 0 && dot < fileName.length - 1
  const ext = hasExt ? fileName.slice(dot) : ''
  const name = hasExt ? fileName.slice(0, dot) : fileName
  // 从第一个「分隔符 + 数字」处剥整个版本尾巴, 分隔符留在前缀上 (app-1123.2.0 → app-)
  const m = /[-.]\d/.exec(name)
  if (!m || m.index <= 0) return null
  const prefix = name.slice(0, m.index + 1)
  // 防剥空: 前缀除分隔符外全是数字说明整个名字就是版本号 (1123.2.0.jar), 无干净前缀可给
  if (!/[^\d.-]/.test(prefix)) return null
  return `${prefix}*${ext}`
}

export interface FilePlacementDraft {
  artifactFile: string
  /** 行级覆盖目录 (逐实例整台覆盖的载体, §3.3); 空 = 跟随包级单值 */
  targetDir?: string
  /** 用户改过的识别特征; 缺省 = 包内文件名精确匹配 (D6) */
  patterns?: string[]
  confirmedFiles?: string[]
}

export interface PlacementSpecDraft {
  /** 落位目录单值 (相对部署目录的子目录; "." = 根; 空 = 未指定) */
  targetDir: string
  files: readonly FilePlacementDraft[]
}

/** 落位计划校验 (镜像后端 PlacementSpecValidator 可前置判定的子集) */
export function validatePlacementDraft(draft: PlacementSpecDraft): string[] {
  const problems: string[] = []
  if (!draft.targetDir || !draft.targetDir.trim()) problems.push('请先填写落位目录')
  else problems.push(...validateDir(draft.targetDir.trim()))
  for (const f of draft.files) {
    if (!f.artifactFile || f.artifactFile.includes('/') || f.artifactFile === '..') {
      problems.push(`包内文件名不合法: ${f.artifactFile || '(空)'}`)
    }
    if (f.targetDir) problems.push(...validateDir(f.targetDir))
    for (const p of f.patterns ?? []) {
      if (p === '*') problems.push(`${f.artifactFile} 的识别特征禁止裸 *`)
      if (p.startsWith('/')) problems.push(`${f.artifactFile} 的识别特征不接受绝对路径`)
      if (p.includes('/')) problems.push(`${f.artifactFile} 的识别特征不得包含 /`)
    }
  }
  return problems
}

function validateDir(dir: string): string[] {
  const out: string[] = []
  if (dir === '.') return out
  if (dir.includes('//') && dir !== '/') out.push(`落位目录 ${dir} 含空段 (双斜杠)`)
  for (const seg of dir.split('/')) {
    if (seg === '..') out.push(`落位目录 ${dir} 不得包含 ..`)
    if (seg === '.') out.push(`落位目录 ${dir} 请整条写 "."`)
  }
  return out
}

/** 包级默认计划下发体 (单值 PlacementSpec: targetDir + files) */
export function buildPlacementSpec(draft: PlacementSpecDraft): {
  targetDir?: string
  files: FilePlacement[]
} {
  const files: FilePlacement[] = draft.files.map(f => ({
    artifactFile: f.artifactFile,
    targetDir: f.targetDir?.trim() || undefined,
    patterns: f.patterns?.length ? [...f.patterns] : undefined,
    confirmedFiles: f.confirmedFiles?.length ? [...f.confirmedFiles] : undefined
  }))
  return {
    targetDir: draft.targetDir.trim() || undefined,
    files
  }
}

/** 实例生效落位目录: 覆盖值优先, 否则全局单值 (镜像后端 PlacementOverrides.coalesce) */
export function dirOfInstance(targetDir: string, override?: string | null): string {
  const o = override?.trim()
  return o || targetDir || '.'
}

/** find 侦察命中的相对目录展示: 部署根 = "."; 子目录剥前缀; 其余原样 */
export function relDirLabel(absPath: string, deployPath: string): string {
  const base = (deployPath || '').replace(/\/+$/, '')
  const dir = absPath.slice(0, absPath.lastIndexOf('/')) || '/'
  if (!base || dir === base) return '.'
  return dir.startsWith(base + '/') ? dir.slice(base.length + 1) : dir
}

/** 逐实例确认 (D7 多命中确认冻结; 单命中/新增不必带 confirmedFiles) */
export function buildFileConfirms(
  artifacts: readonly string[],
  confirmedByFile: ReadonlyMap<string, string[]> | Record<string, string[]>
): FileConfirm[] {
  const get = confirmedByFile instanceof Map
    ? (k: string) => confirmedByFile.get(k)
    : (k: string) => (confirmedByFile as Record<string, string[]>)[k]
  return artifacts.map(fileName => {
    const confirmed = get(fileName) ?? []
    return {
      fileName,
      confirmedFiles: confirmed.length ? [...confirmed] : undefined
    }
  })
}

/** 滚动间隔档位校验 (后端 I13) */
export function validateRollingInterval(value: number): boolean {
  return (RELEASE_ROLLING_INTERVAL_CHOICES as readonly number[]).includes(value)
}

/**
 * 滚动间隔语义文案 (单一真相源 — 2026-11-29 修「单元间/单元内」漂移 + 量词纠正)。
 *
 * <p>语义: <b>单元间永远并行</b>, 本参数只管<b>单元内</b> ——
 * 0 = 单元内并行重启; &gt;0 = 单元内<b>逐实例</b>串行, 上一实例走到终态后再等 N 秒。
 *
 * <p><b>粒度 = 实例, 不是机器</b>: 一行 = 一个实例 (= 一个纳管进程, {@code uk(task_id, process_id)}),
 * 一台机器上可跑同一服务集的多个实例(不同 deploy_path/端口) ⇒ 同机多实例算多次间隔,
 * 措辞必须说「每个实例」, 说「每台」会让人低估耗时与爆炸半径。
 *
 * <p>历史上 4 处各写一句 (确认框 / 详情确认框 / 详情描述), 曾把「单元内滚动」写成
 * 「单元间等待」——与实现相反, 会让人算错整单耗时与爆炸半径。统一走本函数。
 *
 * @param seconds 滚动间隔秒 (缺省 0)
 * @param unitNoun 单元名 (发布单元 / 重启单元)
 */
export function describeRollingInterval(seconds: number | undefined | null, unitNoun: string): string {
  const s = seconds ?? 0
  return s > 0 ? `${unitNoun}内每个实例之间等待 ${s} 秒` : `${unitNoun}内并行`
}

// ============== 发布单元批次 (v2: 自动划分, 只读预览) ==============

export interface UnitInstance {
  processId: string
  clusterIds?: readonly string[] | null
  clusterNames?: readonly string[] | null
}

export interface UnitBatch {
  /** 集群 id; '' = 未分组单元 */
  clusterId: string
  name: string
  processIds: string[]
}

/**
 * 批次 = 发布单元 (服务集×集群), 按实例首次出现的集群顺序划分;
 * 无集群归属的实例归入末批「未分组」。批间无闸门 (单元间并行, 2026-11-25 简化)。
 */
export function buildUnitBatches(instances: readonly UnitInstance[]): UnitBatch[] {
  const byCluster = new Map<string, { name: string; processIds: string[] }>()
  const ungrouped: string[] = []
  for (const inst of instances) {
    if (!inst.processId) continue
    const ids = inst.clusterIds ?? []
    const names = inst.clusterNames ?? []
    if (!ids.length) {
      ungrouped.push(inst.processId)
      continue
    }
    let entry = byCluster.get(ids[0])
    if (!entry) {
      entry = { name: names[0] || ids[0], processIds: [] }
      byCluster.set(ids[0], entry)
    }
    entry.processIds.push(inst.processId)
  }
  const out: UnitBatch[] = [...byCluster.entries()].map(([clusterId, e]) => ({
    clusterId,
    name: e.name,
    processIds: e.processIds
  }))
  if (ungrouped.length) {
    out.push({
      clusterId: '',
      name: '未分组',
      processIds: ungrouped
    })
  }
  return out
}

// ============== 试算结果归类 (四分组互斥化) ==============

export type PreviewBucket = 'ready' | 'multiHit' | 'unresolved' | 'drift'

/** StatusChipBar 分组元数据 (键序 = 关注优先序: 要人处理的在前) */
export const PREVIEW_CHIP_META: Record<PreviewBucket, { label: string; tagType: string }> = {
  unresolved: { label: '未解析', tagType: 'danger' },
  multiHit: { label: '多命中待确认', tagType: 'warning' },
  drift: { label: '验账漂移', tagType: 'primary' },
  ready: { label: '就绪', tagType: 'success' }
}

export const TARGET_DIR_SOURCE_LABEL: Record<string, string> = {
  EXPLICIT: '你指定的位置',
  NONE: '未解析'
}

export const FROM_VERSION_CHECK_LABEL: Record<string, string> = {
  CONSISTENT: '已登记',
  DRIFT: '已登记 · 有漂移',
  NO_BASELINE: '未登记'
}

/** 已确认的 (processId, artifactFile) 组合键 */
export function fileConfirmKey(processId: string, artifactFile: string): string {
  return `${processId}\u0000${artifactFile}`
}

/**
 * 试算行归类 (互斥, 优先级 未解析 > 多命中待确认 > 验账漂移 > 就绪)。
 * v2 粒度到逐文件: 任一文件未解析/未确认多命中即把整个实例归入对应分组。
 */
export function classifyPreviewItem(
  item: ReleasePreviewItem,
  confirmedKeys: ReadonlySet<string>
): PreviewBucket {
  const files = item.resolved?.files ?? []
  if (
    !item.resolved ||
    !item.resolved.allResolved ||
    files.some(f => !!f.unresolvedReason || f.targetDirSource === 'NONE')
  ) {
    return 'unresolved'
  }
  if (files.some(f => f.multiHit && !confirmedKeys.has(fileConfirmKey(item.processId, f.artifactFile)))) {
    return 'multiHit'
  }
  if (files.some(f => f.fromVersionCheck === 'DRIFT')) return 'drift'
  return 'ready'
}

// ============== 门控三项 + 探测后勾选失效比对 (DESIGN §2.2④/§2.3) ==============

/**
 * 门控扫描的最小结构视图 — 与 schema 派生类型解耦,
 * probe (ReleaseProbeItem) 与 preview (ReleasePreviewItem) 行都能传入。
 */
export interface BlockScanItem {
  processId: string
  /** probe 回显的目录探测 (FULL 模式才有); exists=false = 目录不存在 */
  dir?: { exists?: boolean } | null
  resolved?: {
    allResolved?: boolean
    files?: readonly {
      artifactFile: string
      unresolvedReason?: string | null
      targetDirSource?: string
      multiHit?: boolean
    }[] | null
  } | null
}

export interface Step3BlockCounts {
  /** 落位目录不存在的实例数 (probe FULL 才能发现) */
  dirMissing: number
  /** 未解析实例数 (不含目录不存在——那已单列, 避免一行数两处) */
  unresolved: number
  /** 多命中未确认的 (实例, 文件) 处数 */
  multiHitUnconfirmed: number
}

/**
 * 第③步门控三项计数 (§2.3)。与 {@link classifyPreviewItem} 同一互斥优先级,
 * 但目录不存在单列为一项 (不属于「未解析」计数)。纯新增 (零命中) 不在门控内。
 */
export function step3BlockCounts(
  items: readonly BlockScanItem[],
  confirmedKeys: ReadonlySet<string>
): Step3BlockCounts {
  let dirMissing = 0
  let unresolved = 0
  let multiHitUnconfirmed = 0
  for (const item of items) {
    const files = item.resolved?.files ?? []
    if (item.dir && item.dir.exists === false) {
      dirMissing++
    } else if (
      !item.resolved ||
      !item.resolved.allResolved ||
      files.some(f => !!f.unresolvedReason || f.targetDirSource === 'NONE')
    ) {
      unresolved++
    }
    for (const f of files) {
      if (f.multiHit && !confirmedKeys.has(fileConfirmKey(item.processId, f.artifactFile))) {
        multiHitUnconfirmed++
      }
    }
  }
  return { dirMissing, unresolved, multiHitUnconfirmed }
}

/** 门控提示文案 (§2.3 表; 顺序 = 关注优先序), 空数组 = 不阻断 */
export function step3BlockReasons(counts: Step3BlockCounts): string[] {
  const out: string[] = []
  if (counts.dirMissing > 0) {
    out.push(`${counts.dirMissing} 个实例的落位目录不存在，请修正位置后重新探测`)
  }
  if (counts.unresolved > 0) {
    out.push(`${counts.unresolved} 项无法确认落位，请重新探测`)
  }
  if (counts.multiHitUnconfirmed > 0) {
    out.push(`${counts.multiHitUnconfirmed} 处匹配到多个文件，请勾选本次要替换的`)
  }
  return out
}

/** 探测后勾选比对的行结构 (同 {@link BlockScanItem}, 多 hitFiles 用于子集判定) */
export interface RevalidateScanItem extends BlockScanItem {
  resolved?: {
    allResolved?: boolean
    files?: readonly {
      artifactFile: string
      unresolvedReason?: string | null
      targetDirSource?: string
      multiHit?: boolean
      /** 本次探测的实际命中集合 (元数据对象, 取 name 比对; schema 派生 FileHit 同构) */
      hitFiles?: readonly { name?: string }[] | null
    }[] | null
  } | null
}

export interface RevalidateResult {
  /** 保留后的勾选表 (失效键已删; 未失效的原样保留) */
  confirms: Map<string, string[]>
  /** 被清掉的键数 (供 UI 提示「N 处要替换的文件已变化，请重新勾选」) */
  invalidated: number
}

/**
 * 探测成功后的勾选失效比对 (§2.2④): 逐键检查旧勾选 —
 * - 行/文件在新探测里找不到 (行被移出范围、行未解析、不再多命中) → 清键;
 * - 旧勾选文件名集合仍是新命中集合的子集 (顺序无关) → 保留;
 * - 否则 (命中集合变了、文件消失了) → 清键。
 * 只清失效勾选, 不再整体清空 — 改一个文件的特征不连累其它已勾好的文件。
 */
export function revalidateConfirms(
  items: readonly RevalidateScanItem[],
  oldConfirms: ReadonlyMap<string, string[]>
): RevalidateResult {
  const fileStateByKey = new Map<string, { multiHit: boolean; hits: ReadonlySet<string> }>()
  for (const item of items) {
    for (const f of item.resolved?.files ?? []) {
      fileStateByKey.set(fileConfirmKey(item.processId, f.artifactFile), {
        multiHit: !!f.multiHit,
        hits: new Set((f.hitFiles ?? []).map(h => h.name ?? ''))
      })
    }
  }
  const confirms = new Map<string, string[]>()
  let invalidated = 0
  for (const [key, oldFiles] of oldConfirms) {
    const state = fileStateByKey.get(key)
    // 仍多命中 且 旧勾选是新命中集合的子集 → 保留; 否则 (命中变了 / 不再多命中 / 行不在范围) → 清
    const keep =
      !!state &&
      state.multiHit &&
      oldFiles.length > 0 &&
      oldFiles.every(f => state.hits.has(f))
    if (keep) {
      confirms.set(key, [...oldFiles])
    } else {
      invalidated++
    }
  }
  return { confirms, invalidated }
}

// ============== 阶段全景 (总进度带 / 行级胶囊链) ==============

export interface StageChainNode {
  stage: ReleaseStage
  status: 'SUCCESS' | 'RUNNING' | 'FAILED' | 'PENDING'
}

/** 解析 stageStatesJson (坏 JSON / 空串 → 空表; 与后端 StageTimeline.Entry 同构) */
export function parseStageStates(raw: string | null | undefined): StageStates {
  if (!raw || !raw.trim()) return {}
  try {
    const parsed = JSON.parse(raw) as StageStates
    return parsed && typeof parsed === 'object' ? parsed : {}
  } catch {
    return {}
  }
}

/** 七阶段胶囊链 (分发组 2 + 重启组 5; 缺席 = 待执行) */
export function buildStageChain(states: StageStates): StageChainNode[] {
  const all = [...RELEASE_DISTRIBUTION_STAGES, ...RELEASE_RESTART_STAGES] as readonly ReleaseStage[]
  return all.map(stage => ({
    stage,
    status: states[stage]?.status ?? 'PENDING'
  }))
}

export interface PhaseProgress {
  distribution: { done: number; total: number }
  restart: { done: number; total: number }
}

/**
 * 总进度带计数: 以 stageStates 的 TRANSFER/VERIFY SUCCESS 为准,
 * 兼容 DISTRIBUTED 静止态 (重启段未开始) 与 SUCCESS 终态。
 */
export function computePhaseProgress(items: readonly ReleaseItemVO[]): PhaseProgress {
  let distDone = 0
  let restartDone = 0
  for (const item of items) {
    const states = parseStageStates(item.stageStatesJson)
    const transfer = states.TRANSFER?.status === 'SUCCESS' || item.status === 'DISTRIBUTED'
    const verify = states.VERIFY?.status === 'SUCCESS' || item.status === 'SUCCESS'
    if (transfer) distDone++
    if (verify) restartDone++
  }
  return {
    distribution: { done: distDone, total: items.length },
    restart: { done: restartDone, total: items.length }
  }
}

// ============== 「生成发布单」确认文案 (v1 SPEC §10.6 确认框红线) ==============

/** 不写死秒数用模糊表述; 验账漂移台数只提示不阻断。 */
export function buildCreateConfirmMessage(input: {
  version: string
  count: number
  batchCount: number
  driftCount: number
  rollingIntervalSeconds?: number
}): string {
  const head = `目标版本 ${input.version}, 将冻结 ${input.count} 个实例, 按 ${input.batchCount} 个发布单元分批发布。`
  const rolling = describeRollingInterval(input.rollingIntervalSeconds, '发布单元') + '。'
  const redline =
    '发版将先停止现有进程再启动新版本, 期间服务不可用约几十秒 (停止+启动窗口)。'
  const drift =
    input.driftCount > 0
      ? `另有 ${input.driftCount} 个实例的当前文件与上次发版记录不一致 (验账漂移, 仅告警不阻断)。`
      : ''
  return `${head}${rolling}${drift}${redline}确定生成发布单?`
}

/** 从制品 manifest 取文件名列表 (去重保序) */
export function manifestFileNames(files: readonly ReleaseManifestFile[]): string[] {
  return [...new Set(files.map(f => f.fileName).filter(Boolean))]
}
