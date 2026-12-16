import { ElMessageBox } from 'element-plus'

/**
 * systemd 服务变更确认层 (2026-09-14) — 列表页 / 详情页共用同一套语义:
 * <p>
 * 背景: 此前 `SystemdListView` 的启动 / 停止 / 重启三项**全部裸提交** (无任何确认),
 * 而 `SystemdDetailView` 三项都有确认框 — 与通用服务 (process) 同源的"双入口漂移",
 * 且更严重 (process 至少停止/强制停止有确认)。本模块把文案与弹窗收敛到一处,
 * 详情页文案逐字保留, 列表页按同一套补上确认。
 * <p>
 * 与 `processActionConfirm.ts` 的分工: systemd 是**权威真相源纳管** — 停止策略由
 * systemd 自己承担 (无 exec_stop 概念), 也无 PID 观察窗, 故语义不同、独立成模块,
 * 不强行合并参数 (合并会让两边接口都为对方的特例膨胀)。
 * <p>
 * 入参 `SystemdActionTarget` 与 `SystemdServiceVO` 的 unitName 同构 → 两页零字段映射。
 * <p>
 * 除变更确认外, 本模块同时收敛**探活结果提示** (`systemdProbeToast`) — 两页 toast 的
 * 类型 (成功/失败) 与文案同源, 避免"失败配绿色成功图标"这类漂移。
 */
export interface SystemdActionTarget {
  /** unit 名 (systemd 服务标识, 如 nginx.service) */
  unitName: string
}

/** 可变更动作 — 探活 (status-sync) 是同步只读操作, 不走确认层; 删除走 deleteConfirm */
export type SystemdMutableAction = 'start' | 'stop' | 'restart'

interface ActionMeta {
  /** 弹窗标题 */
  title: string
  /** 确认按钮文案 */
  button: string
  /** 弹窗类型: 启动是常规操作 (info), 停止/重启会中断服务 (warning) */
  type: 'info' | 'warning'
  /** 文案里的动作动词 */
  verb: string
}

const ACTION_META: Record<SystemdMutableAction, ActionMeta> = {
  start: { title: '启动服务', button: '启动', type: 'info', verb: '启动' },
  stop: { title: '停止服务', button: '停止', type: 'warning', verb: '停止' },
  restart: { title: '重启服务', button: '重启', type: 'warning', verb: '重启' }
}

/**
 * 确认框正文 — 纯函数 (单测锁文案)。讲清将执行的 systemctl 子命令与后果:
 * 启停后平台会回查确认状态, 重启则明确提示服务短暂中断。
 */
export function systemdActionMessage(action: SystemdMutableAction, unitName: string): string {
  if (action === 'restart') {
    return `重启 ${unitName}？将执行 systemctl restart ${unitName}，期间服务短暂中断。`
  }
  return `${ACTION_META[action].verb} ${unitName}？将执行 systemctl ${action} ${unitName} 并回查确认。`
}

/** 变更确认弹窗 — 返回 true 表示已确认, false 表示取消 (取消不抛异常, 由调用方直接 return) */
export async function confirmSystemdAction(
  action: SystemdMutableAction,
  target: SystemdActionTarget
): Promise<boolean> {
  const meta = ACTION_META[action]
  try {
    await ElMessageBox.confirm(
      systemdActionMessage(action, target.unitName),
      meta.title,
      { type: meta.type, confirmButtonText: meta.button, cancelButtonText: '取消' }
    )
    return true
  } catch {
    // 取消 / 关闭弹窗 → 不发起变更
    return false
  }
}

/**
 * 探活 (status-sync) 结果提示 — 纯函数, 两页共用 (单测锁类型与文案)。
 * <p>
 * 对齐要点: **失败必须走 warning** — 此前列表页用 `ElMessage.success` (绿色对勾) 承载
 * 失败结果, 只在文案里附「（同步失败: …）」, 视觉与语义相反; 详情页用 warning 更准确。
 * <p>
 * `stateLabel` 由调用方解析传入 (utils 不依赖 `constants/enums`)。
 */
export function systemdProbeToast(input: {
  stateLabel: string
  lastSyncSuccess?: boolean | null
  lastSyncError?: string | null
}): { type: 'success' | 'warning'; message: string } {
  if (input.lastSyncSuccess === false) {
    return {
      type: 'warning',
      message: `状态刷新失败（当前状态未变化）: ${input.lastSyncError ?? '未知原因'}`
    }
  }
  return { type: 'success', message: `状态已刷新: 当前${input.stateLabel}` }
}
