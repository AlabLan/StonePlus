import axios, {
  type AxiosInstance,
  type AxiosRequestConfig,
  type AxiosResponse,
  type InternalAxiosRequestConfig
} from 'axios'
import { ElMessage } from 'element-plus'
import type { Router } from 'vue-router'
import type { Result } from '@/types/api'
import { AppError, FORBIDDEN_BIZ_CODE, FORBIDDEN_FALLBACK_MESSAGE } from './errors'

declare module 'axios' {
  interface AxiosRequestConfig<D = any> {
    /**
     * 403 toast 逃生门: 传 true 时拦截层不因 FORBIDDEN (10_003 / HTTP 403) 弹 toast,
     * 由调用方 catch 自行展示 (表单红字 / inline alert 等 silent 场景).
     */
    suppressForbiddenToast?: boolean
  }
}

/**
 * 403 统一提示 (SPEC_PERMISSION_SYSTEM 优化波次: "点了没反应"修复).
 *
 * <p>业务码 {@code FORBIDDEN_BIZ_CODE} 或 HTTP 403 时默认弹 {@code ElMessage.error}:
 * <ul>
 *   <li>优先用后端 Result.message — 后端按 roles 空/非空下发两版文案
 *       (空 = "您当前未绑定任何角色, 请联系管理员审批/分配角色后重试";
 *        非空 = "当前角色暂未包含此功能, 如需使用请联系管理员开通")</li>
 *   <li>fallback 为 {@link FORBIDDEN_FALLBACK_MESSAGE}</li>
 * </ul>
 * 逃生门: axios config {@code suppressForbiddenToast: true} (silent 调用自行展示).
 * 业务 catch 侧由 {@code useErrorHandler} 对 10_003 跳过重复 toast, 不会双弹.
 */
function maybeToastForbidden(
  message: string | undefined,
  config?: { suppressForbiddenToast?: boolean }
): void {
  if (config?.suppressForbiddenToast) return
  ElMessage.error(message?.trim() || FORBIDDEN_FALLBACK_MESSAGE)
}

const BASE_URL = import.meta.env.VITE_API_BASE_URL ?? ''
const OPERATOR_STORAGE_KEY = 'stone-plus:operator'

/**
 * 鉴权 token 来源注入 (setAuthTokenGetter).
 *
 * <p>拦截器**不直接** {@code import} {@code @/stores/auth}, 避免
 * {@code request ↔ store ↔ router} 循环依赖. 由 {@code main.ts} 启动后
 * 注入 {@code () => useAuthStore().token}.
 */
let tokenGetter: () => string | null = () => null
let operatorResolver: () => string = () => 'system'
let authCleaner: () => void = () => {}
let routerGetter: () => Router | null = () => null

export function setAuthTokenGetter(fn: () => string | null): void {
  tokenGetter = fn
}
/** 由 {@code main.ts} 注入 — 通常 {@code () => useAuthStore().currentUser?.username ?? 'system'}. */
export function setOperatorResolver(fn: () => string): void {
  operatorResolver = fn
}
/** 由 {@code main.ts} 注入 — 通常 {@code () => useAuthStore().clearAuth()}. */
export function setAuthCleaner(fn: () => void): void {
  authCleaner = fn
}
/** 由 {@code main.ts} 注入 — 通常 {@code () => useRouter()}. */
export function setRouterGetter(fn: () => Router | null): void {
  routerGetter = fn
}

/**
 * 向后兼容的 operator 读写 — 老 localStorage key 保留 (兼容旧页面 / 测试),
 * 值优先从 {@code operatorResolver} 读 (即 {@code useAuthStore().currentUser?.username});
 * 未登录 / store 未初始化时统一兜底 "system" (与后端 OperatorUtils 一致, 不再有 demo-user).
 */
export function getOperator(): string {
  // 优先 store; 未登录或 store 未初始化 (启动期 /auth/login) 时兜底 system
  const fromStore = operatorResolver()
  if (fromStore && fromStore !== 'system') return fromStore
  return localStorage.getItem(OPERATOR_STORAGE_KEY) || 'system'
}
export function setOperator(op: string): void {
  localStorage.setItem(OPERATOR_STORAGE_KEY, op)
}

export const http: AxiosInstance = axios.create({
  baseURL: BASE_URL,
  timeout: 30_000,
  headers: { 'Content-Type': 'application/json' }
})

/**
 * 请求拦截器 — 注入 {@code Authorization} + {@code X-Operator}.
 *
 * <p>两个 header 的值都从 getter 读, 每次请求重读 — 不会 stale.
 */
function onRequestFulfilled(config: InternalAxiosRequestConfig): InternalAxiosRequestConfig {
  const token = tokenGetter()
  if (token) config.headers.set('Authorization', `Bearer ${token}`)
  config.headers.set('X-Operator', operatorResolver())
  return config
}

/**
 * 响应拦截器 — 401 全局处理 + 业务码 reject.
 *
 * <p>业务错误 (HTTP 200 但 {@code code != 0}) 与 HTTP 4xx/5xx 都 reject 为
 * {@link AppError} (携带业务码 + HTTP status); 401 额外触发
 * {@code authCleaner} + 跳 {@code /login} (除登录/注册页本身).
 *
 * <p>401 与 403 区分: 401 是"会话失效", 必须退出; 403 是"权限不够", 仅透传
 * 给业务 catch 用 {@link useErrorHandler} 弹角色定制文案.
 */
function onResponseFulfilled(response: AxiosResponse): AxiosResponse {
  // 流式 / Blob 下载不走 Result 解包
  if (response.config.responseType === 'blob' || response.config.responseType === 'stream') {
    return response
  }
  const result = response.data as Result<unknown> | null
  if (!result || typeof result.code !== 'number') {
    // 不是 Result 包装 (例如直接返回数组 / 文件元数据) — 放行
    return response
  }
  if (result.code === 0) {
    // 把 data 提升到 response.data, 调用方拿到的是 T
    return { ...response, data: result.data } as AxiosResponse
  }
  // 403 (Result 包装业务码) → 拦截层默认弹 toast (逃生门见 maybeToastForbidden)
  if (result.code === FORBIDDEN_BIZ_CODE) {
    maybeToastForbidden(result.message, response.config)
  }
  // 业务错误 (HTTP 200 但 code != 0) → throw 让 axios 转 reject
  // (Promise.reject 也合法, 但 throw 让函数签名保持 AxiosResponse, 类型更干净)
  throw new AppError(result.message || `业务错误 [${result.code}]`, result.code, 200)
}

function onResponseRejected(error: unknown): Promise<never> {
  // axios 拦截器的 error 形如 { response?: { status, data }, message?, config? ... }
  // — 直接按 shape 信任, 不强制要求 isAxiosError (测试用 plain object mock 时不需要 flag).
  const errObj = error as {
    response?: { status?: number; data?: { message?: string; code?: number } }
    config?: { suppressForbiddenToast?: boolean }
    message?: string
  }
  const status = errObj.response?.status as number | undefined
  const data = errObj.response?.data as { message?: string; code?: number } | undefined

  // 403 (HTTP status / Result 包装业务码) → 拦截层默认弹 toast (逃生门见 maybeToastForbidden)
  if (status === 403 || data?.code === FORBIDDEN_BIZ_CODE) {
    maybeToastForbidden(data?.message, errObj.config)
  }

  // 401 全局拦截: 清 auth + 跳 /login?next= (除登录/注册页本身)
  if (status === 401) {
    try {
      authCleaner()
    } catch {
      // 忽略 — 清 auth 失败不应阻塞跳转
    }
    const router = routerGetter()
    const currentPath = router?.currentRoute.value.path
    if (router && currentPath !== '/login' && currentPath !== '/register') {
      const fullPath = router.currentRoute.value.fullPath
      router.replace({ path: '/login', query: { next: fullPath } })
    }
  }

  // 后端也可能用 HTTP 4xx/5xx + Result 包装, 解析为 AppError 携带业务码
  if (data && typeof data.code === 'number' && data.code !== 0) {
    return Promise.reject(new AppError(data.message || `业务错误 [${data.code}]`, data.code, status))
  }
  // 纯 HTTP / 网络错误 → AppError, code undefined。
  // 无 response = 请求没到后端就断了 (断网 / DNS / 超时 / 服务端提前断连), axios
  // 原始 message 是英文 ("Network Error" / "timeout of 30000ms exceeded") —
  // 直接透出用户看不懂, 按场景换成可行动中文; 有响应但 body 不是 Result 包装
  // (如 Tomcat 错误页 HTML) 用 HTTP status 概括, 不透出页面内容。
  const rawMessage = errObj.message ?? ''
  const message =
    data?.message ??
    (status != null
      ? `请求失败 (HTTP ${status})`
      : /timeout/i.test(rawMessage)
        ? '请求超时, 请稍后重试'
        : '网络连接异常, 请检查网络后重试')
  return Promise.reject(new AppError(message, undefined, status))
}

http.interceptors.request.use(onRequestFulfilled)
http.interceptors.response.use(onResponseFulfilled, onResponseRejected)

/**
 * 暴露给单测的内部钩子 — 生产代码不应调用.
 * <p>通过把拦截器回调抽成命名函数 + 通过 {@link _test} re-export, 让 Vitest
 * 可直接调用并断言副作用 (避免依赖 axios adapter mock).
 */
export const _test = {
  onRequestFulfilled,
  onResponseFulfilled,
  onResponseRejected
}

// ============== 类型友好的便捷方法 ==============

export async function get<T>(
  url: string,
  params?: Record<string, unknown>,
  config?: AxiosRequestConfig
): Promise<T> {
  const r = await http.get<T>(url, { params, ...config })
  return r.data
}

export async function post<T>(url: string, data?: unknown, config?: AxiosRequestConfig): Promise<T> {
  const r = await http.post<T>(url, data, config)
  return r.data
}

export async function put<T>(url: string, data?: unknown, config?: AxiosRequestConfig): Promise<T> {
  const r = await http.put<T>(url, data, config)
  return r.data
}

export async function del<T = void>(url: string, config?: AxiosRequestConfig): Promise<T> {
  const r = await http.delete<T>(url, config)
  return r.data
}