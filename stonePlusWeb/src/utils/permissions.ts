/**
 * 9 位 POSIX 权限解析/组装 (对齐后端 file/service/PosixPermissions.java).
 *
 * <p>后端 {@code Attributes.getPermissions()} 返回完整 st_mode int (含类型位
 * 0100644 这类), 前端只需要剥出 9 位权限位做「权限九宫格」双向绑定:
 *
 * <pre>
 *   rwx rwx rwx
 *   421 421 421   (owner / group / other)
 * </pre>
 *
 * 注意: chmod 提交走 8 进制字符串 ("644" / "0755"), 后端 {@code withTypeBits}
 * 保类型位 — 前端不拼类型位。
 */

export interface PermissionTriple {
  read: boolean
  write: boolean
  execute: boolean
}

export interface PermissionGrid {
  owner: PermissionTriple
  group: PermissionTriple
  other: PermissionTriple
}

/** 剥类型位, 只留 9 位权限 (st_mode & 0o777) */
export function permBits(rawMode: number): number {
  return rawMode & 0o777
}

/** 单组 3 位 (0-7) → {read, write, execute} */
function parseTriple(bits: number): PermissionTriple {
  return {
    read: (bits & 4) !== 0,
    write: (bits & 2) !== 0,
    execute: (bits & 1) !== 0
  }
}

/** 完整 st_mode int → 九宫格 (chmod 对话框回显) */
export function parsePermissionGrid(rawMode: number): PermissionGrid {
  const bits = permBits(rawMode)
  return {
    owner: parseTriple((bits >> 6) & 7),
    group: parseTriple((bits >> 3) & 7),
    other: parseTriple(bits & 7)
  }
}

/** 单组 → 3 位数值 */
function tripleBits(t: PermissionTriple): number {
  return (t.read ? 4 : 0) | (t.write ? 2 : 0) | (t.execute ? 1 : 0)
}

/** 九宫格 → 3 位 8 进制串 ("644") */
export function gridToOctal(grid: PermissionGrid): string {
  const value = (tripleBits(grid.owner) << 6) | (tripleBits(grid.group) << 3) | tripleBits(grid.other)
  return value.toString(8).padStart(3, '0')
}

/** 3 位 8 进制串 ("644" / "0755") → 九宫格; 非法输入返回 null (由调用方校验提示) */
export function octalToGrid(octal: string): PermissionGrid | null {
  const trimmed = octal.trim()
  if (!/^[0-7]{3,4}$/.test(trimmed)) return null
  const digits = trimmed.slice(-3)
  return {
    owner: parseTriple(Number(digits[0])),
    group: parseTriple(Number(digits[1])),
    other: parseTriple(Number(digits[2]))
  }
}

/** 校验用户输入的 8 进制权限串 (chmod 提交前) */
export function isValidOctal(octal: string): boolean {
  return /^[0-7]{3,4}$/.test(octal.trim())
}
