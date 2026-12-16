import { describe, it, expect, vi, beforeEach } from 'vitest'

// 只 mock ElMessageBox (命令式弹窗 API); 共享层用 ElMessageBox() 与 ElMessageBox.confirm() 两种形态
const { messageBoxMock, confirmMock } = vi.hoisted(() => ({
  messageBoxMock: vi.fn(),
  confirmMock: vi.fn()
}))
vi.mock('element-plus', async (importOriginal) => {
  const mod = await importOriginal<typeof import('element-plus')>()
  return { ...mod, ElMessageBox: Object.assign(messageBoxMock, { confirm: confirmMock }) }
})

import {
  confirmStartProcess,
  confirmStopProcess,
  confirmRestartProcess,
  pidSuffix,
  startCommandSummary,
  stopStrategyText,
  stopStrategyBrief,
  processProbeToast
} from '@/utils/processActionConfirm'

describe('pidSuffix', () => {
  it('有 PID → " (PID=123)" 前导空格 (直接拼在服务名后)', () => {
    expect(pidSuffix(123)).toBe(' (PID=123)')
  })

  it('字符串 PID 保留 (VO 出参为 number, 兜底 string)', () => {
    expect(pidSuffix('456')).toBe(' (PID=456)')
  })

  it('null / undefined / 空串 / 纯空白 → 空串 (不拼出 "(PID=null)")', () => {
    expect(pidSuffix(null)).toBe('')
    expect(pidSuffix(undefined)).toBe('')
    expect(pidSuffix('')).toBe('')
    expect(pidSuffix('   ')).toBe('')
  })
})

describe('stopStrategyText', () => {
  it('配了自定义停止命令 → 展开命令原文 (对齐实际执行行为)', () => {
    expect(stopStrategyText('/opt/app/bin/stop.sh'))
      .toBe('将执行已配置的停止命令：/opt/app/bin/stop.sh')
  })

  it('未配置 → 默认优雅策略文案', () => {
    expect(stopStrategyText(null))
      .toBe('默认策略：先通知进程自行退出并等待，超时后自动改用 kill -9 强制结束')
  })

  it('纯空白视为未配置', () => {
    expect(stopStrategyText('   ')).toContain('默认策略')
  })
})

describe('stopStrategyBrief', () => {
  it('配了 → 缩略 (重启确认框不展开多行命令)', () => {
    expect(stopStrategyBrief('a.sh\nb.sh')).toBe('执行已配置的停止命令')
  })

  it('未配 → 默认优雅停止缩略文案', () => {
    expect(stopStrategyBrief(undefined)).toBe('默认优雅停止（超时后自动改用 kill -9）')
  })
})

describe('startCommandSummary', () => {
  it('配了启动命令 → 展开原文', () => {
    expect(startCommandSummary('java -jar a.jar')).toBe('将执行启动命令：java -jar a.jar')
  })

  it('未配置 → 说明按匹配特征接管 (列表页此前缺失的提示)', () => {
    expect(startCommandSummary(null)).toBe('未配置启动命令，将按匹配特征直接接管进程')
  })
})

describe('confirmStopProcess', () => {
  beforeEach(() => {
    messageBoxMock.mockReset()
  })

  it('优雅停止: 标题「停止服务」+ 确认按钮缺省「停止」+ 观察窗默认不观察 (0)', async () => {
    messageBoxMock.mockResolvedValueOnce('confirm')

    const r = await confirmStopProcess({ name: 'myapp', mainPid: 31823, execStop: '/opt/stop.sh' })

    expect(r.confirmed).toBe(true)
    expect(r.reviveWatchSeconds).toBe(0)
    const opts = messageBoxMock.mock.calls[0][0]
    expect(opts.title).toBe('停止服务')
    expect(opts.confirmButtonText).toBe('停止')
    expect(opts.type).toBe('warning')
    expect(opts.message).toBeTruthy()
  })

  it('强制停止: 标题与按钮均为「强制停止」', async () => {
    messageBoxMock.mockResolvedValueOnce('confirm')

    await confirmStopProcess({ name: 'myapp', mainPid: 1 }, { force: true })

    const opts = messageBoxMock.mock.calls[0][0]
    expect(opts.title).toBe('强制停止')
    expect(opts.confirmButtonText).toBe('强制停止')
  })

  it('取消 → confirmed=false (不发起停止)', async () => {
    messageBoxMock.mockRejectedValueOnce('cancel')

    const r = await confirmStopProcess({ name: 'myapp' })

    expect(r.confirmed).toBe(false)
  })
})

describe('confirmStartProcess', () => {
  beforeEach(() => {
    messageBoxMock.mockReset()
  })

  it('确认 → confirmed=true + debug 默认 false (正常启动档)', async () => {
    messageBoxMock.mockResolvedValueOnce('confirm')

    const r = await confirmStartProcess({ name: 'myapp', execStart: 'java -jar a.jar' })

    expect(r).toEqual({ confirmed: true, debug: false })
    const opts = messageBoxMock.mock.calls[0][0]
    expect(opts.title).toBe('启动服务')
    expect(opts.confirmButtonText).toBe('启动')
  })

  it('取消 → confirmed=false (不发起启动)', async () => {
    messageBoxMock.mockRejectedValueOnce('cancel')

    const r = await confirmStartProcess({ name: 'myapp' })

    expect(r.confirmed).toBe(false)
  })
})

describe('confirmRestartProcess', () => {
  beforeEach(() => {
    confirmMock.mockReset()
  })

  it('优雅重启: 标题「重启」+ 按钮「重启」+ warning + 优雅策略行', async () => {
    confirmMock.mockResolvedValueOnce('confirm')

    const ok = await confirmRestartProcess({ name: 'myapp', mainPid: 9, execStop: 'x.sh' })

    expect(ok).toBe(true)
    const [msg, title, opts] = confirmMock.mock.calls[0]
    expect(msg).toBeTruthy()
    expect(title).toBe('重启')
    expect(opts.confirmButtonText).toBe('重启')
    expect(opts.cancelButtonText).toBe('取消')
    expect(opts.type).toBe('warning')
  })

  it('强制重启 (v4): 标题「强制重启」+ 策略行写 kill -9 (不再写默认优雅停止)', async () => {
    confirmMock.mockResolvedValueOnce('confirm')

    const ok = await confirmRestartProcess({ name: 'myapp', mainPid: 9 }, { force: true })

    expect(ok).toBe(true)
    const [msg, title] = confirmMock.mock.calls[0]
    expect(title).toBe('强制重启')
    const html = String(msg?.children?.[1]?.children ?? '')
    expect(html).toContain('kill -9')
    expect(html).not.toContain('默认优雅停止')
  })

  it('恢复正常启动 (调试 banner 入口): 标题与按钮均为「恢复正常启动」', async () => {
    confirmMock.mockResolvedValueOnce('confirm')

    await confirmRestartProcess({ name: 'myapp' }, { toNormal: true })

    const [, title, opts] = confirmMock.mock.calls[0]
    expect(title).toBe('恢复正常启动')
    expect(opts.confirmButtonText).toBe('恢复正常启动')
  })

  it('取消 → false', async () => {
    confirmMock.mockRejectedValueOnce('cancel')

    await expect(confirmRestartProcess({ name: 'myapp' })).resolves.toBe(false)
  })
})

describe('processProbeToast', () => {
  it('ALIVE → success + 「运行正常」', () => {
    expect(processProbeToast({ status: 'ALIVE', message: '进程存活 (PID=1234)' })).toEqual({
      type: 'success',
      message: '探活: 运行正常 — 进程存活 (PID=1234)'
    })
  })

  it('REBIND (自愈成功) → success + 「已自动接管新进程」', () => {
    const t = processProbeToast({ status: 'REBIND', message: 'PID 12 → 34' })
    expect(t.type).toBe('success')
    expect(t.message).toBe('探活: 已自动接管新进程 — PID 12 → 34')
  })

  it('FAILED → warning (不再配绿色成功图标)', () => {
    const t = processProbeToast({ status: 'FAILED', message: 'kill -0 不可达' })
    expect(t.type).toBe('warning')
    expect(t.message).toBe('探活: 进程已退出，已标记为失败 — kill -0 不可达')
  })

  it('DRIFT_MULTI → warning', () => {
    expect(processProbeToast({ status: 'DRIFT_MULTI', message: '候选=3' }).type).toBe('warning')
  })

  it('SKIPPED (当前状态无需探活) → info', () => {
    expect(processProbeToast({ status: 'SKIPPED', message: '非 ACTIVE' }).type).toBe('info')
  })

  it('未知状态 → info + 回退状态原文 (不假装成功)', () => {
    expect(processProbeToast({ status: 'NEW_STATE', message: 'm' })).toEqual({
      type: 'info',
      message: '探活: NEW_STATE — m'
    })
  })
})
