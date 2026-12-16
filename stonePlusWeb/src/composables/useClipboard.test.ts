import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'
import { ElMessage } from 'element-plus'
import { copyTextSilently } from './useClipboard'

// 静默契约: copyTextSilently 全程不得调用 ElMessage (选中即复制高频触发, 弹提示会刷屏)
vi.mock('element-plus', () => ({
  ElMessage: { success: vi.fn(), warning: vi.fn(), error: vi.fn() }
}))

describe('copyTextSilently — 静默写剪贴板 (终端选中即复制用)', () => {
  beforeEach(() => {
    vi.mocked(ElMessage.success).mockClear()
    vi.mocked(ElMessage.warning).mockClear()
    vi.mocked(ElMessage.error).mockClear()
  })

  afterEach(() => {
    vi.unstubAllGlobals()
    vi.restoreAllMocks()
    delete (document as unknown as { execCommand?: unknown }).execCommand
  })

  it('navigator.clipboard.writeText 成功 → true, 不弹任何提示', async () => {
    const writeText = vi.fn().mockResolvedValue(undefined)
    vi.stubGlobal('navigator', { clipboard: { writeText } })
    await expect(copyTextSilently('hello')).resolves.toBe(true)
    expect(writeText).toHaveBeenCalledWith('hello')
    expect(ElMessage.success).not.toHaveBeenCalled()
    expect(ElMessage.warning).not.toHaveBeenCalled()
    expect(ElMessage.error).not.toHaveBeenCalled()
  })

  it('空内容 → false 且不发起写入', async () => {
    const writeText = vi.fn()
    vi.stubGlobal('navigator', { clipboard: { writeText } })
    await expect(copyTextSilently('')).resolves.toBe(false)
    await expect(copyTextSilently(null)).resolves.toBe(false)
    expect(writeText).not.toHaveBeenCalled()
  })

  it('writeText 被拒 (HTTP / 无权限) → 降级 execCommand 成功 → true', async () => {
    vi.stubGlobal('navigator', {
      clipboard: { writeText: vi.fn().mockRejectedValue(new Error('denied')) }
    })
    document.execCommand = vi.fn(() => true)
    await expect(copyTextSilently('x')).resolves.toBe(true)
  })

  it('降级 execCommand 路径复制后焦点还原到原元素 — 不抢走 xterm helper textarea 键盘焦点', async () => {
    // HTTP 环境 (无 clipboard API) 选中即复制必走 execCommand 降级: 临时 textarea
    // ta.select() 会抢焦点, 复制完若不还原, 焦点落 body → 终端词粘上了键盘却没反应
    vi.stubGlobal('navigator', {
      clipboard: { writeText: vi.fn().mockRejectedValue(new Error('denied')) }
    })
    document.execCommand = vi.fn(() => true)
    const prev = document.createElement('textarea')
    document.body.appendChild(prev)
    prev.focus()
    try {
      expect(document.activeElement).toBe(prev)
      await expect(copyTextSilently('x')).resolves.toBe(true)
      expect(document.activeElement).toBe(prev)
    } finally {
      prev.remove()
    }
  })

  it('两条路都失败 → false, 不抛异常也不弹提示', async () => {
    vi.stubGlobal('navigator', {
      clipboard: { writeText: vi.fn().mockRejectedValue(new Error('denied')) }
    })
    document.execCommand = vi.fn(() => {
      throw new Error('unsupported')
    })
    await expect(copyTextSilently('x')).resolves.toBe(false)
    expect(ElMessage.error).not.toHaveBeenCalled()
  })
})
