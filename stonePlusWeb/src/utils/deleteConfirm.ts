import { ElMessageBox } from 'element-plus'
import type { VNode } from 'vue'

export interface DeleteConfirmOptions {
  /** 对话框标题 (如「强制删除纳管」) */
  title: string
  /** 说明文案 (含不可恢复 / 孤儿语义提示); 支持 VNode (逐实例明细表等复杂内容直接透传 ElMessageBox) */
  message: string | VNode
  /** 需输入的关键字, 默认「删除」 (关键词跟动作词走的先例: 覆盖 / 移出) */
  keyword?: string
  /** 确认钮文案, 默认「确认删除」 (与 keyword 对应, 如「确认移出 N 个」) */
  confirmButtonText?: string
}

/**
 * GitHub 风格删除确认: 用户必须输入关键字 (默认中文「删除」) 才能确认, 否则不发起删除请求.
 * <p>
 * 用于强制删除类高危操作 — 纯 confirm 弹窗防不住手滑, 输入关键字强制用户过一遍脑.
 * message 支持 VNode (SPEC_TOPO_BATCH_BAR_UX §5): 逐实例明细表与关键词输入合并为单弹窗.
 *
 * @returns true = 已输入关键字并确认; false = 取消 / 输入错误后取消
 */
export async function confirmDeleteWithKeyword(opts: DeleteConfirmOptions): Promise<boolean> {
  const kw = opts.keyword ?? '删除'
  try {
    await ElMessageBox.prompt(opts.message, opts.title, {
      type: 'warning',
      inputPlaceholder: `请输入「${kw}」以确认`,
      // 输入错误时点确认不通过 (不关闭弹窗, 不发起删除), 符合 GitHub 语义
      inputValidator: (v: string) => (v === kw) || `请输入「${kw}」两个字以确认`,
      confirmButtonText: opts.confirmButtonText ?? '确认删除',
      cancelButtonText: '取消',
      confirmButtonClass: 'el-button--danger'
    })
    return true
  } catch {
    // 取消 / 关闭弹窗 → 不发起删除
    return false
  }
}
