export const OPERATION_OPTIONS = [
  { value: 'collectHostInfo', label: '主机信息采集' },
  { value: 'checkSsh', label: 'SSH账号登录校验' },
  { value: 'getExpireTime', label: 'SSH账号过期时间查询' },
  { value: 'resetExpiry', label: 'SSH账号密码延期' },
  // 主机侧改密 (SPEC_CHANGE_PASSWORD): 必须进本表 —— 任务列表 / 详情要显示中文作业名,
  // 且任务列表的作业类型筛选下拉数据源也是它 (过滤改密任务 = 真实需求).
  // 注意它 **不在** OPERATION_GROUPS (可定时调度白名单) 里, 见下.
  { value: 'changePassword', label: 'SSH账号密码修改' },
  { value: 'processStart', label: '进程启动' },
  { value: 'processStop', label: '进程停止' },
  { value: 'processRestart', label: '进程重启' },
  { value: 'processHealthCheck', label: '进程探活' },
  // V40 扩展信息采集 (展示专用) — 任务列表作业名 + 类型筛选共用本表
  { value: 'processDetailCollect', label: '进程扩展信息采集' },
  // 服务批量操作 (2026-10-27, 模式 A: 一个 task 装 N item)
  { value: 'processStartBatch', label: '服务批量启动' },
  { value: 'processStopBatch', label: '服务批量停止' },
  { value: 'processRestartBatch', label: '服务批量重启' },
  { value: 'processBindBatch', label: '服务批量自动绑定' },
  { value: 'systemdStart', label: 'systemd 服务启动' },
  { value: 'systemdStop', label: 'systemd 服务停止' },
  { value: 'systemdRestart', label: 'systemd 服务重启' },
  { value: 'systemdStatusSync', label: 'systemd 服务探活' }
] as const

const OPERATION_LABELS: Readonly<Record<string, string>> = Object.fromEntries(
  OPERATION_OPTIONS.map((option) => [option.value, option.label])
)

export function formatOperationName(value?: string | null): string {
  if (!value) return '未知作业'
  return OPERATION_LABELS[value] ?? value
}

// =====================================================================
// 作业类型元数据（分组 + 描述 + 目标模式矩阵）
// =====================================================================
// 用于定时调度新建页: Step1 下拉分组渲染 + Step2 目标范围动态可选项/语义说明。
// 目标模式矩阵与后端 `ScheduledTaskServiceImpl.validateTargetFilter` 契约保持一致
// （进程类仅 ALL/SPECIFY；EXPIRING_WITHIN 仅 resetExpiry；SERVICE_REFERENCED 仅 checkSsh）。
// 新增可调度 op 时：在对应分组补一行 meta，即可自动获得分组展示 + 目标范围约束。

/** 目标模式 — 与后端 TargetFilter.TargetMode 对齐 */
export type TargetMode = 'ALL' | 'SPECIFY' | 'LABEL' | 'EXPIRING_WITHIN' | 'SERVICE_REFERENCED'

/** 作业类别 — 决定目标实体类型（账号 / 主机 / 纳管服务） */
export type OperationCategory = 'account' | 'host' | 'process'

export interface OperationMeta {
  /** 后端 opName（单一真相源） */
  value: string
  /** 展示名 */
  label: string
  /** 一句话业务描述（下拉选项副标题 / 详情展示） */
  description: string
  /** 该 op 支持的目标模式（顺序即 radio 展示顺序） */
  targetModes: TargetMode[]
  /** ALL 模式对该 op 的具体语义（触发时对谁执行） */
  allSemantics: string
}

export interface OperationGroup {
  /** 分组 key */
  key: string
  /** 分组标题 */
  label: string
  /** 分组说明（目标实体类型） */
  description: string
  ops: OperationMeta[]
}

/** 可定时调度的作业（后端 schedulableOps 白名单 = 账号类 3 + 主机类 1 + 服务类 5：进程 3 + systemd 2） */
export const OPERATION_GROUPS: readonly OperationGroup[] = [
  {
    key: 'account',
    label: '账号类',
    description: '作用对象是 SSH 账号',
    ops: [
      {
        value: 'checkSsh',
        label: 'SSH账号登录校验',
        description: '验证账号能否 SSH 登录，失败会分类记录原因',
        targetModes: ['ALL', 'SPECIFY', 'LABEL', 'SERVICE_REFERENCED'],
        allSemantics: '全部可检查的 SSH 账号（排除已禁用主机的账号）'
      },
      {
        value: 'getExpireTime',
        label: 'SSH账号过期时间查询',
        description: '查询账号密码过期时间，刷新临期快照',
        targetModes: ['ALL', 'SPECIFY', 'LABEL'],
        allSemantics: '全部可检查的 SSH 账号（排除已禁用主机的账号）'
      },
      {
        value: 'resetExpiry',
        label: 'SSH账号密码延期',
        description: '将账号密码过期时间延期（按身份分层执行）',
        targetModes: ['ALL', 'SPECIFY', 'LABEL', 'EXPIRING_WITHIN'],
        allSemantics: '全部可检查的 SSH 账号（排除已禁用主机的账号）'
      }
    ]
  },
  {
    key: 'host',
    label: '主机类',
    description: '作用对象是主机',
    ops: [
      {
        value: 'collectHostInfo',
        label: '主机信息采集',
        description: '采集主机资产信息（系统/CPU/内存/磁盘等 14 项）',
        targetModes: ['ALL', 'SPECIFY', 'LABEL'],
        allSemantics: '需要采集的主机（未采集 / 采集失败，排除已禁用）'
      }
    ]
  },
  {
    key: 'process',
    label: '服务类',
    description: '作用对象是纳管的服务（进程 / systemd）',
    ops: [
      {
        value: 'processHealthCheck',
        label: '进程探活',
        description: '对运行中的服务做健康检查，进程异常退出后自动重新识别接管',
        targetModes: ['ALL', 'SPECIFY'],
        allSemantics: '全部运行中（ACTIVE）的纳管服务'
      },
      {
        value: 'processDetailCollect',
        label: '进程扩展信息采集',
        description: '采集进程/主机运行画像与脱敏环境变量（展示专用快照，不参与状态判定）',
        targetModes: ['ALL', 'SPECIFY'],
        allSemantics: '全部运行中（ACTIVE）的纳管服务（与探活共用目标解析，建议 cron 错峰）'
      },
      {
        value: 'processRestart',
        label: '进程重启',
        description: '重启服务（先停止再启动）',
        targetModes: ['ALL', 'SPECIFY'],
        allSemantics: '全部运行中（ACTIVE）的纳管服务'
      },
      {
        value: 'systemdStatusSync',
        label: 'systemd 服务探活',
        description: '同步远端 systemd 服务的最新状态（运行中 / 已停止 / 失败等）',
        targetModes: ['ALL', 'SPECIFY'],
        allSemantics: '全部已纳管的 systemd 服务（不过滤状态 — 检查正是刷新过期状态的手段）'
      },
      {
        value: 'systemdRestart',
        label: 'systemd 服务重启',
        description: '重启 systemd 服务（systemctl restart，运行中重启是常态）',
        targetModes: ['ALL', 'SPECIFY'],
        allSemantics: '全部运行中（RUNNING）的 systemd 服务'
      }
    ]
  }
] as const

/** 扁平索引：opName → meta（下拉渲染 / 目标范围动态化共用） */
const OPERATION_META_BY_VALUE: Readonly<Record<string, OperationMeta>> = Object.fromEntries(
  OPERATION_GROUPS.flatMap((group) => group.ops.map((op) => [op.value, op]))
) as Record<string, OperationMeta>

/** 按 opName 取元数据；未登记（新增 op 未补元数据）返回 undefined，调用方自行回退 */
export function getOperationMeta(value?: string | null): OperationMeta | undefined {
  if (!value) return undefined
  return OPERATION_META_BY_VALUE[value]
}

/** 按 opName 取所属分组；未登记返回 undefined */
export function getOperationGroupOf(value?: string | null): OperationGroup | undefined {
  if (!value) return undefined
  return OPERATION_GROUPS.find((group) => group.ops.some((op) => op.value === value))
}

/** 目标模式 → 一句话定义（目标范围帮助对话框 + radio tooltip 共用） */
export const TARGET_MODE_DEFINITIONS: Readonly<Record<TargetMode, string>> = {
  ALL: '触发时对这类作业的「全部」目标执行（具体含义随作业类型变化）',
  SPECIFY: '创建时手动指定一批目标，只对选中的执行',
  LABEL: '按标签筛选：触发时命中任一标签的目标都会执行；标签下无目标则本次跳过（SKIPPED）',
  EXPIRING_WITHIN: '仅密码延期作业可用：按最近一次过期时间查询结果，筛选 N 天内过期（含已过期）的账号',
  SERVICE_REFERENCED: '仅 SSH账号登录校验可用：只对当前被通用服务引用的账号执行（触发时实时重算，含已禁用主机下的账号）'
}
