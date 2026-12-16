/**
 * 应用层错误类型 + 工具.
 *
 * <p>{@link AppError} 是 axios 拦截器和业务 catch 之间的契约:
 * 拦截器统一 reject AppError (携带后端 code + HTTP status), 业务用
 * {@link useErrorHandler} 处理. 除 403 外不在拦截器里弹 toast, 让组件决定怎么展示.
 */

/** 后端无访问权限业务码 (ResultCode.FORBIDDEN) — 由 utils/request 拦截层统一弹 toast. */
export const FORBIDDEN_BIZ_CODE = 10_003

/** 403 toast 兜底文案 (后端 Result.message 缺失时使用) — 与后端 forbiddenMessage 同口径: 不指责, 给出路. */
export const FORBIDDEN_FALLBACK_MESSAGE = '暂时无法访问此功能，如需使用请联系管理员'

/**
 * 业务/API 错误.
 *
 * - {@link code}: 后端业务码 (来自 {@code Result.code}); 不可重试的 HTTP 错误 (网络/HTTP 4xx/5xx 无业务码) 为 undefined.
 * - {@link status}: HTTP 状态码; 业务码错误 (HTTP 200) 时为 200.
 */
export class AppError extends Error {
  constructor(
    message: string,
    public readonly code?: number,
    public readonly status?: number
  ) {
    super(message)
    this.name = 'AppError'
  }
}

/**
 * 判断是否为 Element Plus {@code ElMessageBox} 用户取消/关闭的 reject 值.
 *
 * <p>{@code ElMessageBox.confirm()} 用户点取消时, Promise reject 的值是字符串
 * {@code 'cancel'}; 通过 mask / ESC 关闭时是 {@code 'close'}. 业务 catch 时要
 * 用本函数区分"用户主动取消"和"真正的 API 错误".
 */
export function isCancelError(err: unknown): boolean {
  return err === 'cancel' || err === 'close'
}