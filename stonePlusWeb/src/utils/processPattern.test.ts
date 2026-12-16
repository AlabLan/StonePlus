import { describe, it, expect } from 'vitest'
import { normalizeCwd, matchesCwdPattern, highlightCwdMatch } from './processPattern'

/**
 * 工作目录前缀匹配契约 (v2, 2026-09-22) — 与后端 ProcessPatternSpec.matchesCwd 同语义:
 * 等于配置目录、或位于其下 (前缀 + 边界 "/")。
 * 核心反例: contains 语义会让 /opt/app 命中 /opt/app-backup —— 正是特征匹配 v2 要消除的误匹配。
 */
describe('normalizeCwd', () => {
  it('去尾部斜杠, 根目录保留', () => {
    expect(normalizeCwd('/opt/myapp/')).toBe('/opt/myapp')
    expect(normalizeCwd('/opt/myapp///')).toBe('/opt/myapp')
    expect(normalizeCwd('/')).toBe('/')
  })

  it('trim + 空白转 null', () => {
    expect(normalizeCwd('  /opt/app  ')).toBe('/opt/app')
    expect(normalizeCwd('   ')).toBeNull()
    expect(normalizeCwd(null)).toBeNull()
    expect(normalizeCwd(undefined)).toBeNull()
  })
})

describe('matchesCwdPattern (前缀目录语义)', () => {
  it('等于配置目录或位于其子目录下 → 命中', () => {
    expect(matchesCwdPattern('/opt/myapp', '/opt/myapp')).toBe(true)
    expect(matchesCwdPattern('/opt/myapp/sub/dir', '/opt/myapp')).toBe(true)
    expect(matchesCwdPattern('/opt/myapp/', '/opt/myapp')).toBe(true)
    expect(matchesCwdPattern('/opt/myapp/sub', '/opt/myapp/')).toBe(true)
  })

  it('平级相似路径不命中 (contains 语义的致命缺陷)', () => {
    expect(matchesCwdPattern('/opt/myapp-backup', '/opt/myapp')).toBe(false)
    expect(matchesCwdPattern('/opt/myapp-backup/run', '/opt/myapp')).toBe(false)
    expect(matchesCwdPattern('/opt/myappx', '/opt/myapp')).toBe(false)
  })

  it('realCwd 读不到 → 不命中 (宁可失明不可误绑)', () => {
    expect(matchesCwdPattern(null, '/opt/myapp')).toBe(false)
    expect(matchesCwdPattern(undefined, '/opt/myapp')).toBe(false)
    expect(matchesCwdPattern('', '/opt/myapp')).toBe(false)
    expect(matchesCwdPattern('-', '/opt/myapp')).toBe(false)
  })

  it('特征未配置 → 不命中 (调用方不应调用, 但保持安全)', () => {
    expect(matchesCwdPattern('/opt/myapp', null)).toBe(false)
    expect(matchesCwdPattern('/opt/myapp', '  ')).toBe(false)
  })
})

/**
 * 工作目录命中前缀高亮 (v2.1) — 只认"命中时的开头前缀"。
 * 刻意不复用 highlightPatterns (任意位置子串): /opt/app 不得把 /opt/app-backup 染色,
 * 否则与 matchesCwdPattern 的前缀目录语义自相矛盾。
 */
describe('highlightCwdMatch (命中前缀高亮)', () => {
  it('命中 → 目录前缀包 mark.cmd-hl-cwd, 余下部分原样', () => {
    expect(highlightCwdMatch('/opt/myapp/bin', '/opt/myapp'))
      .toBe('<mark class="cmd-hl-cwd">/opt/myapp</mark>/bin')
    expect(highlightCwdMatch('/opt/myapp', '/opt/myapp'))
      .toBe('<mark class="cmd-hl-cwd">/opt/myapp</mark>')
  })

  it('尾部斜杠两侧归一化后仍按前缀取段', () => {
    expect(highlightCwdMatch('/opt/myapp/', '/opt/myapp'))
      .toBe('<mark class="cmd-hl-cwd">/opt/myapp</mark>/')
    expect(highlightCwdMatch('/opt/myapp/sub', '/opt/myapp/'))
      .toBe('<mark class="cmd-hl-cwd">/opt/myapp</mark>/sub')
  })

  it('平级相似路径不命中 → 不染色 (contains 语义的致命缺陷)', () => {
    expect(highlightCwdMatch('/opt/myapp-backup/run', '/opt/myapp'))
      .toBe('/opt/myapp-backup/run')
  })

  it('特征未配置 / realCwd 空 → 原文转义返回, 不加 mark', () => {
    expect(highlightCwdMatch('/opt/myapp', null)).toBe('/opt/myapp')
    expect(highlightCwdMatch('/opt/myapp', '  ')).toBe('/opt/myapp')
    expect(highlightCwdMatch(null, '/opt/myapp')).toBe('')
    expect(highlightCwdMatch('', '/opt/myapp')).toBe('')
  })

  it('先转义再包 mark — 路径含 HTML 特殊字符无 XSS', () => {
    expect(highlightCwdMatch('/opt/a<b>', '/opt/a<b>'))
      .toBe('<mark class="cmd-hl-cwd">/opt/a&lt;b&gt;</mark>')
    expect(highlightCwdMatch('/opt/a<b>/c', '/opt/a<b>'))
      .toBe('<mark class="cmd-hl-cwd">/opt/a&lt;b&gt;</mark>/c')
  })
})
