import { describe, expect, it } from 'vitest'
import {
  gridToOctal,
  isValidOctal,
  octalToGrid,
  parsePermissionGrid,
  permBits
} from '@/utils/permissions'

describe('permBits', () => {
  it('剥离类型位只留 9 位权限 (MINA getPermissions 返回完整 st_mode)', () => {
    // 0100644 = 普通文件 644
    expect(permBits(0o100644)).toBe(0o644)
    // 0040755 = 目录 755
    expect(permBits(0o40755)).toBe(0o755)
    expect(permBits(0o644)).toBe(0o644)
  })
})

describe('parsePermissionGrid', () => {
  it('st_mode int → 九宫格', () => {
    const grid = parsePermissionGrid(0o100644)
    expect(grid.owner).toEqual({ read: true, write: true, execute: false })
    expect(grid.group).toEqual({ read: true, write: false, execute: false })
    expect(grid.other).toEqual({ read: true, write: false, execute: false })
  })

  it('755 全部执行位', () => {
    const grid = parsePermissionGrid(0o755)
    expect(grid.owner.execute).toBe(true)
    expect(grid.group.execute).toBe(true)
    expect(grid.other.execute).toBe(true)
    expect(grid.group.write).toBe(false)
  })
})

describe('gridToOctal / octalToGrid 往返', () => {
  it('九宫格 → "644"', () => {
    const grid = parsePermissionGrid(0o644)
    expect(gridToOctal(grid)).toBe('644')
  })

  it('九宫格 → "755"', () => {
    expect(gridToOctal(parsePermissionGrid(0o755))).toBe('755')
  })

  it('"0755" 4 位输入取后 3 位', () => {
    const grid = octalToGrid('0755')
    expect(grid).not.toBeNull()
    expect(gridToOctal(grid!)).toBe('755')
  })

  it('octal → grid → octal 往返稳定', () => {
    for (const octal of ['000', '600', '644', '755', '777', '124']) {
      const grid = octalToGrid(octal)
      expect(grid).not.toBeNull()
      expect(gridToOctal(grid!)).toBe(octal)
    }
  })

  it('非法输入返回 null', () => {
    expect(octalToGrid('')).toBeNull()
    expect(octalToGrid('abc')).toBeNull()
    expect(octalToGrid('99')).toBeNull()
    expect(octalToGrid('12')).toBeNull()
  })
})

describe('isValidOctal', () => {
  it('3-4 位 0-7 合法', () => {
    expect(isValidOctal('644')).toBe(true)
    expect(isValidOctal('0755')).toBe(true)
    expect(isValidOctal(' 600 ')).toBe(true)
  })

  it('非 8 进制 / 位数不对非法', () => {
    expect(isValidOctal('648')).toBe(false)
    expect(isValidOctal('64')).toBe(false)
    expect(isValidOctal('')).toBe(false)
  })
})
