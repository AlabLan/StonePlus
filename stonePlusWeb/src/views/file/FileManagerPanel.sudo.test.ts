import { beforeEach, describe, expect, it, vi } from 'vitest'
import { flushPromises, mount, type VueWrapper } from '@vue/test-utils'
import ElementPlus from 'element-plus'
import { createPinia } from 'pinia'
import { AppError } from '@/utils/errors'
import FileManagerPanel from './FileManagerPanel.vue'

/**
 * FileManagerPanel 的 sudo 高权限接线 (V13.5.1 — 面板级开关已移除).
 *
 * 锁定四件事 (都是"点错了就会以 root 身份动别人文件"级别的接线):
 * 1. 入口置灰只看账号类型 (NORMAL 一律不可用) — 与后端 30_125 同口径;
 * 2. 「高权限预览 / 编辑 / 浏览」三个入口真的把 elevated 传下去;
 * 3. 高权限浏览会话绑定子树: 30_111 撞墙 → 就地提示条一键进入;
 *    子树内点文件名自动提权;
 * 4. 会话横幅常驻且可手动退出。
 *
 * 不锁样式, 只锁"哪个请求带了 elevated"。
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

/** 主目录下的一个 root 所有、登录账号无读写的文件 (行序: 文件在前) */
const FILE_ENTRY = {
  name: 'sshd_config',
  path: '/home/ops/sshd_config',
  directory: false,
  symbolicLink: false,
  size: 10,
  permissions: '-rw-------',
  permissionsRaw: 384,
  owner: 'root',
  group: 'root',
  modifyTime: '2026-09-16T00:00:00Z',
  readable: false,
  writable: false
}

/** 主目录下登录账号进不去的目录 (行序: 目录第二) */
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
  modifyTime: '2026-09-16T00:00:00Z',
  readable: false,
  writable: false
}

/** 高权限子树内的文件 — 路径必须真在子树里, 否则"子树内点名字自动提权"锁不住 */
const PROTECTED_FILE = {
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
const PROTECTED_LIST = listAt('/home/ops/protected', [PROTECTED_FILE])

const PREVIEW = {
  kind: 'TEXT',
  encoding: 'utf-8',
  lineEnding: 'LF',
  size: 10,
  md5: 'abc123abc123abc123abc123abc12345',
  content: 'Port 22\n',
  truncated: false
}

const TAIL = {
  kind: 'TEXT',
  encoding: 'utf-8',
  size: 10,
  offset: 0,
  cursor: 10,
  content: 'Port 22\n',
  truncated: false,
  partialLine: false,
  reset: false
}

async function mountPanel(accountType = 'SUDO_PASS'): Promise<VueWrapper> {
  mGetAccount.mockResolvedValue({ accountType })
  const wrapper = mount(FileManagerPanel, {
    props: { hostId: 'h1', accountId: 'a1', scope: 'HOST' as const },
    global: { plugins: [ElementPlus, createPinia()] },
    attachTo: document.body
  })
  await flushPromises()
  return wrapper
}

/** 打开第 index 行的「更多」菜单 (el-dropdown 的菜单 teleport 到 body) */
async function openRowMenu(wrapper: VueWrapper, index = 0): Promise<void> {
  const root = wrapper.findAll('.fm-actions .el-dropdown')[index]
  if (!root) throw new Error(`第 ${index} 行的更多菜单不存在`)
  // 2026-10-28: 行内 dropdown 改 persistent=false 后, 菜单不再常驻 DOM,
  // 必须真正点开才能查到菜单项. 点击落在「更多」按钮上, 事件冒泡到
  // EP 的 trigger 包装元素 (点 .el-dropdown 根元素不会命中监听).
  const btn = root.find('button')
  if (!btn.exists()) throw new Error(`第 ${index} 行的更多按钮不存在`)
  await btn.trigger('click')
  await flushPromises()
  // persistent=false 后菜单是"打开时才挂载", teleport + transition 走一个
  // 宏任务才进 DOM — 纯 flushPromises(微任务) 时序上偶尔赶不上, 等一拍再查
  await new Promise((r) => setTimeout(r, 20))
  await flushPromises()
}

function menuItem(text: string): HTMLElement {
  const item = [...document.querySelectorAll<HTMLElement>('.el-dropdown-menu__item')]
    .find((el) => el.textContent?.includes(text))
  if (!item) throw new Error(`菜单项未找到: ${text}`)
  return item
}

describe('FileManagerPanel — sudo 高权限接线 (V13.5.1 无开关)', () => {
  beforeEach(() => {
    // reset 而非 clear: mockImplementationOnce 的排队实现不能泄漏到下一个用例
    vi.resetAllMocks()
    document.body.innerHTML = ''
    mGetScope.mockResolvedValue(SCOPE)
    mList.mockResolvedValue(LIST)
    mPreview.mockResolvedValue(PREVIEW)
    mTail.mockResolvedValue(TAIL)
  })

  /** 预览方式对话框的卡片按钮 (el-dialog teleport 到 body) */
  function previewCard(text: string): HTMLElement {
    const btn = [...document.querySelectorAll<HTMLElement>('.el-overlay button')]
      .find((b) => b.textContent?.includes(text))
    if (!btn) throw new Error(`预览方式卡片未找到: ${text}`)
    return btn
  }

  it('NORMAL 账号: 三个高权限菜单项都置灰, 且菜单内给出原因', async () => {
    const wrapper = await mountPanel('NORMAL')
    await flushPromises()

    await openRowMenu(wrapper, 0)
    expect(menuItem('高权限预览').classList.contains('is-disabled')).toBe(true)
    expect(menuItem('高权限编辑').classList.contains('is-disabled')).toBe(true)

    await openRowMenu(wrapper, 1)
    expect(menuItem('高权限浏览').classList.contains('is-disabled')).toBe(true)
    expect(document.body.textContent).toContain('无 sudo/root 权限')
  })

  it('工具栏不再有 sudo 总开关', async () => {
    await mountPanel('SUDO_PASS')
    expect(document.querySelector('.fm-toolbar__sudo')).toBeNull()
    expect(document.querySelector('.fm-sudo-label')).toBeNull()
  })

  it('SUDO 账号: 高权限编辑可用, 点击后请求带 elevated=true', async () => {
    const wrapper = await mountPanel('SUDO_PASS')
    await flushPromises()

    await openRowMenu(wrapper, 0)
    expect(menuItem('高权限编辑').classList.contains('is-disabled')).toBe(false)
    menuItem('高权限编辑').click()
    await flushPromises()

    // 不锁调用次数: FileEditorDialog 两个 watcher 首次打开会连发两次 preview (既有行为).
    // 这里锁的是"每一次都必须是提权请求".
    expect(mPreview).toHaveBeenCalled()
    for (const call of mPreview.mock.calls) {
      expect(call[0]).toMatchObject({
        path: '/home/ops/sshd_config',
        intent: 'edit',
        elevated: true
      })
    }
  })

  it('目录行「高权限浏览」: 以 elevated=true 拉取该目录, 横幅出现', async () => {
    const wrapper = await mountPanel('SUDO_PASS')
    await flushPromises()

    await openRowMenu(wrapper, 1)
    expect(menuItem('高权限浏览').classList.contains('is-disabled')).toBe(false)
    mList.mockResolvedValue(PROTECTED_LIST)
    menuItem('高权限浏览').click()
    await flushPromises()

    expect(mList.mock.calls.at(-1)?.[0]).toMatchObject({
      path: '/home/ops/protected',
      elevated: true
    })
    expect(wrapper.text()).toContain('正在以 root 身份浏览 /home/ops/protected')
  })

  it('撞墙反应式: 列表 30_111 → 就地提示条, 点按钮后以 elevated=true 重拉', async () => {
    const wrapper = await mountPanel('SUDO_PASS')
    await flushPromises()

    // 点目录名字进入 → 普通列表被 30_111 拒
    mList.mockImplementationOnce(() =>
      Promise.reject(new AppError('账号 appuser 无法遍历 /home/ops/protected（远端返回：权限不足, SFTP 错误 3）', 30111, 200))
    )
    await wrapper.findAll('.fm-name__link')[1].trigger('click')
    await flushPromises()

    expect(mList.mock.calls.at(-1)?.[0]).toMatchObject({ path: '/home/ops/protected', elevated: false })
    const alert = wrapper.find('.fm-alert')
    expect(alert.exists()).toBe(true)
    expect(alert.text()).toContain('以 sudo 高权限浏览')

    // 失败态必须仍可导航: 面包屑兜底显示 + 上级按钮可用
    expect(wrapper.find('.fm-toolbar__crumbs').exists()).toBe(true)
    const upBtn = [...wrapper.findAll('button')].find((b) => b.text().includes('上级'))
    expect(upBtn).toBeDefined()
    expect(upBtn!.attributes('disabled')).toBeUndefined()

    await alert.find('button').trigger('click')
    await flushPromises()

    expect(mList.mock.calls.at(-1)?.[0]).toMatchObject({
      path: '/home/ops/protected',
      elevated: true
    })
    // 会话横幅出现, 提示条消失
    expect(wrapper.text()).toContain('正在以 root 身份浏览')
    expect(wrapper.text()).not.toContain('没有进入')

    // 不想提权 → 点「上级」回到普通目录 (导航不依赖 sudo)
    const upBtn2 = [...wrapper.findAll('button')].find((b) => b.text().includes('上级'))
    await upBtn2!.trigger('click')
    await flushPromises()
    expect(mList.mock.calls.at(-1)?.[0]).toMatchObject({ path: '/home/ops', elevated: false })
  })

  it('会话内点文件名自动提权; 手动退出后回到登录账号身份', async () => {
    const wrapper = await mountPanel('SUDO_PASS')
    await flushPromises()

    // 通过菜单「高权限浏览」进入子树
    await openRowMenu(wrapper, 1)
    mList.mockResolvedValue(PROTECTED_LIST)
    menuItem('高权限浏览').click()
    await flushPromises()

    // 子树内点文件名 → 先弹预览方式对话框, 选「查看开头」→ 提权预览
    mPreview.mockClear()
    await wrapper.find('.fm-name__link').trigger('click')
    await flushPromises()
    expect(document.querySelector('.el-overlay')?.textContent).toContain('选择预览方式')
    previewCard('查看开头').click()
    await flushPromises()
    expect(mPreview.mock.calls.at(-1)?.[0]).toMatchObject({
      path: '/home/ops/protected/secrets.conf',
      elevated: true
    })

    // 退出 → 重拉不带 elevated, 横幅消失
    const exitBtn = [...wrapper.findAll('button')].find((b) => b.text().includes('退出高权限浏览'))
    expect(exitBtn).toBeDefined()
    await exitBtn!.trigger('click')
    await flushPromises()
    expect(mList.mock.calls.at(-1)?.[0]).toMatchObject({ elevated: false })
    expect(wrapper.text()).not.toContain('正在以 root 身份浏览')
  })

  it('预览入口: 选「查看末尾」→ tailFile, 不发 preview', async () => {
    // 「预览」项按 row.readable 置灰 — 本测试用可读文件 (FILE_ENTRY 的 readable=false)
    mList.mockResolvedValue(listAt('/home/ops', [{ ...FILE_ENTRY, readable: true }]))
    const wrapper = await mountPanel('SUDO_PASS')
    await flushPromises()

    // 「预览」→ 先弹选择框 (不直接发请求)
    await openRowMenu(wrapper, 0)
    menuItem('预览').click()
    await flushPromises()
    expect(document.querySelector('.el-overlay')?.textContent).toContain('选择预览方式')
    expect(mPreview).not.toHaveBeenCalled()
    expect(mTail).not.toHaveBeenCalled()

    // 选「查看末尾」→ tailFile (elevated=false: HOST 入口不在高权限子树)。
    // 次数已锁: FileTailDialog 两个 watcher 已合并 (2026-10-28),
    // 打开同帧只发一条 tailFile — FileEditorDialog 仍是旧款双发。
    previewCard('查看末尾').click()
    await flushPromises()
    expect(mTail).toHaveBeenCalled()
    for (const call of mTail.mock.calls) {
      expect(call[0]).toMatchObject({ path: '/home/ops/sshd_config', elevated: false })
    }
    expect(mPreview).not.toHaveBeenCalled()
  })

  it('预览入口: 选「查看开头」→ 常规预览, 不发 tail', async () => {
    mList.mockResolvedValue(listAt('/home/ops', [{ ...FILE_ENTRY, readable: true }]))
    const wrapper = await mountPanel('SUDO_PASS')
    await flushPromises()

    await openRowMenu(wrapper, 0)
    menuItem('预览').click()
    await flushPromises()
    previewCard('查看开头').click()
    await flushPromises()

    // 不锁次数: FileEditorDialog 两个 watcher 首次打开会连发两次 preview (既有行为)
    expect(mPreview).toHaveBeenCalled()
    for (const call of mPreview.mock.calls) {
      expect(call[0]).toMatchObject({
        path: '/home/ops/sshd_config',
        intent: 'preview',
        elevated: false
      })
    }
    expect(mTail).not.toHaveBeenCalled()
  })

  it('预览入口: X 关闭选择框 → 不发任何请求', async () => {
    mList.mockResolvedValue(listAt('/home/ops', [{ ...FILE_ENTRY, readable: true }]))
    const wrapper = await mountPanel('SUDO_PASS')
    await flushPromises()

    await openRowMenu(wrapper, 0)
    menuItem('预览').click()
    await flushPromises()
    ;(document.querySelector('.el-dialog__headerbtn') as HTMLElement).click()
    await flushPromises()

    expect(mPreview).not.toHaveBeenCalled()
    expect(mTail).not.toHaveBeenCalled()
  })

  it('高权限预览: 选择框选「查看末尾」→ tailFile 带 elevated=true', async () => {
    const wrapper = await mountPanel('SUDO_PASS')
    await flushPromises()

    await openRowMenu(wrapper, 0)
    menuItem('高权限预览').click()
    await flushPromises()
    previewCard('查看末尾').click()
    await flushPromises()

    expect(mTail.mock.calls[0][0]).toMatchObject({ path: '/home/ops/sshd_config', elevated: true })
  })

  it('预览入口: 大文件 (>5MB) → 末尾卡推荐样式, 回车 = 查看末尾', async () => {
    mList.mockResolvedValue(listAt('/home/ops', [{ ...FILE_ENTRY, readable: true, size: 10 * 1024 * 1024 }]))
    const wrapper = await mountPanel('SUDO_PASS')
    await flushPromises()

    await openRowMenu(wrapper, 0)
    menuItem('预览').click()
    await flushPromises()

    // 尺寸感知: 超从头预览上限 → 末尾卡徽标 + 描边
    const tailCard = previewCard('查看末尾')
    expect(tailCard.className).toContain('pmd-card--rec')
    expect(tailCard.textContent).toContain('大文件推荐')

    // 回车跟随推荐 (window keydown, preventDefault 防卡片聚焦二次激活)
    window.dispatchEvent(new KeyboardEvent('keydown', { key: 'Enter' }))
    await flushPromises()
    expect(mTail).toHaveBeenCalled()
    for (const call of mTail.mock.calls) {
      expect(call[0]).toMatchObject({ path: '/home/ops/sshd_config', elevated: false })
    }
    expect(mPreview).not.toHaveBeenCalled()
  })

  it('预览入口: 小文件 → 无推荐徽标, 回车 = 查看开头', async () => {
    mList.mockResolvedValue(listAt('/home/ops', [{ ...FILE_ENTRY, readable: true }]))
    const wrapper = await mountPanel('SUDO_PASS')
    await flushPromises()

    await openRowMenu(wrapper, 0)
    menuItem('预览').click()
    await flushPromises()

    const headCard = previewCard('查看开头')
    expect(headCard.className).not.toContain('pmd-card--rec')
    expect(document.querySelector('.el-overlay')?.textContent).not.toContain('大文件推荐')

    window.dispatchEvent(new KeyboardEvent('keydown', { key: 'Enter' }))
    await flushPromises()
    expect(mPreview).toHaveBeenCalled()
    for (const call of mPreview.mock.calls) {
      expect(call[0]).toMatchObject({ path: '/home/ops/sshd_config', elevated: false })
    }
    expect(mTail).not.toHaveBeenCalled()
  })
})

