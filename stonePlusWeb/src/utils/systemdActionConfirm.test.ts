import { describe, it, expect, vi, beforeEach } from 'vitest'

// 只 mock ElMessageBox.confirm (本模块唯一依赖的命令式弹窗入口)
const { confirmMock } = vi.hoisted(() => ({ confirmMock: vi.fn() }))
vi.mock('element-plus', async (importOriginal) => {
  const mod = await importOriginal<typeof import('element-plus')>()
  return { ...mod, ElMessageBox: Object.assign(vi.fn(), { confirm: confirmMock }) }
})

import { confirmSystemdAction, systemdActionMessage, systemdProbeToast } from '@/utils/systemdActionConfirm'

describe('systemdActionMessage', () => {
  it('启动 → 讲清 systemctl start + 回查确认', () => {
    expect(systemdActionMessage('start', 'nginx.service'))
      .toBe('启动 nginx.service？将执行 systemctl start nginx.service 并回查确认。')
  })

  it('停止 → 讲清 systemctl stop + 回查确认', () => {
    expect(systemdActionMessage('stop', 'nginx.service'))
      .toBe('停止 nginx.service？将执行 systemctl stop nginx.service 并回查确认。')
  })

  it('重启 → 讲清 systemctl restart + 服务短暂中断 (与启停文案结构不同)', () => {
    expect(systemdActionMessage('restart', 'nginx.service'))
      .toBe('重启 nginx.service？将执行 systemctl restart nginx.service，期间服务短暂中断。')
  })

  it('unit 名原样透传 (含 user@ / @ 实例语法)', () => {
    expect(systemdActionMessage('start', 'app@prod.service')).toContain('systemctl start app@prod.service')
  })
})

describe('confirmSystemdAction', () => {
  beforeEach(() => {
    confirmMock.mockReset()
  })

  it('启动: 标题「启动服务」+ 按钮「启动」+ info (常规操作不吓人)', async () => {
    confirmMock.mockResolvedValueOnce('confirm')

    await expect(confirmSystemdAction('start', { unitName: 'nginx.service' })).resolves.toBe(true)

    const [msg, title, opts] = confirmMock.mock.calls[0]
    expect(msg).toContain('systemctl start nginx.service')
    expect(title).toBe('启动服务')
    expect(opts.confirmButtonText).toBe('启动')
    expect(opts.type).toBe('info')
    expect(opts.cancelButtonText).toBe('取消')
  })

  it('停止: 标题「停止服务」+ 按钮「停止」+ warning (会中断服务)', async () => {
    confirmMock.mockResolvedValueOnce('confirm')

    await expect(confirmSystemdAction('stop', { unitName: 'nginx.service' })).resolves.toBe(true)

    const [msg, title, opts] = confirmMock.mock.calls[0]
    expect(msg).toContain('systemctl stop nginx.service')
    expect(title).toBe('停止服务')
    expect(opts.confirmButtonText).toBe('停止')
    expect(opts.type).toBe('warning')
  })

  it('重启: 标题「重启服务」+ 按钮「重启」+ warning', async () => {
    confirmMock.mockResolvedValueOnce('confirm')

    await expect(confirmSystemdAction('restart', { unitName: 'nginx.service' })).resolves.toBe(true)

    const [msg, title, opts] = confirmMock.mock.calls[0]
    expect(msg).toContain('期间服务短暂中断')
    expect(title).toBe('重启服务')
    expect(opts.confirmButtonText).toBe('重启')
    expect(opts.type).toBe('warning')
  })

  it('取消 → false (不发起变更)', async () => {
    confirmMock.mockRejectedValueOnce('cancel')

    await expect(confirmSystemdAction('start', { unitName: 'nginx.service' })).resolves.toBe(false)
  })
})

describe('systemdProbeToast', () => {
  it('成功 → success + 当前状态标签', () => {
    expect(systemdProbeToast({ stateLabel: '运行中' })).toEqual({
      type: 'success',
      message: '状态已刷新: 当前运行中'
    })
  })

  it('lastSyncSuccess=true → success', () => {
    expect(systemdProbeToast({ stateLabel: '已停止', lastSyncSuccess: true }).type).toBe('success')
  })

  it('失败 → warning (不再用绿色 success 承载失败) + 失败原因', () => {
    expect(systemdProbeToast({
      stateLabel: '运行中',
      lastSyncSuccess: false,
      lastSyncError: '连接超时'
    })).toEqual({
      type: 'warning',
      message: '状态刷新失败（当前状态未变化）: 连接超时'
    })
  })

  it('失败且无原因 → 兜底「未知原因」', () => {
    expect(systemdProbeToast({ stateLabel: '运行中', lastSyncSuccess: false }).message)
      .toBe('状态刷新失败（当前状态未变化）: 未知原因')
  })

  it('lastSyncSuccess 非 false (null / undefined) → 视为非失败, 走 success (严格 === false 判定)', () => {
    expect(systemdProbeToast({ stateLabel: '未知', lastSyncSuccess: null }).type).toBe('success')
    expect(systemdProbeToast({ stateLabel: '未知' }).type).toBe('success')
  })
})
