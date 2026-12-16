import type { TagProps } from 'element-plus'

/** Element Plus Tag type 联合 */
type TagType = NonNullable<TagProps['type']>

/** 通用枚举展示元数据: 中文 label + Tag 颜色 */
interface EnumMeta {
  label: string
  tagType: TagType
}

// =====================================================================
// Host
// =====================================================================

export const HOST_STATUS = {
  UNVERIFIED: 'UNVERIFIED',
  VERIFIED: 'VERIFIED',
  DISABLED: 'DISABLED',
  FAILED: 'FAILED'
} as const
export type HostStatus = (typeof HOST_STATUS)[keyof typeof HOST_STATUS]
export const HOST_STATUS_META: Record<HostStatus, EnumMeta> = {
  UNVERIFIED: { label: '待验证', tagType: 'info' },
  VERIFIED: { label: '已验证', tagType: 'success' },
  DISABLED: { label: '已禁用', tagType: 'warning' },
  FAILED: { label: '采集失败', tagType: 'danger' }
}

export const CREATED_SOURCE = {
  MANUAL: 'MANUAL',
  IMPORT: 'IMPORT',
  DISCOVERY: 'DISCOVERY'
} as const
export type CreatedSource = (typeof CREATED_SOURCE)[keyof typeof CREATED_SOURCE]
export const CREATED_SOURCE_META: Record<CreatedSource, EnumMeta> = {
  MANUAL: { label: '手动创建', tagType: 'info' },
  IMPORT: { label: '导入创建', tagType: 'success' },
  DISCOVERY: { label: '自动发现', tagType: 'primary' }
}

/**
 * 主机采集维度的分桶档位项。
 *
 * `key` 必须与后端 `HostMapper` 里 `CASE WHEN ... THEN '<key>'` 的**字面量逐字一致**
 * (后端 key 全部是 ASCII, 中文标签只存在于前端); 不一致不会报任何错, 只会静默少一档。
 */
export interface HostBucketOption {
  key: string
  label: string
}

/**
 * 未采集档的 label —— 三组桶共用。
 *
 * 未采集主机 (status=FAILED) 的采集列全为 NULL, 后端在 SQL 层 `IFNULL(col,'UNKNOWN')` 归一,
 * 所以它是**一档真实数据**, 不是"缺组"; 少了它分母就对不上 total。
 */
export const HOST_BUCKET_UNKNOWN_LABEL = '未采集'

/**
 * CPU 逻辑核数档位 —— **顺序即语义**: 数组顺序 = 渲染顺序 = 规格由小到大。
 * <p>
 * 边界照生产实测值域 (16~128 核, 最小 16 核) 取, **不是**"常见云主机规格"的 1/2/4/8/16
 * —— 那样会让绝大多数主机挤进最后一档, 整张图失效。
 */
export const CPU_CORE_BUCKETS: HostBucketOption[] = [
  { key: 'LE16', label: '≤16 核' },
  { key: '17_32', label: '17-32 核' },
  { key: '33_48', label: '33-48 核' },
  { key: '49_72', label: '49-72 核' },
  { key: 'GT72', label: '>72 核' },
  { key: 'UNKNOWN', label: HOST_BUCKET_UNKNOWN_LABEL }
]

/**
 * 内存容量档位 (后端单位为 MB) —— 顺序即语义。
 * <p>
 * 边界**刻意取在两个标称规格之间的空隙**, 不取标称值本身: 采集命令 `free -m` 的 MemTotal
 * 是内核可用内存, 实测恒为标称值的 97.6%~98.2% (64G 报 64265MB) —— 边界若写成 65536,
 * 64G 机器会被错分进下一档。
 */
export const MEMORY_BUCKETS: HostBucketOption[] = [
  { key: 'LT100G', label: '<100G' },
  { key: '100_200G', label: '100-200G' },
  { key: '200_320G', label: '200-320G' },
  { key: '320_450G', label: '320-450G' },
  { key: 'GT450G', label: '>450G' },
  { key: 'UNKNOWN', label: HOST_BUCKET_UNKNOWN_LABEL }
]

/**
 * 磁盘总容量档位 (后端单位为 GB) —— 顺序即语义。
 * <p>
 * 边界取法同内存, 且坑更明显: 磁盘"标称 TB"是 10^12 字节, 折成 GiB 只有标称的约 93%
 * (实测 8TB 盘只有 7450~7600 GiB), 所以 1T 档边界取 10240 而非 8192。
 * <p>
 * ⚠️ 该值是**容量规格总和**, 不含使用率 —— 本图答"机器多大的盘", 不答"哪台快满了"。
 */
export const DISK_BUCKETS: HostBucketOption[] = [
  { key: 'LT1T', label: '<1T' },
  { key: '1_10T', label: '1-10T' },
  { key: '10_32T', label: '10-32T' },
  { key: '32_64T', label: '32-64T' },
  { key: 'GT64T', label: '>64T' },
  { key: 'UNKNOWN', label: HOST_BUCKET_UNKNOWN_LABEL }
]

// =====================================================================
// Account
// =====================================================================

export const ACCOUNT_TYPE = {
  ROOT: 'ROOT',
  SUDO_NOPASS: 'SUDO_NOPASS',
  SUDO_PASS: 'SUDO_PASS',
  NORMAL: 'NORMAL'
} as const
export type AccountType = (typeof ACCOUNT_TYPE)[keyof typeof ACCOUNT_TYPE]
export const ACCOUNT_TYPE_META: Record<AccountType, EnumMeta> = {
  ROOT: { label: 'Root', tagType: 'danger' },
  SUDO_NOPASS: { label: 'Sudo 无密', tagType: 'warning' },
  SUDO_PASS: { label: 'Sudo 需密', tagType: 'primary' },
  NORMAL: { label: '普通', tagType: 'info' }
}

/**
 * 账号是否具备提权 (sudo/root) 能力 — 与后端 `FileScope#sudoCapable` / systemd 30_093 同口径:
 * 只看账号类型, 不做运行时探测。
 *
 * 前端用它置灰高权限入口; **它不是门槛** —— 后端每次请求都会独立复核 (NORMAL 一律 30_125),
 * 类型登记错了时由真实 sudo 报错兜底 (30_126 / 30_127)。
 */
export function canElevate(type?: AccountType | null): boolean {
  return !!type && type !== ACCOUNT_TYPE.NORMAL
}

export const CHECK_RESULT = {
  SUCCESS: 'SUCCESS',
  FAILED: 'FAILED'
} as const
export type CheckResult = (typeof CHECK_RESULT)[keyof typeof CHECK_RESULT]
export const CHECK_RESULT_META: Record<CheckResult, EnumMeta> = {
  SUCCESS: { label: '成功', tagType: 'success' },
  FAILED: { label: '失败', tagType: 'danger' }
}

export const CHECK_TYPE = {
  LOGIN_CHECK: 'LOGIN_CHECK',
  EXPIRE_QUERY: 'EXPIRE_QUERY',
  RESET_EXPIRE: 'RESET_EXPIRE'
} as const
export type CheckType = (typeof CHECK_TYPE)[keyof typeof CHECK_TYPE]
export const CHECK_TYPE_META: Record<CheckType, EnumMeta> = {
  LOGIN_CHECK: { label: 'SSH账号登录校验', tagType: 'primary' },
  EXPIRE_QUERY: { label: '过期时间查询', tagType: 'info' },
  RESET_EXPIRE: { label: 'SSH账号密码延期', tagType: 'warning' }
}

/**
 * SSH 检测失败分类 (后端 FailureCategory 字符串镜像).
 * <p>
 * 7 个分类 + UNKNOWN 兜底; SUCCESS 行的 category 始终为 null (Jackson non_null 隐藏).
 * 详见 {@code ssh/core/FailureCategory.java}.
 * <p>
 * 字段顺序: 与后端 {@code CheckStatsVO} 字段顺序保持一一对应 (按业务严重度: danger → warning → info).
 * 运维横向柱状从上到下显示"最严重的在最上面".
 */
export const FAILURE_CATEGORY = {
  AUTH_FAIL: 'AUTH_FAIL',
  NETWORK_ERROR: 'NETWORK_ERROR',
  TOO_MANY_AUTH_FAILURES: 'TOO_MANY_AUTH_FAILURES',
  PASSWORD_EXPIRED: 'PASSWORD_EXPIRED',
  CONNECT_TIMEOUT: 'CONNECT_TIMEOUT',
  COMMAND_TIMEOUT: 'COMMAND_TIMEOUT',
  NO_PRIVILEGED_ACCOUNT: 'NO_PRIVILEGED_ACCOUNT',
  COMMAND_FAILED: 'COMMAND_FAILED',
  NOT_EXECUTED: 'NOT_EXECUTED',
  STATE_UNKNOWN: 'STATE_UNKNOWN',
  UNKNOWN: 'UNKNOWN'
} as const
export type FailureCategory = (typeof FAILURE_CATEGORY)[keyof typeof FAILURE_CATEGORY]
export const FAILURE_CATEGORY_META: Record<FailureCategory, EnumMeta> = {
  AUTH_FAIL: { label: '密码错误', tagType: 'danger' },
  NETWORK_ERROR: { label: '网络错误', tagType: 'danger' },
  TOO_MANY_AUTH_FAILURES: { label: '尝试过多被拒', tagType: 'danger' },
  PASSWORD_EXPIRED: { label: '密码过期', tagType: 'warning' },
  CONNECT_TIMEOUT: { label: '连接超时', tagType: 'warning' },
  COMMAND_TIMEOUT: { label: '命令超时', tagType: 'warning' },
  NO_PRIVILEGED_ACCOUNT: { label: '无特权账号', tagType: 'warning' },
  COMMAND_FAILED: { label: '命令执行失败', tagType: 'danger' },
  NOT_EXECUTED: { label: '未执行', tagType: 'info' },
  /**
   * 矛盾态 (仅改密产生): 命令报成功但 /etc/shadow 指纹未变化 —— 既不能判成功 (密码可能还是旧的),
   * 也不能判普通失败 (重试前得先确认现状). 用户要做的动作是「人工核实」, 所以文案必须说清.
   */
  STATE_UNKNOWN: { label: '结果未知, 需人工核实', tagType: 'warning' },
  UNKNOWN: { label: '未知失败', tagType: 'info' }
}
/**
 * FAILURE_CATEGORY 的展示顺序 (与后端 VO 字段顺序对齐).
 * 用于横向柱状图按"danger → warning → info"从上到下排列, 运维一眼看到最严重的在最上面.
 */
export const FAILURE_CATEGORY_ORDER: readonly FailureCategory[] = [
  FAILURE_CATEGORY.AUTH_FAIL,
  FAILURE_CATEGORY.NETWORK_ERROR,
  FAILURE_CATEGORY.TOO_MANY_AUTH_FAILURES,
  FAILURE_CATEGORY.PASSWORD_EXPIRED,
  FAILURE_CATEGORY.CONNECT_TIMEOUT,
  FAILURE_CATEGORY.COMMAND_TIMEOUT,
  FAILURE_CATEGORY.NO_PRIVILEGED_ACCOUNT,
  FAILURE_CATEGORY.COMMAND_FAILED,
  FAILURE_CATEGORY.NOT_EXECUTED,
  FAILURE_CATEGORY.STATE_UNKNOWN,
  FAILURE_CATEGORY.UNKNOWN
] as const

// =====================================================================
// Task
// =====================================================================

export const TASK_STATUS = {
  PENDING: 'PENDING',
  RUNNING: 'RUNNING',
  SUCCESS: 'SUCCESS',
  PARTIAL: 'PARTIAL',
  FAILED: 'FAILED',
  CANCELLED: 'CANCELLED',
  SKIPPED: 'SKIPPED'
} as const
export type TaskStatus = (typeof TASK_STATUS)[keyof typeof TASK_STATUS]
export const TASK_STATUS_META: Record<TaskStatus, EnumMeta> = {
  PENDING: { label: '等待中', tagType: 'info' },
  RUNNING: { label: '执行中', tagType: 'primary' },
  SUCCESS: { label: '成功', tagType: 'success' },
  PARTIAL: { label: '部分成功', tagType: 'warning' },
  FAILED: { label: '失败', tagType: 'danger' },
  CANCELLED: { label: '已取消', tagType: 'info' },
  SKIPPED: { label: '已跳过', tagType: 'info' }
}
/** 任务结束态 — 用于停止轮询 */
export const TASK_TERMINAL_STATUSES: ReadonlySet<TaskStatus> = new Set([
  TASK_STATUS.SUCCESS,
  TASK_STATUS.PARTIAL,
  TASK_STATUS.FAILED,
  TASK_STATUS.CANCELLED
])

export const TASK_TRIGGER_TYPE = {
  MANUAL: 'MANUAL',
  EVENT: 'EVENT',
  SCHEDULED: 'SCHEDULED'
} as const
export type TaskTriggerType = (typeof TASK_TRIGGER_TYPE)[keyof typeof TASK_TRIGGER_TYPE]
export const TASK_TRIGGER_TYPE_META: Record<TaskTriggerType, EnumMeta> = {
  MANUAL: { label: '手动', tagType: 'primary' },
  EVENT: { label: '事件', tagType: 'warning' },
  SCHEDULED: { label: '定时', tagType: 'info' }
}

export const TASK_TRIGGER_REASON = {
  MANUAL_CHECK_SSH: 'MANUAL_CHECK_SSH',
  MANUAL_GET_EXPIRE_TIME: 'MANUAL_GET_EXPIRE_TIME',
  MANUAL_COLLECT_HOST_INFO: 'MANUAL_COLLECT_HOST_INFO',
  MANUAL_RESET_EXPIRY: 'MANUAL_RESET_EXPIRY',
  /** 主机侧改密 (SPEC_CHANGE_PASSWORD D14). 与 PASSWORD_CHANGE_AUTO 严格区分: 后者是库内密码变更后的自动重查 */
  MANUAL_HOST_CHANGE_PASSWORD: 'MANUAL_HOST_CHANGE_PASSWORD',
  /** 进程启停重启 (大写字面量, 兼容生产历史数据) */
  MANUAL_PROCESS_OP: 'MANUAL_PROCESS_OP',
  /** systemd 启停重启 (同风格大写) */
  MANUAL_SYSTEMD_OP: 'MANUAL_SYSTEMD_OP',
  ACCOUNT_CREATED_AUTO: 'ACCOUNT_CREATED_AUTO',
  PASSWORD_CHANGE_AUTO: 'PASSWORD_CHANGE_AUTO',
  IMPORT_AUTO_CHECK_SSH: 'IMPORT_AUTO_CHECK_SSH',
  IMPORT_AUTO_GET_EXPIRE_TIME: 'IMPORT_AUTO_GET_EXPIRE_TIME',
  IMPORT_AUTO_COLLECT: 'IMPORT_AUTO_COLLECT',
  /** 用户自定义定时调度触发 (op 维度看 task.op_name, 本值不按 op 拆分) */
  SCHEDULED_CRON: 'SCHEDULED_CRON'
} as const
export type TaskTriggerReason = (typeof TASK_TRIGGER_REASON)[keyof typeof TASK_TRIGGER_REASON]
/** 触发原因展示文案: "类型·操作" 格式, 方便审计页阅读 */
export const TASK_TRIGGER_REASON_META: Record<TaskTriggerReason, EnumMeta & { verb: string }> = {
  MANUAL_CHECK_SSH: { label: '手动·SSH账号校验', verb: '手动', tagType: 'primary' },
  MANUAL_GET_EXPIRE_TIME: { label: '手动·SSH账号过期查询', verb: '手动', tagType: 'primary' },
  MANUAL_COLLECT_HOST_INFO: { label: '手动·主机信息采集', verb: '手动', tagType: 'primary' },
  MANUAL_RESET_EXPIRY: { label: '手动·SSH账号密码延期', verb: '手动', tagType: 'primary' },
  MANUAL_HOST_CHANGE_PASSWORD: { label: '手动·SSH账号密码修改', verb: '手动', tagType: 'primary' },
  MANUAL_PROCESS_OP: { label: '手动·服务启停重启', verb: '手动', tagType: 'primary' },
  MANUAL_SYSTEMD_OP: { label: '手动·systemd 服务启停重启', verb: '手动', tagType: 'primary' },
  ACCOUNT_CREATED_AUTO: { label: '自动·账号创建', verb: '自动', tagType: 'warning' },
  PASSWORD_CHANGE_AUTO: { label: '自动·密码变更', verb: '自动', tagType: 'warning' },
  IMPORT_AUTO_CHECK_SSH: { label: '导入·SSH账号校验', verb: '导入', tagType: 'success' },
  IMPORT_AUTO_GET_EXPIRE_TIME: { label: '导入·SSH账号过期查询', verb: '导入', tagType: 'success' },
  IMPORT_AUTO_COLLECT: { label: '导入·主机信息采集', verb: '导入', tagType: 'success' },
  SCHEDULED_CRON: { label: '定时·自定义调度', verb: '定时', tagType: 'info' }
}

// =====================================================================
// Import
// =====================================================================

export const IMPORT_TASK_STATUS = {
  PENDING: 'PENDING',
  PROCESSING: 'PROCESSING',
  SUCCESS: 'SUCCESS',
  FAILED: 'FAILED',
  PARTIAL: 'PARTIAL'
} as const
export type ImportTaskStatus = (typeof IMPORT_TASK_STATUS)[keyof typeof IMPORT_TASK_STATUS]
export const IMPORT_TASK_STATUS_META: Record<ImportTaskStatus, EnumMeta> = {
  PENDING: { label: '等待中', tagType: 'info' },
  PROCESSING: { label: '处理中', tagType: 'primary' },
  SUCCESS: { label: '全部成功', tagType: 'success' },
  FAILED: { label: '全部失败', tagType: 'danger' },
  PARTIAL: { label: '部分成功', tagType: 'warning' }
}

export const IMPORT_ROW_STATUS = {
  SUCCESS: 'SUCCESS',
  OVERWRITTEN: 'OVERWRITTEN',
  SKIPPED: 'SKIPPED',
  FAILED: 'FAILED'
} as const
export type ImportRowStatus = (typeof IMPORT_ROW_STATUS)[keyof typeof IMPORT_ROW_STATUS]
export const IMPORT_ROW_STATUS_META: Record<ImportRowStatus, EnumMeta> = {
  SUCCESS: { label: '新增成功', tagType: 'success' },
  OVERWRITTEN: { label: '覆盖成功', tagType: 'primary' },
  SKIPPED: { label: '跳过', tagType: 'info' },
  FAILED: { label: '失败', tagType: 'danger' }
}

// =====================================================================
// 文件分发 (SPEC_FILE_DISTRIBUTION, 后端 distribution/ 包枚举镜像)
// =====================================================================

export const FILE_DIST_TASK_STATUS = {
  DRAFT: 'DRAFT',
  PENDING: 'PENDING',
  RUNNING: 'RUNNING',
  SUCCESS: 'SUCCESS',
  PARTIAL: 'PARTIAL',
  FAILED: 'FAILED',
  CANCELLED: 'CANCELLED'
} as const
export type FileDistTaskStatus = (typeof FILE_DIST_TASK_STATUS)[keyof typeof FILE_DIST_TASK_STATUS]
export const FILE_DIST_TASK_STATUS_META: Record<FileDistTaskStatus, EnumMeta> = {
  DRAFT: { label: '草稿', tagType: 'info' },
  PENDING: { label: '排队中', tagType: 'info' },
  RUNNING: { label: '执行中', tagType: 'primary' },
  // 任务终态统计口径 = 参与执行的行 (无效行未执行, 策略跳过行按配置未传输) —
  // "全部成功"会被误读为 100 行都分发了, 故限定"有效行" (deriveFinalStatus: failed==0 → SUCCESS)
  SUCCESS: { label: '有效行全部成功', tagType: 'success' },
  PARTIAL: { label: '部分成功', tagType: 'warning' },
  FAILED: { label: '有效行全部失败', tagType: 'danger' },
  CANCELLED: { label: '已取消', tagType: 'info' }
}
/** 任务终态 (终态: 不可取消 / 不可覆盖重传 / 仅可删除) — 与后端 isTerminal() 对齐 */
export const FILE_DIST_TASK_TERMINAL_STATUSES: ReadonlySet<FileDistTaskStatus> = new Set([
  'SUCCESS',
  'PARTIAL',
  'FAILED',
  'CANCELLED'
])

export const FILE_DIST_ITEM_STATUS = {
  INVALID: 'INVALID',
  PENDING: 'PENDING',
  RUNNING: 'RUNNING',
  SUCCESS: 'SUCCESS',
  SKIPPED: 'SKIPPED',
  FAILED: 'FAILED',
  CANCELLED: 'CANCELLED'
} as const
export type FileDistItemStatus = (typeof FILE_DIST_ITEM_STATUS)[keyof typeof FILE_DIST_ITEM_STATUS]
export const FILE_DIST_ITEM_STATUS_META: Record<FileDistItemStatus, EnumMeta> = {
  INVALID: { label: '无效', tagType: 'danger' },
  PENDING: { label: '待执行', tagType: 'info' },
  RUNNING: { label: '执行中', tagType: 'primary' },
  SUCCESS: { label: '成功', tagType: 'success' },
  SKIPPED: { label: '已跳过', tagType: 'info' },
  FAILED: { label: '失败', tagType: 'danger' },
  CANCELLED: { label: '已取消', tagType: 'info' }
}

export const FILE_DIST_PREFLIGHT_STATUS = {
  NONE: 'NONE',
  PASSED: 'PASSED',
  FAILED: 'FAILED'
} as const
export type FileDistPreflightStatus =
  (typeof FILE_DIST_PREFLIGHT_STATUS)[keyof typeof FILE_DIST_PREFLIGHT_STATUS]
export const FILE_DIST_PREFLIGHT_STATUS_META: Record<FileDistPreflightStatus, EnumMeta> = {
  NONE: { label: '未预检', tagType: 'info' },
  PASSED: { label: '预检通过', tagType: 'success' },
  FAILED: { label: '预检有失败', tagType: 'warning' }
}

export const FILE_DIST_SRC_LOCATION = {
  REMOTE: 'REMOTE',
  LOCAL: 'LOCAL'
} as const
export type FileDistSrcLocation =
  (typeof FILE_DIST_SRC_LOCATION)[keyof typeof FILE_DIST_SRC_LOCATION]
export const FILE_DIST_SRC_LOCATION_META: Record<FileDistSrcLocation, EnumMeta> = {
  REMOTE: { label: '远端主机', tagType: 'info' },
  LOCAL: { label: '平台本机', tagType: 'warning' }
}

export const FILE_DIST_SRC_TYPE = {
  FILE: 'FILE',
  DIR: 'DIR'
} as const
export type FileDistSrcType = (typeof FILE_DIST_SRC_TYPE)[keyof typeof FILE_DIST_SRC_TYPE]
export const FILE_DIST_SRC_TYPE_META: Record<FileDistSrcType, EnumMeta> = {
  FILE: { label: '文件', tagType: 'info' },
  DIR: { label: '目录', tagType: 'primary' }
}

export const FILE_DIST_EXIST_POLICY = {
  SKIP: 'SKIP',
  OVERWRITE: 'OVERWRITE',
  BACKUP_OVERWRITE: 'BACKUP_OVERWRITE'
} as const
export type FileDistExistPolicy =
  (typeof FILE_DIST_EXIST_POLICY)[keyof typeof FILE_DIST_EXIST_POLICY]
export const FILE_DIST_EXIST_POLICY_META: Record<FileDistExistPolicy, EnumMeta> = {
  SKIP: { label: '跳过', tagType: 'info' },
  OVERWRITE: { label: '覆盖', tagType: 'warning' },
  BACKUP_OVERWRITE: { label: '备份后覆盖', tagType: 'warning' }
}

/** 行执行阶段 (RUNNING 时展示当前阶段; fail_stage 复用同一值集) */
export const FILE_DIST_STAGE = {
  PARSE: 'PARSE',
  PRECHECK: 'PRECHECK',
  RECHECK: 'RECHECK',
  PACK: 'PACK',
  SOURCE_MD5: 'SOURCE_MD5',
  SKIP_CHECK: 'SKIP_CHECK',
  MKDIR: 'MKDIR',
  PRE_SHELL: 'PRE_SHELL',
  TRANSFER: 'TRANSFER',
  VERIFY: 'VERIFY',
  BACKUP: 'BACKUP',
  MOVE: 'MOVE',
  UNPACK: 'UNPACK',
  POST_SHELL: 'POST_SHELL'
} as const
export type FileDistStage = (typeof FILE_DIST_STAGE)[keyof typeof FILE_DIST_STAGE]
export const FILE_DIST_STAGE_META: Record<FileDistStage, string> = {
  PARSE: '静态校验',
  PRECHECK: '预检',
  RECHECK: '复核中',
  PACK: '打包源目录',
  SOURCE_MD5: '校验源文件',
  SKIP_CHECK: '检查目标同名',
  MKDIR: '创建目标目录',
  PRE_SHELL: '执行传输前命令',
  TRANSFER: '传输中',
  VERIFY: '校验中',
  BACKUP: '备份目标文件',
  MOVE: '落位中',
  UNPACK: '解包中',
  POST_SHELL: '执行传输后命令'
}

// =====================================================================
// User
// =====================================================================

/**
 * 用户状态机 (后端 {@code UserStatus} 镜像).
 * <p>注册默认 PENDING_APPROVAL (零角色绑定); admin 审批后转 ACTIVE; LOCKED 替代物理删除.
 * <p>角色体系 v3 (SPEC_PERMISSION_SYSTEM §0.2 V3/V4): GUEST/USER/POWER_USER 已退役,
 * user.role 列已删除 — 角色展示元数据见 {@code constants/roles.ts} (预设角色镜像),
 * 绑定真相源 = casbin g 行 (roles: string[]).
 */
export const USER_STATUS = {
  PENDING_APPROVAL: 'PENDING_APPROVAL',
  ACTIVE: 'ACTIVE',
  LOCKED: 'LOCKED'
} as const
export type UserStatus = (typeof USER_STATUS)[keyof typeof USER_STATUS]
export const USER_STATUS_META: Record<UserStatus, EnumMeta> = {
  PENDING_APPROVAL: { label: '待审核', tagType: 'warning' },
  ACTIVE: { label: '正常', tagType: 'success' },
  LOCKED: { label: '已锁定', tagType: 'danger' }
}

/**
 * 登录失败原因 (后端 {@code LoginFailureReason} 镜像).
 * <p>仅 {@code success=false} 行填, 写入 {@code user_login_log.failure_reason}.
 */
export const LOGIN_FAILURE_REASON = {
  USER_NOT_FOUND: 'USER_NOT_FOUND',
  PASSWORD_INCORRECT: 'PASSWORD_INCORRECT',
  USER_LOCKED: 'USER_LOCKED'
} as const
export type LoginFailureReason = (typeof LOGIN_FAILURE_REASON)[keyof typeof LOGIN_FAILURE_REASON]
export const LOGIN_FAILURE_REASON_META: Record<LoginFailureReason, EnumMeta> = {
  USER_NOT_FOUND: { label: '用户不存在', tagType: 'info' },
  PASSWORD_INCORRECT: { label: '密码错误', tagType: 'warning' },
  USER_LOCKED: { label: '账号已锁定', tagType: 'danger' }
}

/**
 * 登出原因 (后端 {@code LogoutReason} 镜像).
 * <p>写入 {@code user_session.logout_reason}; 区分用户主动 / 管理员强制 / 改密踢 session / 改 profile 踢 session / admin 重置密码踢 session.
 */
export const LOGOUT_REASON = {
  USER_LOGOUT: 'USER_LOGOUT',
  ADMIN_FORCE: 'ADMIN_FORCE',
  PASSWORD_CHANGED: 'PASSWORD_CHANGED',
  PROFILE_CHANGED: 'PROFILE_CHANGED',
  ADMIN_PASSWORD_RESET: 'ADMIN_PASSWORD_RESET'
} as const
export type LogoutReason = (typeof LOGOUT_REASON)[keyof typeof LOGOUT_REASON]
export const LOGOUT_REASON_META: Record<LogoutReason, EnumMeta> = {
  USER_LOGOUT: { label: '用户主动登出', tagType: 'info' },
  ADMIN_FORCE: { label: '管理员强制下线', tagType: 'danger' },
  PASSWORD_CHANGED: { label: '密码已修改', tagType: 'warning' },
  PROFILE_CHANGED: { label: '个人资料已修改', tagType: 'warning' },
  ADMIN_PASSWORD_RESET: { label: '管理员重置密码', tagType: 'warning' }
}

// =====================================================================
// 进程纳管 (SPEC_PROCESS_MANAGEMENT)
// =====================================================================

/** 6 业务态 — 详情页按钮可用性纯靠 businessState 判断, 不看 lastMatchCount */
export const PROCESS_BUSINESS_STATE = {
  DRAFT: 'DRAFT',
  READY: 'READY',
  ACTIVE: 'ACTIVE',
  UNTRACKED: 'UNTRACKED',
  STOPPED: 'STOPPED',
  FAILED: 'FAILED'
} as const
export type ProcessBusinessState = (typeof PROCESS_BUSINESS_STATE)[keyof typeof PROCESS_BUSINESS_STATE]
export const PROCESS_BUSINESS_STATE_META: Record<ProcessBusinessState, EnumMeta> = {
  DRAFT: { label: '草稿', tagType: 'info' },
  READY: { label: '待绑定', tagType: 'warning' },
  ACTIVE: { label: '运行中', tagType: 'success' },
  UNTRACKED: { label: '追踪丢失', tagType: 'danger' },
  STOPPED: { label: '已停止', tagType: 'info' },
  FAILED: { label: '失败', tagType: 'danger' }
}

/** 创建入口 — 仅记录用户创建时选的入口, 不影响状态机 */
export const PROCESS_ENTRY_MODE = {
  RUNNING: 'RUNNING',
  PENDING: 'PENDING'
} as const
export type ProcessEntryMode = (typeof PROCESS_ENTRY_MODE)[keyof typeof PROCESS_ENTRY_MODE]
export const PROCESS_ENTRY_MODE_META: Record<ProcessEntryMode, EnumMeta> = {
  RUNNING: { label: '纳管已运行', tagType: 'primary' },
  PENDING: { label: '纳管后启动', tagType: 'warning' }
}

/** last_change_code 17 种 (SPEC §2.3) — 详情页"变更原因"展示 */
export const LAST_CHANGE_CODE = {
  START_MATCH_ACTIVE: 'START_MATCH_ACTIVE',
  START_PRE_MATCH_READY: 'START_PRE_MATCH_READY',
  START_MATCH_MULTI: 'START_MATCH_MULTI',
  START_NO_MATCH_TIMEOUT: 'START_NO_MATCH_TIMEOUT',
  START_EXEC_FAILED: 'START_EXEC_FAILED',
  START_MATCH_READY: 'START_MATCH_READY',
  BIND_FIRST: 'BIND_FIRST',
  BIND_REBIND: 'BIND_REBIND',
  STOPPED_BY_USER: 'STOPPED_BY_USER',
  STOPPED_FORCE: 'STOPPED_FORCE',
  STOP_ALREADY_DEAD: 'STOP_ALREADY_DEAD',
  STOP_TIMEOUT: 'STOP_TIMEOUT',
  STOP_EXEC_FAILED: 'STOP_EXEC_FAILED',
  STOP_VERIFY_FAILED: 'STOP_VERIFY_FAILED',
  PROCESS_DIED: 'PROCESS_DIED',
  PROCESS_DRIFT_MULTI: 'PROCESS_DRIFT_MULTI',
  BIND_REBIND_DRIFT: 'BIND_REBIND_DRIFT'
} as const
export type LastChangeCode = (typeof LAST_CHANGE_CODE)[keyof typeof LAST_CHANGE_CODE]
export const LAST_CHANGE_CODE_META: Record<LastChangeCode, EnumMeta> = {
  START_MATCH_ACTIVE: { label: '启动成功, 已自动绑定', tagType: 'success' },
  START_PRE_MATCH_READY: { label: '启动前已发现进程在运行', tagType: 'warning' },
  START_MATCH_MULTI: { label: '启动时多候选', tagType: 'warning' },
  START_NO_MATCH_TIMEOUT: { label: '启动未发现进程', tagType: 'danger' },
  START_EXEC_FAILED: { label: '启动命令失败', tagType: 'danger' },
  START_MATCH_READY: { label: '启动后候选=1 (旧)', tagType: 'info' },
  BIND_FIRST: { label: '首次绑定 PID', tagType: 'success' },
  BIND_REBIND: { label: '重新绑定 PID', tagType: 'success' },
  STOPPED_BY_USER: { label: '优雅停止', tagType: 'info' },
  STOPPED_FORCE: { label: '强制停止', tagType: 'warning' },
  STOP_ALREADY_DEAD: { label: '停止时进程已死', tagType: 'info' },
  STOP_TIMEOUT: { label: '停止超时', tagType: 'danger' },
  STOP_EXEC_FAILED: { label: '停止命令失败', tagType: 'danger' },
  STOP_VERIFY_FAILED: { label: '停止后进程仍存活', tagType: 'danger' },
  PROCESS_DIED: { label: '进程意外退出', tagType: 'danger' },
  PROCESS_DRIFT_MULTI: { label: '进程重启后多候选', tagType: 'warning' },
  BIND_REBIND_DRIFT: { label: '探活漂移自动重绑', tagType: 'success' }
}

// =====================================================================
// systemd 服务纳管 (V10, 与进程纳管平行 — 权威真相源, 无特征匹配/绑定)
// =====================================================================

/** 7 业务态 (后端 SystemdServiceState 镜像) — 按钮可用性按 actionable() 语义:
 * UNKNOWN/UNTRACKED/AUTO_RESTARTING 仅可探活; 其余四态可启停重启
 * (TRANSIENT 细粒度由 op 各自开关决定; AUTO_RESTARTING 是异常态 — 服务反复崩溃被
 * systemd 不停拉起, 启停重启均无法打断循环, 需人工查日志修复). */
export const SYSTEMD_SERVICE_STATE = {
  UNKNOWN: 'UNKNOWN',
  RUNNING: 'RUNNING',
  STOPPED: 'STOPPED',
  FAILED: 'FAILED',
  TRANSIENT: 'TRANSIENT',
  AUTO_RESTARTING: 'AUTO_RESTARTING',
  UNTRACKED: 'UNTRACKED'
} as const
export type SystemdServiceState = (typeof SYSTEMD_SERVICE_STATE)[keyof typeof SYSTEMD_SERVICE_STATE]
export const SYSTEMD_SERVICE_STATE_META: Record<SystemdServiceState, EnumMeta> = {
  UNKNOWN: { label: '未探测', tagType: 'info' },
  RUNNING: { label: '运行中', tagType: 'success' },
  STOPPED: { label: '已停止', tagType: 'info' },
  FAILED: { label: '失败', tagType: 'danger' },
  TRANSIENT: { label: '变更中', tagType: 'warning' },
  AUTO_RESTARTING: { label: '反复崩溃重启', tagType: 'danger' },
  UNTRACKED: { label: '追踪丢失', tagType: 'danger' }
}

/** 纳管入口 (后端 SystemdEntryMode 镜像) — 仅记录创建入口, 不影响状态机 */
export const SYSTEMD_ENTRY_MODE = {
  EXISTING: 'EXISTING',
  TO_INSTALL: 'TO_INSTALL'
} as const
export type SystemdEntryMode = (typeof SYSTEMD_ENTRY_MODE)[keyof typeof SYSTEMD_ENTRY_MODE]
export const SYSTEMD_ENTRY_MODE_META: Record<SystemdEntryMode, EnumMeta> = {
  EXISTING: { label: '纳管远端已有', tagType: 'primary' },
  TO_INSTALL: { label: '先录入后安装', tagType: 'warning' }
}

/**
 * systemctl 快照 UnitFileState → 开机自启语义 (列表"自启"列 + 详情快照卡共用).
 * enabled=已配置开机自启 / disabled=未配置 / masked=被屏蔽 / static=静态 (由其他 unit 启动,
 * 无自启配置) / generated=运行时生成 / indirect=间接启用 / transient=临时.
 * 后端原值透传, 前端只做展示映射 (不改动判定逻辑).
 */
export const UNIT_FILE_STATE_META: Record<string, EnumMeta> = {
  enabled: { label: '开机自启', tagType: 'success' },
  disabled: { label: '未自启', tagType: 'info' },
  masked: { label: '已屏蔽', tagType: 'danger' },
  static: { label: '静态', tagType: 'warning' },
  generated: { label: '动态生成', tagType: 'info' },
  indirect: { label: '间接启用', tagType: 'warning' },
  transient: { label: '临时', tagType: 'info' }
}
/** UnitFileState 未知值兜底文案 (不会常出现, 防御) */
export const UNIT_FILE_STATE_UNKNOWN_LABEL = '未知状态'

/** UnitFileState 中文解释 (tooltip 用, 列表/详情共用) */
export function unitFileStateHint(s: string): string {
  const hints: Record<string, string> = {
    enabled: '已配置开机自启：系统启动时自动拉起该服务',
    disabled: '未配置开机自启：需手动启动（systemctl enable 可开启）',
    masked: '已屏蔽：无法手动或开机启动，需 systemctl unmask 解除',
    static: '静态 unit：由其他 unit 或 socket 间接启动，无需自启配置',
    generated: '由 systemd 动态生成，通常无需手动干预',
    indirect: '间接启用：仅当其依赖的 unit 被启动时才会启动',
    transient: '临时 unit：运行时创建，重启后消失'
  }
  return hints[s] ?? `UnitFileState 原始值: ${s}`
}

/**
 * last_change_code 30 种 (后端 SystemdChangeCode 镜像) — 详情页"最近变更"展示.
 * 分组: START_* 4 + STOP_* 4 + RESTART_* 4 + SYNC_* 2 + 失败族 16 (4 op × 4 分类派生).
 * 失败族语义: AUTH_FAILED=SSH 认证失败 / NO_PRIVILEGE=无特权账号 / CMD_FAILED=命令执行失败 /
 * REJECTED=平台拒绝 (无法归类兜底); 失败不改业务态, 等下次同步自愈.
 */
export const SYSTEMD_CHANGE_CODE = {
  START_OK: 'START_OK',
  START_INACTIVE_UNEXPECTED: 'START_INACTIVE_UNEXPECTED',
  START_UNIT_FAILED: 'START_UNIT_FAILED',
  START_TRANSIENT_TIMEOUT: 'START_TRANSIENT_TIMEOUT',
  STOP_OK: 'STOP_OK',
  STOP_STILL_ACTIVE: 'STOP_STILL_ACTIVE',
  STOP_UNIT_FAILED: 'STOP_UNIT_FAILED',
  STOP_TRANSIENT_TIMEOUT: 'STOP_TRANSIENT_TIMEOUT',
  RESTART_OK: 'RESTART_OK',
  RESTART_INACTIVE_UNEXPECTED: 'RESTART_INACTIVE_UNEXPECTED',
  RESTART_UNIT_FAILED: 'RESTART_UNIT_FAILED',
  RESTART_TRANSIENT_TIMEOUT: 'RESTART_TRANSIENT_TIMEOUT',
  SYNC_OK: 'SYNC_OK',
  SYNC_UNTRACKED: 'SYNC_UNTRACKED',
  START_AUTH_FAILED: 'START_AUTH_FAILED',
  START_NO_PRIVILEGE: 'START_NO_PRIVILEGE',
  START_CMD_FAILED: 'START_CMD_FAILED',
  START_REJECTED: 'START_REJECTED',
  STOP_AUTH_FAILED: 'STOP_AUTH_FAILED',
  STOP_NO_PRIVILEGE: 'STOP_NO_PRIVILEGE',
  STOP_CMD_FAILED: 'STOP_CMD_FAILED',
  STOP_REJECTED: 'STOP_REJECTED',
  RESTART_AUTH_FAILED: 'RESTART_AUTH_FAILED',
  RESTART_NO_PRIVILEGE: 'RESTART_NO_PRIVILEGE',
  RESTART_CMD_FAILED: 'RESTART_CMD_FAILED',
  RESTART_REJECTED: 'RESTART_REJECTED',
  SYNC_AUTH_FAILED: 'SYNC_AUTH_FAILED',
  SYNC_NO_PRIVILEGE: 'SYNC_NO_PRIVILEGE',
  SYNC_CMD_FAILED: 'SYNC_CMD_FAILED',
  SYNC_REJECTED: 'SYNC_REJECTED'
} as const
export type SystemdChangeCode = (typeof SYSTEMD_CHANGE_CODE)[keyof typeof SYSTEMD_CHANGE_CODE]
export const SYSTEMD_CHANGE_CODE_META: Record<SystemdChangeCode, EnumMeta> = {
  // START_* 启动路径
  START_OK: { label: '启动成功', tagType: 'success' },
  START_INACTIVE_UNEXPECTED: { label: '启动返回成功但未运行', tagType: 'warning' },
  START_UNIT_FAILED: { label: '启动后进入失败状态', tagType: 'danger' },
  START_TRANSIENT_TIMEOUT: { label: '启动后回查未收敛', tagType: 'info' },
  // STOP_* 停止路径
  STOP_OK: { label: '停止成功', tagType: 'success' },
  STOP_STILL_ACTIVE: { label: '停止返回成功但仍运行', tagType: 'warning' },
  STOP_UNIT_FAILED: { label: '停止后进入失败状态', tagType: 'danger' },
  STOP_TRANSIENT_TIMEOUT: { label: '停止后回查未收敛', tagType: 'info' },
  // RESTART_* 重启路径
  RESTART_OK: { label: '重启成功', tagType: 'success' },
  RESTART_INACTIVE_UNEXPECTED: { label: '重启返回成功但未运行', tagType: 'warning' },
  RESTART_UNIT_FAILED: { label: '重启后进入失败状态', tagType: 'danger' },
  RESTART_TRANSIENT_TIMEOUT: { label: '重启后回查未收敛', tagType: 'info' },
  // SYNC_* 探活路径
  SYNC_OK: { label: '状态同步成功', tagType: 'success' },
  SYNC_UNTRACKED: { label: '追踪丢失: 远端 unit 不存在、已改名或已被屏蔽', tagType: 'warning' },
  // 失败族 16 值 (失败不改业务态)
  START_AUTH_FAILED: { label: '启动失败: SSH 认证失败', tagType: 'danger' },
  START_NO_PRIVILEGE: { label: '启动失败: 无特权账号', tagType: 'warning' },
  START_CMD_FAILED: { label: '启动失败: 命令执行失败', tagType: 'danger' },
  START_REJECTED: { label: '启动失败: 平台拒绝', tagType: 'info' },
  STOP_AUTH_FAILED: { label: '停止失败: SSH 认证失败', tagType: 'danger' },
  STOP_NO_PRIVILEGE: { label: '停止失败: 无特权账号', tagType: 'warning' },
  STOP_CMD_FAILED: { label: '停止失败: 命令执行失败', tagType: 'danger' },
  STOP_REJECTED: { label: '停止失败: 平台拒绝', tagType: 'info' },
  RESTART_AUTH_FAILED: { label: '重启失败: SSH 认证失败', tagType: 'danger' },
  RESTART_NO_PRIVILEGE: { label: '重启失败: 无特权账号', tagType: 'warning' },
  RESTART_CMD_FAILED: { label: '重启失败: 命令执行失败', tagType: 'danger' },
  RESTART_REJECTED: { label: '重启失败: 平台拒绝', tagType: 'info' },
  SYNC_AUTH_FAILED: { label: '探活失败: SSH 认证失败', tagType: 'danger' },
  SYNC_NO_PRIVILEGE: { label: '探活失败: 无特权账号', tagType: 'warning' },
  SYNC_CMD_FAILED: { label: '探活失败: 命令执行失败', tagType: 'danger' },
  SYNC_REJECTED: { label: '探活失败: 平台拒绝', tagType: 'info' }
}


// =====================================================================
// 服务拓扑 (SPEC_SERVICE_TOPOLOGY)
// =====================================================================

/**
 * 服务集类别 — 镜像后端 TopoServiceCategory (2026-11-08 重划 8 类).
 * 收编规则与"为什么固定枚举不做字典"见后端枚举 javadoc;
 * 细节差异交给标签, 不放宽类别.
 */
export const TOPO_SERVICE_CATEGORY = {
  APP: 'APP',
  GATEWAY: 'GATEWAY',
  DB: 'DB',
  CACHE: 'CACHE',
  MQ: 'MQ',
  SEARCH: 'SEARCH',
  REGISTRY: 'REGISTRY',
  OTHER: 'OTHER'
} as const
export type TopoServiceCategory = (typeof TOPO_SERVICE_CATEGORY)[keyof typeof TOPO_SERVICE_CATEGORY]
export const TOPO_SERVICE_CATEGORY_META: Record<TopoServiceCategory, EnumMeta> = {
  APP: { label: '业务应用', tagType: 'primary' },
  GATEWAY: { label: '网关', tagType: 'primary' },
  DB: { label: '数据库', tagType: 'danger' },
  CACHE: { label: '缓存', tagType: 'warning' },
  MQ: { label: '消息队列', tagType: 'success' },
  SEARCH: { label: '搜索引擎', tagType: 'warning' },
  REGISTRY: { label: '注册中心', tagType: 'info' },
  OTHER: { label: '其他', tagType: 'info' }
}

/** 集群环境 — 镜像后端 TopoClusterEnv; 纯备注属性, 不做预览筛选 */
export const TOPO_CLUSTER_ENV = {
  PROD: 'PROD',
  TEST: 'TEST',
  UAT: 'UAT',
  DEV: 'DEV',
  OTHER: 'OTHER'
} as const
export type TopoClusterEnv = (typeof TOPO_CLUSTER_ENV)[keyof typeof TOPO_CLUSTER_ENV]
export const TOPO_CLUSTER_ENV_META: Record<TopoClusterEnv, EnumMeta> = {
  PROD: { label: '生产', tagType: 'danger' },
  TEST: { label: '测试', tagType: 'success' },
  UAT: { label: '预发布', tagType: 'warning' },
  DEV: { label: '开发', tagType: 'info' },
  OTHER: { label: '其他', tagType: 'info' }
}

/** 拓扑实例状态 — 镜像后端 TopoInstanceStatus; ENABLED/DISABLED 决定是否计入发布范围 */
export const TOPO_INSTANCE_STATUS = {
  ENABLED: 'ENABLED',
  DISABLED: 'DISABLED'
} as const
export type TopoInstanceStatus = (typeof TOPO_INSTANCE_STATUS)[keyof typeof TOPO_INSTANCE_STATUS]
export const TOPO_INSTANCE_STATUS_META: Record<TopoInstanceStatus, EnumMeta> = {
  ENABLED: { label: '已启用', tagType: 'success' },
  DISABLED: { label: '已停用', tagType: 'info' }
}

/** 覆盖视图槽位异常点: 红点业务态 (rank>=5) / 黄点业务态 — 与 PROCESS_BUSINESS_STATE_META 同源 */
export const TOPO_SLOT_RED_STATES: readonly string[] = ['FAILED', 'UNTRACKED']
export const TOPO_SLOT_YELLOW_STATES: readonly string[] = ['STOPPED', 'DRAFT', 'READY']

// =====================================================================
// 服务发版与回滚 (SPEC_RELEASE_ROLLBACK_V2 §2/§5, 后端 release/ 包枚举镜像)
// =====================================================================

/**
 * 发布单状态 (后端 ReleaseTaskStatus 镜像, v2 八值)。
 * <p>两阶段: DRAFT →「分发文件」→ DISTRIBUTING → DISTRIBUTED →「开始重启」→ RESTARTING。
 * 无停等态: 批内失败直接落终态 (失败处置 = 回滚或重建单); WAIT_GATE/PAUSED 已删除
 * (2026-11-25 简化)。
 * <p>术语红线 (v1 SPEC §10.6): 用户可见词=发布单 (回滚单), 禁用「任务 / job」。
 */
export const RELEASE_TASK_STATUS = {
  DRAFT: 'DRAFT',
  DISTRIBUTING: 'DISTRIBUTING',
  DISTRIBUTED: 'DISTRIBUTED',
  RESTARTING: 'RESTARTING',
  SUCCESS: 'SUCCESS',
  PARTIAL: 'PARTIAL',
  FAILED: 'FAILED',
  CANCELLED: 'CANCELLED'
} as const
export type ReleaseTaskStatus = (typeof RELEASE_TASK_STATUS)[keyof typeof RELEASE_TASK_STATUS]
export const RELEASE_TASK_STATUS_META: Record<ReleaseTaskStatus, EnumMeta> = {
  DRAFT: { label: '草稿', tagType: 'info' },
  DISTRIBUTING: { label: '分发中', tagType: 'primary' },
  DISTRIBUTED: { label: '待重启', tagType: 'warning' },
  RESTARTING: { label: '重启中', tagType: 'primary' },
  SUCCESS: { label: '成功', tagType: 'success' },
  PARTIAL: { label: '部分成功', tagType: 'warning' },
  FAILED: { label: '失败', tagType: 'danger' },
  CANCELLED: { label: '已取消', tagType: 'info' }
}
/** 发布单终态 (与后端 isTerminal() 对齐) — 终态单仅可删除 / 可被回滚单回填 */
export const RELEASE_TASK_TERMINAL_STATUSES: ReadonlySet<ReleaseTaskStatus> = new Set([
  'SUCCESS',
  'PARTIAL',
  'FAILED',
  'CANCELLED'
])
/** 在途态 (非 DRAFT 且非终态) — 列表低频自刷与「在途发布单」提示的判定口径 */
export const RELEASE_TASK_IN_FLIGHT_STATUSES: ReadonlySet<ReleaseTaskStatus> = new Set([
  'DISTRIBUTING',
  'DISTRIBUTED',
  'RESTARTING'
])

/** 当前相位 (v2 §2.2; 列表筛选 + 详情总进度带数据源) */
export const RELEASE_PHASE = {
  DISTRIBUTION: 'DISTRIBUTION',
  RESTART: 'RESTART'
} as const
export type ReleasePhase = (typeof RELEASE_PHASE)[keyof typeof RELEASE_PHASE]
export const RELEASE_PHASE_META: Record<ReleasePhase, { label: string; short: string }> = {
  DISTRIBUTION: { label: '分发文件', short: '分发' },
  RESTART: { label: '滚动重启', short: '重启' }
}

/** 制品包状态 (v2 §2.1): DRAFT 可追加文件, FINALIZED 可作为发版目标 */
export const RELEASE_ARTIFACT_STATUS = {
  DRAFT: 'DRAFT',
  FINALIZED: 'FINALIZED'
} as const
export type ReleaseArtifactStatus = (typeof RELEASE_ARTIFACT_STATUS)[keyof typeof RELEASE_ARTIFACT_STATUS]
/**
 * 制品包状态 (用户视角, 2026-11-24 重设计):
 * DRAFT = 编辑中 (包还没准备好, 不能用于发版);
 * FINALIZED = 可发版 / 影子行显示「存量登记」(台账记账, 平台无文件不可发版)
 * — 影子的独立文案在 ReleaseListView 用 shadow 标志改写, 不进这里 (META 单值)。
 */
export const RELEASE_ARTIFACT_STATUS_META: Record<ReleaseArtifactStatus, EnumMeta> = {
  DRAFT: { label: '编辑中', tagType: 'warning' },
  FINALIZED: { label: '可发版', tagType: 'success' }
}

/** 批内滚动间隔档位 (v2 P14, 前后端共享常量; 0 = 并行) */
export const RELEASE_ROLLING_INTERVAL_CHOICES = [0, 15, 30, 60, 120, 300] as const
export type ReleaseRollingInterval = (typeof RELEASE_ROLLING_INTERVAL_CHOICES)[number]
export const ROLLING_INTERVAL_LABEL: Record<ReleaseRollingInterval, string> = {
  0: '并行 (0s)',
  15: '15s',
  30: '30s',
  60: '60s',
  120: '120s',
  300: '300s'
}

/** 停止类型 (后端 ReleaseStopMode 镜像) — null=跟随系统默认(优雅) */
export const RELEASE_STOP_MODES = ['GRACEFUL', 'FORCE'] as const
export type ReleaseStopMode = (typeof RELEASE_STOP_MODES)[number]
export const RELEASE_STOP_MODE_LABEL: Record<ReleaseStopMode, string> = {
  GRACEFUL: '优雅停止 (TERM)',
  FORCE: '强制停止 (KILL)'
}
/** 停止类型选择项 ('DEFAULT'=跟随配置) */
export const RELEASE_STOP_MODE_CHOICES = ['DEFAULT', 'GRACEFUL', 'FORCE'] as const
export type ReleaseStopModeChoice = (typeof RELEASE_STOP_MODE_CHOICES)[number]
export const RELEASE_STOP_MODE_CHOICE_LABEL: Record<ReleaseStopModeChoice, string> = {
  DEFAULT: '跟随默认 (优雅)',
  GRACEFUL: '优雅停止 (TERM)',
  FORCE: '强制停止 (KILL)'
}
/**
 * 停止观察窗档位 — 'DEFAULT'=跟随配置 (提交时不传, 后端 NULL), 0=单轮裁决, 其余秒数.
 * 用字符串哨兵而非 null 作 radio value: Element Plus radio-button 的 value=null 渲染不稳.
 */
export const RELEASE_OBSERVE_CHOICES = ['DEFAULT', 0, 20, 60, 120] as const
export type ReleaseObserveChoice = (typeof RELEASE_OBSERVE_CHOICES)[number]
export const RELEASE_OBSERVE_LABEL: Record<ReleaseObserveChoice, string> = {
  DEFAULT: '跟随默认 (20s)',
  0: '不观察 (单轮)',
  20: '20s',
  60: '60s',
  120: '120s'
}
/** 验证轮次档位 ('DEFAULT'=跟随配置, 提交时不传) */
export const RELEASE_VERIFY_CHOICES = ['DEFAULT', 1, 3, 5, 10] as const
export type ReleaseVerifyChoice = (typeof RELEASE_VERIFY_CHOICES)[number]
export const RELEASE_VERIFY_LABEL: Record<ReleaseVerifyChoice, string> = {
  DEFAULT: '跟随默认 (1 次)',
  1: '1 次',
  3: '3 次',
  5: '5 次',
  10: '10 次'
}

/**
 * 启停场景预设 (创建发布单第 4 步) — 一键填入 stopMode / stopObserveSeconds / verifyProbeCount,
 * 高级展开后逐项档位可覆盖; null 值 = 不传 = 跟随系统默认 (与后端 NULL 语义一致).
 * 术语遵循 §10.6: 用「停止/验证」, 不用实现域词.
 */
export interface ReleaseStopPreset {
  label: string
  hint: string
  stopMode: ReleaseStopMode | null
  stopObserveSeconds: number | null
  verifyProbeCount: number | null
}
export const RELEASE_STOP_PRESETS: Record<string, ReleaseStopPreset> = {
  STANDARD: {
    label: '标准', hint: '无守护、无状态服务 — 优雅停止 + 单轮确认 + 验证 1 次',
    stopMode: null, stopObserveSeconds: null, verifyProbeCount: null
  },
  FAST: {
    label: '极速', hint: '强杀 + 不观察 + 验证 1 次 (仅用于无状态、可安全强杀的服务)',
    stopMode: 'FORCE', stopObserveSeconds: 0, verifyProbeCount: 1
  },
  SLOW_STOP: {
    label: '停止慢', hint: '有守护或服务退出慢 — 优雅停止 + 观察 60s',
    stopMode: 'GRACEFUL', stopObserveSeconds: 60, verifyProbeCount: null
  },
  SLOW_START: {
    label: '启动慢', hint: '启动耗时久 — 优雅停止 + 验证 5 次',
    stopMode: 'GRACEFUL', stopObserveSeconds: null, verifyProbeCount: 5
  }
}
export type ReleaseStopPresetKey = keyof typeof RELEASE_STOP_PRESETS

/** 批次状态 (后端 ReleaseBatchStatus 镜像, 5 值) — 详情页批次进度 chip 用 */
export const RELEASE_BATCH_STATUS = {
  PENDING: 'PENDING',
  RUNNING: 'RUNNING',
  DONE: 'DONE',
  FAILED: 'FAILED',
  SKIPPED: 'SKIPPED'
} as const
export type ReleaseBatchStatus = (typeof RELEASE_BATCH_STATUS)[keyof typeof RELEASE_BATCH_STATUS]
export const RELEASE_BATCH_STATUS_META: Record<ReleaseBatchStatus, EnumMeta> = {
  PENDING: { label: '待执行', tagType: 'info' },
  RUNNING: { label: '发布中', tagType: 'primary' },
  DONE: { label: '已完成', tagType: 'success' },
  FAILED: { label: '失败', tagType: 'danger' },
  SKIPPED: { label: '已跳过', tagType: 'info' }
}

/** 发布单种类 (后端 ReleaseTaskKind 镜像) — 回滚单由详情页回滚入口生成, 不在向导创建 */
export const RELEASE_TASK_KIND = {
  DEPLOY: 'DEPLOY',
  ROLLBACK: 'ROLLBACK'
} as const
export type ReleaseTaskKind = (typeof RELEASE_TASK_KIND)[keyof typeof RELEASE_TASK_KIND]
export const RELEASE_TASK_KIND_META: Record<ReleaseTaskKind, EnumMeta> = {
  DEPLOY: { label: '发布', tagType: 'primary' },
  ROLLBACK: { label: '回滚', tagType: 'warning' }
}

/**
 * 实例行状态 (后端 ReleaseItemStatus 镜像, v2 七值)。
 * DISTRIBUTED = 分发完成待重启的静止态; SUCCESS 行是版本账本的派生源。
 */
export const RELEASE_ITEM_STATUS = {
  PENDING: 'PENDING',
  RUNNING: 'RUNNING',
  DISTRIBUTED: 'DISTRIBUTED',
  SUCCESS: 'SUCCESS',
  FAILED: 'FAILED',
  SKIPPED: 'SKIPPED',
  CANCELLED: 'CANCELLED'
} as const
export type ReleaseItemStatus = (typeof RELEASE_ITEM_STATUS)[keyof typeof RELEASE_ITEM_STATUS]
export const RELEASE_ITEM_STATUS_META: Record<ReleaseItemStatus, EnumMeta> = {
  PENDING: { label: '排队中', tagType: 'info' },
  RUNNING: { label: '发布中', tagType: 'primary' },
  DISTRIBUTED: { label: '已分发·待重启', tagType: 'warning' },
  SUCCESS: { label: '成功', tagType: 'success' },
  FAILED: { label: '失败', tagType: 'danger' },
  SKIPPED: { label: '已跳过', tagType: 'info' },
  CANCELLED: { label: '已取消', tagType: 'info' }
}
/** 分发组阶段 (总进度带 / 胶囊链分组) */
export const RELEASE_DISTRIBUTION_STAGES = ['RESOLVE', 'TRANSFER'] as const
/** 重启组阶段 (总进度带 / 胶囊链分组) */
export const RELEASE_RESTART_STAGES = ['STOP', 'BACKUP', 'REPLACE', 'START', 'VERIFY'] as const
/** 实例行终态 (与后端 isTerminal() 对齐; 崩溃恢复只重置非终态行) */
export const RELEASE_ITEM_TERMINAL_STATUSES: ReadonlySet<ReleaseItemStatus> = new Set([
  'SUCCESS',
  'FAILED',
  'SKIPPED',
  'CANCELLED'
])
/** 实例行执行在途 (明细随执行增长: 命令日志/备份清单) — 行详情抽屉重取判定用 */
export const RELEASE_ITEM_IN_FLIGHT_STATUSES: ReadonlySet<ReleaseItemStatus> = new Set([
  'RUNNING'
])

/**
 * 行执行阶段 (后端 ReleaseItemStage 镜像, 7 步行管线)。
 * RUNNING 时展示"当前走到哪一步", fail_stage 记录失败阶段。
 * 阶段名非徽标无 tagType — 与 FILE_DIST_STAGE_META 同款 `Record<..., string>`。
 */
export const RELEASE_STAGE = {
  RESOLVE: 'RESOLVE',
  TRANSFER: 'TRANSFER',
  STOP: 'STOP',
  BACKUP: 'BACKUP',
  REPLACE: 'REPLACE',
  START: 'START',
  VERIFY: 'VERIFY'
} as const
export type ReleaseStage = (typeof RELEASE_STAGE)[keyof typeof RELEASE_STAGE]
export const RELEASE_STAGE_META: Record<ReleaseStage, string> = {
  RESOLVE: '解析',
  TRANSFER: '传输',
  STOP: '停止',
  BACKUP: '备份',
  REPLACE: '落位',
  START: '启动',
  VERIFY: '验证'
}

/**
 * 行错误分类 (后端 ReleaseErrorCategory 镜像, 18 值) — 独立于 FileDistErrorCategory
 * (发版多停止/启动/验证段, 少源侧打包段)。兜底 INTERNAL 文案不含堆栈细节。
 */
export const RELEASE_ERROR_CATEGORY = {
  RESOLVE_DRIFT: 'RESOLVE_DRIFT',
  RESOLVE_UNRESOLVED: 'RESOLVE_UNRESOLVED',
  TARGET_CONNECT: 'TARGET_CONNECT',
  TARGET_AUTH: 'TARGET_AUTH',
  TARGET_NOT_FOUND: 'TARGET_NOT_FOUND',
  TARGET_DISK_FULL: 'TARGET_DISK_FULL',
  TRANSFER_INTERRUPTED: 'TRANSFER_INTERRUPTED',
  HASH_MISMATCH: 'HASH_MISMATCH',
  STOP_FAILED: 'STOP_FAILED',
  STOP_VERIFY_FAILED: 'STOP_VERIFY_FAILED',
  BACKUP_FAILED: 'BACKUP_FAILED',
  REPLACE_FAILED: 'REPLACE_FAILED',
  START_FAILED: 'START_FAILED',
  START_PRE_MATCH_OCCUPIED: 'START_PRE_MATCH_OCCUPIED',
  START_AMBIGUOUS: 'START_AMBIGUOUS',
  VERIFY_FAILED: 'VERIFY_FAILED',
  TIMEOUT: 'TIMEOUT',
  INTERNAL: 'INTERNAL'
} as const
export type ReleaseErrorCategory =
  (typeof RELEASE_ERROR_CATEGORY)[keyof typeof RELEASE_ERROR_CATEGORY]
export const RELEASE_ERROR_CATEGORY_META: Record<ReleaseErrorCategory, EnumMeta> = {
  // ---- 解析 ----
  RESOLVE_DRIFT: { label: '验账漂移', tagType: 'warning' },
  RESOLVE_UNRESOLVED: { label: '落位未解析', tagType: 'warning' },
  // ---- 目标机连接面 ----
  TARGET_CONNECT: { label: '目标机连接失败', tagType: 'danger' },
  TARGET_AUTH: { label: '目标机认证失败', tagType: 'danger' },
  TARGET_NOT_FOUND: { label: '目标机不存在', tagType: 'danger' },
  TARGET_DISK_FULL: { label: '目标机磁盘空间不足', tagType: 'warning' },
  // ---- 传输 ----
  TRANSFER_INTERRUPTED: { label: '传输中断', tagType: 'danger' },
  HASH_MISMATCH: { label: '哈希校验不一致', tagType: 'danger' },
  // ---- 停止 (停止未验证绝不落位) ----
  STOP_FAILED: { label: '停止失败', tagType: 'danger' },
  STOP_VERIFY_FAILED: { label: '停止结果不可信', tagType: 'danger' },
  // ---- 备份 / 落位 ----
  BACKUP_FAILED: { label: '备份失败', tagType: 'danger' },
  REPLACE_FAILED: { label: '落位失败', tagType: 'danger' },
  // ---- 启动 ----
  START_FAILED: { label: '启动失败', tagType: 'danger' },
  START_PRE_MATCH_OCCUPIED: { label: '启动前发现疑似未停净的进程', tagType: 'danger' },
  START_AMBIGUOUS: { label: '启动候选不唯一', tagType: 'danger' },
  // ---- 验证 ----
  VERIFY_FAILED: { label: '探活验证失败', tagType: 'danger' },
  // ---- 兜底 ----
  TIMEOUT: { label: '执行超时', tagType: 'warning' },
  INTERNAL: { label: '内部错误', tagType: 'danger' }
}

// ============================================================
// 服务重启 (restart/, SPEC_RESTART) — 发版重启段的独立入口
// (发布单砍掉分发/落位/备份/回滚; 单段模型 DRAFT→RUNNING→终态)
// ============================================================

/**
 * 重启单状态 (后端 RestartTaskStatus 镜像, 6 值)。
 * 用户可见词=重启单, 禁用「任务 / job」; 无停等态 (对齐发版 2026-11-25 简化)。
 */
export const RESTART_TASK_STATUS = {
  DRAFT: 'DRAFT',
  RUNNING: 'RUNNING',
  SUCCESS: 'SUCCESS',
  PARTIAL: 'PARTIAL',
  FAILED: 'FAILED',
  CANCELLED: 'CANCELLED'
} as const
export type RestartTaskStatus = (typeof RESTART_TASK_STATUS)[keyof typeof RESTART_TASK_STATUS]
export const RESTART_TASK_STATUS_META: Record<RestartTaskStatus, EnumMeta> = {
  DRAFT: { label: '草稿', tagType: 'info' },
  RUNNING: { label: '重启中', tagType: 'primary' },
  SUCCESS: { label: '成功', tagType: 'success' },
  PARTIAL: { label: '部分成功', tagType: 'warning' },
  FAILED: { label: '失败', tagType: 'danger' },
  CANCELLED: { label: '已取消', tagType: 'info' }
}
/** 重启单终态 (与后端 isTerminal() 对齐) — 终态单仅可删除 */
export const RESTART_TASK_TERMINAL_STATUSES: ReadonlySet<RestartTaskStatus> = new Set([
  'SUCCESS',
  'PARTIAL',
  'FAILED',
  'CANCELLED'
])
/** 在途态 — 列表低频自刷的判定口径 (单段模型只有 RUNNING) */
export const RESTART_TASK_IN_FLIGHT_STATUSES: ReadonlySet<RestartTaskStatus> = new Set(['RUNNING'])

/** 重启批次状态 (后端 RestartBatchStatus 镜像, 5 值) — 详情页批次进度 chip 用 */
export const RESTART_BATCH_STATUS_META: Record<string, EnumMeta> = {
  PENDING: { label: '待执行', tagType: 'info' },
  RUNNING: { label: '重启中', tagType: 'primary' },
  DONE: { label: '已完成', tagType: 'success' },
  FAILED: { label: '失败', tagType: 'danger' },
  SKIPPED: { label: '已跳过', tagType: 'info' }
}

/** 重启行状态 (后端 RestartItemStatus 镜像, 6 值) — 无 DISTRIBUTED 静止态 (无分发段) */
export const RESTART_ITEM_STATUS = {
  PENDING: 'PENDING',
  RUNNING: 'RUNNING',
  SUCCESS: 'SUCCESS',
  FAILED: 'FAILED',
  SKIPPED: 'SKIPPED',
  CANCELLED: 'CANCELLED'
} as const
export type RestartItemStatus = (typeof RESTART_ITEM_STATUS)[keyof typeof RESTART_ITEM_STATUS]
export const RESTART_ITEM_STATUS_META: Record<RestartItemStatus, EnumMeta> = {
  PENDING: { label: '排队中', tagType: 'info' },
  RUNNING: { label: '重启中', tagType: 'primary' },
  SUCCESS: { label: '成功', tagType: 'success' },
  FAILED: { label: '失败', tagType: 'danger' },
  SKIPPED: { label: '已跳过', tagType: 'info' },
  CANCELLED: { label: '已取消', tagType: 'info' }
}

/** 重启行阶段 (后端 RestartItemStage 镜像, 3 步: 发版重启段的后三段) */
export const RESTART_STAGE = {
  STOP: 'STOP',
  START: 'START',
  VERIFY: 'VERIFY'
} as const
export type RestartStage = (typeof RESTART_STAGE)[keyof typeof RESTART_STAGE]
export const RESTART_STAGE_META: Record<RestartStage, string> = {
  STOP: '停止',
  START: '启动',
  VERIFY: '验证'
}
