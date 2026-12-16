import { describe, expect, it } from 'vitest'
import {
  PASSWORD_POLICY_DESCRIPTION,
  normalizePassword,
  passwordPolicyError
} from './passwordPolicy'

/**
 * 前端密码策略镜像的契约测试 (SPEC_CHANGE_PASSWORD §1.5).
 *
 * <p>重点不在"能不能过", 而在**与后端同款**: 首尾空白的规整口径、冒号与换行的拒绝、
 * 三类字符的缺失提示. 这几条但凡漂移, 用户就会遇到"前端说行、后端 400"或反过来
 * "前端放过、主机上生效的密码不是自己填的那个".
 *
 * <p>文案也在这里锁一道: 界面优先显示后端 `PasswordPolicy.describe()` 的返回,
 * 本地常量只是降级来源 —— 两者标点不一致时, 用户会因为"请求回来没回来"看到两句不同的规则.
 */
describe('passwordPolicy', () => {
  it('合法密码通过', () => {
    expect(passwordPolicyError('Abcdef1234!x')).toBeNull()
  })

  it('长度边界 (2026-09-17 放宽: 下限 12 → 6)', () => {
    expect(passwordPolicyError('Ab1!x')).toContain('至少 6 位')
    expect(passwordPolicyError('Abc123')).toBeNull()
    expect(passwordPolicyError('Aa1!' + 'x'.repeat(64))).toContain('最多 64 位')
  })

  it('空值', () => {
    expect(passwordPolicyError(null)).toBe('密码不能为空')
    expect(passwordPolicyError('')).toBe('密码不能为空')
    expect(passwordPolicyError('   ')).toBe('密码不能为空')
  })

  it('拒绝冒号 (chpasswd 行协议)', () => {
    expect(passwordPolicyError('Abcdef1234:!')).toContain('冒号')
  })

  it('拒绝换行与控制字符', () => {
    // 注意: 尾部的换行会被 normalize 当作"首尾空白"去掉, 于是先撞上长度下限 ——
    // 这是与后端一致的顺序 (规整 → 长度 → 逐字符), 不是漏判. 要验控制字符必须让它出现在中间.
    expect(passwordPolicyError('Abcdef1234!\nX')).toContain('换行或控制字符')
    expect(passwordPolicyError('Abcdef12\u000734!')).toContain('换行或控制字符')
  })

  it('三类字符缺一不可, 且提示到具体缺哪类 (符号已放宽为可选)', () => {
    expect(passwordPolicyError('abcdefghijk1!')).toContain('大写字母')
    expect(passwordPolicyError('ABCDEFGHIJK1!')).toContain('小写字母')
    expect(passwordPolicyError('Abcdefghijk!')).toContain('数字')
    expect(passwordPolicyError('Abcdefghijk1')).toBeNull()
  })

  it('normalize 去掉各类首尾空白 (与后端 isWhitespace||isSpaceChar 并集同款)', () => {
    expect(normalizePassword(' Abcdef1234!x ')).toBe('Abcdef1234!x')
    expect(normalizePassword('\u3000Abcdef1234!x\u3000')).toBe('Abcdef1234!x')
    expect(normalizePassword('\u00a0Abcdef1234!x\u00a0')).toBe('Abcdef1234!x')
  })

  it('normalize 保留内部空白 (那是密码的一部分)', () => {
    expect(normalizePassword('Abc def1234!x')).toBe('Abc def1234!x')
  })

  it('校验前先规整, 所以" 合法密码 " 视为合法', () => {
    expect(passwordPolicyError('  Abcdef1234!x  ')).toBeNull()
  })

  it('策略说明覆盖硬规则 (符号不再列为要求)', () => {
    expect(PASSWORD_POLICY_DESCRIPTION).toContain('6-64')
    expect(PASSWORD_POLICY_DESCRIPTION).toContain('冒号')
    expect(PASSWORD_POLICY_DESCRIPTION).not.toContain('符号')
  })

  it('策略说明与后端 describe() 逐字同义 (含引号风格, 免得"请求回来没回来"看到两句不同的话)', () => {
    expect(PASSWORD_POLICY_DESCRIPTION).toBe(
      "长度 6-64 位, 需同时包含大写字母、小写字母、数字, 且不含冒号 ':' 与换行"
    )
  })
})
