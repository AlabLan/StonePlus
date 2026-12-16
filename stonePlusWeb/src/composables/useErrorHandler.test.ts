import { describe, expect, it, vi } from 'vitest'
import { ElMessage } from 'element-plus'
import { useErrorHandler } from './useErrorHandler'
import { AppError } from '@/utils/errors'

// ElMessage.error / success 返回 MessageHandler (可 close); 测试只关心是否被调用,
// 不关心返回值, 用 as never 简化 mock.
const mockMessage = () => vi.fn().mockImplementation((() => undefined) as never)

describe('useErrorHandler', () => {
  it('AppError 默认 → ElMessage.error 弹一次, 返回 null', () => {
    const spy = mockMessage()
    vi.spyOn(ElMessage, 'error').mockImplementation(spy)
    const { handle } = useErrorHandler()
    const result = handle(new AppError('boom', 30012))
    expect(result).toBeNull()
    expect(spy).toHaveBeenCalledTimes(1)
    expect(spy).toHaveBeenCalledWith('账号类型必填')
  })

  it('普通 Error → 走 message 文案, 弹 toast', () => {
    const spy = mockMessage()
    vi.spyOn(ElMessage, 'error').mockImplementation(spy)
    const { handle } = useErrorHandler()
    handle(new Error('网络断了'))
    expect(spy).toHaveBeenCalledWith('网络断了')
  })

  it('silent: true → 不弹 toast, 返回消息字符串供调用方展示', () => {
    const spy = mockMessage()
    vi.spyOn(ElMessage, 'error').mockImplementation(spy)
    const { handle } = useErrorHandler()
    const result = handle(new AppError('boom', 10002), { silent: true })
    expect(spy).not.toHaveBeenCalled()
    // 10002 开 preferMessage (后端 message 自带语义: 会话过期 vs 登录失败): 后端 message 做第一行,
    // dynamicHint 对非"密码"类消息补引导语 (见 errorMessage.ts 注释)
    expect(result).toBe('boom\n请刷新页面重新登录')
  })

  it('silentCodes 命中已知码 → 不弹 toast, 返回消息', () => {
    const spy = mockMessage()
    vi.spyOn(ElMessage, 'error').mockImplementation(spy)
    const { handle } = useErrorHandler({ silentCodes: [30012] })
    const result = handle(new AppError('boom', 30012))
    expect(spy).not.toHaveBeenCalled()
    expect(result).toBe('账号类型必填')
  })

  it('silentCodes 未命中 → 弹 toast', () => {
    const spy = mockMessage()
    vi.spyOn(ElMessage, 'error').mockImplementation(spy)
    const { handle } = useErrorHandler({ silentCodes: [30012] })
    handle(new AppError('boom', 30011))
    expect(spy).toHaveBeenCalledTimes(1)
  })

  it('字符串 "cancel" → 不弹 toast, 返回 null (用户取消)', () => {
    const spy = mockMessage()
    vi.spyOn(ElMessage, 'error').mockImplementation(spy)
    const { handle } = useErrorHandler()
    expect(handle('cancel')).toBeNull()
    expect(handle('close')).toBeNull()
    expect(spy).not.toHaveBeenCalled()
  })

  it('options.silent:false 覆盖 defaults.silent:true → 不再静默, 弹 toast', () => {
    const spy = mockMessage()
    vi.spyOn(ElMessage, 'error').mockImplementation(spy)
    const { handle } = useErrorHandler({ silent: true })
    handle(new AppError('boom', 10002), { silent: false })
    expect(spy).toHaveBeenCalledTimes(1)
  })

  it('options.silentCodes 完全替换 defaults.silentCodes (不合并)', () => {
    const spy = mockMessage()
    vi.spyOn(ElMessage, 'error').mockImplementation(spy)
    const { handle } = useErrorHandler({ silentCodes: [30012] })
    // options.silentCodes=[10003] 替换 defaults.silentCodes=[30012]
    // 30012 不在新列表 → 弹 toast
    handle(new AppError('boom', 30012), { silentCodes: [10003] })
    expect(spy).toHaveBeenCalledTimes(1)
  })

  it('显式 fallback 覆盖默认', () => {
    const spy = mockMessage()
    vi.spyOn(ElMessage, 'error').mockImplementation(spy)
    const { handle } = useErrorHandler({ fallback: '操作失败请重试' })
    handle(null)
    expect(spy).toHaveBeenCalledWith('操作失败请重试')
  })

  it('未知 Error 对象 (无 message) → fallback', () => {
    const spy = mockMessage()
    vi.spyOn(ElMessage, 'error').mockImplementation(spy)
    const { handle } = useErrorHandler()
    handle({ weird: 'object' })
    expect(spy).toHaveBeenCalledTimes(1)
    const msg = spy.mock.calls[0]![0] as string
    expect(msg).toBeTruthy()
  })
})