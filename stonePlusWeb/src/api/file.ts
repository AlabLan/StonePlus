import { get, post, put, del } from '@/utils/request'
import { API } from '@/constants/api'

/**
 * 文件管理 API 层 (SPEC_FILE_MANAGEMENT, 后端 V13).
 *
 * ⚠️ 类型目前手写 (对齐后端 file/dto/*.java) — 后端契约已稳定, 待跑 gen:api
 * 后可切 schema 派生 (与其他域同套路)。手写期间改动后端 VO 必须同步本文件。
 *
 * 语义: 全部同步端点 (单主机交互, 用户等结果), 不走 task 系统。
 * 鉴权: 后端类级 @RequiresRole 拒 GUEST — 路由级 RBAC 对齐。
 *
 * sudo 高权限 (V13.5):
 * - SFTP 无法提权, 所以 `elevated: true` 的请求在后端改走 exec 通道 (sudo + root 身份);
 * - elevated 只对 **LIST / PREVIEW / EDIT_SAVE** 有效 —— 其余操作 (上传/下载/复制/移动/
 *   删除/改名/改权限) 仍以登录账号身份执行, 所以高权限模式下这些按钮照旧按登录账号的
 *   真实权限置灰, 不会出现"看着能点、点了报权限不足";
 * - 后端不信任这个标记: 每次请求都按 host_account.account_type 复核, NORMAL 一律 30_125。
 */

// ============== 类型 (对齐后端 file/dto) ==============

/** 入口类型: HOST = 账号主目录起逛整台机器 / PROCESS_DEPLOY = 服务部署目录 (锁死) */
export type ScopeKind = 'HOST' | 'PROCESS_DEPLOY'

/** 文本探测三态: BINARY=判定为二进制 / UNKNOWN=探测失败 (二者文案必须分开) */
export type TextKind = 'TEXT' | 'BINARY' | 'UNKNOWN'

export interface FileScopeParams {
  hostId: string
  accountId: string
  scope: ScopeKind
  /** 服务入口 (PROCESS_DEPLOY) 时的纳管 id */
  scopeId?: string
}

export interface FileScopeResponse {
  root: string
  allowEscape: boolean
  kind: ScopeKind
  /** home 解析失败降级为 "/" — 前端必须提示 */
  homeUnresolved: boolean
}

export interface FileEntry {
  name: string
  path: string
  directory: boolean
  symbolicLink: boolean
  size: number
  /** 展示形态 "-rw-r--r--" */
  permissions: string
  /** 9 位权限 int (chmod 对话框回显用) */
  permissionsRaw: number
  owner: string
  group: string
  /** UTC ISO */
  modifyTime: string
  /** 服务端按 POSIX 的近似预判定 — 前端据此置灰按钮 */
  readable: boolean
  writable: boolean
}

export interface FileListResponse {
  root: string
  allowEscape: boolean
  /** 逐级路径, 前端直接渲染面包屑 */
  breadcrumbs: string[]
  entries: FileEntry[]
  totalCount: number
  truncated: boolean
  /** 未截断时 = totalCount; 截断时 = max(totalCount, 2000) — 提示"实际可能更多" */
  estimatedTotal: number
}

export interface FilePreviewResponse {
  kind: TextKind
  /** 探测到的编码 ("utf-8" / "gbk" / null=按 UTF-8 打开) */
  encoding: string | null
  /** 保存时按原始风格回写 */
  lineEnding: 'LF' | 'CRLF' | null
  size: number
  /**
   * 远端 md5 — 保存时作为 baselineMd5 回传做 CAS。
   * null = 未计算 (大文件只读预览不再触发 md5sum 全文件扫描, 2026-10-27 起);
   * 编辑打开 (intent=edit) 恒有值。
   */
  md5: string | null
  content: string
  /** 预览截断 — 前端必须只读展示 */
  truncated: boolean
}

/** GET /files/tail 响应 — 大日志末尾快照 (PROPOSAL_FILE_TAIL §9, 只读 + 手动刷新) */
export interface FileTailResponse {
  kind: TextKind
  /** 探测到的编码 (null=按 UTF-8 打开) */
  encoding: string | null
  /** stat 时刻的全文件字节 */
  size: number
  /** content 起始字节 (首残行裁掉后) */
  offset: number
  /** 已消费到的字节 (最后一个完整行之后) = 二期增量跟进的 fromOffset */
  cursor: number
  content: string
  /** 前面还有更多内容 (本次只取了尾部窗口) */
  truncated: boolean
  /** 文件末尾有未写完的半行 (刷新后补全) */
  partialLine: boolean
  /** 二期轮转重置语义; 一期恒 false */
  reset: boolean
}

export interface FileSaveContentRequest {
  hostId: string
  accountId: string
  scope: ScopeKind
  scopeId?: string | null
  path: string
  content: string
  encoding?: string | null
  lineEnding?: 'LF' | 'CRLF' | null
  /** 必填 — 打开时刻的 md5, 与远端不一致即 30_118 冲突 */
  baselineMd5: string
  /** V13.5 高权限保存 — 以 sudo/root 身份写; 只换身份, CAS / 编码 / 原地覆盖三条约束照旧 */
  elevated?: boolean
}

export interface FileSaveContentResponse {
  md5: string
  size: number
}

export interface FileDownloadTicketResponse {
  ticket: string
  /** 票据有效秒数 (前端可提示倒计时, 60s 单次使用) */
  expiresInSec: number
  filename: string
}

export interface FileUploadResult {
  name: string
  path: string
  size: number
  md5: string | null
}

export interface FileDeleteItem {
  path: string
  directory: boolean
  size: number
  /** 相对根的层级 — 前端缩进展示 */
  depth: number
}

export interface FileDeletePreviewResponse {
  items: FileDeleteItem[]
  totalCount: number
  truncated: boolean
  /** 触达条目/时间上限 — 文案必须诚实说"未完全统计" */
  scanLimitHit: boolean
}

export interface FileDeleteFailure {
  path: string
  reason: string
}

export interface FileDeleteResult {
  deletedCount: number
  failedCount: number
  failures: FileDeleteFailure[]
}

// ============== 入口 / 浏览 / 预览 ==============

/** 解析入口根目录 (进页面第一步) */
export const getFileScope = (params: FileScopeParams) =>
  get<FileScopeResponse>(API.FILE_SCOPE, { ...params })

/**
 * 列目录 (目录优先按名排序; 单目录 2000 条上限, 超出 truncated=true)。
 *
 * @param elevated 高权限列目录 — 走 sudo, 能进登录用户读不了的目录 (如 /root)。
 *                 **注意**: 条目上的 readable / writable 仍按登录账号的真实权限判定,
 *                 所以"看不见"由这个参数解决, "动不了"由高权限预览 / 编辑解决。
 */
export const listFiles = (params: FileScopeParams & { path: string; elevated?: boolean }) =>
  get<FileListResponse>(API.FILE_LIST, { ...params })

/**
 * 文本探测 + 内容 (intent=preview 只读 / intent=edit 准备编辑, 超限直接拒绝)。
 *
 * @param elevated 以 sudo/root 身份读取 — 解锁 600 root 这类登录账号读不了的文件
 */
export const previewFile = (
  params: FileScopeParams & { path: string; intent?: 'preview' | 'edit'; elevated?: boolean }
) => get<FilePreviewResponse>(API.FILE_PREVIEW, { ...params })

/**
 * 大日志末尾快照 (只读 + 手动刷新, PROPOSAL_FILE_TAIL §9)。
 * cursor 为二期增量跟进预留, 一期前端只展示不回传。
 */
export const tailFile = (
  params: FileScopeParams & { path: string; elevated?: boolean }
) => get<FileTailResponse>(API.FILE_TAIL, { ...params })

// ============== 下载 (一次性票据, 浏览器原生下载槽) ==============

/** 换一次性下载票据 (正常 header 鉴权; 目录会被后端拒绝) */
export const getDownloadTicket = (params: FileScopeParams & { path: string }) =>
  get<FileDownloadTicketResponse>(API.FILE_DOWNLOAD_TICKET, { ...params })

/**
 * 触发票据下载 — 用 {@link getDownloadTicket} 拿到票据后调用.
 * <p>
 * 故意用 {@code window.location.href} 顶层导航而不是 fetch/axios:
 * 浏览器原生下载自带进度/暂停/取消, 且后端已带 Content-Length;
 * 票据 60 秒单次使用, URL 泄露也无法二次下载 (SPEC §4.2.2).
 */
export function triggerTicketDownload(ticket: string): void {
  const base = import.meta.env.VITE_API_BASE_URL ?? ''
  window.location.href = `${base}${API.FILE_DOWNLOAD}?ticket=${encodeURIComponent(ticket)}`
}

// ============== 上传前同名预检 ==============

export interface UploadPrecheckItem {
  /** sanitize 后的文件名 (与上传落点同名) */
  name: string
  exists: boolean
  /** 同名项是目录 — SFTP 无法向已存在的目录写文件, 弹窗里必须禁用「覆盖」 */
  directory: boolean
  size: number | null
  /** UTC ISO */
  modifyTime: string | null
}

export interface UploadPrecheckResponse {
  /** canonical 后的目标目录 (与请求值可能不同: 软链 / .. 解析后) */
  targetDir: string
  items: UploadPrecheckItem[]
}

/** 预检超时 — 超过就放弃"提前提示", 降级为直接上传 */
export const PRECHECK_TIMEOUT_MS = 5000

/**
 * 上传前同名预检 — 只发文件名, 不发文件内容 (V13.3).
 * <p>
 * 目的: 让用户在浪费带宽之前就知道远端有没有同名, 从而决定覆盖 / 跳过 ——
 * 而不是把 1GB 传完才被告知"同名文件已存在".
 * <p>
 * 预检是<b>优化不是门槛</b>: 调用方拿到异常一律降级为直接上传
 * (后端 `POST /files/upload` 里那层 exists 预判仍然兜底). 所以这里给
 * {@link PRECHECK_TIMEOUT_MS} 硬超时, 而不是 upload 那个 `timeout: 0` —
 * 拿不到结论就赶紧放行, 不能让预检把上传卡住.
 */
export function precheckUpload(
  params: FileScopeParams & { targetDir: string },
  names: string[]
): Promise<UploadPrecheckResponse> {
  return post<UploadPrecheckResponse>(
    API.FILE_UPLOAD_PRECHECK,
    { ...params, names },
    { timeout: PRECHECK_TIMEOUT_MS }
  )
}

// ============== 上传 (multipart, onUploadProgress 真实进度) ==============

/**
 * 上传单个文件 (multipart/form-data; 上传并发限流 3 在调用方控制).
 *
 * @param onProgress 浏览器→后端那一段的真实进度 0-100 (后端→远端内网快, 文字提示即可)
 */
export function uploadFile(
  params: FileScopeParams & { targetDir: string; overwrite?: boolean },
  file: File,
  onProgress?: (percent: number) => void
): Promise<FileUploadResult> {
  const form = new FormData()
  form.append('hostId', params.hostId)
  form.append('accountId', params.accountId)
  form.append('scope', params.scope)
  if (params.scopeId) form.append('scopeId', params.scopeId)
  form.append('targetDir', params.targetDir)
  form.append('overwrite', String(params.overwrite ?? false))
  form.append('file', file)
  return post<FileUploadResult>(API.FILE_UPLOAD, form, {
    headers: { 'Content-Type': 'multipart/form-data' },
    // 客户端 timeout 必须关闭 (默认 30s): 上传是同步端点, 后端要把 body 流式转推
    // 到远端主机才返回, 大文件 + 慢链路时响应合法地需要几分钟 — 30s 会把成功
    // 的上传误杀成 network error。进度与失败兜底由 onUploadProgress / 服务端承担
    timeout: 0,
    onUploadProgress: (e) => {
      if (onProgress && e.total) onProgress(Math.round((e.loaded / e.total) * 100))
    }
  })
}

// ============== 编辑 / 变更 ==============

/** 保存编辑 (CAS: baselineMd5 不一致 → 30_118 冲突) */
export const saveFileContent = (req: FileSaveContentRequest) =>
  put<FileSaveContentResponse>(API.FILE_CONTENT, req)

/** 新建目录 */
export const mkdirFile = (
  params: FileScopeParams & { parent: string; name: string }
) => post<string>(API.FILE_MKDIR, { ...params })

/** 重命名 (不改层级, newName 不得含路径分隔符) */
export const renameFile = (
  params: FileScopeParams & { path: string; newName: string }
) => post<string>(API.FILE_RENAME, { ...params })

export interface FileCopyMoveRequest extends FileScopeParams {
  /** 源路径 (绝对; 文件或目录皆可) */
  path: string
  /** 目标所在目录 (绝对, 必须在当前入口允许范围内) */
  targetDir: string
  /** 目标名称 — 留空则沿用源文件的名称 */
  newName?: string
  /** 目标已存在时是否覆盖; 同名项是**目录**时后端一律拒绝 (与上传 V13.3 同规则) */
  overwrite?: boolean
}

/**
 * 复制 / 移动共用的请求超时 — **关闭 axios 默认的 30s**。
 * <p>
 * 这是同步端点: 后端要等远端 {@code cp} / {@code mv} 真正跑完才返回, 目录稍大就远超 30 秒。
 * 不关的话浏览器先报"请求超时", 而远端还在继续搬 —— 用户以为失败再点一次, 就变成两个 cp
 * 同时写同一棵目录树 (上传当初也是这个理由关掉超时, 见 {@link uploadFile})。
 * <p>
 * 那"会不会真的卡死"由后端兜底: 源目录条目数超阈值直接拒绝 (引导走终端), 远端命令本身也有
 * {@code copy-move-timeout} 上限。
 */
export const COPY_MOVE_TIMEOUT_MS = 0

function copyMove(url: string, req: FileCopyMoveRequest): Promise<string> {
  return post<string>(url, { ...req }, { timeout: COPY_MOVE_TIMEOUT_MS })
}

/** 复制到指定目录 — 返回最终落点的绝对路径 (可用于回显"已复制到 …") */
export const copyFile = (req: FileCopyMoveRequest) => copyMove(API.FILE_COPY, req)

/** 移动到指定目录 — 返回最终落点的绝对路径 */
export const moveFile = (req: FileCopyMoveRequest) => copyMove(API.FILE_MOVE, req)

/** 权限变更 (8 进制串 "644"/"0755"; chown 不支持) */
export const chmodFile = (
  params: FileScopeParams & { path: string; permissions: string }
) => post<string>(API.FILE_CHMOD, { ...params })

// ============== 删除 (两阶段) ==============

/** 递归删除预览清单 (只用于展示, 执行时后端重新遍历防 TOCTOU) */
export const previewFileDelete = (params: FileScopeParams & { path: string }) =>
  post<FileDeletePreviewResponse>(API.FILE_DELETE_PREVIEW, { ...params })

/** 执行删除 (confirm 必须为「删除」; body 走 DELETE 请求体 — 防绕过 UI 直接调 API) */
export function deleteFile(
  params: FileScopeParams & { path: string; confirm: string }
): Promise<FileDeleteResult> {
  return del<FileDeleteResult>(API.FILE_DELETE, { data: { ...params } })
}
