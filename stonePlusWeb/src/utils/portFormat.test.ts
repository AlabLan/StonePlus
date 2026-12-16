import { describe, expect, it } from 'vitest'
import { formatPortAddress, formatPortLabel, isWildcardIp, mergePortsForDisplay, portPreview } from './portFormat'

describe('isWildcardIp', () => {
  it('matches 0.0.0.0, :: and legacy *', () => {
    expect(isWildcardIp('0.0.0.0')).toBe(true)
    expect(isWildcardIp('::')).toBe(true)
    expect(isWildcardIp('*')).toBe(true)
  })

  it('rejects specific IPs', () => {
    expect(isWildcardIp('127.0.0.1')).toBe(false)
    expect(isWildcardIp('192.168.1.1')).toBe(false)
    expect(isWildcardIp('::1')).toBe(false)
    expect(isWildcardIp('fe80::1')).toBe(false)
  })

  it('rejects empty / nullish', () => {
    expect(isWildcardIp('')).toBe(false)
  })
})

describe('formatPortLabel', () => {
  it('uses * for IPv4 wildcard', () => {
    expect(formatPortLabel({ ip: '0.0.0.0', port: 22 })).toBe('*:22')
  })

  it('uses * for IPv6 wildcard (no brackets)', () => {
    expect(formatPortLabel({ ip: '::', port: 8080 })).toBe('*:8080')
  })

  it('uses * for legacy ss wildcard', () => {
    expect(formatPortLabel({ ip: '*', port: 80 })).toBe('*:80')
  })

  it('keeps specific IPv4 unchanged', () => {
    expect(formatPortLabel({ ip: '127.0.0.1', port: 8080 })).toBe('127.0.0.1:8080')
    expect(formatPortLabel({ ip: '192.168.1.5', port: 3306 })).toBe('192.168.1.5:3306')
  })

  it('wraps specific IPv6 in brackets', () => {
    expect(formatPortLabel({ ip: '::1', port: 22 })).toBe('[::1]:22')
    expect(formatPortLabel({ ip: 'fe80::1', port: 443 })).toBe('[fe80::1]:443')
  })

  it('handles high port numbers', () => {
    expect(formatPortLabel({ ip: '0.0.0.0', port: 65535 })).toBe('*:65535')
    expect(formatPortLabel({ ip: '127.0.0.1', port: 9090 })).toBe('127.0.0.1:9090')
  })
})

describe('mergePortsForDisplay', () => {
  it('merges dual-stack wildcard same-port into one', () => {
    const ports = [
      { ip: '0.0.0.0', port: 22 },
      { ip: '::', port: 22 }
    ]
    expect(mergePortsForDisplay(ports)).toEqual([{ ip: '0.0.0.0', port: 22 }])
  })

  it('keeps specific-IP entries even on the same port as wildcard', () => {
    // 127.0.0.1:8080 与 [::]:8080 是不同的监听语义, 都要保留
    const ports = [
      { ip: '0.0.0.0', port: 8080 },
      { ip: '127.0.0.1', port: 8080 }
    ]
    expect(mergePortsForDisplay(ports)).toEqual([
      { ip: '0.0.0.0', port: 8080 },
      { ip: '127.0.0.1', port: 8080 }
    ])
  })

  it('keeps distinct ports untouched', () => {
    const ports = [
      { ip: '0.0.0.0', port: 22 },
      { ip: '127.0.0.1', port: 8080 },
      { ip: '::', port: 9090 }
    ]
    expect(mergePortsForDisplay(ports)).toEqual(ports)
  })

  it('handles empty / nullish', () => {
    expect(mergePortsForDisplay([])).toEqual([])
  })
})

describe('portPreview', () => {
  it('shows first only, folds rest into +N', () => {
    const ports = [
      { ip: '0.0.0.0', port: 22 },
      { ip: '127.0.0.1', port: 8080 }
    ]
    const pv = portPreview(ports)
    expect(pv.shown).toEqual([{ ip: '0.0.0.0', port: 22 }])
    expect(pv.extra).toBe(1)
    expect(pv.total).toBe(2)
  })

  it('folds extra into +N count', () => {
    const ports = [
      { ip: '0.0.0.0', port: 22 },
      { ip: '127.0.0.1', port: 8080 },
      { ip: '127.0.0.1', port: 9090 },
      { ip: '0.0.0.0', port: 3306 }
    ]
    const pv = portPreview(ports)
    expect(pv.shown).toEqual([{ ip: '0.0.0.0', port: 22 }])
    expect(pv.extra).toBe(3)
    expect(pv.total).toBe(4)
  })

  it('no +N when only one port', () => {
    const pv = portPreview([{ ip: '0.0.0.0', port: 22 }])
    expect(pv.shown).toEqual([{ ip: '0.0.0.0', port: 22 }])
    expect(pv.extra).toBe(0)
    expect(pv.total).toBe(1)
  })

  it('merges dual-stack wildcard before counting', () => {
    // 0.0.0.0:22 + [::]:22 合并为一条 → total 1, 无折叠
    const ports = [
      { ip: '0.0.0.0', port: 22 },
      { ip: '::', port: 22 }
    ]
    const pv = portPreview(ports)
    expect(pv.shown).toEqual([{ ip: '0.0.0.0', port: 22 }])
    expect(pv.extra).toBe(0)
    expect(pv.total).toBe(1)
  })

  it('handles undefined / empty', () => {
    expect(portPreview(undefined).total).toBe(0)
    expect(portPreview([]).total).toBe(0)
  })
})

describe('formatPortAddress', () => {
  it('expands wildcards to concrete addresses for copy/import', () => {
    expect(formatPortAddress({ ip: '0.0.0.0', port: 22 })).toBe('0.0.0.0:22')
    expect(formatPortAddress({ ip: '::', port: 22 })).toBe('[::]:22')
    expect(formatPortAddress({ ip: '*', port: 80 })).toBe('0.0.0.0:80')
  })

  it('keeps specific addresses unchanged (IPv6 bracketed)', () => {
    expect(formatPortAddress({ ip: '127.0.0.1', port: 8080 })).toBe('127.0.0.1:8080')
    expect(formatPortAddress({ ip: '::1', port: 22 })).toBe('[::1]:22')
    expect(formatPortAddress({ ip: 'fe80::1', port: 443 })).toBe('[fe80::1]:443')
  })
})
