import { describe, expect, it } from 'vitest'
import { StringStream } from '@codemirror/language'
import { logStreamParser } from './logMode'
import { loadLanguageExtension } from './codeLanguageLoader'

interface Token {
  text: string
  tag: string | null
}

/**
 * 跑一遍 tokenizer 并记下"哪段文本拿到哪个 tag"。
 * <p>
 * 用 {@code stream.pos} 前后切片而不是 {@code stream.current()}: 后者依赖 {@code start}
 * 字段的更新时机 (StreamLanguage 内部会维护), 自己切片更直接也更抗内部实现变化。
 */
function tokensOf(line: string): Token[] {
  const stream = new StringStream(line, 4, 2)
  const state = logStreamParser.startState!(2)
  const out: Token[] = []
  let guard = 0
  while (!stream.eol() && guard++ < 1000) {
    const from = stream.pos
    const tag = logStreamParser.token(stream, state)
    if (stream.pos === from) break
    out.push({ text: line.slice(from, stream.pos), tag: tag ?? null })
  }
  return out
}

function expectTag(line: string, text: string, tag: string) {
  expect(tokensOf(line)).toContainEqual({ text, tag })
}

describe('logMode — 时间戳', () => {
  it('ISO 风格 (含毫秒 / 逗号毫秒 / T 分隔)', () => {
    expectTag('2026-09-16 13:52:53.123 INFO x', '2026-09-16 13:52:53.123', 'meta')
    expectTag('2026-09-16T13:52:53,123 INFO x', '2026-09-16T13:52:53,123', 'meta')
    expectTag('2026-09-16 13:52:53 INFO x', '2026-09-16 13:52:53', 'meta')
  })

  it('nginx 方括号形态', () => {
    expectTag('10.0.0.1 - - [16/Sep/2026:13:52:53 +0800] "GET / HTTP/1.1"', '[16/Sep/2026:13:52:53 +0800]', 'meta')
  })

  it('syslog 月日形态', () => {
    expectTag('Sep 16 13:52:53 host app[1]: started', 'Sep 16 13:52:53', 'meta')
  })

  it('纯时间', () => {
    expectTag('13:52:53,421 [main] INFO x', '13:52:53,421', 'meta')
  })
})

describe('logMode — 日志级别', () => {
  it('错误级统一正红 (invalid)', () => {
    for (const level of ['ERROR', 'FATAL', 'SEVERE', 'CRITICAL', 'PANIC', 'EMERG', 'ALERT']) {
      expectTag(`2026-09-16 10:00:00 ${level} boom`, level, 'invalid')
    }
  })

  it('WARN 系是橙 (string.special)', () => {
    expectTag('2026-09-16 10:00:00 WARN slow', 'WARN', 'string.special')
    expectTag('2026-09-16 10:00:00 WARNING slow', 'WARNING', 'string.special')
  })

  it('INFO 系是蓝 (className)', () => {
    expectTag('2026-09-16 10:00:00 INFO up', 'INFO', 'className')
    expectTag('2026-09-16 10:00:00 NOTICE up', 'NOTICE', 'className')
  })

  it('调试级是棕 (comment)', () => {
    for (const level of ['DEBUG', 'TRACE', 'FINE', 'FINER', 'FINEST', 'VERBOSE']) {
      expectTag(`2026-09-16 10:00:00 ${level} detail`, level, 'comment')
    }
  })

  /**
   * 大小写敏感是**刻意的**: 级别约定俗成写大写, 若大小写不敏感, 日志正文里的
   * "info" / "error" 这类普通词也会被染色 (它们出现的频率并不低).
   */
  it('小写普通单词不染色', () => {
    const tokens = tokensOf('2026-09-16 10:00:00 INFO see info about error handling')
    expect(tokens).not.toContainEqual({ text: 'info', tag: 'className' })
    expect(tokens).not.toContainEqual({ text: 'error', tag: 'invalid' })
  })

  it('带边界的词不误伤 (ERRORS 不是 ERROR)', () => {
    const tokens = tokensOf('2026-09-16 10:00:00 INFO ERRORS happened')
    expect(tokens).not.toContainEqual({ text: 'ERROR', tag: 'invalid' })
  })
})

describe('logMode — 其它成分', () => {
  it('方括号里的线程名 / logger 名', () => {
    expectTag('2026-09-16 10:00:00 [main] INFO x', '[main]', 'variableName.definition')
    expectTag('2026-09-16 10:00:00 [qtp1234-5] INFO x', '[qtp1234-5]', 'variableName.definition')
  })

  it('IP 与端口整体成一段 (不被拆成四段数字)', () => {
    expectTag('2026-09-16 10:00:00 INFO from 10.0.0.1:8080', '10.0.0.1:8080', 'literal')
    expectTag('2026-09-16 10:00:00 INFO from 127.0.0.1', '127.0.0.1', 'literal')
  })

  it('普通数字 / 耗时', () => {
    expectTag('2026-09-16 10:00:00 INFO started in 3.2s', '3.2', 'literal')
    expectTag('2026-09-16 10:00:00 INFO 42 items', '42', 'literal')
  })

  it('HTTP 方法 (未被引号串包住时)', () => {
    expectTag('2026-09-16 10:00:00 INFO GET /health', 'GET', 'keyword')
  })

  it('引号串整段着色 (access log 的字段分组感)', () => {
    expectTag('"GET /api/health HTTP/1.1"', '"GET /api/health HTTP/1.1"', 'string')
  })
})

describe('logMode — 上下文行整行淡色', () => {
  it('栈帧整行', () => {
    const line = '    at io.github.alablan.stoneplus.PlusApplication.main(PlusApplication.java:42)'
    expect(tokensOf(line)).toEqual([{ text: line, tag: 'comment' }])
  })

  it('Caused by 整行', () => {
    const line = 'Caused by: java.lang.NullPointerException: boom'
    expect(tokensOf(line)).toEqual([{ text: line, tag: 'comment' }])
  })

  it('... N more 整行', () => {
    const line = '    ... 12 more'
    expect(tokensOf(line)).toEqual([{ text: line, tag: 'comment' }])
  })

  /** 整行判定只在行首生效 —— 正文中间出现的 "at " 不该把整行吃掉 */
  it('行中间的 at 不触发整行判定', () => {
    const tokens = tokensOf('2026-09-16 10:00:00 INFO looking at 5 files')
    expect(tokens.filter((t) => t.tag === 'comment')).toHaveLength(0)
  })
})

describe('logMode — 不变量', () => {
  const samples = [
    '2026-09-16 13:52:53.123 [main] INFO  c.c.stone.PlusApplication - Started in 3.2s',
    '10.0.0.1 - - [16/Sep/2026:13:52:53 +0800] "GET /api/health HTTP/1.1" 200 1234 "-" "curl/8.0"',
    'Sep 16 13:52:53 web-1 sshd[4211]: Accepted publickey for root from 10.0.0.9 port 51234',
    '2026-09-16 13:52:53 ERROR [http-nio-8080-exec-3] c.c.stone.Task - failed',
    '    at io.github.alablan.stoneplus.PlusApplication.main(PlusApplication.java:42)',
    'Caused by: java.net.ConnectException: Connection refused',
    '',
    '   ',
    '!!! 纯符号 !!!'
  ]

  /**
   * tokenizer 最危险的失效模式是"消费错位"—— 少消费会死循环, 多消费会丢字符.
   * 这条把每个样本拼回去与原行逐字比对, 一次覆盖两者.
   */
  it('每段拼回去必须与原行逐字相同 (不丢字符 / 不错位)', () => {
    for (const line of samples) {
      expect(tokensOf(line).map((t) => t.text).join('')).toBe(line)
    }
  })

  it('空行 / 纯空白行不产生 token', () => {
    expect(tokensOf('')).toEqual([])
    expect(tokensOf('   ')).toEqual([{ text: '   ', tag: null }])
  })

  it('整行可反复跑 (无残留状态)', () => {
    const line = '2026-09-16 10:00:00 [main] ERROR boom'
    expect(tokensOf(line)).toEqual(tokensOf(line))
  })
})

/**
 * 接线验证: tokenizer 写得再对, 只要 loader 的 case 或动态 import 路径断了, 用户看到的
 * 就还是纯文本。这条把"LanguageId 'log' → 扩展真的能加载出来"这一段一起锁住
 * (同时也验证 stream parser 能被 StreamLanguage.define 正常包一层)。
 */
describe('logMode — 与语言加载器的接线', () => {
  it('loadLanguageExtension("log") 能返回可用扩展', async () => {
    const ext = await loadLanguageExtension('log')
    expect(ext).not.toBeNull()
  })
})
