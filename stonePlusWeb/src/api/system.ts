import { get } from '@/utils/request'

/**
 * 系统公共特性探测 — 无鉴权, 用于登录前/后的"功能是否启用"预判.
 * <p>
 * 当前端点:
 * <ul>
 *   <li>{@code GET /system/features} — 返回特性开关快照, 例如
 *       <code>{ terminalEnabled: false }</code>. 后端启动时根据
 *       {@code stone-plus.terminal.enabled} 决定; 关闭时所有 WebShell bean
 *       不注册, /ws/terminal 路径 404, 前端用这个端点做菜单置灰 + 提示.
 * </ul>
 *
 * @author Yanglf
 */
export interface SystemFeatures {
  /** 远程终端 (WebShell) 是否启用 — 关闭时新建会话会直接提示用户 */
  terminalEnabled: boolean
  /**
   * 单用户并发终端会话上限 — 后端 {@code stone-plus.terminal.limits.max-sessions-per-user}.
   * <p>口径: 同一登录用户**跨所有主机累计**的活跃会话数 (不是按"主机+SSH账号"分组).
   * <p>探测端点不可用 / 老后端无此字段时为 null — 前端不写死数字, null 就不展示具体数值.
   */
  terminalMaxSessionsPerUser?: number | null
  /** 全局并发终端会话上限 (单后端实例内所有用户合计) */
  terminalMaxSessions?: number | null
}

/**
 * GET /system/features — 不带 auth, 走 axios 默认实例 (无 Authorization header).
 * <p>
 * 失败 (网络/5xx) 兜底返回 {@code { terminalEnabled: true }} —
 * "乐观" 兜底: 探测端点挂掉时, 让用户至少能进入功能, 真正的失败由后续
 * WS 建连 10006 错误统一处理 (避免因为探测故障误关功能).
 */
export async function getSystemFeatures(): Promise<SystemFeatures> {
  try {
    // /system/features 无鉴权, 但走默认 axios 实例也 OK — token 缺失时 AuthFilter 放行
    // 注意: 项目的 get() 已经把 axios response 的 data 解包过 — 直接返回业务数据本身
    // (Result 包装在 response interceptor 里被剥掉), 所以这里不需要再 .data
    return await get<SystemFeatures>('/system/features')
  } catch {
    // 探测端点挂了 → 乐观兜底, 让用户能进, 后续 WS 建连 10006 会再报错
    return { terminalEnabled: true, terminalMaxSessionsPerUser: null, terminalMaxSessions: null }
  }
}
