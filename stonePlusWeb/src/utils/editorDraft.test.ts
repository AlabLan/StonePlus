import { beforeEach, describe, expect, it, vi } from 'vitest'
import {
  EDITOR_DRAFT_PREFIX,
  EDITOR_DRAFT_TTL_MS,
  clearEditorDraft,
  editorDraftKey,
  pruneEditorDrafts,
  readEditorDraft,
  writeEditorDraft,
  type EditorDraftRef
} from '@/utils/editorDraft'

const REF: EditorDraftRef = {
  hostId: 'host-1',
  accountId: 'acc-1',
  path: '/opt/app/conf/app.yml'
}

const NOW = 1_760_000_000_000

describe('editorDraftKey', () => {
  beforeEach(() => localStorage.clear())

  it('由 hostId + accountId + path 决定', () => {
    expect(editorDraftKey(REF)).toBe(`${EDITOR_DRAFT_PREFIX}host-1:acc-1:/opt/app/conf/app.yml`)
  })

  it('同主机不同账号 → 坑位不同 (V13 只带 hostId+path 会串钥匙)', () => {
    const other = { ...REF, accountId: 'acc-2' }
    expect(editorDraftKey(other)).not.toBe(editorDraftKey(REF))
  })

  it('key 不随 baselineMd5 漂移 (回归: 保存后用新 md5 生成 key 会删错草稿)', () => {
    writeEditorDraft(REF, 'v1', 'md5-old', NOW)
    const afterFirst = editorDraftKey(REF)
    writeEditorDraft(REF, 'v2', 'md5-new', NOW + 1000)
    expect(editorDraftKey(REF)).toBe(afterFirst)
    expect(editorDraftKey(REF)).not.toContain('md5-old')
    expect(editorDraftKey(REF)).not.toContain('md5-new')
  })
})

describe('writeEditorDraft / readEditorDraft', () => {
  beforeEach(() => localStorage.clear())

  it('往返读写 (含 baselineMd5 与写入时刻)', () => {
    writeEditorDraft(REF, 'hello', 'md5-1', NOW)
    expect(readEditorDraft(REF, NOW)).toEqual({ content: 'hello', savedAt: NOW, baselineMd5: 'md5-1' })
  })

  it('重复写入覆盖同一坑位', () => {
    writeEditorDraft(REF, 'v1', 'md5-1', NOW)
    writeEditorDraft(REF, 'v2', 'md5-1', NOW + 1)
    expect(readEditorDraft(REF, NOW + 1)?.content).toBe('v2')
  })

  it('空内容也照存 (用户清空文件是合法改动)', () => {
    writeEditorDraft(REF, '', 'md5-1', NOW)
    expect(readEditorDraft(REF, NOW)?.content).toBe('')
  })

  it('未写过 → null', () => {
    expect(readEditorDraft(REF, NOW)).toBeNull()
  })

  it('过期 → null 且顺手清坑', () => {
    writeEditorDraft(REF, 'stale', 'md5-1', NOW)
    expect(readEditorDraft(REF, NOW + EDITOR_DRAFT_TTL_MS + 1)).toBeNull()
    expect(localStorage.getItem(editorDraftKey(REF))).toBeNull()
  })

  it('刚好到期边界算活', () => {
    writeEditorDraft(REF, 'alive', 'md5-1', NOW)
    expect(readEditorDraft(REF, NOW + EDITOR_DRAFT_TTL_MS)).not.toBeNull()
  })

  it('载荷损坏 (非法 JSON) → null 且清坑', () => {
    localStorage.setItem(editorDraftKey(REF), '{ not json')
    expect(readEditorDraft(REF, NOW)).toBeNull()
    expect(localStorage.getItem(editorDraftKey(REF))).toBeNull()
  })

  it('载荷形状不对 (缺 content / savedAt 非数字) → null 且清坑', () => {
    localStorage.setItem(editorDraftKey(REF), JSON.stringify({ savedAt: NOW }))
    expect(readEditorDraft(REF, NOW)).toBeNull()
    expect(localStorage.getItem(editorDraftKey(REF))).toBeNull()

    localStorage.setItem(editorDraftKey(REF), JSON.stringify({ content: 'x', savedAt: 'yesterday' }))
    expect(readEditorDraft(REF, NOW)).toBeNull()
  })

  it('缺 baselineMd5 字段的老载荷可读 (降级为 null — 大文件预览不再算 md5)', () => {
    localStorage.setItem(editorDraftKey(REF), JSON.stringify({ content: 'legacy', savedAt: NOW }))
    expect(readEditorDraft(REF, NOW)).toEqual({ content: 'legacy', savedAt: NOW, baselineMd5: null })
  })
})

describe('clearEditorDraft', () => {
  beforeEach(() => localStorage.clear())

  it('保存成功路径: 同一个 ref 一定删得掉 (回归: 删错 key 导致草稿复活)', () => {
    writeEditorDraft(REF, 'edited', 'md5-old', NOW)
    clearEditorDraft(REF)
    expect(readEditorDraft(REF, NOW)).toBeNull()
    expect(localStorage.getItem(editorDraftKey(REF))).toBeNull()
  })

  it('删不存在的坑位不抛异常', () => {
    expect(() => clearEditorDraft(REF)).not.toThrow()
  })

  it('不误伤同主机其它账号的副本', () => {
    const other = { ...REF, accountId: 'acc-2' }
    writeEditorDraft(REF, 'mine', 'md5', NOW)
    writeEditorDraft(other, 'theirs', 'md5', NOW)
    clearEditorDraft(REF)
    expect(readEditorDraft(other, NOW)?.content).toBe('theirs')
  })
})

describe('pruneEditorDrafts', () => {
  beforeEach(() => localStorage.clear())

  it('只清过期的前缀条目, 保留新鲜的与无关 key', () => {
    writeEditorDraft(REF, 'stale', 'md5', NOW - EDITOR_DRAFT_TTL_MS - 1)
    writeEditorDraft({ ...REF, path: '/opt/app/fresh.log' }, 'fresh', 'md5', NOW)
    localStorage.setItem('stone-plus:auth', 'keep-me')

    expect(pruneEditorDrafts(NOW)).toBe(1)
    expect(localStorage.getItem(editorDraftKey(REF))).toBeNull()
    expect(readEditorDraft({ ...REF, path: '/opt/app/fresh.log' }, NOW)?.content).toBe('fresh')
    expect(localStorage.getItem('stone-plus:auth')).toBe('keep-me')
  })

  it('损坏条目也算过期一并清掉', () => {
    localStorage.setItem(editorDraftKey(REF), 'broken')
    expect(pruneEditorDrafts(NOW)).toBe(1)
  })

  it('全新鲜时返回 0', () => {
    writeEditorDraft(REF, 'fresh', 'md5', NOW)
    expect(pruneEditorDrafts(NOW)).toBe(0)
  })
})

describe('localStorage 不可用', () => {
  beforeEach(() => localStorage.clear())

  it('写入失败 (配额满) 不抛异常', () => {
    const spy = vi.spyOn(Storage.prototype, 'setItem').mockImplementation(() => {
      throw new Error('QuotaExceededError')
    })
    expect(() => writeEditorDraft(REF, 'x', 'md5', NOW)).not.toThrow()
    spy.mockRestore()
  })

  it('读取失败 → null (不透出异常)', () => {
    const spy = vi.spyOn(Storage.prototype, 'getItem').mockImplementation(() => {
      throw new Error('SecurityError')
    })
    expect(readEditorDraft(REF, NOW)).toBeNull()
    spy.mockRestore()
  })

  it('清理失败不抛异常', () => {
    const spy = vi.spyOn(Storage.prototype, 'removeItem').mockImplementation(() => {
      throw new Error('SecurityError')
    })
    expect(() => clearEditorDraft(REF)).not.toThrow()
    spy.mockRestore()
  })
})
