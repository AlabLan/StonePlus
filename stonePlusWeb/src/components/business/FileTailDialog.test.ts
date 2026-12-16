import { beforeEach, describe, expect, it, vi } from 'vitest'
import { flushPromises, mount, type VueWrapper } from '@vue/test-utils'
import ElementPlus from 'element-plus'
import { AppError } from '@/utils/errors'
import FileTailDialog from './FileTailDialog.vue'

/**
 * FileTailDialog — 末尾快照 (PROPOSAL_FILE_TAIL §9.8, 融合版一期).
 *
 * 锁三件事:
 * 1. 打开即按 path 拉取快照, elevated 原样传递 (与后端 30_125 兜底同一语义);
 * 2. 只读 + 自动滚底 + 状态条提示 (truncated / partialLine);
 * 3. 刷新是唯一的数据更新入口 — 没有轮询, 一次点击一次请求.
 */

const mTail = vi.fn()

vi.mock('@/api/file', () => ({
  tailFile: (...a: unknown[]) => mTail(...a)
}))

const BASE = { hostId: 'h1', accountId: 'a1', scope: 'HOST' as const }

const TAIL = {
  kind: 'TEXT',
  encoding: 'utf-8',
  size: 1048576,
  offset: 1040000,
  cursor: 1048570,
  content: '2026-10-27 10:00:00 ERROR boom\n2026-10-27 10:00:01 INFO ok\n',
  truncated: true,
  partialLine: true,
  reset: false
}

/**
 * 挂载对话框。注意: modelValue 的 watch 不是 immediate — 直接以 true 挂载
 * 不会触发加载, 必须先 false 再 setProps(true) 模拟真实打开路径。
 * 两次 flush 只保证 meta/状态条就绪; CodeMirror 构建在负载下可能更慢,
 * 需要断言内容的测试必须再走 waitCmReady(), 不赌时序。
 */
async function mountDialog(props: Record<string, unknown> = {}): Promise<VueWrapper> {
  const wrapper = mount(FileTailDialog, {
    props: { modelValue: false, base: BASE, path: '/var/log/app.log', ...props },
    global: { plugins: [ElementPlus] },
    attachTo: document.body
  })
  await wrapper.setProps({ modelValue: true })
  // 两次 flush: el-dialog 内容 + 动态 import 的语言包 各要一个回合
  await flushPromises()
  await flushPromises()
  return wrapper
}

/** 等 CodeMirror 真正挂上 — 轮询而非数 flush 次数 (并行跑时两次 flush 会不够) */
async function waitCmReady(): Promise<void> {
  await vi.waitFor(() => {
    expect(document.querySelector('.tail-cm .cm-content')).toBeTruthy()
  })
}

function bodyText(): string {
  return document.body.textContent ?? ''
}

function findButton(text: string): HTMLButtonElement | undefined {
  return [...document.querySelectorAll<HTMLButtonElement>('button')]
    .find((b) => b.textContent?.includes(text))
}

describe('FileTailDialog — 末尾快照 (一期: 快照 + 手动刷新)', () => {
  beforeEach(() => {
    vi.resetAllMocks()
    document.body.innerHTML = ''
    mTail.mockResolvedValue(TAIL)
  })

  it('打开即拉取, 请求携带 scope 参数并渲染内容', async () => {
    await mountDialog()

    expect(mTail).toHaveBeenCalledTimes(1)
    expect(mTail.mock.calls[0][0]).toMatchObject({
      hostId: 'h1',
      accountId: 'a1',
      scope: 'HOST',
      path: '/var/log/app.log'
    })
    await waitCmReady()
    const content = document.querySelector('.tail-cm .cm-content')
    expect(content?.textContent).toContain('ERROR boom')
    // 只读: 编辑器不可输入 (teleport 到 body, 走 document 查询)
    expect(content?.getAttribute('contenteditable')).toBe('false')
  })

  it('打开时 path 与 visible 同帧变化也只发一次请求 (watcher 合并防双发)', async () => {
    // 面板 openTail 的真实时序: tailPath / tailVisible 同一次同步赋值,
    // 拆成两个 watcher 时两个回调各 load 一次 → 每次打开双发
    const wrapper = mount(FileTailDialog, {
      props: { modelValue: false, base: BASE, path: null },
      global: { plugins: [ElementPlus] },
      attachTo: document.body
    })
    await wrapper.setProps({ modelValue: true, path: '/var/log/app.log' })
    await flushPromises()

    expect(mTail).toHaveBeenCalledTimes(1)
  })

  it('截断与半行提示出现在状态条', async () => {
    await mountDialog()

    const meta = document.querySelector('.tail-meta')?.textContent ?? ''
    expect(meta).toContain('显示末尾约')
    expect(meta).toContain('最后一行还没写完')
    expect(meta).toContain('只读快照 · 手动刷新')
  })

  it('elevated=true 请求带标记且显示高权限横幅', async () => {
    await mountDialog({ elevated: true })

    expect(mTail.mock.calls[0][0]).toMatchObject({ elevated: true })
    expect(bodyText()).toContain('sudo tail')
  })

  it('刷新按钮重新拉取 — 一次点击一次请求, 无轮询', async () => {
    await mountDialog()
    expect(mTail).toHaveBeenCalledTimes(1)

    const refresh = findButton('刷新')
    expect(refresh).toBeTruthy()
    refresh!.click()
    await flushPromises()

    expect(mTail).toHaveBeenCalledTimes(2)
    expect(mTail.mock.calls[1][0]).toMatchObject({ path: '/var/log/app.log' })
  })

  it('二进制被拒 (30_116) → 内联错误 + 下载出路, 不关对话框', async () => {
    mTail.mockRejectedValue(new AppError('这是二进制文件, 无法按文本查看', 30116, 200))

    await mountDialog()

    expect(bodyText()).toContain('二进制文件')
    expect(findButton('下载到本地处理')).toBeTruthy()
    expect(bodyText()).not.toContain('ERROR boom')
  })

  it('非业务码错误 → 交全局处理器并关闭对话框', async () => {
    mTail.mockRejectedValue(new AppError('SSH 连接失败', 30100, 200))

    const wrapper = await mountDialog()

    // 组件 emit update:modelValue=false 交给父组件收起
    expect(wrapper.emitted('update:modelValue')?.at(-1)).toEqual([false])
  })
})
