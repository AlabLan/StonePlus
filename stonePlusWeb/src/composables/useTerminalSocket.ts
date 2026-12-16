import { ref } from 'vue'
import { WS_TERMINAL_PATH } from '@/constants/api'

/**
 * 远程终端 WebSocket 连接封装 (WebShell).
 *
 * <p>协议 (与后端 {@code TerminalWebSocketHandler} 对齐):
 * <ul>
 *   <li>入站 Binary = 键盘输入原始字节 (零编解码, UTF-8 不在服务端拆坏)</li>
 *   <li>入站 Text = 控制帧 JSON ({@code {"type":"resize","cols":..,"rows":..}})</li>
 *   <li>出站 Binary = 远端 shell 输出字节 → xterm.js</li>
 *   <li>出站 Text = 状态帧 ({@code {"type":"started","sessionId"}} / {@code {"type":"error","message"}})</li>
 * </ul>
 * 连接建立是异步的: {@code connecting} → 收到 {@code started} 帧才 {@code open}.
 * 服务端错误 ({@code error} 帧) 的 message 已是用户可读文案, 直接展示给用户.
 */
export type TerminalSocketState = 'idle' | 'connecting' | 'open' | 'closed'

/**
 * 服务端 error 帧里的归类, 跟后端 {@code io.github.alablan.stoneplus.ssh.core.FailureCategory} 一一对应.
 * <p>前端用这个决定失败覆盖层该展示"建议操作"和跳转按钮:
 * <ul>
 *   <li>{@link TerminalErrorCategory.AUTH_FAIL}: 跳 SSH 登录校验 / 改密码</li>
 *   <li>{@link TerminalErrorCategory.PASSWORD_EXPIRED}: 跳密码延期 / 改密码</li>
 *   <li>{@link TerminalErrorCategory.TOO_MANY_AUTH_FAILURES}: 提示账号被锁, 联系运维</li>
 *   <li>{@link TerminalErrorCategory.CONNECT_TIMEOUT} / {@link NETWORK_ERROR}: 检查网络/防火墙</li>
 *   <li>{@link TerminalErrorCategory.UNKNOWN}: 通用文案 + 复制原始 message 给运维</li>
 * </ul>
 */
export type TerminalErrorCategory =
  | 'AUTH_FAIL'
  | 'PASSWORD_EXPIRED'
  | 'TOO_MANY_AUTH_FAILURES'
  | 'CONNECT_TIMEOUT'
  | 'COMMAND_TIMEOUT'
  | 'NETWORK_ERROR'
  | 'NO_PRIVILEGED_ACCOUNT'
  | 'COMMAND_FAILED'
  | 'UNKNOWN'

/** 服务端 error 帧负载 — 与后端 TerminalWebSocketHandler.friendlyMessage 配套 */
export interface TerminalErrorPayload {
  /** 面向用户的可读文案 (后端 friendlyMessage 已处理过长截断) */
  message: string
  /** 归类 — 决定前端展示和跳转入口 */
  category: TerminalErrorCategory
  /** 出错的目标主机 id (业务校验类异常可能缺失) */
  hostId?: string
  /** 出错的账号 id (业务校验类异常可能缺失) */
  accountId?: string
}

export interface TerminalSocketHandlers {
  /** SSH 会话建立成功 (服务端 started 帧) */
  onStarted: (sessionId: string) => void
  /** 远端 shell 输出原始字节 (Binary 帧) */
  onData: (chunk: Uint8Array) => void
  /**
   * 服务端拒绝建连等 (error 帧).
   * <p>payload.message 已面向用户, payload.category 决定 UI 引导 (去 SSH 登录校验 / 检查网络 等).
   * 浏览器侧 WS 异常 (握手前就 1006) 时 category 落 UNKNOWN, hostId/accountId 缺失 —
   * 调用方应降级到"通用提示 + 复制详情".
   */
  onError: (payload: TerminalErrorPayload) => void
  /** 连接断开 (非本页主动调用 close 的路径 — 服务端回收 / 网络中断 / 认证失败) */
  onClosed: () => void
}

/**
 * 构建终端 WebSocket URL (纯函数, 便于单测).
 *
 * <p>浏览器 WebSocket API 无法自定义 header, 鉴权 token 只能走 query —
 * 后端 {@code AuthFilter} 仅对"WS 升级三件套 + 路径精确等于 /ws/terminal"的请求
 * 接受 query token, 该旁路不会扩大到其它路径.
 *
 * @param hostId    主机 id (后端 {@code TerminalAccessService} 校验)
 * @param accountId SSH 账号 id (必须属于该主机)
 * @param token     登录 token (Authorization Bearer 的裸值)
 * @param baseOrigin 页面的 origin (默认当前窗口; 单测可注入固定值)
 */
export function buildTerminalWsUrl(
  hostId: string,
  accountId: string,
  token: string,
  baseOrigin: string = window.location.origin
): string {
  const url = new URL(WS_TERMINAL_PATH, baseOrigin)
  url.protocol = url.protocol === 'https:' ? 'wss:' : 'ws:'
  url.search = new URLSearchParams({ hostId, accountId, token }).toString()
  return url.toString()
}

/**
 * 远程终端 WebSocket 生命周期管理.
 *
 * <p>注意: 本 composable 是<b>页面级单例</b> — 页面只应有一个活跃连接;
 * 再次 {@code open} 会先关闭旧连接. 组件卸载时务必调 {@code dispose}
 * (主动关闭 + 释放引用), 避免旧连接的 onmessage 回调继续触发.
 */
export function useTerminalSocket(handlers: TerminalSocketHandlers) {
  const state = ref<TerminalSocketState>('idle')
  let ws: WebSocket | null = null
  /** 本页主动关闭标志 — 主动关闭不触发 onClosed (页面已知道) */
  let closedByPage = false
  const textEncoder = new TextEncoder()

  function open(url: string): void {
    close()
    closedByPage = false
    state.value = 'connecting'

    const socket = new WebSocket(url)
    ws = socket
    socket.binaryType = 'arraybuffer'
    socket.onopen = () => {
      // started 帧到达前仍处 connecting (服务端建 SSH 是异步的)
    }
    socket.onmessage = (event: MessageEvent) => {
      if (ws !== socket) return // 旧连接晚到的消息 — 丢弃
      if (event.data instanceof ArrayBuffer) {
        handlers.onData(new Uint8Array(event.data))
        return
      }
      if (typeof event.data !== 'string') return
      let frame: {
        type?: string
        sessionId?: string
        message?: string
        category?: TerminalErrorCategory
        hostId?: string
        accountId?: string
      }
      try {
        frame = JSON.parse(event.data) as typeof frame
      } catch {
        return // 非 JSON 文本帧 — 忽略 (协议外)
      }
      if (frame.type === 'started') {
        state.value = 'open'
        handlers.onStarted(frame.sessionId ?? '')
      } else if (frame.type === 'error') {
        // 服务端 error 帧后通常跟随关闭; 完整 payload 交给调用方
        handlers.onError({
          message: frame.message || '连接失败, 请稍后重试',
          category: frame.category ?? 'UNKNOWN',
          hostId: frame.hostId,
          accountId: frame.accountId
        })
      }
    }
    socket.onerror = () => {
      // onclose 一定紧随其后, 统一在 onclose 收敛状态; 此处仅记录
    }
    socket.onclose = () => {
      if (ws !== socket) return
      ws = null
      state.value = 'closed'
      if (!closedByPage) handlers.onClosed()
    }
  }

  /** 键盘输入 → 远端 (Binary 帧). 未连接时静默丢弃 (后端建连完成前也丢弃早期按键). */
  function send(data: string): void {
    if (state.value !== 'open' || ws == null) return
    ws.send(textEncoder.encode(data))
  }

  /** 窗口尺寸变更 → 远端 PTY resize (Text 控制帧). 任意状态可发 (后端有缓存). */
  function resize(cols: number, rows: number): void {
    if (ws == null) return
    if (ws.readyState !== WebSocket.OPEN) return
    ws.send(JSON.stringify({ type: 'resize', cols, rows }))
  }

  /** 主动关闭连接 (断开). 幂等; 不触发 onClosed. */
  function close(): void {
    closedByPage = true
    const socket = ws
    ws = null
    if (socket != null && socket.readyState === WebSocket.OPEN) {
      socket.close()
    }
    state.value = 'closed'
  }

  /** 组件卸载时调用: 关闭连接并让引用失效. */
  function dispose(): void {
    close()
  }

  return { state, open, send, resize, close, dispose }
}
