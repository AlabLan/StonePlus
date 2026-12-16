import { describe, it, expect, vi, beforeEach } from 'vitest'
import { defineComponent, ref, computed } from 'vue'
import { mount, flushPromises } from '@vue/test-utils'
import ElementPlus from 'element-plus'
import ProcessPatternEditor from './ProcessPatternEditor.vue'

/** 可配置的 mock: 候选唯一场景 (matchUnique=true); 不唯一场景 matchUnique=false (isReady 字段已随后端删除) */
let mockResp = { matchCount: 1, matchUnique: true }

vi.mock('@/api/process', () => ({
  testProcessPatterns: vi.fn(async () => ({
    candidates: [{ pid: 8085, ppid: 1, user: 'appuser', cmdline: 'java -jar myapp.jar' }],
    ...mockResp
  }))
}))

/** 复刻详情页判定链的宿主组件: testResult 由 @tested 同步, unique 决定保存按钮可用性 (保存 = matchUnique) */
const TestHost = defineComponent({
  components: { ProcessPatternEditor },
  setup() {
    const patternDraft = ref(['node'])
    const testResult = ref<{ matchUnique: boolean } | null>(null)
    const unique = computed(() => testResult.value?.matchUnique === true)
    const saved = ref(true)  // 模拟"特征已保存"状态 (详情页 = !patternDraftChanged)
    /** 当前绑定 PID (v3 强绑三态预判): null=无绑定, 可改模拟"命中的就是当前进程"场景 */
    const mainPid = ref<number | null>(null)
    return {
      patternDraft,
      testResult,
      unique,
      saved,
      mainPid,
      onTested: (r: { matchUnique: boolean } | null) => {
        testResult.value = r
      }
    }
  },
  template: `
    <ProcessPatternEditor
      v-model="patternDraft"
      :process-id="'x'"
      :patterns-saved="saved"
      :bound-pid="mainPid"
      @tested="onTested"
    />
    <button id="save" :disabled="!unique">保存特征</button>
  `
})

describe('特征保存判定链路 (测试→候选唯一→保存可点)', () => {
  beforeEach(() => {
    vi.mocked(vi.fn()).mockClear()
    mockResp = { matchCount: 1, matchUnique: true }
  })

  it('初始禁用; 实时测试候选唯一后保存按钮可用', async () => {
    const wrapper = mount(TestHost, {
      global: { plugins: [ElementPlus] }
    })
    const save = wrapper.get('#save')
    expect((save.element as HTMLButtonElement).disabled).toBe(true)

    // 点击"实时测试"
    const testBtn = wrapper
      .findAll('button')
      .find((b) => b.text().includes('实时测试'))!
    await testBtn.trigger('click')
    await flushPromises()

    expect((wrapper.get('#save').element as HTMLButtonElement).disabled).toBe(false)
  })

  it('用户完整场景: 添加特征→测试唯一→移动顺序→再测试→保存仍可点', async () => {
    const wrapper = mount(TestHost, {
      global: { plugins: [ElementPlus] }
    })
    const save = () => wrapper.get('#save').element as HTMLButtonElement

    // ① 添加特征 (点"添加特征"按钮 → patternDraft 变 ['node', ''])
    await wrapper
      .findAll('button')
      .find((b) => b.text().includes('添加特征'))!
      .trigger('click')
    await flushPromises()
    expect(wrapper.findAll('input').length).toBe(2)

    // ② 实时测试 → 候选唯一 (nonEmpty=['node'])
    await wrapper
      .findAll('button')
      .find((b) => b.text().includes('实时测试'))!
      .trigger('click')
    await flushPromises()
    expect(save().disabled).toBe(false)

    // ③ 移动顺序: 第 2 行 (空特征) 上移 → ['', 'node'] (仅顺序变, 结果保留)
    await wrapper.findAll('[aria-label="上移特征"]')[1].trigger('click')
    await flushPromises()
    // 移动后不重新测试, 保存也应保持可点 (候选结果未被误清)
    expect(save().disabled).toBe(false)

    // ④ 再手动触发一次测试 → 结果仍唯一 → 保存可点
    await wrapper
      .findAll('button')
      .find((b) => b.text().includes('实时测试'))!
      .trigger('click')
    await flushPromises()
    expect(save().disabled).toBe(false)
  })

  it('回归: 候选唯一与业务态解耦 — 旧 bug 场景 (此前误用按业务态收口的判定, ACTIVE 状态无法保存)', async () => {
    mockResp = { matchCount: 1, matchUnique: true }
    const wrapper = mount(TestHost, {
      global: { plugins: [ElementPlus] }
    })
    const save = wrapper.get('#save')

    await wrapper
      .findAll('button')
      .find((b) => b.text().includes('实时测试'))!
      .trigger('click')
    await flushPromises()

    // matchUnique 与业务态无关 (含 ACTIVE) → 保存特征必须可点
    expect((save.element as HTMLButtonElement).disabled).toBe(false)
  })

  it('候选不唯一 (matchUnique=false) 时保存仍禁用', async () => {
    mockResp = { matchCount: 2, matchUnique: false }
    const wrapper = mount(TestHost, {
      global: { plugins: [ElementPlus] }
    })
    const save = wrapper.get('#save')

    await wrapper
      .findAll('button')
      .find((b) => b.text().includes('实时测试'))!
      .trigger('click')
    await flushPromises()

    expect((save.element as HTMLButtonElement).disabled).toBe(true)
  })

  it('回归: 特征未保存 (patterns-saved=false) 时绑定按钮禁用; 保存后恢复可点', async () => {
    mockResp = { matchCount: 1, matchUnique: true }
    const wrapper = mount(TestHost, {
      global: { plugins: [ElementPlus] }
    })
    // v3 强绑三态: 无绑定 (mainPid=null) → "绑定此进程"; 文案含三态变化, 用稳定子串定位
    const bindBtn = () =>
      wrapper
        .findAll('button')
        .find((b) => b.text().includes('绑定此进程'))!

    // 先测试 → 候选唯一 + 已保存 → 绑定可点
    await wrapper
      .findAll('button')
      .find((b) => b.text().includes('实时测试'))!
      .trigger('click')
    await flushPromises()
    expect(bindBtn().exists()).toBe(true)
    expect((bindBtn().element as HTMLButtonElement).disabled).toBe(false)

    // 模拟用户改了特征但没保存 (详情页 patternDraftChanged=true → patterns-saved=false)
    wrapper.vm.saved = false
    await flushPromises()
    expect((bindBtn().element as HTMLButtonElement).disabled).toBe(true)

    // 保存特征后恢复可点
    wrapper.vm.saved = true
    await flushPromises()
    expect((bindBtn().element as HTMLButtonElement).disabled).toBe(false)
  })

  it('v3 强绑三态: boundPid 命中同 PID → 置灰"当前已绑定此进程"; 不同 PID → 可点"改绑到此进程"', async () => {
    mockResp = { matchCount: 1, matchUnique: true }
    const wrapper = mount(TestHost, {
      global: { plugins: [ElementPlus] }
    })
    // 触发测试 → 候选 PID=8085 (mock 固定值)
    await wrapper
      .findAll('button')
      .find((b) => b.text().includes('实时测试'))!
      .trigger('click')
    await flushPromises()

    // mainPid=8085 (与候选一致) → 幂等预判: 按钮置灰"当前已绑定此进程"
    ;(wrapper.vm as unknown as { mainPid: number }).mainPid = 8085
    await flushPromises()
    const boundBtn = wrapper
      .findAll('button')
      .find((b) => b.text().includes('当前已绑定此进程'))!
    expect(boundBtn.exists()).toBe(true)
    expect((boundBtn.element as HTMLButtonElement).disabled).toBe(true)

    // mainPid=7777 (与候选不同) → ACTIVE 换绑: "改绑到此进程" 可点
    ;(wrapper.vm as unknown as { mainPid: number }).mainPid = 7777
    await flushPromises()
    const rebindBtn = wrapper
      .findAll('button')
      .find((b) => b.text().includes('改绑到此进程'))!
    expect(rebindBtn.exists()).toBe(true)
    expect((rebindBtn.element as HTMLButtonElement).disabled).toBe(false)
  })
})

describe('v2.1 高级特征折叠块 (排除 + 工作目录, 2026-09-22)', () => {
  /** 三组特征宿主: 与特征匹配页同款接线 (v-model + 区块开关) */
  const V2Host = defineComponent({
    components: { ProcessPatternEditor },
    setup() {
      const include = ref(['java', '-jar'])
      const exclude = ref<string[]>([])
      const cwd = ref('')
      const showExclude = ref(true)
      const showCwd = ref(false)
      return { include, exclude, cwd, showExclude, showCwd }
    },
    template: `
      <ProcessPatternEditor
        v-model="include"
        v-model:exclude-patterns="exclude"
        v-model:cwd-pattern="cwd"
        :process-id="'x'"
        :show-exclude="showExclude"
        :show-cwd="showCwd"
      />
    `
  })

  it('高级块默认收起; 展开后可添加排除特征并同步 v-model', async () => {
    const wrapper = mount(V2Host, { global: { plugins: [ElementPlus] } })
    const head = wrapper.find('.pe-adv__head')
    expect(head.exists()).toBe(true)
    // 收起态: 折叠体 v-show 隐藏 (排除特征列表为空时没有输入行, 断言折叠体本身).
    // 注意: VTU 2.4 的 isVisible() 在 happy-dom 下认不出 inline display:none, 断言 style 属性
    expect(wrapper.find('.pe-adv__body').attributes('style')).toContain('display: none')

    await head.trigger('click')
    await flushPromises()
    expect(wrapper.find('.pe-adv__body').attributes('style') ?? '').not.toContain('display: none')

    await wrapper
      .findAll('button')
      .find((b) => b.text().includes('添加排除特征'))!
      .trigger('click')
    await flushPromises()
    const vm = wrapper.vm as unknown as { exclude: string[] }
    expect(vm.exclude).toEqual([''])
  })

  it('有已配置值时自动展开 (老用户回来迭代不用先找入口)', async () => {
    const PresetHost = defineComponent({
      components: { ProcessPatternEditor },
      setup() {
        const include = ref(['java'])
        const exclude = ref<string[]>([])
        const cwd = ref('/opt/myapp')
        return { include, exclude, cwd }
      },
      template: `
        <ProcessPatternEditor
          v-model="include"
          v-model:exclude-patterns="exclude"
          v-model:cwd-pattern="cwd"
          :process-id="'x'"
          :show-exclude="true"
          :show-cwd="true"
        />
      `
    })
    const wrapper = mount(PresetHost, { global: { plugins: [ElementPlus] } })
    await flushPromises()
    // 预置了工作目录 → 折叠体应自动展开 (style 无 display:none; isVisible() 在 happy-dom 下不可靠)
    expect(wrapper.find('.pe-adv__body').attributes('style') ?? '').not.toContain('display: none')
  })

  it('show-cwd 关闭时工作目录不可见, 输入不进测试载荷', async () => {
    const api = await import('@/api/process')
    const spy = vi.mocked(api.testProcessPatterns)
    spy.mockClear()
    const wrapper = mount(V2Host, { global: { plugins: [ElementPlus] } })
    const vm = wrapper.vm as unknown as { cwd: string }
    vm.cwd = '/opt/leak'
    await flushPromises()
    await wrapper
      .findAll('button')
      .find((b) => b.text().includes('实时测试'))!
      .trigger('click')
    await flushPromises()
    // showCwd=false → 载荷不带 cwdPattern (折叠只是展示层, 载荷始终按区块可用性组装); showExclude=true → 带排除 (空数组)
    const payload = spy.mock.calls[0][1]
    expect(payload.cwdPattern).toBeUndefined()
    expect(payload.excludePatterns).toEqual([])
    expect(payload.patterns).toEqual(['java', '-jar'])
  })

  it('show-cwd 开启时输入的工作目录进入测试载荷', async () => {
    const api = await import('@/api/process')
    const spy = vi.mocked(api.testProcessPatterns)
    spy.mockClear()
    const wrapper = mount(V2Host, { global: { plugins: [ElementPlus] } })
    const vm = wrapper.vm as unknown as { showCwd: boolean; cwd: string }
    vm.showCwd = true
    vm.cwd = '/opt/myapp'
    await flushPromises()
    await wrapper
      .findAll('button')
      .find((b) => b.text().includes('实时测试'))!
      .trigger('click')
    await flushPromises()
    const payload = spy.mock.calls[0][1]
    expect(payload.cwdPattern).toBe('/opt/myapp')
  })
})
