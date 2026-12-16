import { ElMessage } from 'element-plus'
import {
  DEFAULT_ERROR_FALLBACK,
  formatErrorMessage,
  type ErrorInput
} from '@/utils/errorMessage'
import { AppError, FORBIDDEN_BIZ_CODE, isCancelError } from '@/utils/errors'

/**
 * 错误处理选项.
 *
 * - {@link silent}: 完全不弹 toast, 返回文案供调用方展示 (表单字段红字 / inline alert).
 * - {@link silentCodes}: 命中这些后端业务码时不弹 toast, 业务自己展示 (返回文案).
 * - {@link fallback}: 覆盖默认 fallback 文案.
 */
export interface ErrorHandlerOptions {
  silent?: boolean
  silentCodes?: number[]
  fallback?: string
}

function toErrorInput(err: unknown): ErrorInput | null {
  if (err instanceof AppError) {
    return { code: err.code, message: err.message }
  }
  if (err instanceof Error) {
    return { message: err.message }
  }
  if (typeof err === 'string') {
    return { message: err }
  }
  return null
}

/**
 * 统一错误处理 composable.
 *
 * <p>拦截器除 403 外不再弹 toast, 业务在 catch 里调用 {@link handle} 决定展示方式.
 * <b>例外</b>: 403 (FORBIDDEN / 10_003) 由请求层 (utils/request) 统一弹 toast,
 * 此处对 10_003 一律跳过 toast 避免双弹 — silent/silentCodes 语义不变
 * (返回文案供自行展示; 请求层逃生门是 axios config {@code suppressForbiddenToast}).
 *
 * <p>典型用法:
 * ```ts
 * const { handle } = useErrorHandler()
 * try {
 *   await api.deleteHost(id)
 * } catch (e) {
 *   handle(e) // 默认弹 toast
 * }
 * ```
 *
 * <p>用户取消 ElMessageBox 时 catch 拿到字符串 {@code 'cancel'}, 走静默分支不弹.
 *
 * @param defaults 组件级默认选项; 每次 {@link handle} 调用可被 options 覆盖 (完全替换, 不合并).
 */
export function useErrorHandler(defaults: ErrorHandlerOptions = {}) {
  function handle(error: unknown, options: ErrorHandlerOptions = {}): string | null {
    // 1) 用户主动取消 → 静默
    if (isCancelError(error)) return null

    const opts: ErrorHandlerOptions = {
      ...defaults,
      ...options
    }

    const info = toErrorInput(error)
    const message = formatErrorMessage(info, opts.fallback ?? DEFAULT_ERROR_FALLBACK)

    // 2) silent 或 silentCodes 命中 → 返回文案供调用方展示
    if (opts.silent) return message
    if (opts.silentCodes && info?.code != null && opts.silentCodes.includes(info.code)) {
      return message
    }

    // 3) 403 已由请求层弹过 toast → 跳过防双弹; 返回文案维持 silent 语义链
    if (info?.code === FORBIDDEN_BIZ_CODE) return message

    // 4) 默认: 弹 toast
    ElMessage.error(message)
    return null
  }

  return { handle }
}