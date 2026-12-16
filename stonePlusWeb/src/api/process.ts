import { del, get, post, put } from '@/utils/request'
import type { LabelMatchMode, PageQuery, PageResult } from '@/types/api'
import { API } from '@/constants/api'
import type { ProcessBusinessState, ProcessEntryMode } from '@/constants/enums'

import type { components } from './schema'
import type { TaskVO } from './task'

type R<T> = { [K in keyof T]-?: T[K] }

export type ProcessManagedVO = R<components['schemas']['ProcessManagedVO']>
export type ProcessCandidateVO = R<components['schemas']['ProcessCandidateVO']>
export type TestPatternsResponse = R<components['schemas']['TestPatternsResponse']>
export type ProcessHealthCheckResponse = R<components['schemas']['ProcessHealthCheckResponse']>
export type ProcessManagedCreateRequest = components['schemas']['ProcessManagedCreateRequest']
export type ProcessManagedUpdateRequest = components['schemas']['ProcessManagedUpdateRequest']

// ============== 查询参数 ==============

/** 监听端口筛选模式 (与后端 PortFilterMode 枚举常量对齐 — @RequestParam 枚举转换是
 *  精确名匹配, 必须发大写, 同 labelMatch=ALL/ANY 惯例; 2026-11-10 UI 合并 NULL/[] 为「未知」) */
export type PortFilterMode = 'ANY' | 'NONE' | 'EQ'

export interface ProcessPageParams {
  hostId?: string
  accountId?: string
  entryMode?: ProcessEntryMode
  businessState?: ProcessBusinessState
  /** 多值业务态筛选 (批量候选列表 IN 查询, 2026-10-27) —
   *  以逗号连接为单值传参 (Spring 原生按逗号拆 List<Enum>;
   *  规避 axios 默认把数组序列化成 businessStates[]= 不被 Spring 识别的坑) */
  businessStates?: ProcessBusinessState[]
  keyword?: string
  /** 服务标签多选 (labelMatch 控制交集/并集语义) */
  labelIds?: string[]
  /** ALL=同时含全部 / ANY=含任一; 后端默认 ALL */
  labelMatch?: LabelMatchMode
  /** 监听端口筛选 (2026-11-10) — 口径与清单「监听端口」列渲染对齐:
   *  ANY=有监听端口 / NONE=未知(未监听: ACTIVE 且 NULL/[] 合并, 不区分采集失败与确认无监听) /
   *  EQ=包含指定端口 */
  portFilter?: PortFilterMode
  /** portFilter=eq 时的目标端口号 (1-65535, 越界后端 400) */
  port?: number
}

// ============== CRUD ==============

export const pageProcesses = (query: PageQuery, params: ProcessPageParams = {}) =>
  get<PageResult<ProcessManagedVO>>(API.PROCESS_PAGE, {
    ...query,
    ...params,
    // 多值业务态 → 逗号连接单值 (Spring 原生拆 List<Enum>, 见 ProcessPageParams 注释)
    ...(params.businessStates?.length
      ? { businessStates: params.businessStates.join(',') }
      : {})
  })

/** 全局按业务态分组计数 (清单页状态统计条; 后端固定 6 态键, 缺态补 0) */
export const getProcessStateCounts = () =>
  get<Record<ProcessBusinessState, number>>(API.PROCESS_STATE_COUNTS)

export const getProcess = (id: string) => get<ProcessManagedVO>(API.PROCESS_GET(id))

export const createProcess = (req: ProcessManagedCreateRequest) =>
  post<ProcessManagedVO>(API.PROCESS_CREATE, req)

/**
 * 更新纳管 (部分更新).
 * deployPath 只读 (V31, 三元组身份收口): 传不同值会被拒 (30_087), 不传/传原值都放行 —
 * 编辑弹窗已不提交该字段.
 * execStart/execStop 传 null = "不带即不动" (全局 NOT_NULL 策略, 清空做不到);
 * 但 PENDING 模式下 execStart 为空会触发 30076 校验, 编辑时仍应带原值
 * (如 execStart: detail.execStart ?? undefined).
 */
export const updateProcess = (id: string, req: ProcessManagedUpdateRequest) =>
  put<ProcessManagedVO>(API.PROCESS_UPDATE(id), req)

export const deleteProcess = (id: string) => del<void>(API.PROCESS_DELETE(id))

// ============== 同步 SSH 操作 ==============

/** 三组特征 (v2, 2026-09-22): 包含 (必填) / 排除 (可选多值) / 工作目录 (可选单值, 绝对路径) */
export interface ProcessPatternsPayload {
  /** 包含特征 — 每个都必须出现在进程命令行所在行 (远端链式 grep, AND) */
  patterns: string[]
  /** 排除特征 — 每个都必须不出现在该行 (远端链式 grep -v, 与包含镜像) */
  excludePatterns?: string[]
  /** 工作目录特征 — 进程真实工作目录等于该目录或位于其下 (前缀目录语义, Java 侧过滤) */
  cwdPattern?: string
}

/** 实时测试特征 — 返回候选 + matchUnique (候选唯一即可绑定, v3 强绑后与业务态无关) */
export const testProcessPatterns = (id: string, payload: ProcessPatternsPayload) =>
  post<TestPatternsResponse>(API.PROCESS_TEST_PATTERNS(id), payload)

/**
 * 仅更新特征 (三组特征) — 与配置编辑 update 解耦.
 * v2 (2026-09-22): 保存放开"候选必须唯一"的硬门槛 — 服务端仍同步 SSH 再匹,
 * 但只把真实候选数回填 lastMatchCount 供审计, 不拦截; 唯一性守门在确认绑定/探活/启动时.
 * 任意状态 (含 ACTIVE) 允许; ACTIVE 态的后果提示由页面确认弹窗承担.
 */
export const updateProcessMatchPatterns = (id: string, payload: ProcessPatternsPayload) =>
  put<ProcessManagedVO>(API.PROCESS_MATCH_PATTERNS(id), payload)

/**
 * confirm-bind / 强绑 — 任意状态可用 (v3 强绑扩展, 2026-09-09):
 * 服务端再匹候选=1 → 绑定 PID → ACTIVE; ACTIVE 命中同 PID 幂等返回 noop=true.
 * message 为后端生成的用户可读说明, 前端直接 toast (不再拼接 lastChangeCode 枚举名).
 * 类型暂手写对齐后端 `process/dto/ConfirmBindResultVO`, 跑 gen:api 后可切 schema 派生.
 */
export interface ConfirmBindResultVO {
  process: ProcessManagedVO
  noop: boolean
  message: string
}
export const confirmBindProcess = (id: string) =>
  post<ConfirmBindResultVO>(API.PROCESS_CONFIRM_BIND(id))

/** 手动探活 (同步) — kill -0 + 身份比对 + 漂移自动重绑, 返回探活结果 */
export const healthCheckProcess = (id: string) =>
  post<ProcessHealthCheckResponse>(API.PROCESS_HEALTH_CHECK(id))

// ============== 扩展信息采集 (V40, 展示专用 — 不参与进程身份判定) ==============

/**
 * 进程扩展信息快照 VO (schema 派生) — GET extra-info (读存量) 与 POST collect-detail (采集+落库)
 * 共用出参, 与落库 extra_info_json 同形; 从未采集时 GET 返回 data=null.
 */
export type ProcessExtraInfoVO = R<components['schemas']['ProcessExtraInfoVO']>

/** 读最近一次扩展信息快照 — 历史快照不随后端状态清理, 数据时刻以 collectedAt 自证 */
export const getProcessExtraInfo = (id: string) =>
  get<ProcessExtraInfoVO | null>(API.PROCESS_EXTRA_INFO(id))

/** 立即采集扩展信息 (同步 SSH, 仅 ACTIVE; 非 ACTIVE 后端拒 43_063) 并落库, 返回新快照 */
export const collectProcessDetail = (id: string) =>
  post<ProcessExtraInfoVO>(API.PROCESS_COLLECT_DETAIL(id))

// ============== 部署目录检测 (表单辅助, 2026-09-10) ==============

export type DeployPathCheckStatus = 'EXISTS' | 'NOT_FOUND' | 'NO_ACCESS' | 'INVALID' | 'UNREACHABLE'

/**
 * 部署目录检测结果 — 纯提示, 不拦截保存 (类型手写对齐后端 DeployPathCheckResult, gen:api 后可切 schema)。
 * EXISTS=存在可访问 / NOT_FOUND=确认不存在 / NO_ACCESS=存在但账号无权 / INVALID=本地校验问题 / UNREACHABLE=未能校验
 */
export interface DeployPathCheckResult {
  status: DeployPathCheckStatus
  message: string
}

/** 检测部署目录 (同步 SSH stat) — 复用文件管理建连, 结果仅提示 */
export const checkDeployPath = (hostId: string, accountId: string, deployPath: string) =>
  post<DeployPathCheckResult>(API.PROCESS_CHECK_DEPLOY_PATH, { hostId, accountId, deployPath })

// ============== 服务标签 (1:n, 全量替换) ==============

/** 查询服务已绑定标签 id 列表 */
export const getProcessLabels = (id: string) => get<string[]>(API.PROCESS_LABELS_GET(id))

/**
 * 绑定服务标签 (1:n, 全量替换) — 传空数组即清空该服务全部标签.
 * 仅维护关联表, 不打断运行中进程 (任意业务态均可绑定).
 */
export const updateProcessLabels = (id: string, labelIds: string[]) =>
  put<ProcessManagedVO>(API.PROCESS_LABELS_UPDATE(id), { labelIds })

// ============== 异步启停 (返回 taskId, 立即 PENDING) ==============

/**
 * 启动 (READY 状态后端自动转重启)。
 * debug=true 调试启动 (2026-09-10): 进程 stdout/stderr 重定向到部署目录
 * .stoneplus-debug-start.log (覆盖写), 供启动失败排障; 排障完成后应恢复正常启动。
 */
export const startProcess = (id: string, debug = false) =>
  post<TaskVO>(API.PROCESS_START(id), null, { params: debug ? { debug: true } : {} })

/**
 * 停止 (默认优雅; force=true 强制 SIGKILL 进程组)。
 * reviveWatchSeconds: 停止观察窗选项 (2026-09-04) — 缺省不传 = 后端观察 20s;
 * 20 = 显式观察拉起; 0 = 不观察 (进程死亡即判定成功, 单轮裁决)。
 */
export const stopProcess = (id: string, force = false, reviveWatchSeconds?: number) =>
  post<TaskVO>(API.PROCESS_STOP(id), null, {
    params: { force, ...(reviveWatchSeconds !== undefined ? { reviveWatchSeconds } : {}) }
  })

/**
 * 重启 (先停后启)。debug/force 透传给重启任务:
 * - debug=true: 重启后的 start 阶段保持调试日志采集 (调试期间重启验证);
 * - force=true (2026-10-26 v4): 停止阶段直接 kill -9 (强制重启), 缺省优雅。
 */
export const restartProcess = (id: string, debug = false, force = false) =>
  post<TaskVO>(API.PROCESS_RESTART(id), null, {
    params: {
      ...(debug ? { debug: true } : {}),
      ...(force ? { force: true } : {})
    }
  })

// ============== 服务批量操作 (2026-10-27, 模式 A: 一个请求 = 一个 task 装 N item) ==============

/**
 * 批量操作 op 类型 — 与后端 4 个批量端点一一对应
 * (候选状态矩阵见 {@link PROCESS_BATCH_OP_META}, 常量层单一真相源).
 */
export type ProcessBatchOp = 'bind' | 'start' | 'stop' | 'restart'

/** 批量提交结果 (schema 派生, 跑 gen:api 自动同步后端契约) */
export type ProcessBatchSkipVO = R<components['schemas']['ProcessBatchSkipVO']>
export type ProcessBatchSubmitVO = R<components['schemas']['ProcessBatchSubmitVO']>

/** 批量操作附加参数 (按 op 取用: stop/restart 的 force, stop 的 reviveWatchSeconds, start/restart 的 debug) */
export interface ProcessBatchParams {
  force?: boolean
  reviveWatchSeconds?: number
  debug?: boolean
}

/**
 * 批量操作提交 — 一次请求打包多个 processId.
 * 后端做提交侧状态门 (不合格进 skipped, 不阻断提交; 全部不合格 → 400),
 * 返回的 task 是一个装 N 个 item 的批量任务 (totalCount = accepted.length).
 */
export const submitBatchOp = (
  op: ProcessBatchOp,
  processIds: string[],
  params: ProcessBatchParams = {}
): Promise<ProcessBatchSubmitVO> => {
  const url = op === 'start'
    ? API.PROCESS_BATCH_START
    : op === 'stop'
      ? API.PROCESS_BATCH_STOP
      : op === 'restart'
        ? API.PROCESS_BATCH_RESTART
        : API.PROCESS_BATCH_BIND
  return post<ProcessBatchSubmitVO>(url, { processIds, ...params })
}
