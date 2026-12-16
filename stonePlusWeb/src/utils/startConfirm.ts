import { defineComponent, h, ref } from 'vue'
import { ElMessageBox, ElRadio, ElRadioGroup } from 'element-plus'

export interface StartConfirmOptions {
  /** 服务名 */
  serviceName: string
  /** 将执行的启动命令摘要 (未配置启动命令时为接管说明) */
  commandSummary: string
}

export interface StartConfirmResult {
  /** true = 已确认; false = 取消 / 关闭弹窗 */
  confirmed: boolean
  /** true = 调试启动 (输出重定向到部署目录 .stoneplus-debug-start.log); false = 正常启动 */
  debug: boolean
}

/** 调试日志文件名 (与后端 ProcessStartCommandBuilder.DEBUG_LOG_NAME 对齐) */
export const DEBUG_LOG_NAME = '.stoneplus-debug-start.log'

/**
 * 启动确认弹窗 (2026-09-10 调试启动模式, 风格对齐 stopConfirm.ts):
 * <p>
 * radio 二选一 — 默认「正常启动」, 用户主动切到「调试启动」采集控制台输出排障;
 * 选中「调试启动」时显示提示条, 讲清日志落点 (部署目录下, 覆盖写) 与
 * 「排障完成后应停止并恢复正常启动, 避免日志随运行时长无限增长」的约定。
 * <p>
 * 返回 debug 显式下发 — 随 task configJson 审计, 后端按模式构造启动命令。
 */
export async function confirmStartWithMode(opts: StartConfirmOptions): Promise<StartConfirmResult> {
  const debug = ref(false)
  // 弹窗内容包成内联组件: radio 切换 / 提示条显隐依赖响应式, 静态 VNode 不会重渲染
  const MessageBoxContent = defineComponent({
    name: 'StartConfirmContent',
    setup() {
      return () =>
        h('div', { style: 'line-height:1.7' }, [
          h('p', { style: 'margin:0 0 12px' }, `启动 ${opts.serviceName}？`),
          h('p', { style: 'margin:0 0 12px;color:#909399;font-size:12px;line-height:1.7' },
            opts.commandSummary),
          h(
            ElRadioGroup,
            {
              modelValue: debug.value ? 'debug' : 'normal',
              'onUpdate:modelValue': (v: string | number | boolean | undefined) => {
                debug.value = v === 'debug'
              }
            },
            () => [
              h(ElRadio, { value: 'normal' }, () =>
                h('span', [
                  '正常启动',
                  h('span', { style: 'color:#909399;font-size:12px' }, '（推荐）')
                ])
              ),
              h('div', {
                style: 'margin:2px 0 10px 24px;font-size:12px;color:#909399;'
                  + 'line-height:1.6;cursor:pointer',
                onClick: () => {
                  debug.value = false
                }
              }, '控制台输出不保留（丢弃到 /dev/null），适合日常启停'),
              h(ElRadio, { value: 'debug' }, () => '调试启动（排障用）'),
              h('div', {
                style: 'margin:2px 0 0 24px;font-size:12px;color:#909399;'
                  + 'line-height:1.6;cursor:pointer',
                onClick: () => {
                  debug.value = true
                }
              }, `启动失败时可在部署目录 ${DEBUG_LOG_NAME} 查看控制台输出，定位崩溃原因`)
            ]
          ),
          debug.value
            ? h(
                'div',
                {
                  style: 'margin-top:12px;padding:8px 12px;background:#fdf6ec;'
                    + 'border:1px solid #faecd8;border-radius:4px;color:#b88230;font-size:12px;line-height:1.7'
                },
                '⚠️ 调试模式下进程输出将持续写入部署目录日志文件（每次调试启动覆盖写）。'
                  + '排障完成后请停止并以正常模式重新启动，避免长期运行时日志无限增长占用磁盘。'
              )
            : null
        ])
    }
  })
  try {
    await ElMessageBox({
      title: '启动服务',
      message: h(MessageBoxContent),
      type: 'info',
      confirmButtonText: '启动',
      cancelButtonText: '取消',
      showCancelButton: true
    })
    return { confirmed: true, debug: debug.value }
  } catch {
    // 取消 / 关闭弹窗 → 不发起启动
    return { confirmed: false, debug: false }
  }
}
