import { describe, expect, it } from 'vitest'
import { EditorView, basicSetup } from 'codemirror'
import { getSearchQuery, replaceAll, search, searchPanelOpen, setSearchQuery } from '@codemirror/search'
import { buildSearchQuery, collectMatches } from './editorSearch'

/**
 * 查找功能的**集成**测试 — 用真实 EditorView (happy-dom) 验证
 * "basicSetup + search()" 这套装配在不用 CodeMirror 原生面板时的实际行为。
 *
 * <p>为什么值得单独一组: 组件里查找条是自绘的, 但底下的命中高亮与替换仍然走
 * `@codemirror/search`。库有一个反直觉行为 (见最后一组用例) —— 光读类型声明看不出来,
 * 只有把真实 view 跑起来才能确证, 而它正是组件里 `matchNavigable` 存在的唯一理由。
 */

function mountView(doc: string): EditorView {
  const parent = document.createElement('div')
  document.body.appendChild(parent)
  return new EditorView({
    parent,
    doc,
    extensions: [basicSetup, search()]
  })
}

/** 与组件里 matchNavigable 完全同口径的判定 */
function navigable(view: EditorView): boolean {
  const q = getSearchQuery(view.state)
  return q.valid && collectMatches(q, view.state).matches.length > 0
}

describe('查找装配 (basicSetup + search)', () => {
  it('basicSetup 与 search() 可以共存并挂载', () => {
    const view = mountView('hello error world')
    expect(view.state.doc.toString()).toBe('hello error world')
    expect(typeof getSearchQuery(view.state).valid).toBe('boolean')
    view.destroy()
  })

  it('setSearchQuery 往返 + 命中扫描一致', () => {
    const view = mountView('err one err two')
    view.dispatch({ effects: setSearchQuery.of(buildSearchQuery({ search: 'err' })) })
    const q = getSearchQuery(view.state)
    expect(q.search).toBe('err')
    expect(q.literal).toBe(true)
    expect(collectMatches(q, view.state).matches).toHaveLength(2)
    view.destroy()
  })

  it('有效查询 + 有匹配: replaceAll 正常替换, 且不会带出原生面板', () => {
    const view = mountView('err one err two')
    view.dispatch({ effects: setSearchQuery.of(buildSearchQuery({ search: 'err', replace: 'OK' })) })
    expect(replaceAll(view)).toBe(true)
    expect(view.state.doc.toString()).toBe('OK one OK two')
    expect(searchPanelOpen(view.state)).toBe(false)
    expect(view.dom.querySelector('.cm-panel')).toBeNull()
    view.destroy()
  })
})

/**
 * 这一组是**库行为的证据**, 不是我们的功能。
 *
 * <p>`@codemirror/search` 的 searchCommand 包装器是:
 * `state && state.query.spec.valid ? f(view, state) : openSearchPanel(view)` ——
 * 也就是说**查询无效时, findNext / replaceAll 会转去打开它自带的英文搜索面板**,
 * 而不是安静地失败。我们的查找条是自绘的, 一旦漏进这条路径, 用户就会看到一个
 * 风格完全不同的面板叠在编辑器里。组件里的 `matchNavigable` 就是为堵它而存在。
 *
 * <p>下面的断言同时锁住两端: "UI 判定会禁用" 与 "不禁用的话库确实会弹面板"。
 * 如果将来库改了行为 (不再弹面板), 这组测试会失败 —— 那就是重新评估 matchNavigable 的信号。
 */
describe('库的陷阱: 查询无效时库会改去打开原生面板', () => {
  const invalidSpecs = [
    { name: '空查询', spec: { search: '', replace: 'OK' } },
    { name: '非法正则 (用户正敲到一半)', spec: { search: '[', regexp: true, replace: 'OK' } }
  ]

  for (const { name, spec } of invalidSpecs) {
    it(`${name} → UI 判定为不可用, 且确证库会弹面板`, () => {
      const view = mountView('err one')
      view.dispatch({ effects: setSearchQuery.of(buildSearchQuery(spec)) })

      // ① UI 层会禁用导航 / 替换
      expect(navigable(view)).toBe(false)

      // ② 如果没禁用, 库就会弹出原生面板 (这就是必须禁用的原因)
      replaceAll(view)
      expect(searchPanelOpen(view.state)).toBe(true)
      expect(view.dom.querySelector('.cm-panel')).not.toBeNull()
      view.destroy()
    })
  }

  it('对照: 有效查询 + 0 匹配是安全的 (库不会弹面板, 只是返回 false)', () => {
    const view = mountView('err one')
    view.dispatch({ effects: setSearchQuery.of(buildSearchQuery({ search: 'zzz', replace: 'OK' })) })
    expect(replaceAll(view)).toBe(false)
    expect(searchPanelOpen(view.state)).toBe(false)
    view.destroy()
  })
})
