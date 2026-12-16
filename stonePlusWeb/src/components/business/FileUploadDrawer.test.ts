import { beforeEach, describe, expect, it, vi } from 'vitest'
import { flushPromises, mount, type VueWrapper } from '@vue/test-utils'
import ElementPlus, { ElUpload } from 'element-plus'
import { createPinia } from 'pinia'
import FileUploadDrawer from './FileUploadDrawer.vue'

/**
 * FileUploadDrawer 同名预检分流 (V13.3).
 *
 * 锁定的是**状态机**而不是样式: 预检有没有同名, 决定 uploadFile 到底发不发、
 * 以及带的 overwrite 是 true 还是 false. 这几条一旦反转就是"静默覆盖生产文件"级别的事故.
 */

const mPrecheck = vi.fn()
const mUpload = vi.fn()

vi.mock('@/api/file', () => ({
  precheckUpload: (...args: unknown[]) => mPrecheck(...args),
  uploadFile: (...args: unknown[]) => mUpload(...args)
}))

const BASE = { hostId: 'h1', accountId: 'a1', scope: 'HOST' as const }

function hit(name: string, extra: Partial<Record<string, unknown>> = {}) {
  return { name, exists: true, directory: false, size: 10, modifyTime: null, ...extra }
}

function miss(name: string) {
  return { name, exists: false, directory: false, size: null, modifyTime: null }
}

async function mountDrawer(): Promise<VueWrapper> {
  const wrapper = mount(FileUploadDrawer, {
    props: { modelValue: true, base: BASE, targetDir: '/data' },
    global: { plugins: [ElementPlus, createPinia()] },
    attachTo: document.body
  })
  await flushPromises()
  return wrapper
}

/** el-upload 的 on-change 是我们注入的函数, 直接调它比模拟真实拖拽稳定 */
async function addFiles(wrapper: VueWrapper, ...names: string[]) {
  const onChange = wrapper.findComponent(ElUpload).props('onChange') as (f: { raw: File }) => void
  for (const n of names) onChange({ raw: new File(['x'], n) })
  // 预检有 120ms 聚合窗口 (把 multiple 的 N 次 on-change 合并成一次请求)
  await new Promise((r) => setTimeout(r, 150))
  await flushPromises()
}

function dialogButton(text: string): HTMLButtonElement {
  const all = [...document.querySelectorAll<HTMLButtonElement>('.el-dialog button')]
  const hit = all.find((b) => b.textContent?.includes(text))
  if (!hit) throw new Error(`dialog button not found: ${text}`)
  return hit
}

async function click(el: HTMLButtonElement) {
  el.click()
  await flushPromises()
}

describe('FileUploadDrawer — 上传前同名预检', () => {
  beforeEach(() => {
    vi.clearAllMocks()
    document.body.innerHTML = ''
    mUpload.mockResolvedValue({ name: 'a.txt', path: '/data/a.txt', size: 1, md5: null })
  })

  it('无同名: 聚合成一次预检后直接上传, overwrite=false', async () => {
    mPrecheck.mockResolvedValue({ targetDir: '/data', items: [miss('a.txt'), miss('b.txt')] })
    const wrapper = await mountDrawer()

    await addFiles(wrapper, 'a.txt', 'b.txt')

    // 两个文件只问一次远端 — debounce 合并生效
    expect(mPrecheck).toHaveBeenCalledTimes(1)
    expect(mPrecheck.mock.calls[0][1]).toEqual(['a.txt', 'b.txt'])
    // 最多 3 并发, 两个都该发出去
    expect(mUpload).toHaveBeenCalledTimes(2)
    expect(mUpload.mock.calls.every((c) => c[0].overwrite === false)).toBe(true)
  })

  it('有同名: 弹冲突窗且一个字节都不传', async () => {
    mPrecheck.mockResolvedValue({ targetDir: '/data', items: [hit('a.txt')] })
    const wrapper = await mountDrawer()

    await addFiles(wrapper, 'a.txt')

    expect(mUpload).not.toHaveBeenCalled()
    expect(document.querySelector('.conflict-table')).not.toBeNull()
  })

  it('预检失败: 降级为直接上传 (预检是优化不是门槛)', async () => {
    mPrecheck.mockRejectedValue(new Error('precheck timeout'))
    const wrapper = await mountDrawer()

    await addFiles(wrapper, 'a.txt')

    expect(mUpload).toHaveBeenCalledTimes(1)
    expect(mUpload.mock.calls[0][0].overwrite).toBe(false)
  })

  it('选跳过: 不上传该文件, 行内给出跳过原因', async () => {
    mPrecheck.mockResolvedValue({ targetDir: '/data', items: [hit('a.txt')] })
    const wrapper = await mountDrawer()
    await addFiles(wrapper, 'a.txt')

    // 默认全部跳过 — 覆盖必须是用户的显式动作
    await click(dialogButton('确定并开始上传'))

    expect(mUpload).not.toHaveBeenCalled()
    expect(wrapper.text()).toContain('同名已存在, 选择跳过')
  })

  it('选覆盖: 上传时带 overwrite=true', async () => {
    mPrecheck.mockResolvedValue({ targetDir: '/data', items: [hit('a.txt')] })
    const wrapper = await mountDrawer()
    await addFiles(wrapper, 'a.txt')

    await click(dialogButton('全部覆盖'))
    await click(dialogButton('确定并开始上传'))

    expect(mUpload).toHaveBeenCalledTimes(1)
    expect(mUpload.mock.calls[0][0].overwrite).toBe(true)
  })

  it('取消本次上传: 非同名文件也一并不传', async () => {
    mPrecheck.mockResolvedValue({ targetDir: '/data', items: [hit('a.txt'), miss('b.txt')] })
    const wrapper = await mountDrawer()
    await addFiles(wrapper, 'a.txt', 'b.txt')

    await click(dialogButton('取消本次上传'))

    expect(mUpload).not.toHaveBeenCalled()
    expect(wrapper.text()).toContain('已取消本次上传')
  })

  it('同名项是目录: 禁用覆盖, 只能跳过', async () => {
    mPrecheck.mockResolvedValue({
      targetDir: '/data',
      items: [hit('logs', { directory: true, size: null })]
    })
    const wrapper = await mountDrawer()
    await addFiles(wrapper, 'logs')

    await click(dialogButton('全部覆盖'))
    await click(dialogButton('确定并开始上传'))

    // 「全部覆盖」不能把一个无法覆盖的目录变成覆盖
    expect(mUpload).not.toHaveBeenCalled()
    expect(wrapper.text()).toContain('同名已存在, 选择跳过')
  })
})
