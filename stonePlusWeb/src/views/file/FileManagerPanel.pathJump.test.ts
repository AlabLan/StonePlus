import { beforeEach, describe, expect, it, vi } from 'vitest'
import { flushPromises, mount, type VueWrapper } from '@vue/test-utils'
import ElementPlus, { ElMessage } from 'element-plus'
import { createPinia } from 'pinia'
import { AppError } from '@/utils/errors'
import FileManagerPanel from './FileManagerPanel.vue'

/**
 * 地址栏跳转 + 失败态列表清理 (2026-11-28).
 *
 * 锁三件事:
 * 1. 地址栏输入绝对路径回车 → listFiles 以该路径发起 — 跳转必须收口在 navigate(),
 *    高权限会话"跳出子树自动退出"的语义一并锁住;
 * 2. 相对路径在客户端被拦 (不发请求), 尾部多余斜杠被剥掉;
 * 3. 列表加载失败 (任何错误码) 旧行必须清掉 — currentPath 已指向新目录,
 *    留着旧行会让"路径与内容"对不上; 面包屑兜底 + 上级按钮在失败态仍可导航。
 *
 * 不锁样式与错误文案细节 (那些归 useErrorHandler / errorMessage 映射)。
 */

const mGetScope = vi.fn()
const mList = vi.fn()
const mPreview = vi.fn()
const mTail = vi.fn()
const mGetAccount = vi.fn()

vi.mock('@/api/file', () => ({
  getFileScope: (...a: unknown[]) => mGetScope(...a),
  listFiles: (...a: unknown[]) => mList(...a),
  previewFile: (...a: unknown[]) => mPreview(...a),
  tailFile: (...a: unknown[]) => mTail(...a),
  saveFileContent: vi.fn(),
  getDownloadTicket: vi.fn(),
  triggerTicketDownload: vi.fn(),
  mkdirFile: vi.fn(),
  renameFile: vi.fn(),
  chmodFile: vi.fn(),
  copyFile: vi.fn(),
  moveFile: vi.fn(),
  precheckUpload: vi.fn(),
  uploadFile: vi.fn(),
  previewFileDelete: vi.fn(),
  deleteFile: vi.fn()
}))

vi.mock('@/api/account', () => ({
  getAccount: (...a: unknown[]) => mGetAccount(...a)
}))

vi.mock('vue-router', () => ({
  useRouter: () => ({ push: vi.fn() })
}))

const SCOPE = { root: '/home/ops', allowEscape: true, kind: 'HOST', homeUnresolved: false }

const FILE_ENTRY = {
  name: 'app.log',
  path: '/home/ops/app.log',
  directory: false,
  symbolicLink: false,
  size: 10,
  permissions: '-rw-r--r--',
  permissionsRaw: 420,
  owner: 'ops',
  group: 'ops',
  modifyTime: '2026-11-28T00:00:00Z',
  readable: true,
  writable: true
}

const DIR_ENTRY = {
  name: 'protected',
  path: '/home/ops/protected',
  directory: true,
  symbolicLink: false,
  size: 4096,
  permissions: 'drwx------',
  permissionsRaw: 448,
  owner: 'root',
  group: 'root',
  modifyTime: '2026-11-28T00:00:00Z',
  readable: false,
  writable: false
}

/** 高权限子树内的一个文件 (锁"会话内跳转后 elevated 复位"用) */
const PROTECTED_LIST_ENTRY = {
  ...FILE_ENTRY,
  name: 'secrets.conf',
  path: '/home/ops/protected/secrets.conf'
}

function listAt(path: string, entries: unknown[] = [FILE_ENTRY]) {
  const segs = path.split('/').filter(Boolean)
  return {
    root: path,
    allowEscape: true,
    breadcrumbs: ['/', ...segs.map((_, i) => '/' + segs.slice(0, i + 1).join('/'))],
    entries,
    totalCount: entries.length,
    truncated: false,
    estimatedTotal: entries.length
  }
}

const LIST = listAt('/home/ops', [FILE_ENTRY, DIR_ENTRY])
const PROTECTED_LIST = listAt('/home/ops/protected', [PROTECTED_LIST_ENTRY])

async function mountPanel(): Promise<VueWrapper> {
  mGetAccount.mockResolvedValue({ accountType: 'SUDO_PASS' })
  const wrapper = mount(FileManagerPanel, {
    props: { hostId: 'h1', accountId: 'a1', scope: 'HOST' as const },
    global: { plugins: [ElementPlus, createPinia()] },
    attachTo: document.body
  })
  await flushPromises()
  return wrapper
}

/** 地址栏输入 + 回车 (keydown 事件落在 el-input 透传的内层 input 上) */
async function jumpViaAddressBar(wrapper: VueWrapper, path: string): Promise<void> {
  const input = wrapper.find('.fm-toolbar__path input')
  await input.setValue(path)
  await input.trigger('keydown.enter')
  await flushPromises()
}

function addressInputValue(wrapper: VueWrapper): string {
  return (wrapper.find('.fm-toolbar__path input').element as HTMLInputElement).value
}

describe('FileManagerPanel — 地址栏跳转', () => {
  beforeEach(() => {
    vi.resetAllMocks()
    document.body.innerHTML = ''
    mGetScope.mockResolvedValue(SCOPE)
    mList.mockResolvedValue(LIST)
  })

  it('输入绝对路径回车 → listFiles 以该路径发起, 输入框回显新位置', async () => {
    const wrapper = await mountPanel()
    mList.mockClear()

    await jumpViaAddressBar(wrapper, '/var/log/app')

    expect(mList.mock.calls.at(-1)?.[0]).toMatchObject({
      hostId: 'h1',
      accountId: 'a1',
      scope: 'HOST',
      path: '/var/log/app',
      elevated: false
    })
    expect(addressInputValue(wrapper)).toBe('/var/log/app')
  })

  it('相对路径 → 客户端拦截警告, 不发请求; 空输入不动作', async () => {
    const wrapper = await mountPanel()
    mList.mockClear()
    const warn = vi.spyOn(ElMessage, 'warning')

    await jumpViaAddressBar(wrapper, 'logs')
    expect(warn).toHaveBeenCalled()
    expect(mList).not.toHaveBeenCalled()

    // 空输入: 静默不动作
    await jumpViaAddressBar(wrapper, '')
    expect(mList).not.toHaveBeenCalled()
  })

  it('尾部多余斜杠剥掉后再提交, 输入框同步为规范形态', async () => {
    const wrapper = await mountPanel()
    mList.mockClear()

    await jumpViaAddressBar(wrapper, '/var/log///')

    expect(mList.mock.calls.at(-1)?.[0]).toMatchObject({ path: '/var/log' })
    expect(addressInputValue(wrapper)).toBe('/var/log')
  })

  it('跳转撞不存在 (30_110) → 旧行清空, 面包屑兜底 + 上级仍可用', async () => {
    const wrapper = await mountPanel()
    expect(wrapper.findAll('.el-table__row').length).toBeGreaterThan(0)

    mList.mockRejectedValueOnce(
      new AppError('账号 ops 无法访问 /nope（远端返回：No such file, SFTP 错误 2）', 30110, 200)
    )
    await jumpViaAddressBar(wrapper, '/nope')

    // currentPath 已指向新目录, 旧行残留 = "路径与内容"对不上 — 必须清掉
    expect(wrapper.findAll('.el-table__row').length).toBe(0)
    // 失败态仍可导航: 面包屑从 currentPath 兜底拼接, 上级按钮不置灰
    const crumbs = wrapper.find('.fm-toolbar__crumbs')
    expect(crumbs.exists()).toBe(true)
    expect(crumbs.text()).toContain('nope')
    const upBtn = [...wrapper.findAll('button')].find((b) => b.text().includes('上级'))
    expect(upBtn).toBeDefined()
    expect(upBtn!.attributes('disabled')).toBeUndefined()
  })

  it('高权限会话内跳到子树外 → 自动退出会话, 以登录身份列目录', async () => {
    const wrapper = await mountPanel()

    // 撞墙反应式入口进入高权限会话 (mList 默认实现随后接管)
    mList.mockImplementationOnce(() =>
      Promise.reject(new AppError('账号 ops 无法遍历 /home/ops/protected（远端返回：权限不足, SFTP 错误 3）', 30111, 200))
    )
    await wrapper.findAll('.fm-name__link')[1].trigger('click')
    await flushPromises()
    await wrapper.find('.fm-alert button').trigger('click')
    await flushPromises()
    expect(wrapper.text()).toContain('正在以 root 身份浏览 /home/ops/protected')

    // 地址栏跳回主目录 (子树外) → 会话退出, 请求不带 elevated
    await jumpViaAddressBar(wrapper, '/home/ops')

    expect(mList.mock.calls.at(-1)?.[0]).toMatchObject({ path: '/home/ops', elevated: false })
    expect(wrapper.text()).not.toContain('正在以 root 身份浏览')
  })

  it('高权限会话内跳到子树内 → 会话保持, 请求带 elevated=true', async () => {
    const wrapper = await mountPanel()

    mList.mockImplementationOnce(() =>
      Promise.reject(new AppError('账号 ops 无法遍历 /home/ops/protected（远端返回：权限不足, SFTP 错误 3）', 30111, 200))
    )
    await wrapper.findAll('.fm-name__link')[1].trigger('click')
    await flushPromises()
    await wrapper.find('.fm-alert button').trigger('click')
    await flushPromises()

    // 地址栏跳到子树内的另一层 — 不退出会话
    mList.mockResolvedValue(PROTECTED_LIST)
    await jumpViaAddressBar(wrapper, '/home/ops/protected/logs')

    expect(mList.mock.calls.at(-1)?.[0]).toMatchObject({
      path: '/home/ops/protected/logs',
      elevated: true
    })
    expect(wrapper.text()).toContain('正在以 root 身份浏览 /home/ops/protected')
  })
})
