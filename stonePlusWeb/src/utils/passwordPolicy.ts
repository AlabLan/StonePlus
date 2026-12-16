/**
 * 主机侧改密的密码策略 — 后端 `PasswordPolicy` 的前端镜像 (SPEC_CHANGE_PASSWORD §1.5).
 *
 * <p>为什么要有镜像而不是只靠后端校验: 用户敲第 11 个字符时就该知道"还差一位",
 * 而不是点提交后收一个 400. 但**后端才是判据** —— 本模块只做"提前告知",
 * 任何绕过前端的调用仍会被服务端按同一份规则拒绝.
 *
 * <p>规则 (与后端逐条对齐, 改动必须两边同步):
 * <ul>
 *   <li>长度 6-64</li>
 *   <li>大写 / 小写 / 数字 各 ≥1; 符号可选 (2026-09-17 放宽, 原四类各 ≥1 过严)</li>
 *   <li>禁止 `:` —— chpasswd 的 stdin 协议是 `user:password`, 冒号会让边界错位</li>
 *   <li>禁止换行与控制字符 —— 同理, 换行会截断 stdin 行</li>
 *   <li>首尾"空白类"字符会被规整掉 (后端 `HostCredentialService.encrypt` 也是这个口径)</li>
 * </ul>
 *
 * <p><b>禁用的校验方式</b>: 不用单个正则 —— "三类字符各 ≥1" 写不进可读的正则,
 * 且失败提示要能具体到"缺哪一类", 那是逐字符统计的活.
 *
 * <p><b>本文件是降级来源</b>: 界面优先显示后端 resolve / generate 返回的 `passwordPolicy`
 * (后端 `PasswordPolicy.describe()`, 单一真相源), 只有那个请求还没回来时才用这里的常量.
 * 两份文案必须逐字同义 —— 用户不该因为"谁先返回"而看到两句不同的规则.
 */

export const PASSWORD_POLICY_MIN_LENGTH = 6
export const PASSWORD_POLICY_MAX_LENGTH = 64

/** 规则的一句话说明 (与后端 `PasswordPolicy.describe()` 同义, 含标点) */
export const PASSWORD_POLICY_DESCRIPTION =
  `长度 ${PASSWORD_POLICY_MIN_LENGTH}-${PASSWORD_POLICY_MAX_LENGTH} 位, ` +
  "需同时包含大写字母、小写字母、数字, 且不含冒号 ':' 与换行"

/** 后端 `isWhitespace || isSpaceChar` 的并集: 普通空白 + 全角空格 + NBSP 等 */
const BLANK_CHAR = /[\s\u3000\u00a0\u2007\u202f]/

/**
 * 去掉首尾"空白类"字符 (与后端 `PasswordPolicy.normalize` 同款).
 *
 * <p>必须用规整后的值同时构造"平台密码"和"提交给主机的密码" —— 否则平台存的是
 * 去掉首尾空白的, 主机上生效的是原始值, 用户按平台查到的那份永远登不上.
 */
export function normalizePassword(raw: string): string {
  let start = 0
  let end = raw.length
  while (start < end && BLANK_CHAR.test(raw[start])) start++
  while (end > start && BLANK_CHAR.test(raw[end - 1])) end--
  return raw.slice(start, end)
}

/**
 * 校验密码 (输入会先规整).
 *
 * @returns null = 通过; 非 null = 可直接展示的中文原因
 */
export function passwordPolicyError(raw: string | null | undefined): string | null {
  if (raw == null) return '密码不能为空'
  const password = normalizePassword(raw)
  if (password.length === 0) return '密码不能为空'
  if (password.length < PASSWORD_POLICY_MIN_LENGTH) {
    return `长度至少 ${PASSWORD_POLICY_MIN_LENGTH} 位 (当前 ${password.length} 位)`
  }
  if (password.length > PASSWORD_POLICY_MAX_LENGTH) {
    return `长度最多 ${PASSWORD_POLICY_MAX_LENGTH} 位 (当前 ${password.length} 位)`
  }
  let upper = false
  let lower = false
  let digit = false
  for (const ch of password) {
    if (ch === ':') return "不能包含冒号 ':' (与主机改密命令的传输格式冲突)"
    const code = ch.codePointAt(0) ?? 0
    // ISO 控制字符 (0x00-0x1F + 0x7F) —— 换行会截断 chpasswd 的 stdin 行协议
    if (code < 0x20 || code === 0x7f) return '不能包含换行或控制字符'
    if (/[A-Z]/.test(ch)) upper = true
    else if (/[a-z]/.test(ch)) lower = true
    else if (/[0-9]/.test(ch)) digit = true
    // 符号可选 (2026-09-17 放宽): 不强制, 也不禁止
  }
  const missing: string[] = []
  if (!upper) missing.push('大写字母')
  if (!lower) missing.push('小写字母')
  if (!digit) missing.push('数字')
  if (missing.length > 0) {
    return `需同时包含大写字母、小写字母、数字 (缺少: ${missing.join(' ')})`
  }
  return null
}
