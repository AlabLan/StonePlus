import { describe, it, expect, vi, beforeEach } from 'vitest'

// 只 mock ElMessageBox (弹窗命令式 API), ElRadio/ElRadioGroup 保持真实导出
const { messageBoxMock } = vi.hoisted(() => ({ messageBoxMock: vi.fn() }))
vi.mock('element-plus', async (importOriginal) => {
  const mod = await importOriginal<typeof import('element-plus')>()
  return { ...mod, ElMessageBox: messageBoxMock }
})

import { confirmStopWithObserve, toReviveWatchSeconds, OBSERVE_SECONDS_DEFAULT } from '@/utils/stopConfirm'

describe('toReviveWatchSeconds', () => {
  it('观察 → 20 (两档之一, 提案 D2)', () => {
    expect(toReviveWatchSeconds(true)).toBe(20)
  })

  it('不观察 → 0 (单轮裁决)', () => {
    expect(toReviveWatchSeconds(false)).toBe(0)
  })

  it('「观察拉起」档位常量为 20 (后端缺省路径不变)', () => {
    expect(OBSERVE_SECONDS_DEFAULT).toBe(20)
  })
})

describe('confirmStopWithObserve', () => {
  beforeEach(() => {
    messageBoxMock.mockReset()
  })

  it('确认 → confirmed=true + 默认 radio (不观察) 载荷 reviveWatchSeconds=0', async () => {
    messageBoxMock.mockResolvedValueOnce('confirm')

    const r = await confirmStopWithObserve({ title: '停止服务', message: '停止 myapp (PID=123)？' })

    expect(r.confirmed).toBe(true)
    // 未做任何 radio 交互 → 默认档「不观察」被随 payload 下发 (2026-10-26 默认档切换)
    expect(r.reviveWatchSeconds).toBe(0)
  })

  it('弹窗配置: 标题/确认按钮透传, warning 类型 + 可取消', async () => {
    messageBoxMock.mockResolvedValueOnce('confirm')

    await confirmStopWithObserve({
      title: '强制停止',
      message: '强制停止 myapp…',
      confirmButtonText: '强制停止'
    })

    expect(messageBoxMock).toHaveBeenCalledTimes(1)
    const opts = messageBoxMock.mock.calls[0][0]
    expect(opts.title).toBe('强制停止')
    expect(opts.confirmButtonText).toBe('强制停止')
    expect(opts.type).toBe('warning')
    expect(opts.showCancelButton).toBe(true)
    // message 是内联组件 VNode (radio + 警告条响应式渲染)
    expect(opts.message).toBeTruthy()
  })

  it('缺省确认按钮文案为「停止」', async () => {
    messageBoxMock.mockResolvedValueOnce('confirm')

    await confirmStopWithObserve({ title: '停止服务', message: 'x' })

    expect(messageBoxMock.mock.calls[0][0].confirmButtonText).toBe('停止')
  })

  it('取消 → confirmed=false, 不发起停止', async () => {
    messageBoxMock.mockRejectedValueOnce('cancel')

    const r = await confirmStopWithObserve({ title: '停止服务', message: 'x' })

    expect(r.confirmed).toBe(false)
  })
})
