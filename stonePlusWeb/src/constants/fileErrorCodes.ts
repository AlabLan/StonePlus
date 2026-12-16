/**
 * file 模块后端 ResultCode 的前端镜像 — 只收录"前端按码分流"的那些
 * (全量定义以后端 common/response/ResultCode 为准; 文案映射在 utils/errorMessage.ts).
 *
 * 起因 (2026-10-28): 30_1xx 裸数字字面量散在 FileEditorDialog / FileTailDialog /
 * FileManagerPanel 五处分支里 — 后端改号或新增对话框时必漂移, 收口到这一份.
 */
export const FILE_CODE = {
  /** FILE_PERMISSION_DENIED — 登录身份读不了 (sudo 浏览反应式入口的触发码) */
  PERMISSION_DENIED: 30_111,
  /** FILE_NOT_TEXT — 二进制 */
  NOT_TEXT: 30_116,
  /** FILE_TYPE_UNDETECTED — 探测不出类型 (宁可拦错, 不可损坏) */
  TYPE_UNDETECTED: 30_117,
  /** FILE_CONTENT_CONFLICT — CAS 冲突 (三出路对话框) */
  CONTENT_CONFLICT: 30_118,
  /** FILE_TOO_LARGE — 超在线编辑上限 */
  TOO_LARGE: 30_119
} as const
