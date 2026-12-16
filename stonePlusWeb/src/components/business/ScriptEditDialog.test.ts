import { beforeEach, describe, expect, it, vi } from 'vitest'
import { flushPromises, mount, type VueWrapper } from '@vue/test-utils'
import ElementPlus from 'element-plus'
import ScriptEditDialog from './ScriptEditDialog.vue'

// wasm 加载由 dev/build 管线负责; 单测只验证组件逻辑
const mFormat = vi.fn()
vi.mock('@wasm-fmt/shfmt/vite', () => ({
  default: vi.fn().mockResolvedValue(undefined),
  format: (...args: unknown[]) => mFormat(...args)
}))

async function mountDialog(): Promise<VueWrapper> {
  const wrapper = mount(ScriptEditDialog, {
    props: { visible: false, title: '编辑启动命令', modelValue: 'echo a\necho b' },
    global: { plugins: [ElementPlus] },
    attachTo: document.body
  })
  // 真实场景由用户点击打开 (visible false → true), watch 才同步 modelValue
  await wrapper.setProps({ visible: true })
  await flushPromises()
  return wrapper
}

/** el-dialog teleport 到 body, 内容从 document 查询 */
function dialogTextarea(): HTMLTextAreaElement {
  const el = document.querySelector('.el-dialog textarea')
  if (!el) throw new Error('dialog textarea not found')
  return el as HTMLTextAreaElement
}

function formatButton(): HTMLButtonElement {
  const el = document.querySelector('.script-edit__toolbar button')
  if (!el) throw new Error('format button not found')
  return el as HTMLButtonElement
}

async function clickFormat() {
  formatButton().click()
  await flushPromises()
}

describe('ScriptEditDialog — 脚本编辑对话框', () => {
  beforeEach(() => {
    vi.clearAllMocks()
    mFormat.mockReturnValue('echo a\necho b')
    document.body.innerHTML = ''
  })

  it('打开时同步 modelValue 到草稿', async () => {
    await mountDialog()
    expect(dialogTextarea().value).toBe('echo a\necho b')
  })

  it('点格式化: 调用 shfmt 并更新草稿', async () => {
    mFormat.mockReturnValue('echo a\n  echo b')
    await mountDialog()
    await clickFormat()
    expect(mFormat).toHaveBeenCalled()
    expect(dialogTextarea().value).toBe('echo a\n  echo b')
  })

  it('格式化失败: 保留原内容', async () => {
    mFormat.mockImplementation(() => {
      throw new Error('syntax')
    })
    await mountDialog()
    await clickFormat()
    expect(dialogTextarea().value).toBe('echo a\necho b')
  })

  it('确定: 写回 modelValue 并关闭', async () => {
    const wrapper = await mountDialog()
    const primary = document.querySelector('.el-dialog__footer .el-button--primary') as HTMLButtonElement
    primary.click()
    await flushPromises()
    const emitted = wrapper.emitted('update:modelValue')
    expect(emitted).toBeTruthy()
    expect(emitted?.[0]).toEqual(['echo a\necho b'])
    expect(wrapper.emitted('update:visible')?.[0]).toEqual([false])
  })
})
