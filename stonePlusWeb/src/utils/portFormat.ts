/**
 * 监听端口展示格式化 — 2026-09-01 引入 PortBinding(ip, port) 后为表格展示做的紧凑化.
 * <p>
 * 优化目标 (review 发现):
 * <ul>
 *     <li>多端口 + 双栈时 el-tag 太多撑列宽 (列宽 130px, 2 个 IPv4 chip 就超)</li>
 *     <li>通配 IP 占字符多 ({@code 0.0.0.0} / {@code ::}), 跟具体 IP 一视同仁太浪费</li>
 * </ul>
 * 优化策略 (A+B 组合):
 * <ol>
 *     <li><strong>通配简写</strong>: {@code 0.0.0.0} / {@code ::} → {@code *} (运维常见 {@code *:port} 习惯)</li>
 *     <li><strong>具体 IPv6 加方括号</strong>: {@code ::1} → {@code [::1]}, 跟 netstat/ss 原输出一致</li>
 *     <li><strong>表格折叠</strong> (由调用方实现, helper 不管): 前 2 个 + {@code +N} chip 弹 popover</li>
 * </ol>
 *
 * <h2>展示对照表</h2>
 * <table>
 *   <tr><th>原始 binding</th><th>{@code formatPortLabel}</th><th>备注</th></tr>
 *   <tr><td>{@code PortBinding("0.0.0.0", 22)}</td><td>{@code *:22}</td><td>通配 IPv4</td></tr>
 *   <tr><td>{@code PortBinding("::", 22)}</td><td>{@code *:22}</td><td>通配 IPv6 (无方括号)</td></tr>
 *   <tr><td>{@code PortBinding("127.0.0.1", 8080)}</td><td>{@code 127.0.0.1:8080}</td><td>具体 IPv4 原样</td></tr>
 *   <tr><td>{@code PortBinding("::1", 22)}</td><td>{@code [::1]:22}</td><td>具体 IPv6 加方括号</td></tr>
 *   <tr><td>{@code PortBinding("fe80::1", 443)}</td><td>{@code [fe80::1]:443}</td><td>link-local IPv6 加方括号</td></tr>
 * </table>
 *
 * <h2>双栈合并</h2>
 * 同端口同时监听 IPv4 + IPv6 ({@code 0.0.0.0:22} + {@code [::]:22}) 时,
 * 表格中若直接渲染两条 {@code *:22} 会让用户误以为重复. 用
 * {@link #mergePortsForDisplay} 按端口合并, 只保留一条 {@code *:22}.
 */

/** 接口镜像 Java 端 {@code PortBinding(String ip, int port)} (process.dto.PortBinding). */
export interface PortBinding {
  ip?: string
  port?: number
}

/** IPv4 通配 (监听所有网卡) */
export const WILDCARD_IPV4 = '0.0.0.0'
/** IPv6 通配 (去方括号形式) */
export const WILDCARD_IPV6 = '::'
/** 老版本 ss (iproute2-ss170501, CentOS 7) 通配 IP 显示为 {@code *} (2026-09-01 真机复现) */
export const WILDCARD_STAR = '*'

/** 是否通配 IP (v4/v6/老 ss 的 *) */
export function isWildcardIp(ip: string): boolean {
  return ip === WILDCARD_IPV4 || ip === WILDCARD_IPV6 || ip === WILDCARD_STAR
}

/**
 * 按端口合并双栈通配, 供表格展示 (避免 {@code *:22} 出现两条).
 * <p>
 * 规则: 同端口下若已有一条通配 ({@code 0.0.0.0}/{@code ::}/{@code *}), 后续通配丢弃;
 * 具体 IP 条目一律保留 (不同绑定语义, 如 {@code 0.0.0.0:8080} 与 {@code 127.0.0.1:8080}).
 * <p>
 * 例: {@code [0.0.0.0:22, [::]:22, 127.0.0.1:8080]} → {@code [0.0.0.0:22, 127.0.0.1:8080]}
 * (22 双栈通配合并为一条; 8080 具体 IP 保留).
 *
 * @param ports 原始监听端口列表 (升序, 后端已按 ip+port 排序)
 * @return 展示用列表 (保持原相对顺序)
 */
export function mergePortsForDisplay(ports: PortBinding[]): PortBinding[] {
  if (!ports || ports.length === 0) return []
  const out: PortBinding[] = []
  for (const p of ports) {
    const port = p.port ?? 0
    const ip = p.ip ?? ''
    const wildcard = isWildcardIp(ip)
    // 同端口已有通配条目且当前也是通配 → 合并 (丢弃后到的通配, 双栈只留一条 *:22)
    if (wildcard && out.some((x) => (x.port ?? 0) === port && isWildcardIp(x.ip ?? ''))) {
      continue
    }
    out.push(p)
  }
  return out
}

/**
 * 复制/导入用完整地址 (与展示文本不同): 通配展开为 {@code 0.0.0.0}/{@code [::]},
 * 适合防火墙白名单/命令参数直接使用.
 * <p>
 * 对照: {@link #formatPortLabel} 产出 {@code *:22}; 本函数产出 {@code 0.0.0.0:22}.
 *
 * @param p 端口绑定
 * @returns 完整地址 (e.g. {@code 0.0.0.0:22} / {@code [::]:22} / {@code 127.0.0.1:8080} / {@code [::1]:22})
 */
export function formatPortAddress(p: PortBinding): string {
  const ip = p.ip ?? '?'
  const port = p.port ?? 0
  if (ip === WILDCARD_STAR) {
    return `${WILDCARD_IPV4}:${port}`  // 老 ss 的 * → 0.0.0.0
  }
  if (ip === WILDCARD_IPV4) {
    return `${WILDCARD_IPV4}:${port}`
  }
  if (ip === WILDCARD_IPV6) {
    return `[${WILDCARD_IPV6}]:${port}`
  }
  if (ip.includes(':')) {
    return `[${ip}]:${port}`  // 具体 IPv6
  }
  return `${ip}:${port}`  // 具体 IPv4
}

/**
 * 端口预览结果 — 表格/详情列只展示前 {@code limit} 条, 剩余折叠为 {@code +N} chip.
 *
 * @param shown 展示的端口 (合并双栈后)
 * @param extra 被折叠的数量 (>0 时 UI 显示 {@code +N} 并可点击展开)
 * @param total 合并后总条数 (含折叠)
 */
export interface PortPreview {
  shown: PortBinding[]
  extra: number
  total: number
}

/**
 * 计算端口预览 (第一条 + 折叠计数).
 * <p>
 * 多端口场景 (如 5 个端口) 全部平铺会撑爆列宽; 表格/详情只展示<strong>第一个</strong>端口,
 * 其余以 {@code +N 更多} chip 呈现, 点击打开弹窗看全部 — 用户不会误以为"只有一个端口",
 * 也不会被一堆 tag 淹没. 输入为合并双栈后的展示列表.
 *
 * @param ports 合并双栈后的展示列表 (可为原始列表, 内部会先合并)
 * @param limit 最多展示条数 (默认 1, 即只展示第一个端口)
 * @return 预览结果
 */
export function portPreview(ports: PortBinding[] | undefined, limit = 1): PortPreview {
  const merged = Array.isArray(ports) ? mergePortsForDisplay(ports) : []
  const shown = merged.slice(0, limit)
  return {
    shown,
    extra: Math.max(0, merged.length - shown.length),
    total: merged.length
  }
}

/**
 * 格式化为紧凑展示文本.
 *
 * @param p 端口绑定
 * @returns 展示文本 (e.g. {@code *:22} / {@code 127.0.0.1:8080} / {@code [::1]:22})
 */
export function formatPortLabel(p: PortBinding): string {
  const ip = p.ip ?? '?'
  const port = p.port ?? 0
  if (isWildcardIp(ip)) {
    return `*:${port}`
  }
  if (ip.includes(':')) {
    // 具体 IPv6 (含 ::1, fe80::1 等) → 加方括号
    return `[${ip}]:${port}`
  }
  return `${ip}:${port}`
}
