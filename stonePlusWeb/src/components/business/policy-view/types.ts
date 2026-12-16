import type { PolicyLineView } from '@/api/permission'

/**
 * CasbinPolicyView 的共享类型 (script setup 不允许 ES module 导出, 独立成文件).
 */

/** 口径 segmented 键. */
export type PolicyScopeKey = 'published' | 'draft' | 'diff'

/** 双口径 p 数据源 (policy-view: published + draft; 快照: draft = null). */
export interface PolicyDualSource {
  published: PolicyLineView[]
  draft: { hasDraft: boolean; p: PolicyLineView[] | null } | null
}

/** [meta] 底栏信息. */
export interface PolicyViewMeta {
  /** 口径来源文案 (如 "实时策略视图" / "快照: xxx"). */
  source?: string
  time?: string | null
  checksum?: string | null
  remark?: string | null
  /** 差异态小注 (如 "草稿 ↔ 生效" / "快照 ↔ 当前生效"). */
  diffLabel?: string
  extra?: string
}
