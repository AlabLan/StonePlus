import { flushPromises, mount } from '@vue/test-utils'
import { createPinia, setActivePinia } from 'pinia'
import ElementPlus from 'element-plus'
import { beforeEach, describe, expect, it } from 'vitest'
import type { GLineView, ModelInfoVO, PolicyLineView } from '@/api/permission'
import CasbinPolicyView from './CasbinPolicyView.vue'

beforeEach(() => {
  // TimeDisplay (meta 底栏) 依赖 settings store
  setActivePinia(createPinia())
})

const model: ModelInfoVO = {
  raw: '# StonePlus Casbin 权限模型\n[request_definition]\nr = sub, obj, ctx\n\n[policy_definition]\np = sub, obj, rule, eft',
  requestDefinition: 'r = sub, obj, ctx',
  requestTokens: ['sub', 'obj', 'ctx'],
  policyDefinition: 'p = sub, obj, rule, eft',
  policyTokens: ['sub', 'obj', 'rule', 'eft'],
  roleDefinition: 'g = _, _',
  roleTokens: ['_', '_'],
  policyEffect: 'e = some(where (p.eft == allow))',
  matchers: 'm = ...',
  functions: [{ name: 'permMatch', argHint: '(r.obj, p.obj)', description: '层级匹配' }]
}

const aLine = (sub: string, obj: string, eft = 'allow'): PolicyLineView => ({
  sub,
  obj,
  rule: 'no_rule',
  eft,
  _display: {
    subKind: 'ROLE',
    subName: sub,
    objName: obj,
    objWildcard: 'NONE',
    condition: null
  }
})

const gLines: GLineView[] = [
  {
    subject: 'u:3',
    role: 'r:AUDITOR',
    kind: 'USER_BINDING',
    _display: { userName: '张三', subjectName: null, roleName: '审计员' }
  }
]

function mountView(props: Record<string, unknown> = {}) {
  return mount(CasbinPolicyView, {
    global: { plugins: [ElementPlus] },
    props: {
      model,
      p: {
        published: [aLine('r:ADMIN', '*')],
        draft: { hasDraft: true, p: [aLine('r:AUDITOR', 'account:view')] }
      },
      g: gLines,
      diffKeys: { added: ['r:AUDITOR|account:view'], removed: [], modified: [] },
      meta: { source: '实时策略视图', time: '2026-11-04T12:00:00Z' },
      ...(props as object)
    }
  })
}

describe('CasbinPolicyView — 渲染内核 (PV1/PV2)', () => {
  it('默认生效口径渲染 p 分区 + g tabs', async () => {
    const w = mountView()
    await flushPromises()
    expect(w.text()).toContain('p = sub, obj, rule, eft')
    expect(w.text()).toContain('r:ADMIN')
    expect(w.text()).toContain('用户绑定 (1)')
  })

  it('草稿口径: hasDraft=false → 空态「草稿区为空, 无未发布变更」(PV4 不回退生效集)', async () => {
    const w = mountView({
      p: {
        published: [aLine('r:ADMIN', '*')],
        draft: { hasDraft: false, p: null }
      },
      initialScope: 'draft'
    })
    await flushPromises()
    expect(w.text()).toContain('草稿区为空, 无未发布变更')
    // 不回退 PUBLISHED: p 分区 0 条
    expect(w.text()).toContain('0 条')
  })

  it('快照口径 (draft=null): 草稿项禁用', async () => {
    const w = mountView({
      p: { published: [aLine('r:ADMIN', '*')], draft: null },
      g: null,
      diffKeys: { added: [], removed: [], modified: [] }
    })
    await flushPromises()
    const draftBtn = w.findAll('.el-radio-button')[1]
    expect(draftBtn.classes()).toContain('is-disabled')
  })

  it('g === null → PV5 空态提示 + 叠加开关', async () => {
    const w = mountView({ g: null, diffKeys: null })
    await flushPromises()
    expect(w.text()).toContain('快照不含 g 行')
    expect(w.text()).toContain('叠加当前 g 行 (PUBLISHED) 作为参考')
  })

  it('模型图例: 整块渲染 model.conf 原文 — 注释淡化 / [section] 高亮', async () => {
    const w = mountView()
    await flushPromises()
    expect(w.text()).toContain('# StonePlus Casbin 权限模型')
    expect(w.find('.model-legend__line--comment').exists()).toBe(true)
    expect(w.find('.model-legend__line--section').exists()).toBe(true)
    // 函数图例仍以小字呈现
    expect(w.text()).toContain('层级匹配')
  })

  it('差异口径预置: 色例计数 + 差异行染色 class 下发', async () => {
    const w = mountView({ initialScope: 'diff' })
    await flushPromises()
    expect(w.text()).toContain('新增 +1')
    expect(w.text()).toContain('移除 −0')
    expect(w.text()).toContain('变更 ~0')
  })

  it('文本视图按 token 序 join + 不可回导声明', async () => {
    const w = mountView()
    await flushPromises()
    const textInputs = w.findAll('input[value="text"]')
    expect(textInputs.length).toBe(1)
    await textInputs[0].setValue()
    await flushPromises()
    expect(w.text()).toContain('p, r:ADMIN, *, no_rule, allow')
    expect(w.text()).toContain('仅供审阅归档，不可回导')
  })
})
