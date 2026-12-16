import { beforeEach, describe, expect, it, vi } from 'vitest'
import { flushPromises, mount } from '@vue/test-utils'
import { createPinia, setActivePinia } from 'pinia'
import { createMemoryHistory, createRouter } from 'vue-router'
import ElementPlus from 'element-plus'
import ProcessImportView from './ProcessImportView.vue'
import ProcessImportRows from '@/components/business/ProcessImportRows.vue'
import {
  pageProcessImportTasks,
  uploadProcessImportFile,
  downloadProcessImportTemplate,
  listProcessImportRows,
  type ProcessImportTaskVO,
  type ProcessImportRowVO
} from '@/api/processImport'
import type { PageResult } from '@/types/api'

vi.mock('@/api/processImport', () => ({
  pageProcessImportTasks: vi.fn(),
  uploadProcessImportFile: vi.fn(),
  downloadProcessImportTemplate: vi.fn(),
  listProcessImportRows: vi.fn()
}))

const pageMock = vi.mocked(pageProcessImportTasks)
const uploadMock = vi.mocked(uploadProcessImportFile)
const templateMock = vi.mocked(downloadProcessImportTemplate)
const rowsMock = vi.mocked(listProcessImportRows)

function pageResult<T>(total: number, records: T[] = []): PageResult<T> {
  return { total, current: 1, size: 10, pages: total ? 1 : 0, records }
}

const task: ProcessImportTaskVO = {
  id: 't-1',
  status: 'PARTIAL',
  totalRows: 3,
  successCount: 1,
  skipCount: 1,
  failCount: 1,
  autoMatch: false,
  fileName: 'services.xlsx',
  operator: 'admin',
  createTime: '2026-10-10T03:00:00Z',
  finishedAt: '2026-10-10T03:00:05Z'
}

const successRow: ProcessImportRowVO = {
  id: 'r-1',
  rowNum: 1,
  ip: '192.168.1.10',
  username: 'appadmin',
  serviceName: 'order-service',
  entryMode: 'RUNNING',
  status: 'SUCCESS',
  errorMessage: '',
  warningMessage: '服务已创建, 但标签绑定失败: 标签名不能为空',
  hostId: 'h1',
  accountId: 'a1',
  processId: 'p1',
  bindTaskId: '',
  createTime: '2026-10-10T03:00:01Z'
}

const failedRow: ProcessImportRowVO = {
  ...successRow,
  id: 'r-2',
  rowNum: 2,
  serviceName: 'ghost',
  status: 'FAILED',
  warningMessage: '',
  errorMessage: '主机 192.168.1.99 不存在, 请先在主机管理创建该 IP',
  processId: ''
}

async function mountView() {
  const router = createRouter({
    history: createMemoryHistory(),
    routes: [
      { path: '/process/import', component: ProcessImportView },
      { path: '/process/detail/:id', component: { template: '<div>detail</div>' } }
    ]
  })
  await router.push('/process/import')
  await router.isReady()
  setActivePinia(createPinia())
  const wrapper = mount(ProcessImportView, { global: { plugins: [router, ElementPlus] } })
  await flushPromises()
  return { wrapper, router }
}

beforeEach(() => {
  vi.clearAllMocks()
  pageMock.mockResolvedValue(pageResult(1, [task]))
})

describe('ProcessImportView', () => {
  it('mount 时拉取导入任务列表并渲染统计', async () => {
    const { wrapper } = await mountView()
    expect(pageMock).toHaveBeenCalledWith({ current: 1, size: 10 })
    expect(wrapper.text()).toContain('services.xlsx')
    expect(wrapper.text()).toContain('成功 1')
    expect(wrapper.text()).toContain('跳过 1')
    expect(wrapper.text()).toContain('失败 1')
  })

  it('展开行拉取行结果并渲染成功/失败说明', async () => {
    rowsMock.mockResolvedValue([successRow, failedRow])
    const { wrapper } = await mountView()
    await wrapper.find('.el-table__expand-icon').trigger('click')
    await flushPromises()
    expect(rowsMock).toHaveBeenCalledWith('t-1')
    // 成功行: warning 说明 + 服务链接
    expect(wrapper.text()).toContain('标签绑定失败')
    // 失败行: 指引文案
    expect(wrapper.text()).toContain('主机 192.168.1.99 不存在')
  })

  it('行结果的「查看服务」跳服务详情', async () => {
    rowsMock.mockResolvedValue([successRow])
    const { wrapper, router } = await mountView()
    await wrapper.find('.el-table__expand-icon').trigger('click')
    await flushPromises()
    await wrapper.find('.el-link').trigger('click')
    await flushPromises()
    expect(router.currentRoute.value.path).toBe('/process/detail/p1')
  })

  it('上传成功后按结果分型提示并刷新列表', async () => {
    uploadMock.mockResolvedValue({ ...task, successCount: 2, skipCount: 0, failCount: 0 })
    const { wrapper } = await mountView()
    pageMock.mockResolvedValue(pageResult(1, [task]))
    const vm = wrapper.vm as unknown as { onUpload: (f: File) => Promise<boolean> }
    await vm.onUpload(new File(['x'], 'new.xlsx'))
    await flushPromises()
    expect(uploadMock).toHaveBeenCalledTimes(1)
    expect(pageMock).toHaveBeenCalledTimes(2) // mount + 上传后刷新
    // el-upload 默认行为被阻止
    expect(await vm.onUpload(new File(['x'], 'new.xlsx'))).toBe(false)
  })

  it('上传失败走统一错误处理不刷新列表', async () => {
    uploadMock.mockRejectedValue(new Error('Excel 没有有效数据行'))
    const { wrapper } = await mountView()
    const vm = wrapper.vm as unknown as { onUpload: (f: File) => Promise<boolean> }
    await vm.onUpload(new File(['x'], 'bad.xlsx'))
    await flushPromises()
    expect(pageMock).toHaveBeenCalledTimes(1) // 仅 mount 那次
  })

  it('模板下载走 axios blob (带 token)', async () => {
    templateMock.mockResolvedValue(new Blob(['x']))
    const { wrapper } = await mountView()
    const vm = wrapper.vm as unknown as { onDownloadTemplate: () => Promise<void> }
    await vm.onDownloadTemplate()
    expect(templateMock).toHaveBeenCalledTimes(1)
  })

  it('行结果组件 taskId 变化时重新加载', async () => {
    rowsMock.mockResolvedValue([])
    const wrapper = mount(ProcessImportRows, {
      props: { taskId: 't-a' },
      global: { plugins: [ElementPlus] }
    })
    await flushPromises()
    expect(rowsMock).toHaveBeenCalledWith('t-a')
    await wrapper.setProps({ taskId: 't-b' })
    await flushPromises()
    expect(rowsMock).toHaveBeenCalledWith('t-b')
  })
})
