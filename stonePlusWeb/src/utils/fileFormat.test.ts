import { describe, expect, it } from 'vitest'
import {
  baseName,
  fileNameValidationError,
  formatFileSize,
  isDisplayDirectory,
  isValidFileName,
  parentPath
} from '@/utils/fileFormat'

describe('formatFileSize', () => {
  it('字节直显', () => {
    expect(formatFileSize(0)).toBe('0 B')
    expect(formatFileSize(512)).toBe('512 B')
  })

  it('KB/MB/GB 进位', () => {
    expect(formatFileSize(1024)).toBe('1.0 KB')
    expect(formatFileSize(1536)).toBe('1.5 KB')
    expect(formatFileSize(1024 * 1024)).toBe('1.0 MB')
    expect(formatFileSize(3 * 1024 * 1024 * 1024)).toBe('3.0 GB')
  })

  it('目录 / 未知显示 —', () => {
    expect(formatFileSize(null)).toBe('—')
    expect(formatFileSize(undefined)).toBe('—')
    expect(formatFileSize(-1)).toBe('—')
  })
})

describe('isValidFileName / fileNameValidationError', () => {
  it('正常名称合法', () => {
    expect(isValidFileName('app.log')).toBe(true)
    expect(isValidFileName('配置文件.yml')).toBe(true)
  })

  it('保留名与分隔符非法', () => {
    expect(isValidFileName('.')).toBe(false)
    expect(isValidFileName('..')).toBe(false)
    expect(isValidFileName('')).toBe(false)
    expect(isValidFileName('  ')).toBe(false)
    expect(isValidFileName('a/b')).toBe(false)
    expect(isValidFileName('a\\b')).toBe(false)
  })

  it('validator 返回 true 或具体错误文案', () => {
    expect(fileNameValidationError('ok.txt')).toBe(true)
    expect(typeof fileNameValidationError('a/b')).toBe('string')
    expect(fileNameValidationError('')).toBe('名称不能为空')
  })
})

describe('isDisplayDirectory', () => {
  it('普通目录按 directory 判定', () => {
    expect(isDisplayDirectory({ directory: true, permissions: 'drwxr-xr-x' })).toBe(true)
    expect(isDisplayDirectory({ directory: false, permissions: '-rw-r--r--' })).toBe(false)
  })

  /**
   * 软链的 directory 恒为 false, 但 permissions 串首字符保留了指向目标的类型 —
   * 只按 directory 判定会把"指向目录的软链"当成文件 (点名字不会进去).
   */
  it('软链按权限串首字符判定指向目录', () => {
    expect(isDisplayDirectory({ directory: false, permissions: 'drwxr-xr-x' })).toBe(true)
    expect(isDisplayDirectory({ directory: false, permissions: 'lrwxrwxrwx' })).toBe(false)
  })
})

describe('parentPath / baseName', () => {
  it('逐级取上级', () => {
    expect(parentPath('/a/b/c.txt')).toBe('/a/b')
    expect(parentPath('/a')).toBe('/')
    expect(parentPath('/')).toBe('/')
  })

  it('取文件 / 目录名', () => {
    expect(baseName('/a/b/c.txt')).toBe('c.txt')
    expect(baseName('/c.txt')).toBe('c.txt')
    expect(baseName('c.txt')).toBe('c.txt')
  })
})
