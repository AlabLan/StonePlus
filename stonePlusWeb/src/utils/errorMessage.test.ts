import { describe, expect, it } from 'vitest'
import {
  DEFAULT_ERROR_FALLBACK,
  RESULT_CODE_META,
  formatErrorMessage
} from './errorMessage'

describe('formatErrorMessage', () => {
  it('已知码 → friendly (无 hint)', () => {
    expect(formatErrorMessage({ code: 30012 })).toBe('账号类型必填')
  })

  it('已知码 + hint → 换行合并', () => {
    const meta = RESULT_CODE_META[10002]
    expect(meta.hint).toBeDefined()
    expect(formatErrorMessage({ code: 10002 })).toBe(`${meta.friendly}\n${meta.hint}`)
  })

  it('未知码 → 走后端 message', () => {
    expect(formatErrorMessage({ code: 99999, message: 'some backend msg' })).toBe('some backend msg')
  })

  it('null 输入 → fallback', () => {
    expect(formatErrorMessage(null)).toBe(DEFAULT_ERROR_FALLBACK)
  })

  it('undefined 输入 → fallback', () => {
    expect(formatErrorMessage(undefined)).toBe(DEFAULT_ERROR_FALLBACK)
  })

  it('空对象 → fallback', () => {
    expect(formatErrorMessage({})).toBe(DEFAULT_ERROR_FALLBACK)
  })

  it('未知码 + 空 message → fallback', () => {
    expect(formatErrorMessage({ code: 99999, message: '' })).toBe(DEFAULT_ERROR_FALLBACK)
  })

  it('未知码 + 空白 message → fallback (trim 后空)', () => {
    expect(formatErrorMessage({ code: 99999, message: '   ' })).toBe(DEFAULT_ERROR_FALLBACK)
  })

  it('显式 fallback 覆盖默认', () => {
    expect(formatErrorMessage(null, '请重试')).toBe('请重试')
  })

  it('code = 0 (SUCCESS) 不在表 → 走 message', () => {
    expect(formatErrorMessage({ code: 0, message: '操作成功' })).toBe('操作成功')
  })

  // ============ preferMessage (文件域 30_11x, 2026-09-16 修复) ============
  // 背景: 普通账号列 /root 报 30112, 后端三要素文案被 canned 文案整个替换, 用户看不到原因

  it('文件码 + 后端 message → message 优先, hint 拼第二行', () => {
    const meta = RESULT_CODE_META[30112]
    expect(meta.preferMessage).toBe(true)
    expect(formatErrorMessage({
      code: 30112,
      message: '账号 appuser 无法遍历 /root（远端返回：权限不足, SFTP 错误 3）'
    })).toBe(`账号 appuser 无法遍历 /root（远端返回：权限不足, SFTP 错误 3）\n${meta.hint}`)
  })

  it('文件码 + 后端 message → 30_11x 每条都以 message 为第一行', () => {
    for (const [code, message] of [
      [30111, '账号 appuser 无法遍历 /root（远端返回：权限不足, SFTP 错误 3）'],
      [30115, '目标 /a/b 已存在'],
      [30119, '文件超出编辑上限 (5 MB)']
    ] as const) {
      const first = formatErrorMessage({ code, message }).split('\n')[0]
      expect(first).toBe(message)
    }
  })

  it('文件码 + 空 message → 退回 canned friendly + hint', () => {
    const meta = RESULT_CODE_META[30110]
    expect(formatErrorMessage({ code: 30110, message: '' })).toBe(`${meta.friendly}\n${meta.hint}`)
    expect(formatErrorMessage({ code: 30110, message: '   ' })).toBe(`${meta.friendly}\n${meta.hint}`)
  })

  it('非文件码不受影响 → canned 文案仍整体替换后端 message', () => {
    const meta = RESULT_CODE_META[30001]
    expect(meta.hint).toBeDefined()
    expect(formatErrorMessage({ code: 30001, message: '重复' })).toBe(`${meta.friendly}\n${meta.hint}`)
  })

  // ============ 30111 dynamicHint: 目录 vs 文件的下一步引导不同 ============

  it('30111 目录场景 (无法遍历) → 引导指向提示条中的一键高权限浏览', () => {
    expect(formatErrorMessage({
      code: 30111,
      message: '账号 appuser 无法遍历 /root（远端返回：权限不足, SFTP 错误 3）'
    })).toBe(
      '账号 appuser 无法遍历 /root（远端返回：权限不足, SFTP 错误 3）\n' +
      '账号具备 sudo 时，可在页面提示条中一键「以 sudo 高权限浏览」；无 sudo 时请通过远程终端处理'
    )
  })

  it('30111 文件场景 (读取/修改等) → 引导用「更多」里的高权限预览/编辑', () => {
    const result = formatErrorMessage({
      code: 30111,
      message: '账号 appuser 无法读取 /etc/ssh/sshd_config（远端返回：权限不足, SFTP 错误 3）'
    })
    expect(result.split('\n')[1]).toBe(
      '当前账号对该文件没有操作权限；如账号具备 sudo，可在「更多」菜单里使用「高权限预览 / 高权限编辑」'
    )
  })

  it('30111 message 为空 → 退回静态 hint (目录/文件中性引导)', () => {
    const meta = RESULT_CODE_META[30111]
    expect(meta.hint).toBeDefined()
    expect(formatErrorMessage({ code: 30111, message: '' })).toBe(`${meta.friendly}\n${meta.hint}`)
  })
})