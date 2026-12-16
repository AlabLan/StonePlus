import { beforeEach, describe, expect, it, vi } from 'vitest'
import { flushPromises, mount, type VueWrapper } from '@vue/test-utils'
import { createPinia, setActivePinia } from 'pinia'
import ElementPlus from 'element-plus'
import RolePermissionView from './RolePermissionView.vue'
import * as permApi from '@/api/permission'
import type {
  GLineView,
  ModelInfoVO,
  PolicyLineView,
  PolicyViewVO,
  SnapshotDetailVO,
  SnapshotVO
} from '@/api/permission'

/**
 * T5 接线单测 (SPEC_POLICY_INSPECTOR §4.4/4.5):
 * 策略视图 tab / 高级预览 / 快照抽屉升级 (kind 徽标 + 预览 + 手动创建 + 改备注) / 发布 remark.
 */

vi.mock('@/api/permission', () => ({
  ROLE_INHERIT_CYCLE_CODE: 43_048,
  listRoles: vi.fn(),
  createRole: vi.fn(),
  updateRole: vi.fn(),
  deleteRole: vi.fn(),
  getRoleGrants: vi.fn(),
  updateRoleGrants: vi.fn(),
  getRoleParents: vi.fn(),
  setRoleParents: vi.fn(),
  getCatalog: vi.fn(),
  getDraftDiff: vi.fn(),
  getDraftLines: vi.fn(),
  saveDraft: vi.fn(),
  discardDraft: vi.fn(),
  publishDraft: vi.fn(),
  listSnapshots: vi.fn(),
  getSnapshotDetail: vi.fn(),
  createSnapshot: vi.fn(),
  updateSnapshotMeta: vi.fn(),
  restoreSnapshot: vi.fn(),
  getPolicyView: vi.fn(),
  simulate: vi.fn(),
  getEffective: vi.fn(),
  getAttributesMetadata: vi.fn()
}))

const api = vi.mocked(permApi)

const pLine = (sub: string, obj: string): PolicyLineView => ({
  sub,
  obj,
  rule: 'no_rule',
  eft: 'allow',
  _display: {
    subKind: 'ROLE',
    subName: sub,
    objName: obj,
    objWildcard: 'NONE',
    condition: null
  }
})

const gLine: GLineView = {
  subject: 'u:3',
  role: 'r:AUDITOR',
  kind: 'USER_BINDING',
  _display: { userName: '张三', subjectName: null, roleName: '审计员' }
}

const model: ModelInfoVO = {
  raw: '',
  requestDefinition: 'r = sub, obj, ctx',
  requestTokens: ['sub', 'obj', 'ctx'],
  policyDefinition: 'p = sub, obj, rule, eft',
  policyTokens: ['sub', 'obj', 'rule', 'eft'],
  roleDefinition: 'g = _, _',
  roleTokens: ['_', '_'],
  policyEffect: 'e = some(...)',
  matchers: 'm = ...',
  functions: []
}

const policyViewVO: PolicyViewVO = {
  model,
  published: { p: [pLine('r:ADMIN', '*')] },
  draft: { hasDraft: true, diffToken: 'tok-1', p: [pLine('r:AUDITOR', 'account:view')] },
  g: [gLine],
  diff: { added: ['r:AUDITOR|account:view'], removed: [], modified: [] }
}

const snapRow: SnapshotVO = {
  id: 's1',
  name: '发布 admin +1 −0',
  description: '常规发布',
  kind: 'AUTO_PRE_PUBLISH',
  operator: 'admin',
  policyCount: 1,
  checksum: 'abc123',
  head: false,
  createTime: '2026-11-04T00:00:00Z'
}

const snapDetail: SnapshotDetailVO = {
  id: 's1',
  name: '发布 admin +1 −0',
  description: '常规发布',
  kind: 'AUTO_PRE_PUBLISH',
  operator: 'admin',
  policyCount: 1,
  checksum: 'abc123',
  head: false,
  createTime: '2026-11-04T00:00:00Z',
  p: [pLine('r:AUDITOR', 'account:view')],
  g: null,
  diffVsPublished: { added: [], removed: ['r:AUDITOR|account:view'], modified: [] }
}

async function mountView() {
  setActivePinia(createPinia())
  const wrapper = mount(RolePermissionView, {
    global: { plugins: [ElementPlus] },
    attachTo: document.body
  })
  await flushPromises()
  return wrapper
}

function findButton(root: VueWrapper | Document, text: string): HTMLElement | null {
  const buttons =
    typeof (root as VueWrapper).findAll === 'function'
      ? (root as VueWrapper).findAll('button').map((b) => b.element as HTMLElement)
      : [...(root as Document).querySelectorAll('button')]
  return buttons.find((b) => b.textContent?.trim() === text) ?? null
}

beforeEach(() => {
  vi.clearAllMocks()
  document.body.innerHTML = ''
  api.listRoles.mockResolvedValue([])
  api.getCatalog.mockResolvedValue([])
  api.getRoleParents.mockResolvedValue({ parents: [] } as never)
  api.getAttributesMetadata.mockResolvedValue({ attributes: [], functions: [] } as never)
  api.getDraftDiff.mockResolvedValue({ hasDraft: false, draftToken: '', items: [] } as never)
  api.listSnapshots.mockResolvedValue([snapRow])
  api.getSnapshotDetail.mockResolvedValue(snapDetail)
  api.getPolicyView.mockResolvedValue(structuredClone(policyViewVO))
})

describe('策略视图 tab (入口 1)', () => {
  it('el-tabs 含第三个 tab「策略视图」', async () => {
    const w = await mountView()
    const labels = w.findAll('.el-tabs__item').map((t) => t.text())
    expect(labels).toContain('策略视图')
  })

  it('切到策略视图 tab → 懒加载 getPolicyView + 渲染 p 分区', async () => {
    const w = await mountView()
    expect(api.getPolicyView).not.toHaveBeenCalled()
    const tab = w.findAll('.el-tabs__item').find((t) => t.text() === '策略视图')
    await tab!.trigger('click')
    await flushPromises()
    expect(api.getPolicyView).toHaveBeenCalledTimes(1)
    expect(w.text()).toContain('p = sub, obj, rule, eft')
    expect(w.text()).toContain('实时策略视图')
  })

  it('草稿状态栏「高级预览」→ 切 tab 并预置差异态', async () => {
    api.getDraftDiff.mockResolvedValue({
      hasDraft: true,
      draftToken: 'tok-1',
      items: []
    } as never)
    const w = await mountView()
    await flushPromises()
    const btn = findButton(w, '高级预览')
    expect(btn).not.toBeNull()
    btn!.click()
    await flushPromises()
    expect(api.getPolicyView).toHaveBeenCalledTimes(1)
    // 差异态色例
    expect(w.text()).toContain('新增 +1')
    expect(w.text()).toContain('草稿 ↔ 生效')
  })
})

describe('快照抽屉升级 (§4.5)', () => {
  it('列表含 kind 徽标列 + operator 列', async () => {
    const w = await mountView()
    findButton(w, '快照管理')!.click()
    await flushPromises()
    expect(api.listSnapshots).toHaveBeenCalled()
    const body = document.body
    expect(body.textContent).toContain('自动备份')
    expect(body.textContent).toContain('admin')
    expect(body.textContent).toContain('手动创建快照')
  })

  it('行内「预览」→ 80% Dialog 复用 CasbinPolicyView, 默认对照生效差异', async () => {
    const w = await mountView()
    findButton(w, '快照管理')!.click()
    await flushPromises()
    const previewBtn = [...document.querySelectorAll('button')].find(
      (b) => b.textContent?.trim() === '预览'
    )
    previewBtn!.click()
    await flushPromises()
    expect(api.getSnapshotDetail).toHaveBeenCalledWith('s1')
    // 差异态默认 + g 空态 (PV5) + overlay 开关
    expect(document.body.textContent).toContain('快照 ↔ 当前生效')
    expect(document.body.textContent).toContain('快照不含 g 行')
    expect(document.body.textContent).toContain('快照内容')
  })

  it('「改备注」dialog → updateSnapshotMeta 仅传 name/description (PV11)', async () => {
    api.updateSnapshotMeta.mockResolvedValue(snapRow)
    const w = await mountView()
    findButton(w, '快照管理')!.click()
    await flushPromises()
    const btn = [...document.querySelectorAll('button')].find(
      (b) => b.textContent?.trim() === '改备注'
    )
    btn!.click()
    await flushPromises()
    const save = [...document.querySelectorAll('button')].find(
      (b) => b.textContent?.trim() === '保存'
    )
    save!.click()
    await flushPromises()
    expect(api.updateSnapshotMeta).toHaveBeenCalledWith('s1', {
      name: '发布 admin +1 −0',
      description: '常规发布'
    })
  })

  it('「手动创建快照」dialog → createSnapshot; 名称留空传 null (PV10)', async () => {
    api.createSnapshot.mockResolvedValue(snapRow)
    const w = await mountView()
    findButton(w, '快照管理')!.click()
    await flushPromises()
    findButton(document, '手动创建快照')!.click()
    await flushPromises()
    // 留空直接创建
    findButton(document, '创建')!.click()
    await flushPromises()
    expect(api.createSnapshot).toHaveBeenCalledWith({ name: null, description: null })
  })
})

describe('发布 remark (PV8 + 入口 3)', () => {
  beforeEach(() => {
    api.getDraftDiff.mockResolvedValue({
      hasDraft: true,
      draftToken: 'tok-1',
      items: [
        { changeType: 'ADD', subCode: 'r:AUDITOR', objCode: 'account:view', ruleExpr: 'no_rule', eft: 'allow' }
      ]
    } as never)
  })

  it('发布确认弹窗含选填 remark textarea (≤255) + 策略视图链接', async () => {
    api.publishDraft.mockResolvedValue({
      publishedCount: 1,
      added: ['r:AUDITOR|account:view'],
      removed: [],
      snapshotId: 's2',
      prePublishSnapshotId: 's1'
    } as never)
    const w = await mountView()
    await flushPromises()
    findButton(w, '发布')!.click()
    await flushPromises()
    const textarea = document.querySelector<HTMLTextAreaElement>(
      '.publish-confirm__remark textarea'
    )
    expect(textarea).not.toBeNull()
    expect(textarea!.maxLength).toBe(255)
    expect(document.body.textContent).toContain('以策略视图查看本次变更')
    // 填 remark 并确认
    textarea!.value = '上线前例行发布'
    textarea!.dispatchEvent(new Event('input'))
    await flushPromises()
    findButton(document, '确认发布')!.click()
    await flushPromises()
    expect(api.publishDraft).toHaveBeenCalledWith('上线前例行发布')
  })

  it('零变化发布 (added=0 && removed=0) → 结果弹窗追加审计提示', async () => {
    api.publishDraft.mockResolvedValue({
      publishedCount: 1,
      added: [],
      removed: [],
      snapshotId: 's1',
      prePublishSnapshotId: 's1'
    } as never)
    const w = await mountView()
    await flushPromises()
    findButton(w, '发布')!.click()
    await flushPromises()
    findButton(document, '确认发布')!.click()
    await flushPromises()
    expect(document.body.textContent).toContain('内容未变化，未产生新快照；备注已记入审计')
    expect(document.body.textContent).not.toContain('已原子替换生效集')
  })
})
