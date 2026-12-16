import { h } from 'vue'
import { ElMessageBox } from 'element-plus'
import { confirmStartWithMode, DEBUG_LOG_NAME, type StartConfirmResult } from './startConfirm'
import { confirmStopWithObserve, type StopConfirmResult } from './stopConfirm'

export { DEBUG_LOG_NAME }

/**
 * 通用服务启停确认层 (2026-09-14) — 列表页 / 详情页共用同一套语义, 消除两入口漂移:
 * <p>
 * 背景: 此前列表页 (`ProcessListView`) 与详情页 (`ProcessDetailView`) 各自拼确认文案 —
 * 列表页启动裸提交 (无确认、debug 恒 false)、停止文案硬编码「按默认策略优雅停止」(配了
 * 自定义 exec_stop 时与实际执行不符)、重启无确认。四类差异详见本轮对齐记录。
 * <p>
 * 分层: 本模块只负责「业务语义 → 文案/参数」, 弹窗交互仍由 `startConfirm.ts` /
 * `stopConfirm.ts` 承担 (它们已有单测, 本模块不改动其行为)。
 * 纯函数 (`pidSuffix` / `stopStrategyText` / `stopStrategyBrief` / `startCommandSummary` /
 * `processProbeToast`) 单独导出以便单测锁文案 — 文案漂移正是本轮要修的问题。
 * <p>
 * 除启停确认外, 本模块同时收敛**探活结果提示** (`processProbeToast`): 两页此前各自手写
 * 同一份 statusLabel 映射 (逐字两遍), 且失败结论 (FAILED / DRIFT_MULTI) 与空转 (SKIPPED)
 * 一律发绿色 success — 视觉与语义相反, 现按状态分派 toast 类型。
 * <p>
 * 入参直接收 `ProcessManagedVO` 形状 (name / mainPid / execStart / execStop 四字段同构),
 * 两页都无需做字段映射。
 */
export interface ProcessActionTarget {
  /** 服务名 */
  name: string
  /** 当前 PID (未绑定时为空) */
  mainPid?: string | number | null
  /** 启动命令 (未配置时启动确认框说明「按特征接管」, 避免误以为会拉起新进程) */
  execStart?: string | null
  /** 停止命令 (有值时停止确认框展开真实命令, 与后端实际执行的策略一致) */
  execStop?: string | null
}

/** `(PID=123)` — 无 PID 时返回空串, 避免拼出 `(PID=null)` */
export function pidSuffix(mainPid?: string | number | null): string {
  const pid = mainPid == null ? '' : String(mainPid).trim()
  return pid ? ` (PID=${pid})` : ''
}

/** 停止确认框策略说明 — 展开自定义停止命令原文 (文案必须等于实际执行行为) */
export function stopStrategyText(execStop?: string | null): string {
  const cmd = execStop?.trim()
  return cmd
    ? `将执行已配置的停止命令：${cmd}`
    : '默认策略：先通知进程自行退出并等待，超时后自动改用 kill -9 强制结束'
}

/** 重启确认框策略说明 — 缩略 (自定义停止命令可能多行, 不适合塞进确认框) */
export function stopStrategyBrief(execStop?: string | null): string {
  return execStop?.trim() ? '执行已配置的停止命令' : '默认优雅停止（超时后自动改用 kill -9）'
}

/** 启动确认框命令摘要 — 未配置启动命令时说明接管语义 */
export function startCommandSummary(execStart?: string | null): string {
  const cmd = execStart?.trim()
  return cmd ? `将执行启动命令：${cmd}` : '未配置启动命令，将按匹配特征直接接管进程'
}

/** 启动确认 (正常 / 调试二选一) — 两页共用, debug 随 task configJson 审计 */
export function confirmStartProcess(target: ProcessActionTarget): Promise<StartConfirmResult> {
  return confirmStartWithMode({
    serviceName: target.name,
    commandSummary: startCommandSummary(target.execStart)
  })
}

/** 停止确认 (优雅 / 强制) — force 时讲清「不等待退出通知」的破坏性差异 */
export function confirmStopProcess(
  target: ProcessActionTarget,
  opts: { force?: boolean } = {}
): Promise<StopConfirmResult> {
  const force = opts.force === true
  return confirmStopWithObserve({
    title: force ? '强制停止' : '停止服务',
    message: force
      ? `强制停止 ${target.name}${pidSuffix(target.mainPid)} 将立即终止进程，`
        + '不等待退出通知，可能丢失数据。仅在优雅停止无效时使用。'
      : `停止 ${target.name}${pidSuffix(target.mainPid)}？${stopStrategyText(target.execStop)}`,
    ...(force ? { confirmButtonText: '强制停止' } : {})
  })
}

/**
 * 重启确认 (先停后启) — 返回 true 表示已确认, false 表示取消。
 * `toNormal` = 调试 banner 的「恢复正常启动」: 追加「输出不再写入调试日志 + 建议先备份」说明。
 */
export async function confirmRestartProcess(
  target: ProcessActionTarget,
  opts: { toNormal?: boolean; force?: boolean } = {}
): Promise<boolean> {
  const toNormal = opts.toNormal === true
  const force = opts.force === true
  const title = toNormal ? '恢复正常启动' : force ? '强制重启' : '重启'
  // 弹窗策略行必须等于实际执行行为 (与 stopStrategyText 同一约定):
  // force = 停止阶段直接 kill -9, 不再写"默认优雅停止"
  const strategy = force
    ? '将先立即终止当前进程（kill -9，进程无收尾机会）再重新启动，期间服务短暂中断'
    : `将先停止当前进程（${stopStrategyBrief(target.execStop)}）再重新启动，期间服务短暂中断`
  try {
    await ElMessageBox.confirm(
      h('div', [
        h('p', { style: 'margin:0 0 8px' },
          `${title} ${target.name}${pidSuffix(target.mainPid)}？`),
        h('p', { style: 'margin:0 0 8px;color:#909399;font-size:12px;line-height:1.7' },
          strategy),
        toNormal
          ? h('p', { style: 'margin:0;color:#b88230;font-size:12px;line-height:1.7' },
              `重启后的进程将以正常模式运行（控制台输出不再写入 ${DEBUG_LOG_NAME}）。`
              + '如需保留日志文件内容，请先在「文件」中下载备份。')
          : null
      ]),
      title,
      { type: 'warning', confirmButtonText: title, cancelButtonText: '取消' }
    )
    return true
  } catch {
    // 取消 / 关闭弹窗 → 不发起重启
    return false
  }
}

/** 探活状态 → 中文短语 (两页此前各写一份逐字重复, 2026-09-14 收敛); 未知状态安全回退原文。
 *  导出给台账批量探活聚合 toast 复用 (与 stopConfirm 共享常量同一防漂移哲学)。 */
export const PROBE_STATUS_LABEL: Record<string, string> = {
  ALIVE: '运行正常',
  REBIND: '已自动接管新进程',
  FAILED: '进程已退出，已标记为失败',
  DRIFT_MULTI: '追踪丢失，已转入待调整',
  SKIPPED: '当前状态无需探活'
}

/** 探活状态 → toast 类型: 正常 / 自愈成功 → success, 失败类 → warning, 无需探活 → info */
const PROBE_STATUS_TOAST_TYPE: Record<string, 'success' | 'warning' | 'info'> = {
  ALIVE: 'success',
  REBIND: 'success',
  FAILED: 'warning',
  DRIFT_MULTI: 'warning',
  SKIPPED: 'info'
}

/**
 * 探活结果 toast — 纯函数 (单测锁类型分派与文案), 两页共用。
 * <p>
 * 文案沿用既有「探活: <状态短语> — <后端 message>」结构 (详细说明含原/新 PID 对比由后端
 * message 承载); **类型按结论分派** — 失败 (FAILED / DRIFT_MULTI) 不再配绿色成功图标,
 * 空转 (SKIPPED) 走 info, 未知状态也回退 info (安全默认, 不假装成功)。
 */
export function processProbeToast(input: { status: string; message: string }): {
  type: 'success' | 'warning' | 'info'
  message: string
} {
  return {
    type: PROBE_STATUS_TOAST_TYPE[input.status] ?? 'info',
    message: `探活: ${PROBE_STATUS_LABEL[input.status] ?? input.status} — ${input.message}`
  }
}
