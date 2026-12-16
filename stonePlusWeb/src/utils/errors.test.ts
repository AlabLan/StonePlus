import { describe, expect, it } from 'vitest'
import { AppError, isCancelError } from './errors'

describe('AppError', () => {
  it('构造时设置 message / code / status, name 为 AppError', () => {
    const e = new AppError('boom', 30012, 200)
    expect(e.message).toBe('boom')
    expect(e.code).toBe(30012)
    expect(e.status).toBe(200)
    expect(e.name).toBe('AppError')
    expect(e).toBeInstanceOf(Error)
  })

  it('code / status 可选', () => {
    const e = new AppError('boom')
    expect(e.code).toBeUndefined()
    expect(e.status).toBeUndefined()
  })

  it('可被 try/catch 作为 Error 捕获', () => {
    try {
      throw new AppError('boom', 10003)
    } catch (e) {
      expect(e).toBeInstanceOf(AppError)
      expect((e as AppError).code).toBe(10003)
    }
  })
})

describe('isCancelError', () => {
  it('"cancel" → true', () => {
    expect(isCancelError('cancel')).toBe(true)
  })

  it('"close" → true', () => {
    expect(isCancelError('close')).toBe(true)
  })

  it('其它字符串 → false', () => {
    expect(isCancelError('confirm')).toBe(false)
    expect(isCancelError('')).toBe(false)
  })

  it('Error / AppError → false', () => {
    expect(isCancelError(new Error('cancel'))).toBe(false)
    expect(isCancelError(new AppError('cancel'))).toBe(false)
  })

  it('null / undefined / 数字 → false', () => {
    expect(isCancelError(null)).toBe(false)
    expect(isCancelError(undefined)).toBe(false)
    expect(isCancelError(0)).toBe(false)
    expect(isCancelError(1)).toBe(false)
  })
})