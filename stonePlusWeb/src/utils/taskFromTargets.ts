/**
 * 任务详情页「返回 xxx」来源映射 (提交异步任务跳转时带 query.from / fromId).
 *
 * 集中一处管理, 新增来源页只需补一行; 纯函数便于单测 (对齐 router/navigation.ts 惯例).
 *
 * 支持的 from 值:
 * <ul>
 *   <li>scheduled-tasks — 调度详情·执行历史; fromId = scheduled_task.id</li>
 *   <li>process / systemd — 服务详情页 (启停重启提交后跳来); fromId = 纳管 id</li>
 *   <li>process-list / systemd-list / account-list — 列表页行操作 (启停/校验等提交后跳来)</li>
 *   <li>account / host — 账号 / 主机详情页 (单实体操作提交后跳来); fromId = 实体 id</li>
 *   <li>op-collect / op-check / op-expire / op-reset-expiry — 运维作业页 (单/批/全提交后跳来)</li>
 *   <li>account-expiring — 临期账号页 (批量延期提交后跳来)</li>
 *   <li>account-service-refs — 服务引用账号页 (立即检测 / 改密 / 延期提交后跳来)</li>
 * </ul>
 * 其他值 / 无值 = 用户直接打开任务详情, 不显示返回按钮.
 */
export interface FromTarget {
  /** 返回按钮文案 (默认值; 来源登记了 labelOf 时被其覆盖) */
  label: string
  /**
   * 动态文案 (可选) — 回程目标依赖 fromId 时用.
   * topo 的回程可能是发布单元 / 服务集详情 / 集群详情 / 矩阵, 固定文案会指代不明
   * (用户已在某个「详情页」里, 按钮再写「返回详情页」等于没说去哪).
   */
  labelOf?: (fromId?: string) => string
  /** 返回目标路径 (fromId 仅业务实体来源需要) */
  path: (fromId?: string) => string
}

export const FROM_TARGETS: Readonly<Record<string, FromTarget>> = {
  'scheduled-tasks': { label: '返回调度详情', path: (id) => `/scheduled-tasks/${id ?? ''}` },
  process: { label: '返回服务详情', path: (id) => `/process/detail/${id ?? ''}` },
  systemd: { label: '返回服务详情', path: (id) => `/systemd/detail/${id ?? ''}` },
  'process-list': { label: '返回服务列表', path: () => '/process/list' },
  /** 服务批量操作提交后跳来 (批量模式提交 → 任务详情, 2026-10-27) */
  'process-batch': { label: '返回服务列表', path: () => '/process/list' },
  /** 服务台账详情页行操作/服务名跳转 (2026-11-09); fromId = 回程完整路径 (发布单元/集群详情/服务集详情) */
  topo: { label: '返回服务台账', labelOf: topoBackLabel, path: (id) => id || '/topo' },
  'systemd-list': { label: '返回 systemd 服务', path: () => '/systemd/list' },
  account: { label: '返回账号详情', path: (id) => `/account/detail/${id ?? ''}` },
  'account-list': { label: '返回账号列表', path: () => '/account/list' },
  host: { label: '返回主机详情', path: (id) => `/host/detail/${id ?? ''}` },
  'op-collect': { label: '返回采集作业', path: () => '/op/collect' },
  'op-check': { label: '返回校验作业', path: () => '/op/check' },
  'op-expire': { label: '返回过期查询', path: () => '/op/expire' },
  'op-reset-expiry': { label: '返回密码延期', path: () => '/op/reset-expiry' },
  'account-expiring': { label: '返回临期账号', path: () => '/account/expiring' },
  'account-service-refs': { label: '返回服务引用账号', path: () => '/account/service-refs' },
  /** SSH账号密码修改向导 (Step3 提交后跳任务详情; 路由已迁至运维作业组 /op/change-password) */
  'change-password': { label: '返回批量改密', path: () => '/op/change-password' },
  /** checkSsh 任务失败页的「对失败账号发起修改密码」入口 (E4) */
  'check-task': { label: '返回原校验任务', path: (id) => `/task/${id ?? ''}` }
}

/**
 * topo 回程路径 → 目标页名 (与台账路由一一对应); 识别不了回退「返回服务台账」.
 * 发布单元 = /topo/clusters/:cid/services/:sid (双 id), 注意先判它再判集群详情 (前缀重叠).
 */
function topoBackLabel(fromId?: string): string {
  if (fromId?.startsWith('/topo/clusters/') && fromId.includes('/services/')) return '返回发布单元'
  if (fromId?.startsWith('/topo/services/')) return '返回服务集详情'
  if (fromId?.startsWith('/topo/clusters/')) return '返回集群详情'
  return '返回服务台账'
}

/** 返回按钮文案; 来源登记了 labelOf 时按 fromId 动态取, 未登记来源回退 '返回' */
export function resolveFromLabel(from?: string, fromId?: string): string {
  const target = FROM_TARGETS[from ?? '']
  if (!target) return '返回'
  return target.labelOf ? target.labelOf(fromId) : target.label
}

/** 返回目标路径; 未登记来源返回 null (调用方回退 router.back) */
export function resolveFromPath(from: string | undefined, fromId: string | undefined): string | null {
  const target = from ? FROM_TARGETS[from] : undefined
  if (!target) return null
  return target.path(fromId)
}
