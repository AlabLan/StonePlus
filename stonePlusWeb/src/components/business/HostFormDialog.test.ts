import { beforeEach, describe, expect, it, vi } from 'vitest'
import { defineComponent, h, nextTick } from 'vue'
import { mount } from '@vue/test-utils'
import HostFormDialog from './HostFormDialog.vue'
import { createHost, updateHost } from '@/api/host'
import type { HostVO } from '@/api'

vi.mock('@/api/host', () => ({
  createHost: vi.fn(),
  updateHost: vi.fn()
}))

const createHostMock = vi.mocked(createHost)
const updateHostMock = vi.mocked(updateHost)

const host = {
  id: 'host-1',
  ip: '10.0.0.1',
  sshPort: 22,
  description: 'production host',
  labelIds: ['label-1']
} as HostVO

// labels prop 已放宽为最小形状 { id, labelName, color? } (SPEC_OPTION_CHANNEL §5.2 — 兼容 OPTIONS 通道投影映射)
const labels = [{ id: 'label-1', labelName: '生产环境' }]

const ElDialogStub = defineComponent({
  emits: ['open', 'update:modelValue'],
  setup(_props, { emit, slots }) {
    void nextTick(() => emit('open'))
    return () => h('section', [slots.default?.(), slots.footer?.()])
  }
})

const ElFormStub = defineComponent({
  setup(_props, { expose, slots }) {
    expose({ validate: vi.fn().mockResolvedValue(true) })
    return () => h('form', slots.default?.())
  }
})

const global = {
  stubs: {
    ElDialog: ElDialogStub,
    ElForm: ElFormStub,
    ElFormItem: {
      props: ['label'],
      template: '<label>{{ label }}<slot /></label>'
    },
    ElInput: true,
    ElInputNumber: true,
    ElSelect: { template: '<div><slot /></div>' },
    ElOption: true,
    ElButton: {
      emits: ['click'],
      template: '<button @click="$emit(\'click\')"><slot /></button>'
    }
  }
}

function mountDialog(target: HostVO | null) {
  return mount(HostFormDialog, {
    props: { modelValue: true, host: target, labels },
    global
  })
}

describe('HostFormDialog label safety', () => {
  beforeEach(() => {
    createHostMock.mockResolvedValue(host)
    updateHostMock.mockResolvedValue(host)
  })

  it('offers label editing with echo for an existing host (V6: HostDetailVO.labelIds 已可读)', () => {
    const wrapper = mountDialog(host)

    expect(wrapper.text()).toContain('标签')
  })

  it('keeps label assignment available when creating a host', () => {
    const wrapper = mountDialog(null)

    expect(wrapper.text()).toContain('标签')
  })

  it('updates host fields and echoes existing labelIds (全量替换语义)', async () => {
    const wrapper = mountDialog(host)
    await nextTick()

    await wrapper.get('button:last-of-type').trigger('click')
    await nextTick()

    expect(updateHostMock).toHaveBeenCalledWith(
      'host-1',
      { sshPort: 22, description: 'production host' },
      ['label-1']
    )
    expect(wrapper.emitted('saved')).toHaveLength(1)
    expect(wrapper.emitted('update:modelValue')?.at(-1)).toEqual([false])
  })

  it('creates a host through the create branch (空标签数组 = 不打标签)', async () => {
    const wrapper = mountDialog(null)
    await nextTick()

    await wrapper.get('button:last-of-type').trigger('click')
    await nextTick()

    expect(createHostMock).toHaveBeenCalledWith(
      { ip: '', sshPort: undefined, osType: undefined, description: '' },
      []
    )
    expect(wrapper.emitted('saved')).toHaveLength(1)
  })

  it('closes without saving when cancel is clicked', async () => {
    const wrapper = mountDialog(null)

    await wrapper.get('button').trigger('click')

    expect(createHostMock).not.toHaveBeenCalled()
    expect(wrapper.emitted('update:modelValue')).toEqual([[false]])
  })
})
