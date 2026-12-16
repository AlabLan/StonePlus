import { afterEach, describe, expect, it, vi } from 'vitest'
import { buildTerminalWsUrl, useTerminalSocket, type TerminalSocketHandlers } from './useTerminalSocket'

/** 极简 FakeWebSocket — happy-dom 无原生 WebSocket, stub 掉做生命周期契约测试 */
class FakeWebSocket {
  static instances: FakeWebSocket[] = []
  static CONNECTING = 0
  static OPEN = 1
  static CLOSING = 2
  static CLOSED = 3

  url: string
  readyState: number = FakeWebSocket.CONNECTING
  binaryType = 'blob'
  onopen: (() => void) | null = null
  onmessage: ((ev: { data: unknown }) => void) | null = null
  onclose: (() => void) | null = null
  onerror: (() => void) | null = null
  sent: (ArrayBuffer | string)[] = []

  constructor(url: string) {
    this.url = url
    FakeWebSocket.instances.push(this)
  }

  send(data: ArrayBuffer | string): void {
    this.sent.push(data)
  }

  close(): void {
    this.readyState = FakeWebSocket.CLOSED
    this.onclose?.()
  }

  // ====== 测试驱动 ======
  openConnection(): void {
    this.readyState = FakeWebSocket.OPEN
    this.onopen?.()
  }

  emitText(payload: string): void {
    this.onmessage?.({ data: payload })
  }

  emitBinary(bytes: Uint8Array): void {
    this.onmessage?.({ data: bytes.buffer })
  }
}

function setupFakeSocket() {
  vi.stubGlobal('WebSocket', FakeWebSocket)
  FakeWebSocket.instances = []
  return FakeWebSocket
}

afterEach(() => {
  vi.unstubAllGlobals()
})

describe('buildTerminalWsUrl', () => {
  it('http origin → ws:// + query 携带 hostId/accountId/token', () => {
    const url = buildTerminalWsUrl('host-1', 'acct-2', 'tok-3', 'http://localhost:8080')
    const parsed = new URL(url)
    expect(parsed.protocol).toBe('ws:')
    expect(parsed.pathname).toBe('/ws/terminal')
    expect(parsed.searchParams.get('hostId')).toBe('host-1')
    expect(parsed.searchParams.get('accountId')).toBe('acct-2')
    expect(parsed.searchParams.get('token')).toBe('tok-3')
  })

  it('https origin → wss://', () => {
    const url = buildTerminalWsUrl('h', 'a', 't', 'https://shell.example.com/app')
    expect(url.startsWith('wss://shell.example.com/ws/terminal?')).toBe(true)
  })
})

describe('useTerminalSocket', () => {
  function makeHandlers() {
    const started = vi.fn()
    const data = vi.fn()
    const error = vi.fn()
    const closed = vi.fn()
    const handlers: TerminalSocketHandlers = {
      onStarted: started,
      onData: data,
      onError: error,
      onClosed: closed
    }
    return { handlers, started, data, error, closed }
  }

  it('connecting → started 帧到达后 open, 数据帧交给 onData', () => {
    setupFakeSocket()
    const { handlers, started, data } = makeHandlers()
    const socket = useTerminalSocket(handlers)

    socket.open('ws://x/ws/terminal?x=1')
    expect(socket.state.value).toBe('connecting')
    const ws = FakeWebSocket.instances[0]

    ws.openConnection()
    expect(socket.state.value).toBe('connecting') // 未收到 started 帧前仍 connecting

    ws.emitText(JSON.stringify({ type: 'started', sessionId: 's1' }))
    expect(socket.state.value).toBe('open')
    expect(started).toHaveBeenCalledWith('s1')

    ws.emitBinary(new TextEncoder().encode('hello'))
    expect(data).toHaveBeenCalledTimes(1)
    const chunk = data.mock.calls[0][0] as Uint8Array
    expect(new TextDecoder().decode(chunk)).toBe('hello')
  })

  it('open 后 send 编码为 UTF-8 字节发 Binary 帧', () => {
    setupFakeSocket()
    const { handlers } = makeHandlers()
    const socket = useTerminalSocket(handlers)
    socket.open('ws://x')
    const ws = FakeWebSocket.instances[0]
    ws.openConnection()
    ws.emitText(JSON.stringify({ type: 'started' }))

    socket.send('ls -la')
    expect(ws.sent).toHaveLength(1)
    expect(new TextDecoder().decode(ws.sent[0] as ArrayBuffer)).toBe('ls -la')

    // 中文输入也不被破坏 (UTF-8 原样透传, 服务端零编解码)
    socket.send('echo 你好')
    expect(new TextDecoder().decode(ws.sent[1] as ArrayBuffer)).toBe('echo 你好')
  })

  it('连接未建立 (connecting) 时 send 静默丢弃', () => {
    setupFakeSocket()
    const { handlers } = makeHandlers()
    const socket = useTerminalSocket(handlers)
    socket.open('ws://x')
    const ws = FakeWebSocket.instances[0]
    socket.send('lost keystroke') // started 帧前输入
    expect(ws.sent).toHaveLength(0)
  })

  it('error 帧转发 message + category 给 onError', () => {
    setupFakeSocket()
    const { handlers, error } = makeHandlers()
    const socket = useTerminalSocket(handlers)
    socket.open('ws://x')
    FakeWebSocket.instances[0].emitText(JSON.stringify({
      type: 'error',
      message: '账号不存在或不属于该主机',
      category: 'UNKNOWN',
      hostId: '2083612016450322433',
      accountId: '9999999999999999999'
    }))
    // onError 接收 TerminalErrorPayload (含 message / category / hostId / accountId),
    // 便于失败覆盖层按 category 决定 UI 引导 (去 SSH 登录校验 / 检查网络 等)
    expect(error).toHaveBeenCalledWith({
      message: '账号不存在或不属于该主机',
      category: 'UNKNOWN',
      hostId: '2083612016450322433',
      accountId: '9999999999999999999'
    })
  })

  it('error 帧 category 缺失时落 UNKNOWN 兜底', () => {
    setupFakeSocket()
    const { handlers, error } = makeHandlers()
    const socket = useTerminalSocket(handlers)
    socket.open('ws://x')
    // 旧版后端 / 浏览器侧 WS 异常路径, server 没发 category
    FakeWebSocket.instances[0].emitText(JSON.stringify({ type: 'error', message: '未知' }))
    expect(error).toHaveBeenCalledWith({
      message: '未知',
      category: 'UNKNOWN',
      hostId: undefined,
      accountId: undefined
    })
  })

  it('resize 发送 Text 控制帧', () => {
    setupFakeSocket()
    const { handlers } = makeHandlers()
    const socket = useTerminalSocket(handlers)
    socket.open('ws://x')
    const ws = FakeWebSocket.instances[0]
    ws.openConnection()
    socket.resize(120, 32)
    expect(ws.sent).toHaveLength(1)
    expect(ws.sent[0]).toBe('{"type":"resize","cols":120,"rows":32}')
  })

  it('服务端关闭 → onClosed 回调 (非本页主动)', () => {
    setupFakeSocket()
    const { handlers, closed } = makeHandlers()
    const socket = useTerminalSocket(handlers)
    socket.open('ws://x')
    const ws = FakeWebSocket.instances[0]
    ws.openConnection()
    ws.emitText(JSON.stringify({ type: 'started' }))

    ws.close()
    expect(socket.state.value).toBe('closed')
    expect(closed).toHaveBeenCalledTimes(1)
  })

  it('本页主动 close 不触发 onClosed, 且幂等', () => {
    setupFakeSocket()
    const { handlers, closed } = makeHandlers()
    const socket = useTerminalSocket(handlers)
    socket.open('ws://x')
    const ws = FakeWebSocket.instances[0]
    ws.openConnection()
    ws.emitText(JSON.stringify({ type: 'started' }))

    socket.close()
    socket.close() // 幂等
    socket.dispose() // 组件卸载再关一次 — 不抛
    expect(closed).not.toHaveBeenCalled()
  })

  it('旧连接晚到的消息不回放给新连接', () => {
    setupFakeSocket()
    const { handlers, started } = makeHandlers()
    const socket = useTerminalSocket(handlers)
    socket.open('ws://a')
    const oldWs = FakeWebSocket.instances[0]
    oldWs.openConnection()
    socket.close()

    socket.open('ws://b')
    const newWs = FakeWebSocket.instances[1]
    newWs.openConnection()

    oldWs.emitText(JSON.stringify({ type: 'started', sessionId: 'old' }))
    expect(started).not.toHaveBeenCalled()
  })
})
