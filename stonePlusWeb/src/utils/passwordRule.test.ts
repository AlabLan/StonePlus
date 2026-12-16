import { describe, expect, it } from 'vitest'
import {
  PLATFORM_PASSWORD_ALLOWED_SYMBOLS,
  PLATFORM_PASSWORD_DESCRIPTION,
  PLATFORM_PASSWORD_MAX_LENGTH,
  PLATFORM_PASSWORD_MIN_LENGTH,
  PLATFORM_PASSWORD_REGEX,
  platformPasswordError
} from './passwordRule'

/**
 * 平台账号密码规则的契约测试.
 *
 * <p>重点不在"能不能过", 而在**与后端三处 `@Pattern` 同款**:
 * 白名单符号 (含 `_` `+` `-`)、长度边界、缺字母/缺数字的提示、以及空格与 `:` 的拒绝.
 * 这几条但凡漂移, 用户就会遇到"前端说行、后端 400"或反过来"前端拦住、后端其实接受".
 *
 * <p>权威正则 `^(?=.*[A-Za-z])(?=.*\d)[A-Za-z\d!@#$%^&*_+\-]{8,32}$`
 * 同时锁在这里 —— 它是后端 DTO 的逐字镜像, 改它必须同步改后端.
 */
describe('passwordRule — 合法密码', () => {
  it('含大小写字母数字短横线的真实口令通过', () => {
    // 本次需求的样本: 长度 22, 字母+数字+短横线
    expect(platformPasswordError('4JZHbj-cE30-GzmEgypGFw')).toBeNull()
  })

  it('下划线与加号在新增白名单内, 通过', () => {
    expect(platformPasswordError('Abc12345_')).toBeNull()
    expect(platformPasswordError('Abc12345+')).toBeNull()
    expect(platformPasswordError('A_b+c-1x')).toBeNull()
  })

  it('全部白名单符号组合通过', () => {
    expect(platformPasswordError(`Aa1${PLATFORM_PASSWORD_ALLOWED_SYMBOLS}`)).toBeNull()
  })

  it('边界长度 8 与 32 通过', () => {
    expect(platformPasswordError('Abcdef1x')).toBeNull()
    expect(platformPasswordError('a1' + 'x'.repeat(30))).toBeNull()
  })
})

describe('passwordRule — 拒绝并给出具体原因', () => {
  it('空值', () => {
    expect(platformPasswordError(null)).toBe('请输入密码')
    expect(platformPasswordError(undefined)).toBe('请输入密码')
    expect(platformPasswordError('')).toBe('请输入密码')
  })

  it('长度越界 (7 位 / 33 位)', () => {
    expect(platformPasswordError('Abc1234')).toContain('长度 8-32 位')
    expect(platformPasswordError('a1' + 'x'.repeat(31))).toContain('长度 8-32 位')
  })

  it('缺字母 / 缺数字 分别提示', () => {
    expect(platformPasswordError('12345678')).toBe('必须包含字母')
    expect(platformPasswordError('abcdefgh')).toBe('必须包含数字')
  })

  it('空格被拒绝, 且提示里能看见是空格', () => {
    expect(platformPasswordError('Abcdef 123')).toBe("不能包含空格或非法字符 ' '")
    expect(platformPasswordError(' Abcdef123')).toBe("不能包含空格或非法字符 ' '")
    expect(platformPasswordError('Abcdef123 ')).toBe("不能包含空格或非法字符 ' '")
  })

  it('冒号与中文等白名单外字符被拒绝, 并指明是哪个字符', () => {
    expect(platformPasswordError('Abcdef12:3')).toBe("不能包含空格或非法字符 ':'")
    expect(platformPasswordError('Abcdef12中')).toBe("不能包含空格或非法字符 '中'")
    expect(platformPasswordError('Abcdef12:中')).toContain("':'")
    expect(platformPasswordError('Abcdef12:中')).toContain("'中'")
  })

  it('多个非法字符合并提示 (最多列 3 个)', () => {
    expect(platformPasswordError('Abc1 23 (')).toContain("' '")
    expect(platformPasswordError('Abc1 23 (')).toContain("'('")
  })

  it('制表符 / 换行等控制字符给转义写法, 不出现看不见的字符', () => {
    expect(platformPasswordError('Abcdef1\t2')).toContain("'\\t'")
    expect(platformPasswordError('Abcdef1\n2')).toContain("'\\n'")
  })
})

describe('passwordRule — 与后端正则逐字对齐', () => {
  it('常量值锁死后端权威正则与白名单', () => {
    expect(PLATFORM_PASSWORD_MIN_LENGTH).toBe(8)
    expect(PLATFORM_PASSWORD_MAX_LENGTH).toBe(32)
    // 短横线在字符类末尾, 与后端 `[..._+\-]` 等价 (JS 里末尾无需转义, 见 passwordRule.ts 注释)
    expect(PLATFORM_PASSWORD_REGEX.source).toBe(
      '^(?=.*[A-Za-z])(?=.*\\d)[A-Za-z\\d!@#$%^&*_+-]{8,32}$'
    )
    expect(PLATFORM_PASSWORD_ALLOWED_SYMBOLS).toBe('!@#$%^&*_+-')
  })

  it('规则说明覆盖长度 / 字母数字 / 白名单符号', () => {
    expect(PLATFORM_PASSWORD_DESCRIPTION).toContain('8-32')
    expect(PLATFORM_PASSWORD_DESCRIPTION).toContain('字母')
    expect(PLATFORM_PASSWORD_DESCRIPTION).toContain('数字')
    expect(PLATFORM_PASSWORD_DESCRIPTION).toContain('!@#$%^&*_+-')
    expect(PLATFORM_PASSWORD_DESCRIPTION).toBe(
      '长度 8-32 位, 需同时包含字母与数字, 可含 !@#$%^&*_+- 特殊字符'
    )
  })

  it('platformPasswordError 的通过集合与权威正则一致 (抽样)', () => {
    const samples = [
      '4JZHbj-cE30-GzmEgypGFw',
      'Abcdef1x',
      'a1' + 'x'.repeat(30),
      'Abc1234',
      'a1' + 'x'.repeat(31),
      '12345678',
      'abcdefgh',
      'Abcdef 123',
      'Abcdef12:3',
      'Abcdef12中',
      'A_b+c-1x',
      'Abc12345_'
    ]
    for (const sample of samples) {
      expect(platformPasswordError(sample) === null).toBe(PLATFORM_PASSWORD_REGEX.test(sample))
    }
  })
})
