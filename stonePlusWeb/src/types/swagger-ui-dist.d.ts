/**
 * swagger-ui-dist 最小类型声明 (npm 包不自带 .d.ts).
 *
 * 仅声明 ApiDocsView 用到的 API 面:
 * - SwaggerUIBundle(options) — spec 模式渲染 swagger-ui
 * - requestInterceptor — "Try it out" 内部调用注入 Authorization 头
 *
 * swagger-ui 完整 options 面很大, 这里只覆盖本项目实际使用的字段;
 * 新增字段时按需扩展, 不一次性搬全量类型 (对齐项目"不写漂移类型"约定).
 */
declare module 'swagger-ui-dist' {
  export interface SwaggerUIRequest {
    url?: string
    method?: string
    headers: Record<string, string>
  }

  export interface SwaggerUIBundleOptions {
    /** 直接喂 OpenAPI spec 对象, 不走 url 重新请求 */
    spec?: Record<string, unknown>
    url?: string
    /** 渲染挂载点 (CSS selector) */
    dom_id?: string
    deepLinking?: boolean
    displayRequestDuration?: boolean
    filter?: boolean
    tryItOutEnabled?: boolean
    /** 每次内部请求发出前回调 — 用于注入 Authorization 等头 */
    requestInterceptor?: (req: SwaggerUIRequest) => SwaggerUIRequest
    [key: string]: unknown
  }

  export interface SwaggerUIInstance {
    destroy: () => void
  }

  export function SwaggerUIBundle(options: SwaggerUIBundleOptions): SwaggerUIInstance
}
