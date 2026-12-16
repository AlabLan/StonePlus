import { del, get, post } from '@/utils/request'
import type { PageQuery, PageResult } from '@/types/api'
import { API } from '@/constants/api'

import type { components } from './schema'

/**
 * 服务发版与回滚 API (SPEC_RELEASE_ROLLBACK_V2 §8) — /release/* 全自立门户,
 * 不碰 /tasks/* (与通用 task 系统解耦)。
 * <p>
 * 类型一律从 schema.d.ts 派生 (`pnpm gen:api` 生成), 不手写 DTO;
 * 可选性按后端 VO 真实可空面剥 (topo.ts 模式) — 后端全局 non_null 序列化,
 * 值为 null 的键整个从 JSON 缺席, 消费方必须兜底 (?? [] / v-if)。
 */

/** R: 剥掉 schema 的可选性 — 仅用于「后端保证必有」的字段。 */
type R<T> = { [K in keyof T]-?: T[K] }
type Absentable<T, K extends keyof T> = Omit<R<T>, K> & { [P in K]?: T[P] }

// ============ 发布单 ============

/** 发布单行 VO (列表页 + 详情页共用)。可空面: 服务集/制品被删、名字选填、回滚专属字段、
 *  起止与耗时未开始前缺席。v2: currentPhase / rollingIntervalSeconds 恒有。 */
export type ReleaseTaskVO = Absentable<
  components['schemas']['ReleaseTaskVO'],
  | 'serviceName' | 'name' | 'artifactVersion'
  | 'sourceReleaseId' | 'rolledBackBy'
  | 'scopeJson' | 'placementDefaultJson'
  | 'errorMessage' | 'startedAt' | 'finishedAt' | 'durationMs'
>
export type ReleaseTaskStatus = NonNullable<ReleaseTaskVO['status']>
export type ReleaseTaskKind = NonNullable<ReleaseTaskVO['kind']>
export type ReleaseScopeType = NonNullable<ReleaseTaskVO['scopeType']>
export type ReleasePhase = NonNullable<ReleaseTaskVO['currentPhase']>

// ============ 制品版本包 ============

/** 包内文件清单条目 (manifestJson 内部形状, 后端 ArtifactFileEntry; 不进 openapi schema) */
export interface ReleaseManifestFile {
  fileName: string
  storePath?: string
  sha256?: string
  size?: number
}

/** 制品包 VO。v2: fileCount/status 恒有, totalSize 定稿前可空, manifestJson 仅详情端点带。
 *  增强 (2026-11-24): serviceName/domainName 列表/详情均带 (服务集被删时缺席), 域未归属缺席。 */
export type ReleaseArtifactVO = Absentable<
  components['schemas']['ReleaseArtifactVO'],
  | 'artifactVersion' | 'storePath' | 'totalSize' | 'manifestJson'
  | 'remark' | 'excessLabel' | 'createBy' | 'createTime'
  | 'serviceName' | 'domainName'
>
export type ReleaseArtifactStatus = NonNullable<ReleaseArtifactVO['status']>
export type ReleaseArtifactSource = NonNullable<ReleaseArtifactVO['source']>

/** 制品包详情 (基本信息 + 完整 manifest + 引用计数; 2026-11-24 新端点)。
 *  引用计数>0 = 删除会被 30_162 拦截 (在途单引用 / 仍是实例现行版本)。 */
export type ReleaseArtifactDetailVO = R<components['schemas']['ReleaseArtifactDetailVO']>

/** 定稿包内文件清单 (坏 JSON/空清单返回空表) */
export function parseArtifactManifest(raw: string | null | undefined): ReleaseManifestFile[] {
  if (!raw) return []
  try {
    const parsed = JSON.parse(raw) as { files?: ReleaseManifestFile[] }
    return Array.isArray(parsed.files) ? parsed.files : []
  } catch {
    return []
  }
}

// ============ 详情聚合 ============

/** 批次行 VO。name (发布单元名) 与起止时间可空 */
export type ReleaseBatchVO = Absentable<
  components['schemas']['ReleaseBatchVO'],
  'name' | 'startedAt' | 'finishedAt'
>
/** 回滚上下文 (详情页「回滚本次发版」按钮态); blockedReason 仅 allowed=false 时有值 */
export type RollbackSummary = Absentable<components['schemas']['RollbackSummary'], 'blockedReason'>

/** 发布单详情 (task + 批次列表 seq 升序 + 回滚上下文)。嵌套对象手动剥一层 (R 只剥顶层, topo.ts 坑) */
export type ReleaseTaskDetailVO = Omit<R<components['schemas']['ReleaseTaskDetailVO']>, 'task' | 'batches' | 'rollback'> & {
  task: ReleaseTaskVO
  batches: ReleaseBatchVO[]
  rollback: RollbackSummary
}

// ============ 实例行 ============

/** 实例行 VO (冻结快照 + 版本链)。可空面: processName 联查 miss / stage·failStage 未执行前缺席 /
 *  errorCategory·errorMessage 成功行缺席 / from* 未登记 (NULL=无基线) /
 *  to* 仅 RESTORE_MANIFEST 回退至未登记时为 NULL / 起止与耗时未终态前缺席。
 *  v2: status 增 DISTRIBUTED, stageStatesJson 为阶段全景 JSON 串。 */
export type ReleaseItemVO = Absentable<
  components['schemas']['ReleaseItemVO'],
  | 'processName'
  | 'stage' | 'failStage' | 'errorCategory' | 'errorMessage'
  | 'fromArtifactId' | 'fromVersion' | 'toArtifactId' | 'toVersion'
  | 'durationMs' | 'startedAt' | 'finishedAt'
>
export type ReleaseItemStatus = NonNullable<ReleaseItemVO['status']>
export type ReleaseStage = NonNullable<ReleaseItemVO['stage']>
export type ReleaseErrorCategory = NonNullable<ReleaseItemVO['errorCategory']>

/** 阶段全景单阶段条目 (stageStatesJson 的值; 后端 StageTimeline.Entry 三字段) */
export interface StageStateEntry {
  status: 'RUNNING' | 'SUCCESS' | 'FAILED'
  startedAt?: string
  finishedAt?: string
}
export type StageStates = Partial<Record<ReleaseStage, StageStateEntry>>

/** 行详情全量 (展开行消费; 大列 commandLog / backupManifestJson / resolvedJson)。 */
export type ReleaseItemDetailVO = Omit<
  Absentable<
    components['schemas']['ReleaseItemDetailVO'],
    | 'placementJson' | 'resolvedJson' | 'backupRoot'
    | 'backupManifestJson' | 'afterSnapshotJson' | 'commandLog'
  >,
  'item'
> & { item: ReleaseItemVO }

// ============ 台账反查 ============

/** 当前版本反查单行 (实例最新 SUCCESS 行的 to_version; 制品被删时 source/artifactId 缺席) */
export type CurrentVersionVO = Absentable<components['schemas']['CurrentVersionVO'], 'source' | 'artifactId'>
/** processId → 当前版本。无账本 / 回退至未登记的实例不出现在 map — 调用方显示「未登记」 */
export type CurrentVersionMap = Record<string, CurrentVersionVO>

// ============ 请求类型 (schema 派生) ============

export type ScopeSpec = components['schemas']['ScopeSpec']
export type FilePlacement = components['schemas']['FilePlacement']
export type FileConfirm = components['schemas']['FileConfirm']
export type InstanceConfirm = components['schemas']['InstanceConfirm']
/** 包级默认 + 逐文件覆盖 (SPEC §4.1; v2 顶层无 fileName/action/patterns) */
export type PlacementSpec = components['schemas']['PlacementSpec']
export type ReleaseTaskCreateRequest = components['schemas']['ReleaseTaskCreateRequest']
export type ReleasePreviewRequest = components['schemas']['ReleasePreviewRequest']
export type FileHit = R<components['schemas']['FileHit']>
/** R 只剥顶层: 嵌套 files / hitFiles 必须手动再剥一层 (topo.ts 同款坑) */
export type ResolvedFile = Omit<R<components['schemas']['ResolvedFile']>, 'hitFiles' | 'coExistWarn'> & {
  hitFiles: FileHit[]
  coExistWarn: string[]
}
export type ResolvedFiles = Omit<R<components['schemas']['ResolvedFiles']>, 'files'> & {
  files: ResolvedFile[]
}

/** 试算逐实例行。resolved 可缺席 (未解析行), 嵌套类型单独剥 (R 只剥顶层) */
export type ReleasePreviewItem = Omit<R<components['schemas']['ReleasePreviewItem']>, 'resolved'> & {
  resolved?: ResolvedFiles
}
export type ReleasePreviewVO = Omit<R<components['schemas']['ReleasePreviewVO']>, 'items'> & {
  items: ReleasePreviewItem[]
}

/** 目录探测 (SPEC §7 POST /preview/list-dirs) — schema 派生; 嵌套层手动剥 */
export type ReleaseDirEntry = R<components['schemas']['ReleaseDirEntry']>
export type ReleaseDirProbe = Omit<R<components['schemas']['ReleaseDirProbe']>, 'entries'> & {
  entries: ReleaseDirEntry[]
}
export type ReleaseDirProbeItem = Omit<R<components['schemas']['ReleaseDirProbeItem']>, 'dirs'> & {
  dirs: ReleaseDirProbe[]
}
export interface ReleaseDirsProbeRequest {
  serviceId: string
  scope: ScopeSpec
  targetDirs: string[]
}
export type ReleaseListDirsVO = Omit<R<components['schemas']['ReleaseListDirsVO']>, 'items'> & {
  items: ReleaseDirProbeItem[]
}

/** 统一探测 (D11 三合一: 目录清单 + 落位解析 + 侦察建议) — schema 派生; 嵌套层手动剥 */
export type ReleasePreviewProbeRequest = components['schemas']['ReleasePreviewProbeRequest']
export type ReleaseProbeFileHit = R<components['schemas']['ProbeFileHit']>
export type ReleaseProbeDir = R<components['schemas']['DirProbe']>
export type ReleaseProbeItem = Omit<R<components['schemas']['ReleaseProbeItem']>, 'resolved' | 'findHits' | 'dir'> & {
  dir?: ReleaseProbeDir
  resolved?: ResolvedFiles
  findHits: ReleaseProbeFileHit[]
}
export type ReleaseProbeVO = Omit<R<components['schemas']['ReleaseProbeVO']>, 'items'> & {
  items: ReleaseProbeItem[]
}

/** 回滚候选/排除行。processName 联查 miss / currentVersion(=源to)·targetVersion(=源from)
 *  未登记可空 / reason 仅 NONE 排除行有值 */
export type RowRollback = Absentable<
  components['schemas']['RowRollback'],
  'processName' | 'currentVersion' | 'targetVersion' | 'reason'
>
export type ReleaseRollbackVO = Omit<R<components['schemas']['ReleaseRollbackVO']>, 'candidates' | 'excluded'> & {
  candidates: RowRollback[]
  excluded: RowRollback[]
}

// ============ 页面筛选参数 ============

export interface ReleaseTaskPageParams {
  serviceId?: string
  status?: string
  kind?: string
  currentPhase?: string
  keyword?: string
}

export interface ReleaseArtifactPageParams {
  serviceId?: string
  /** 业务域切片; 'NONE' = 未归属服务集 (与 options topo-service 同语义) */
  domainId?: string
  status?: string
  keyword?: string
}

export interface ReleaseItemPageParams {
  batchId?: string
  status?: string
}

// ============ 发布单 ============

export const pageReleaseTasks = (query: PageQuery, params: ReleaseTaskPageParams = {}) =>
  get<PageResult<ReleaseTaskVO>>(API.RELEASE_TASK_PAGE, { ...query, ...params })

export const getReleaseTask = (id: string) => get<ReleaseTaskDetailVO>(API.RELEASE_TASK_GET(id))

export const createReleaseTask = (req: ReleaseTaskCreateRequest) =>
  post<ReleaseTaskVO>(API.RELEASE_TASK_CREATE, req)

/** 分发文件 (CAS DRAFT→DISTRIBUTING, 幂等重入; 服务不中断) — v2 第一段 */
export const distributeReleaseTask = (id: string) => post<void>(API.RELEASE_TASK_DISTRIBUTE(id))

/** 开始重启 (CAS DISTRIBUTED→RESTARTING; I11 分发门) — v2 第二段 */
export const restartReleaseTask = (id: string) => post<void>(API.RELEASE_TASK_RESTART(id))



/** 取消 (三层; 闸门期放弃发版是常规操作, 非 deprecated) */
export const cancelReleaseTask = (id: string) => post<void>(API.RELEASE_TASK_CANCEL(id))

/** 生成回滚单 (仅终态源单; 回滚单创建即自动 distribute→restart) */
export const rollbackReleaseTask = (id: string) => post<ReleaseRollbackVO>(API.RELEASE_TASK_ROLLBACK(id))

/** 按失败行重建新单 (仅 DEPLOY 源单且 PARTIAL/FAILED 终态; 冻结落位逐行搬运, scope=失败行 CUSTOM 子集) */
export const recreateFailedReleaseTask = (id: string) =>
  post<ReleaseTaskVO>(API.RELEASE_TASK_RECREATE_FAILED(id))

/** 删除发布单 (仅 DRAFT/终态; 30_164 拦截) */
export const deleteReleaseTask = (id: string) => del<void>(API.RELEASE_TASK_DELETE(id))

export const pageReleaseItems = (id: string, query: PageQuery, params: ReleaseItemPageParams = {}) =>
  get<PageResult<ReleaseItemVO>>(API.RELEASE_TASK_ITEMS(id), { ...query, ...params })

export const getReleaseItem = (id: string, itemId: string) =>
  get<ReleaseItemDetailVO>(API.RELEASE_TASK_ITEM_GET(id, itemId))

// ============ 落位试算 (无状态可重复) ============

export const previewReleaseResolve = (req: ReleasePreviewRequest) =>
  post<ReleasePreviewVO>(API.RELEASE_PREVIEW_RESOLVE, req)

/** 一次探测缓存目录清单 (SPEC §7; 只读元数据, 前端随后本地 fnmatch 不再发请求) */
export const previewReleaseListDirs = (req: ReleaseDirsProbeRequest) =>
  post<ReleaseListDirsVO>(API.RELEASE_PREVIEW_LIST_DIRS, req)

/** 统一探测 (D11 三合一: 目录清单 + 落位解析 + 侦察建议, 一次调用) */
export const previewReleaseProbe = (req: ReleasePreviewProbeRequest) =>
  post<ReleaseProbeVO>(API.RELEASE_PREVIEW_PROBE, req)

// ============ 制品版本包 (建包 → 追加文件 → 定稿) ============

/** 建包 (DRAFT; version 可空 = finalize 自动生成; 撞影子复用原行 id) */
export function createReleaseArtifact(params: {
  serviceId: string
  version?: string
  remark?: string
}): Promise<ReleaseArtifactVO> {
  return post<ReleaseArtifactVO>(API.RELEASE_ARTIFACT_CREATE, undefined, {
    params: {
      serviceId: params.serviceId,
      ...(params.version ? { version: params.version } : {}),
      ...(params.remark ? { remark: params.remark } : {})
    }
  })
}

/** 追加包内文件 (仅 DRAFT; 随流 sha256; 同包同名冲突 30_176)。关闭 timeout 同上传旧例。 */
export function addReleaseArtifactFile(
  id: string,
  file: File,
  onProgress?: (percent: number) => void
): Promise<ReleaseArtifactVO> {
  const form = new FormData()
  form.append('file', file)
  return post<ReleaseArtifactVO>(API.RELEASE_ARTIFACT_ADD_FILE(id), form, {
    headers: { 'Content-Type': 'multipart/form-data' },
    timeout: 0,
    onUploadProgress: (e) => {
      if (onProgress && e.total) onProgress(Math.round((e.loaded / e.total) * 100))
    }
  })
}

/** 删包内文件 (仅 DRAFT; 同步删落盘 + 更新 manifest) */
export const removeReleaseArtifactFile = (id: string, fileName: string) =>
  del<ReleaseArtifactVO>(API.RELEASE_ARTIFACT_REMOVE_FILE(id, fileName))

/** 定稿 (仅 DRAFT 且 file_count ≥ 1; version 空则自动生成; DRAFT → FINALIZED) */
export const finalizeReleaseArtifact = (id: string) =>
  post<ReleaseArtifactVO>(API.RELEASE_ARTIFACT_FINALIZE(id))

export const pageReleaseArtifacts = (query: PageQuery, params: ReleaseArtifactPageParams = {}) =>
  get<PageResult<ReleaseArtifactVO>>(API.RELEASE_ARTIFACT_PAGE, { ...query, ...params })

/** 制品包详情 (完整 manifest + 在途单/现行版本引用计数) */
export const getReleaseArtifactDetail = (id: string) =>
  get<ReleaseArtifactDetailVO>(API.RELEASE_ARTIFACT_GET(id))

/** 删除制品包 (在途单引用/仍是当前版本 → 30_162; 真包连落盘文件一起删) */
export const deleteReleaseArtifact = (id: string) => del<void>(API.RELEASE_ARTIFACT_DELETE(id))

// ============ 台账当前版本反查 ============

/** 台账批量反查单次上限 (与后端 CURRENT_VERSIONS_CAP 对齐) */
export const RELEASE_CURRENT_VERSIONS_CAP = 200

/**
 * 台账「当前版本」列批量反查 (I4 派生: 实例最新 SUCCESS 行)。
 * processIds 以逗号拼接成单值传参 (Spring MVC csv 绑定, 规避 axios 数组默认 `x[]=` 键名坑)。
 * 无账本的实例不出现在返回 map — 调用方按「未登记」渲染。
 */
export const getReleaseCurrentVersions = (processIds: string[]) => {
  const distinct = [...new Set(processIds.filter(Boolean))]
  const csv = distinct.length > 0 ? distinct.join(',') : undefined
  return get<CurrentVersionMap>(API.RELEASE_CURRENT_VERSIONS, { processIds: csv })
}
