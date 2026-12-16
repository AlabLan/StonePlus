import { h, type VNode } from 'vue'

/**
 * 批量移出确认框的逐实例明细表 (2026-11-09).
 * <p>
 * ElMessageBox 内容挂在 body 下, 组件 scoped 样式够不到 — 全部走内联样式;
 * 加入/移出两个场景 (BindBatchView op=remove 与 TopoInstanceTable 勾选批量条) 共用本构建器,
 * 文案与列结构一处维护。文案原则见 code-index/frontend/views-topo.md:
 * 逐实例列出「将从哪移出什么」, ≥7 个折叠为前 6 个 + 折行。
 */
export interface RemoveRowMeta {
  processName: string
  /** 当前所属服务集名 (未绑行为空串) */
  serviceName: string
  /** 当前所在集群名列表 (移出服务集时用于展示"同时清空 N 个集群记录") */
  clusterNames: string[]
}

const INK = 'var(--el-text-color-secondary, #909399)'
const HAIR = 'var(--el-border-color-lighter, #ebeef5)'
const FILL = 'var(--el-fill-color-light, #f5f7fa)'

/** 单元格内联样式 */
const cellStyle = (extra = '') =>
  `text-align:left;padding:5px 10px;border-bottom:1px solid ${HAIR};font-size:12.5px;line-height:1.5;${extra}`

/** 明细表: 头 = 实例 / 所属服务集 / (集群记录清空 | 移出集群), 行随 metas */
export function removeDetailTable(
  metas: RemoveRowMeta[],
  opts: { mode: 'svc' | 'clu'; clusterName?: string; cap?: number }
): VNode {
  const { mode, clusterName = '', cap = 6 } = opts
  const headers = mode === 'svc' ? ['实例', '所属服务集', '集群记录'] : ['实例', '所属服务集', '移出集群']

  const headerRow = h(
    'tr',
    null,
    headers.map((t) =>
      h(
        'th',
        {
          style: `${cellStyle(`position:sticky;top:0;background:${FILL};color:${INK};font-weight:500;white-space:nowrap;border-bottom:1px solid ${HAIR};`)}`
        },
        t
      )
    )
  )

  const shown = metas.slice(0, cap)
  const bodyRows = shown.map((m) => {
    const last =
      mode === 'svc'
        ? m.clusterNames.length
          ? `清空 ${m.clusterNames.length} 个`
          : '—'
        : `「${clusterName}」`
    return h('tr', null, [
      h('td', { style: cellStyle('font-weight:600;white-space:nowrap;') }, m.processName),
      h('td', { style: cellStyle('word-break:break-all;') }, m.serviceName || '—'),
      h('td', { style: cellStyle(`color:${INK};white-space:nowrap;`) }, last)
    ])
  })

  const rest = metas.length - shown.length
  if (rest > 0) {
    bodyRows.push(
      h('tr', null, [
        h('td', { style: cellStyle(`color:${INK};`) , colspan: 3 }, `……等共 ${metas.length} 个实例`)
      ])
    )
  }

  return h(
    'div',
    { style: `max-height:240px;overflow:auto;border:1px solid ${HAIR};border-radius:6px;margin-top:8px;` },
    [h('table', { style: 'width:100%;border-collapse:collapse;' }, [h('thead', null, [headerRow]), h('tbody', null, bodyRows)])]
  )
}

/** 确认框整段消息 = 引导句 + 明细表 (文案口径与单实例移出确认一致) */
export function removeConfirmMessage(
  metas: RemoveRowMeta[],
  opts: { mode: 'svc' | 'clu'; clusterName?: string }
): VNode {
  const { mode, clusterName = '' } = opts
  const intro =
    mode === 'svc'
      ? `将把以下 ${metas.length} 个实例移出服务集，并同时清空它们的所在集群记录。通用服务本身不受影响：进程不会停止，之后可随时重新加入。`
      : `将把以下 ${metas.length} 个实例移出集群「${clusterName}」。只解除实例与集群的关联：实例仍属于其服务集，进程不会停止。若它们不在其他集群，之后会显示为「未指定集群」。`
  return h('div', null, [
    h('p', { style: 'margin:0;font-size:13px;line-height:1.6;' }, intro),
    removeDetailTable(metas, { mode, clusterName })
  ])
}

/**
 * 批量条移出关键词确认整段消息 (SPEC_TOPO_BATCH_BAR_UX §5): removeConfirmMessage 基础上
 * 追加一行「输入「移出」以确认」提示 — 与 confirmDeleteWithKeyword(keyword=「移出」) 配套,
 * 明细表 + 关键词输入合并为单弹窗。行内单实例移出不走这里 (轻确认框, 不加关键词门槛)。
 */
export function removeKeywordConfirmMessage(
  metas: RemoveRowMeta[],
  opts: { mode: 'svc' | 'clu'; clusterName?: string }
): VNode {
  return h('div', null, [
    removeConfirmMessage(metas, opts),
    h(
      'p',
      { style: 'margin:10px 0 0;font-size:13px;line-height:1.6;color:var(--el-color-danger);font-weight:600;' },
      `输入「移出」以确认本次批量移出（${metas.length} 个实例）`
    )
  ])
}
