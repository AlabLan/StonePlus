/**
 * 平台账号密码规则 — 后端三处 `@Pattern` 的前端镜像.
 *
 * <p><b>后端才是判据</b>: `RegisterRequest` / `ChangePasswordRequest` / `UpdateUserRequest`
 * 三处 `@Pattern` 是权威正则, 本文件只是"提前告知" —— 让非法字符在表单 blur 时就
 * 内联报错, 而不是等提交后收一个 400. 任何绕过前端的调用仍会被服务端按同一份规则拒绝.
 * 改动必须两边同步: 正则或文案任一处变, 这里和后端三处 DTO 一起改.
 *
 * <p>规则 (与后端逐字对齐):
 * <ul>
 *   <li>长度 8-32 位</li>
 *   <li>字母 ≥1 (大小写均可) 且 数字 ≥1</li>
 *   <li>字符集白名单 `A-Z a-z 0-9 ! @ # $ % ^ &amp; * _ + -`, 其余一律拒绝</li>
 *   <li>与主机改密域不同: 这里**不是** `passwordPolicy.ts` 那套 (那是 6-64 位、
 *       禁冒号的主机侧规则). 两套规则各管一域, 不要互相复用.</li>
 * </ul>
 *
 * <p><b>为什么不只写一个正则</b>: 单正则只能回答"过/不过", 而表单要告诉用户
 * "是短了、还是缺数字、还是混进了空格/冒号". 所以逐项检查返回具体原因,
 * 最后再用 `PLATFORM_PASSWORD_REGEX` 兜一道, 保证与后端正则不会漂移.
 */

export const PLATFORM_PASSWORD_MIN_LENGTH = 8
export const PLATFORM_PASSWORD_MAX_LENGTH = 32

/** 白名单里的符号 (与后端 `[A-Za-z\d!@#$%^&*_+\-]` 的符号部分逐字一致) */
export const PLATFORM_PASSWORD_ALLOWED_SYMBOLS = '!@#$%^&*_+-'

/**
 * 后端三处 `@Pattern` 的逐字镜像 (改这里必须同步后端 DTO).
 *
 * <p>短横线放在字符类末尾, 与后端 `[..._+\-]` 语义相同但免去多余转义
 * (`no-useless-escape`); 若改回中间位置, 必须写 `\-`.
 */
export const PLATFORM_PASSWORD_REGEX = /^(?=.*[A-Za-z])(?=.*\d)[A-Za-z\d!@#$%^&*_+-]{8,32}$/

/** 规则的一句话说明, 可直接放在 placeholder / 提示文案里 */
export const PLATFORM_PASSWORD_DESCRIPTION =
  `长度 ${PLATFORM_PASSWORD_MIN_LENGTH}-${PLATFORM_PASSWORD_MAX_LENGTH} 位, ` +
  '需同时包含字母与数字, ' +
  `可含 ${PLATFORM_PASSWORD_ALLOWED_SYMBOLS} 特殊字符`

/** 单字符是否在白名单内 (与后端字符类同款, 短横线放末尾免转义) */
function isAllowedChar(ch: string): boolean {
  return /[A-Za-z0-9!@#$%^&*_+-]/.test(ch)
}

/**
 * 把非法字符格式化成可读片段.
 *
 * <p>空白直接显示成引号里的一个空格 (`' '`), 控制字符显示成 `'\u0007'`,
 * 免得表单提示里出现一个看不见的字符让用户无从下手.
 */
function describeIllegalChar(ch: string): string {
  const code = ch.codePointAt(0) ?? 0
  if (ch === ' ') return "' '"
  if (ch === '\t') return "'\\t'"
  if (ch === '\n') return "'\\n'"
  if (ch === '\r') return "'\\r'"
  if (code < 0x20 || code === 0x7f) {
    return `'\\u${code.toString(16).padStart(4, '0')}'`
  }
  return `'${ch}'`
}

/**
 * 校验平台账号密码.
 *
 * <p>检查顺序: 空 → 长度 → 缺字母 → 缺数字 → 字符集, 最后用权威正则兜底.
 *
 * @returns null = 通过; 非 null = 可直接展示的中文原因
 */
export function platformPasswordError(raw: string | null | undefined): string | null {
  if (raw == null || raw.length === 0) return '请输入密码'
  if (raw.length < PLATFORM_PASSWORD_MIN_LENGTH || raw.length > PLATFORM_PASSWORD_MAX_LENGTH) {
    return `长度 ${PLATFORM_PASSWORD_MIN_LENGTH}-${PLATFORM_PASSWORD_MAX_LENGTH} 位`
  }
  if (!/[A-Za-z]/.test(raw)) return '必须包含字母'
  if (!/\d/.test(raw)) return '必须包含数字'
  const illegal: string[] = []
  for (const ch of raw) {
    if (!isAllowedChar(ch) && !illegal.includes(ch)) illegal.push(ch)
  }
  if (illegal.length > 0) {
    const shown = illegal.slice(0, 3).map(describeIllegalChar).join(' ')
    const more = illegal.length > 3 ? ` 等 ${illegal.length} 个字符` : ''
    return `不能包含空格或非法字符 ${shown}${more}`
  }
  // 逐项检查已覆盖后端正则的全部条件; 这一道只是防"上面改漏一处"导致与后端漂移.
  return PLATFORM_PASSWORD_REGEX.test(raw) ? null : PLATFORM_PASSWORD_DESCRIPTION
}
