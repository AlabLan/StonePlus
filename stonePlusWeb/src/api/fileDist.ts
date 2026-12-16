import { get, post, del } from '@/utils/request'
import type { PageQuery, PageResult } from '@/types/api'
import { API } from '@/constants/api'
import type {
  FileDistExistPolicy,
  FileDistItemStatus,
  FileDistPreflightStatus,
  FileDistSrcLocation,
  FileDistSrcType,
  FileDistStage,
  FileDistTaskStatus
} from '@/constants/enums'

/**
 * 文件分发 API (SPEC_FILE_DISTRIBUTION §7) — /file-dist/* 全自立门户,
 * 不碰 /tasks/* (与通用 task 系统解耦).
 * <p>
 * 类型手写对齐后端 {@code FileDistTaskVO / FileDistRowVO} (file.ts 同款先例,
 * 跑 gen:api 后可切 schema 派生).
 */

export interface FileDistTaskVO {
  id: string
  status: FileDistTaskStatus
  /** 原始 Excel 文件名 (审计线索) */
  uploadFileName: string
  /** 用户可读任务名称 (选填; NULL 回退展示 uploadFileName) */
  taskName: string
  operator: string
  rowCount: number
  validCount: number
  invalidCount: number
  preflightStatus: FileDistPreflightStatus
  preflightAt: string
  successCount: number
  failedCount: number
  skippedCount: number
  cancelledCount: number
  /** 任务级失败原因 (终态 FAILED 时) */
  errorMessage: string
  startedAt: string
  finishedAt: string
  durationMs: number
  createTime: string
}

export interface FileDistRowVO {
  id: string
  rowNum: number
  srcLocation: FileDistSrcLocation
  srcType: FileDistSrcType
  /** LOCAL 源时 srcIp/srcUsername 为空 */
  srcIp: string
  srcUsername: string
  srcPath: string
  dstIp: string
  dstUsername: string
  dstPath: string
  /** 目录模式解包后的目录名 (选填, 默认同名) */
  dstName: string
  mkdirFlag: boolean
  existPolicy: FileDistExistPolicy
  preCommand: string
  postCommand: string
  status: FileDistItemStatus
  /** RUNNING 时的当前阶段 (进度语义); 终态时为最后到达阶段 */
  stage: FileDistStage
  /** 失败时停在哪个阶段 */
  failStage: FileDistStage
  errorCategory: string
  errorMessage: string
  srcMd5: string
  dstMd5: string
  srcFileSize: number
  bytesTransferred: number
  /** 预检发现目标同名文件存在 (黄色提示, 配合 existPolicy 判断); null = 未预检/探测异常 */
  dstExists: boolean
  /** 预检发现目标父目录是否存在 (三态展示第二维度); null = 未判定 */
  dstParentExists: boolean
  /** 备份后覆盖成功时: 备份文件完整路径 (恢复线索) */
  backupPath: string
  durationMs: number
}

/** 行详情 = 行 VO + 命令日志 JSON (体积大, 只在详情接口返回) */
export interface FileDistRowDetailVO extends FileDistRowVO {
  /** JSON 字符串 (DistCommandLog 格式), 空为 null */
  commandLog: string | null
}

export interface FileDistImportResultVO {
  taskId: string
  rowCount: number
  validCount: number
  invalidCount: number
}

export interface FileDistPreflightResultVO {
  passCount: number
  failCount: number
  /** 目标同名文件提示数 (不算失败) */
  noteCount: number
}

/** 下载 Excel 模板 (blob) — 必须走 axios 带 Authorization header (同账号/服务导入先例) */
export async function downloadFileDistTemplate(): Promise<Blob> {
  return get<Blob>(API.FILE_DIST_TEMPLATE, undefined, { responseType: 'blob' })
}

/** 上传 Excel 生成草稿 (opts.draftId 缺省 = 新建; 传入 = 覆盖该 DRAFT; taskName 选填用户可读名称) */
export function importFileDistExcel(
  file: File,
  opts: { draftId?: string; taskName?: string } = {}
): Promise<FileDistImportResultVO> {
  const form = new FormData()
  form.append('file', file)
  if (opts.taskName) {
    form.append('taskName', opts.taskName)
  }
  const url = opts.draftId
    ? `${API.FILE_DIST_IMPORT}?draftId=${encodeURIComponent(opts.draftId)}`
    : API.FILE_DIST_IMPORT
  return post<FileDistImportResultVO>(url, form, {
    headers: { 'Content-Type': 'multipart/form-data' }
  })
}

export const pageFileDistTasks = (query: PageQuery = {}, status?: string) =>
  get<PageResult<FileDistTaskVO>>(API.FILE_DIST_TASKS, { ...query, status })

export const getFileDistTask = (taskId: string) => get<FileDistTaskVO>(API.FILE_DIST_TASK_GET(taskId))

/** DRAFT 预检 (同步秒级, 结果标到行上 — 重拉 rows 可见) */
export const preflightFileDist = (taskId: string) =>
  post<FileDistPreflightResultVO>(API.FILE_DIST_PREFLIGHT(taskId))

/**
 * 行集列表 (分页 + status 过滤).
 * <p>单任务护栏 100 行, 前端把 size 抬到 200 一次拉全,
 * 状态 Tab / 文本搜索在纯前端做 (后端分页仅兜底).
 */
export const listFileDistRows = (taskId: string, status?: string) =>
  get<PageResult<FileDistRowVO>>(API.FILE_DIST_ROWS(taskId), { current: 1, size: 200, status })

/** 提交执行 (需已预检; 存在无效行时 confirmSkip=true) */
export const submitFileDist = (taskId: string, confirmSkip: boolean) =>
  post<void>(API.FILE_DIST_SUBMIT(taskId), { confirmSkip })

/** 行详情 (含命令日志 JSON) */
export const getFileDistRow = (taskId: string, itemId: string) =>
  get<FileDistRowDetailVO>(API.FILE_DIST_ROW_GET(taskId, itemId))

/**
 * 取消任务.
 *
 * @deprecated 前端 UI 已撤下取消入口 (2026-10-16): 取消是协作式软停 —— 排队行真取消,
 * 在途行靠传输循环的逐块自查点退出 (亚秒级), 但完全停顿的 socket 只能等 TCP 放弃,
 * "点了取消却还在跑"的观感会误导用户. 端点保留仅供运维兜底, UI 不再暴露.
 */
export const cancelFileDist = (taskId: string) => post<void>(API.FILE_DIST_CANCEL(taskId))

export const deleteFileDistTask = (taskId: string) => del<void>(API.FILE_DIST_DELETE(taskId))
