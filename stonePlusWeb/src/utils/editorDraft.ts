/**
 * 文件在线编辑的本地工作副本 (V13.4)。
 *
 * <p><b>定位: 纯兜底</b>。远端文件永远是真相源 — 本地副本只在"浏览器崩了 / 标签页被杀"
 * 时留个痕迹, 恢复动作必须由用户显式触发 (对比窗口里查看), <b>绝不自动回塞编辑器</b>:
 * 自动回塞正是 V13 那套「发现未保存草稿 + 恢复草稿」体验翻车的根因之一
 * (草稿最多比编辑器晚 800ms, 点「恢复草稿」会静默回滚刚敲的字)。
 *
 * <p><b>为什么 key 里不带 baselineMd5</b>: 保存成功后 md5 会变, 带 md5 的 key 立刻漂移,
 * 于是出现「用新 md5 生成的 key 去删旧草稿」— 删的是不存在的条目, 旧草稿永久残留、
 * 下次打开又"复活"。现在 key 只由 hostId + accountId + path 决定 (一个文件一个坑,
 * 删除不可能删错), baseline 降级为载荷字段, 供"这份副本基于哪个远端版本"判断。
 *
 * <p>本文件零 CodeMirror 依赖, 纯 localStorage 语义 —— 单测不需要拉起编辑器。
 */

/** 工作副本定位 (同一个远端文件在同一账号下只有一个坑位) */
export interface EditorDraftRef {
  hostId: string
  accountId: string
  path: string
}

/** 工作副本载荷 */
export interface EditorDraft {
  content: string
  /** 写入时刻 (ms since epoch) */
  savedAt: number
  /**
   * 写入时远端文件的 md5 — 判断编辑期间远端是否被别人改过。
   * null = 未计算 (大文件只读预览不再触发 md5sum 全文件扫描, 2026-10-27 起)。
   */
  baselineMd5: string | null
}

export const EDITOR_DRAFT_PREFIX = 'file-editor-draft:'

/** 工作副本存活期 — 超过即视为陈旧, 读到就清 */
export const EDITOR_DRAFT_TTL_MS = 24 * 60 * 60 * 1000

/** 坑位 key — 只由 hostId + accountId + path 决定 (刻意不含 md5, 见文件头注释) */
export function editorDraftKey(ref: EditorDraftRef): string {
  return `${EDITOR_DRAFT_PREFIX}${ref.hostId}:${ref.accountId}:${ref.path}`
}

/**
 * 写入工作副本。配额满 / 隐私模式一律静默 —
 * 兜底能力缺失不该阻塞编辑 (同 V13 口径)。
 */
export function writeEditorDraft(
  ref: EditorDraftRef,
  content: string,
  baselineMd5: string | null,
  now: number = Date.now()
): void {
  try {
    const payload: EditorDraft = { content, savedAt: now, baselineMd5 }
    localStorage.setItem(editorDraftKey(ref), JSON.stringify(payload))
  } catch {
    // localStorage 满 / 隐私模式 — 静默
  }
}

/**
 * 读取工作副本; 不存在 / 已过期 / 载荷损坏一律返回 null
 * (过期与损坏顺手清掉, 避免陈货永久占坑)。
 */
export function readEditorDraft(ref: EditorDraftRef, now: number = Date.now()): EditorDraft | null {
  const key = editorDraftKey(ref)
  let raw: string | null
  try {
    raw = localStorage.getItem(key)
  } catch {
    return null
  }
  if (!raw) return null
  let parsed: unknown
  try {
    parsed = JSON.parse(raw)
  } catch {
    clearEditorDraft(ref)
    return null
  }
  const draft = normalize(parsed)
  if (!draft) {
    clearEditorDraft(ref)
    return null
  }
  if (now - draft.savedAt > EDITOR_DRAFT_TTL_MS) {
    clearEditorDraft(ref)
    return null
  }
  return draft
}

/** 清掉工作副本 (保存成功 / 用户明确丢弃 / 载荷损坏时调) */
export function clearEditorDraft(ref: EditorDraftRef): void {
  try {
    localStorage.removeItem(editorDraftKey(ref))
  } catch {
    // 同上 — 静默
  }
}

/**
 * 清理过期工作副本 — 编辑器打开时跑一次。
 *
 * <p>为什么需要: {@link readEditorDraft} 只在"被读到"时才判过期, 而"从不再打开的文件"
 * 的坑位永远不会被读到, 会永久堆在 localStorage 里。只动本前缀下的 key, 不碰别人的数据。
 *
 * @return 清掉的条数 (仅用于日志/测试)
 */
export function pruneEditorDrafts(now: number = Date.now()): number {
  let removed = 0
  try {
    // 倒序遍历: 删除会改变 length 与索引
    for (let i = localStorage.length - 1; i >= 0; i--) {
      const key = localStorage.key(i)
      if (!key || !key.startsWith(EDITOR_DRAFT_PREFIX)) continue
      let expired = false
      try {
        expired = !isFresh(localStorage.getItem(key), now)
      } catch {
        expired = true
      }
      if (expired) {
        localStorage.removeItem(key)
        removed++
      }
    }
  } catch {
    // 隐私模式等 — 静默
  }
  return removed
}

// ---------- 内部 ----------

/** 载荷形状校验 — 手工改 localStorage / 旧版本残留都可能喂进脏数据 */
function normalize(raw: unknown): EditorDraft | null {
  if (typeof raw !== 'object' || raw === null) return null
  const o = raw as Record<string, unknown>
  if (typeof o.content !== 'string') return null
  if (typeof o.savedAt !== 'number' || !Number.isFinite(o.savedAt)) return null
  return {
    content: o.content,
    savedAt: o.savedAt,
    baselineMd5: typeof o.baselineMd5 === 'string' ? o.baselineMd5 : null
  }
}

/** raw 载荷是否仍在存活期内 (损坏/缺失算过期) */
function isFresh(raw: string | null, now: number): boolean {
  if (!raw) return false
  let parsed: unknown
  try {
    parsed = JSON.parse(raw)
  } catch {
    return false
  }
  const draft = normalize(parsed)
  if (!draft) return false
  return now - draft.savedAt <= EDITOR_DRAFT_TTL_MS
}
