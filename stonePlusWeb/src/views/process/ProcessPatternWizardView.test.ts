import { describe, it, expect, vi, beforeEach } from 'vitest'
import { mount, flushPromises } from '@vue/test-utils'
import ElementPlus from 'element-plus'
import ProcessPatternWizardView from './ProcessPatternWizardView.vue'

/**
 * 特征匹配页绑定按钮的 sameAsBound 契约 (v2.2):
 * 实时测试命中唯一且 PID == 当前管理 mainPid → 按钮禁用"当前绑定的就是此进程"
 * (绑定是重复动作; 后端 confirm-bind 幂等 noop, 这里在 UI 层直接拦住)。
 */

const state = vi.hoisted(() => ({ mainPid: 8085 as number | null }))

vi.mock('vue-router', () => ({
  useRoute: () => ({ params: { id: 'p1' } }),
  useRouter: () => ({ push: vi.fn() }),
  onBeforeRouteLeave: vi.fn()
}))

vi.mock('@/api/process', () => ({
  getProcess: vi.fn(async () => ({
    id: 'p1',
    name: 'test',
    businessState: 'ACTIVE',
    mainPid: state.mainPid,
    matchPatterns: ['java'],
    excludePatterns: [],
    cwdPattern: '',
    deployPath: '/opt/myapp'
  })),
  testProcessPatterns: vi.fn(async () => ({
    matchCount: 1,
    matchUnique: true,
    candidates: [{ pid: 8085 }]
  })),
  updateProcessMatchPatterns: vi.fn(),
  confirmBindProcess: vi.fn()
}))

async function mountWizard() {
  const wrapper = mount(ProcessPatternWizardView, {
    global: { plugins: [ElementPlus] }
  })
  await flushPromises()
  return wrapper
}

const testBtn = (w: ReturnType<typeof mount>) =>
  w.findAll('button').find((b) => b.text().includes('实时测试'))!
const bindBtn = (w: ReturnType<typeof mount>) =>
  w.findAll('button').find((b) => b.text().includes('绑定') && !b.text().includes('测试'))!

describe('特征匹配页 · 绑定按钮 sameAsBound 三态 (v2.2)', () => {
  beforeEach(() => {
    state.mainPid = 8085
  })

  it('命中唯一且 PID 就是当前管理的进程 → 按钮禁用"当前绑定的就是此进程"', async () => {
    const w = await mountWizard()
    await testBtn(w).trigger('click')
    await flushPromises()

    const btn = bindBtn(w)
    expect(btn.exists()).toBe(true)
    expect(btn.text()).toContain('当前绑定的就是此进程')
    expect((btn.element as HTMLButtonElement).disabled).toBe(true)
  })

  it('命中唯一但 PID 不是当前管理的进程 (换绑场景) → 按钮可点', async () => {
    state.mainPid = 7777
    const w = await mountWizard()
    await testBtn(w).trigger('click')
    await flushPromises()

    const btn = bindBtn(w)
    expect(btn.text()).toContain('确认绑定 PID')
    expect((btn.element as HTMLButtonElement).disabled).toBe(false)
  })

  it('服务尚未绑定进程 (mainPid=null) → 唯一命中即可绑定', async () => {
    state.mainPid = null
    const w = await mountWizard()
    await testBtn(w).trigger('click')
    await flushPromises()

    const btn = bindBtn(w)
    expect(btn.text()).toContain('确认绑定 PID')
    expect((btn.element as HTMLButtonElement).disabled).toBe(false)
  })
})
