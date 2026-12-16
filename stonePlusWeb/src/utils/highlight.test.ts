import { describe, expect, it } from 'vitest'
import { escapeHtml, highlightPatterns } from './highlight'

describe('escapeHtml', () => {
  it('escapes HTML special chars', () => {
    expect(escapeHtml('<a href="x">&\'')).toBe('&lt;a href=&quot;x&quot;&gt;&amp;&#39;')
  })

  it('keeps plain text unchanged', () => {
    expect(escapeHtml('java -jar app.jar --port 8080')).toBe('java -jar app.jar --port 8080')
  })
})

describe('highlightPatterns', () => {
  it('highlights single pattern with color 0', () => {
    const html = highlightPatterns('java -jar myapp.jar', ['java'])
    expect(html).toBe('<mark class="cmd-hl-0">java</mark> -jar myapp.jar')
  })

  it('uses different colors for multiple patterns', () => {
    const html = highlightPatterns('java -jar myapp.jar --port 8080', ['java', 'myapp.jar'])
    expect(html).toContain('<mark class="cmd-hl-0">java</mark>')
    expect(html).toContain('<mark class="cmd-hl-1">myapp.jar</mark>')
  })

  it('highlights all occurrences of each pattern', () => {
    const html = highlightPatterns('java -jar a.jar; java -jar b.jar', ['java'])
    expect(html).toBe(
      '<mark class="cmd-hl-0">java</mark> -jar a.jar; <mark class="cmd-hl-0">java</mark> -jar b.jar')
  })

  it('longer pattern wins when overlapping (color follows its own pattern order)', () => {
    const html = highlightPatterns('run myapp.jar now', ['app', 'myapp.jar'])
    // 长词 myapp.jar 优先整体命中; 颜色按特征输入顺序: myapp.jar 是第 2 个 → cmd-hl-1
    expect(html).toBe('run <mark class="cmd-hl-1">myapp.jar</mark> now')
  })

  it('escapes HTML in text before highlighting (XSS safe)', () => {
    const html = highlightPatterns('<script>alert(1)</script> java', ['java'])
    expect(html).toBe('&lt;script&gt;alert(1)&lt;/script&gt; <mark class="cmd-hl-0">java</mark>')
    expect(html).not.toContain('<script>')
  })

  it('returns escaped text when no patterns', () => {
    expect(highlightPatterns('<b>x</b>', [])).toBe('&lt;b&gt;x&lt;/b&gt;')
    expect(highlightPatterns('<b>x</b>', undefined)).toBe('&lt;b&gt;x&lt;/b&gt;')
  })

  it('returns empty string for null/undefined text', () => {
    expect(highlightPatterns(undefined, ['java'])).toBe('')
    expect(highlightPatterns(null as unknown as string, ['java'])).toBe('')
  })

  it('ignores blank / whitespace patterns', () => {
    const html = highlightPatterns('java -jar x.jar', ['java', '   ', ''])
    expect(html).toContain('<mark class="cmd-hl-0">java</mark>')
    expect(html).not.toContain('cmd-hl-1')
  })
})
