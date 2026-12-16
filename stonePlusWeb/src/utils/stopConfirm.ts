import { defineComponent, h, ref } from 'vue'
import { ElMessageBox, ElRadio, ElRadioGroup } from 'element-plus'

export interface StopConfirmOptions {
  /** 对话框标题 (「停止服务」/「强制停止」) */
  title: string
  /** 目标摘要 + 停止策略说明 (服务名 · PID · 将执行的停止方式) */
  message: string
  /** 确认按钮文案, 默认「停止」(强制停止入口传「强制停止」) */
  confirmButtonText?: string
}

export interface StopConfirmResult {
  /** true = 已确认; false = 取消 / 关闭弹窗 */
  confirmed: boolean
  /** 观察窗秒数: 20 = 观察拉起; 0 = 不观察 (弹窗默认档) */
  reviveWatchSeconds: number
}

/** 「观察拉起」档位秒数 (2026-09-04 提案 D2: 本期固定 0/20 两档, 自定义秒数进二期) */
export const OBSERVE_SECONDS_DEFAULT = 20

// ============== 文案常量 (2026-10-27 提取共享 — 批量停止确认弹窗复用, 防两处漂移) ==============

/** 观察档 radio 标题 */
export const OBSERVE_RADIO_LABEL = '停止后观察 20 秒'
/** 观察档说明 */
export const OBSERVE_RADIO_HINT =
  '进程停止后继续观察，若被守护进程（如 systemd）自动重启，会立即告警并保持「运行中」'
/** 不观察档 radio 标题 (默认档) */
export const NO_OBSERVE_RADIO_LABEL = '不观察，进程停止即算成功'
/** 不观察档说明 */
export const NO_OBSERVE_RADIO_HINT =
  '进程退出（含残留的僵尸进程）即判定停止成功，任务立即结束。适用于确定没有守护进程自动重启的场景'
/**
 * 不观察档警告条 (while→do-while 红线的用户告知: 立即拉起能发现,
 * 延迟拉起防不了 — 代价由前端弹窗警告条告知, 单条/批量共用同一份)
 */
export const NO_OBSERVE_WARNING =
  '⚠️ 选择「不观察」时：如果实际存在守护进程自动重启服务（哪怕延迟几秒才重启），'
  + '平台会标记为已停止且不再追踪；稍后可用「特征匹配」核实是否又被启动了。'

/** boolean 选项 → 后端 reviveWatchSeconds 参数 (纯函数, 单测锁语义) */
export function toReviveWatchSeconds(observe: boolean): number {
  return observe ? OBSERVE_SECONDS_DEFAULT : 0
}

/**
 * 停止确认弹窗 (2026-09-04 观察选项提案 §2.3, 风格对齐 deleteConfirm.ts):
 * <p>
 * radio 二选一 — 默认「不观察, 进程停止即成功」(2026-10-26 产品决策:
 * 确定无守护拉起的场景为主流, 观察 20 秒改为明确选择);
 * 选中「不观察」时显示黄色警告条, 讲清"平台失明"代价 (延迟拉起不再追踪, 唯一核实手段是特征匹配)。
 * 强制停止走同一弹窗, 危险语义由调用方标题 + 确认按钮文案承担。
 * <p>
 * 返回 {@code reviveWatchSeconds} 显式下发 (20 / 0) — 任务 configJson 可审计用户当时的选择,
 * 不依赖后端 null 缺省路径。
 */
export async function confirmStopWithObserve(opts: StopConfirmOptions): Promise<StopConfirmResult> {
  const observe = ref(false)
  // 弹窗内容包成内联组件: radio 切换 / 警告条显隐依赖响应式, 静态 VNode 不会重渲染
  const MessageBoxContent = defineComponent({
    name: 'StopConfirmContent',
    setup() {
      return () =>
        h('div', { style: 'line-height:1.7' }, [
          h('p', { style: 'margin:0 0 12px' }, opts.message),
          h(
            ElRadioGroup,
            {
              modelValue: observe.value ? 'observe' : 'no-observe',
              'onUpdate:modelValue': (v: string | number | boolean | undefined) => {
                observe.value = v === 'observe'
              }
            },
            () => [
              // radio label 只放单行标题 — ElRadio 根元素固定 height:32px, 多行内容会溢出
              // 叠到下一行 (2026-09-04 修复); 说明文字移出为独立块, 点击可选中对应选项
              h(ElRadio, { value: 'observe' }, () => OBSERVE_RADIO_LABEL),
              h('div', {
                style: 'margin:2px 0 10px 24px;font-size:12px;color:#909399;'
                  + 'line-height:1.6;cursor:pointer',
                onClick: () => {
                  observe.value = true
                }
              }, OBSERVE_RADIO_HINT),
              h(ElRadio, { value: 'no-observe' }, () =>
                h('span', [
                  NO_OBSERVE_RADIO_LABEL,
                  h('span', { style: 'color:#909399;font-size:12px' }, '（默认）')
                ])
              ),
              h('div', {
                style: 'margin:2px 0 0 24px;font-size:12px;color:#909399;'
                  + 'line-height:1.6;cursor:pointer',
                onClick: () => {
                  observe.value = false
                }
              }, NO_OBSERVE_RADIO_HINT)
            ]
          ),
          observe.value
            ? null
            : h(
                'div',
                {
                  style: 'margin-top:12px;padding:8px 12px;background:#fdf6ec;'
                    + 'border:1px solid #faecd8;border-radius:4px;color:#b88230;font-size:12px;line-height:1.7'
                },
                NO_OBSERVE_WARNING
              )
        ])
    }
  })
  try {
    await ElMessageBox({
      title: opts.title,
      message: h(MessageBoxContent),
      type: 'warning',
      confirmButtonText: opts.confirmButtonText ?? '停止',
      cancelButtonText: '取消',
      showCancelButton: true
    })
    return { confirmed: true, reviveWatchSeconds: toReviveWatchSeconds(observe.value) }
  } catch {
    // 取消 / 关闭弹窗 → 不发起停止
    return { confirmed: false, reviveWatchSeconds: toReviveWatchSeconds(observe.value) }
  }
}
