import { describe, it, expect } from 'vitest'

import { PROCESS_ACTION_HELP } from '@/constants/processActionHelp'

/**
 * 进程动作二级菜单悬停文案锁 (2026-10-26 v4 二级化).
 * <p>
 * 目标用户懂 Linux kill 语义 — 锁定 kill / kill -9 关键词与"升级/中止"承诺,
 * 防止后续改文案时丢掉与后端实际行为的对齐 (优雅会升级 KILL / 重启停不下来会中止)。
 */
describe('PROCESS_ACTION_HELP', () => {
  it('优雅停止: kill + 30 秒宽限 + 自动改用 kill -9 + 观察 20 秒', () => {
    const t = PROCESS_ACTION_HELP.gracefulStop
    expect(t).toContain('kill')
    expect(t).toContain('30 秒')
    expect(t).toContain('自动改用 kill -9')
    expect(t).toContain('20 秒')
  })

  it('强制停止: kill -9 + 无收尾', () => {
    const t = PROCESS_ACTION_HELP.forceStop
    expect(t).toContain('kill -9')
    expect(t).toContain('无收尾')
  })

  it('优雅重启: 先 kill + 停稳确认 + 中止承诺', () => {
    const t = PROCESS_ACTION_HELP.gracefulRestart
    expect(t).toContain('kill')
    expect(t).toContain('停稳')
    expect(t).toContain('中止')
  })

  it('强制重启: 先 kill -9 + 停稳确认', () => {
    const t = PROCESS_ACTION_HELP.forceRestart
    expect(t).toContain('kill -9')
    expect(t).toContain('停稳')
  })
})
