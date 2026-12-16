import { describe, expect, it } from 'vitest'
import { mount } from '@vue/test-utils'
import TerminalText from './TerminalText.vue'

describe('TerminalText — wrap 自动换行模式', () => {
  it('默认单行截断: 无 wrap 修饰类', () => {
    const w = mount(TerminalText, { props: { text: 'java -jar app.jar', title: '完整命令行' } })
    expect(w.find('.term-text').classes()).not.toContain('term-text--wrap')
  })

  it('wrap 开启: 根元素带 term-text--wrap 类', () => {
    const w = mount(TerminalText, {
      props: { text: 'java -Xmx4g -jar /opt/very/long/path/app.jar', title: '完整命令行', wrap: true },
    })
    expect(w.find('.term-text').classes()).toContain('term-text--wrap')
  })

  it('wrap 模式不截断: 超过 maxChars 的文本完整展示 (点弹窗看全值的契约不变)', () => {
    const long = 'x'.repeat(200)
    const w = mount(TerminalText, { props: { text: long, title: '完整命令行', wrap: true } })
    expect(w.find('.term-text__inner').text()).toBe(long)
  })

  it('非 wrap 模式维持截断: 超过 maxChars 显示前 N 字符 + 省略号', () => {
    const long = 'x'.repeat(200)
    const w = mount(TerminalText, { props: { text: long, title: '完整命令行' } })
    expect(w.find('.term-text__inner').text()).toBe('x'.repeat(80) + '…')
  })

  it('wrap 模式下高亮 html 原样渲染 (不截断)', () => {
    const w = mount(TerminalText, {
      props: { text: 'java -jar app.jar', html: 'java <mark>-jar</mark> app.jar', title: '完整命令行', wrap: true },
    })
    expect(w.find('.term-text__inner mark').exists()).toBe(true)
  })
})
