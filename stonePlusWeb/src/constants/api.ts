/** API 路径常量 (前端 router base 与后端 controller 映射). */

/**
 * WebShell 交互式终端 WebSocket 端点.
 * <p>不经 axios — 浏览器 WebSocket API 无法自定义 header, 鉴权 token 走 query 参数,
 * 由后端 AuthFilter 对 WS 升级握手 + 路径精确匹配时接受. 路径须与后端
 * {@code AuthFilter.WS_TERMINAL_PATH} 保持一致.
 */
export const WS_TERMINAL_PATH = '/ws/terminal'

export const API = {
  // Host — 老下拉/选机 list 端点已随 OPTIONS 通道统一 (SPEC_OPTION_CHANNEL §4.3, 常量见下方 OPTIONS)
  HOST_PAGE: '/host/page',
  /** 列表筛选下拉的候选值 (架构 / 发行版·版本), 数据驱动来自 host 表 DISTINCT */
  HOST_FILTER_OPTIONS: '/host/filter-options',
  HOST_GET: (id: string) => `/host/${id}`,
  HOST_CREATE: '/host',
  HOST_UPDATE: (id: string) => `/host/${id}`,
  HOST_DELETE: (id: string) => `/host/${id}`,

  // Host label — 全量 list 端点已随 OPTIONS 通道统一 (SPEC_OPTION_CHANNEL §4.3); page/CRUD/usage 保留
  HOST_LABEL_PAGE: '/host-label/page',
  HOST_LABEL_GET: (id: string) => `/host-label/${id}`,
  HOST_LABEL_CREATE: '/host-label',
  HOST_LABEL_UPDATE: (id: string) => `/host-label/${id}`,
  HOST_LABEL_DELETE: (id: string) => `/host-label/${id}`,
  HOST_LABEL_USAGE: (id: string) => `/host-label/${id}/usage`,

  // Account label (V6: SSH账号标签, 独立于 host_label) — 全量 list 端点已随 OPTIONS 通道统一 (§4.3); page/CRUD/usage 保留
  ACCOUNT_LABEL_PAGE: '/account-label/page',
  ACCOUNT_LABEL_GET: (id: string) => `/account-label/${id}`,
  ACCOUNT_LABEL_CREATE: '/account-label',
  ACCOUNT_LABEL_UPDATE: (id: string) => `/account-label/${id}`,
  ACCOUNT_LABEL_DELETE: (id: string) => `/account-label/${id}`,
  ACCOUNT_LABEL_USAGE: (id: string) => `/account-label/${id}/usage`,

  // Host operation (collect host info)
  HOST_COLLECT_SINGLE: (id: string) => `/host/${id}/collect-info`,
  HOST_COLLECT_BATCH: '/host/collect-info/batch',
  HOST_COLLECT_ALL: '/host/collect-info/all',
  // Host collect-items 子项查询
  HOST_COLLECT_ITEMS_BY_TASK: '/host/collect-items',
  HOST_COLLECT_ITEMS_BY_HOST: (id: string) => `/host/${id}/collect-items`,
  HOST_COLLECT_ITEM_GET: (itemId: string) => `/host/collect-items/${itemId}`,

  // Account CRUD — 账号字典端点已随 OPTIONS 通道统一 (SPEC_OPTION_CHANNEL §4.3)
  ACCOUNT_PAGE: '/accounts',
  ACCOUNT_GET: (id: string) => `/accounts/${id}`,
  ACCOUNT_CREATE: '/accounts',
  ACCOUNT_QUICK_CREATE: '/accounts/quick',
  ACCOUNT_UPDATE: (id: string) => `/accounts/${id}`,
  ACCOUNT_DELETE: (id: string) => `/accounts/${id}`,
  ACCOUNT_RESET_PASSWORD: (id: string) => `/accounts/${id}/password`,
  ACCOUNT_EXPIRING: '/accounts/expiring',
  ACCOUNT_SERVICE_REFERENCED: '/accounts/service-referenced',
  ACCOUNT_EXPORT: '/accounts/export',

  // Account operation (checkSsh / getExpireTime)
  ACCOUNT_CHECK_SINGLE: (id: string) => `/accounts/${id}/check`,
  ACCOUNT_CHECK_BATCH: '/accounts/check/batch',
  ACCOUNT_CHECK_ALL: '/accounts/check/all',
  ACCOUNT_EXPIRE_SINGLE: (id: string) => `/accounts/${id}/check-expire`,
  ACCOUNT_EXPIRE_BATCH: '/accounts/check-expire/batch',
  ACCOUNT_EXPIRE_ALL: '/accounts/check-expire/all',
  ACCOUNT_RESET_EXPIRE_SINGLE: (id: string) => `/accounts/${id}/reset-expire`,
  ACCOUNT_RESET_EXPIRE_BATCH: '/accounts/reset-expire/batch',
  ACCOUNT_RESET_EXPIRE_ALL: '/accounts/reset-expire/all',
  ACCOUNT_LAST_CHECK_TASK: (id: string) => `/accounts/${id}/last-check-task`,
  ACCOUNT_LAST_EXPIRE_TASK: (id: string) => `/accounts/${id}/last-expire-task`,
  ACCOUNT_LAST_RESET_TASK: (id: string) => `/accounts/${id}/last-reset-task`,
  ACCOUNT_HISTORY: (id: string) => `/accounts/${id}/history`,
  ACCOUNT_RESET_EXPIRY_HISTORY: (id: string) => `/accounts/${id}/reset-expiry-history`,
  // Account SSH 检测聚合统计 (成功/失败 + 7 类失败分布)
  ACCOUNT_CHECK_STATS: '/accounts/check-stats',
  // Account check-items 子项查询
  ACCOUNT_CHECK_ITEMS_BY_TASK: '/accounts/check-items',
  ACCOUNT_CHECK_ITEMS_BY_ACCOUNT: (id: string) => `/accounts/${id}/check-items`,
  ACCOUNT_CHECK_ITEM_GET: (itemId: string) => `/accounts/check-items/${itemId}`,
  // Account 明文密码查询 (高敏: 仅供运维排障 / SSH 接管; 需 POWER_USER 或 ADMIN 角色)
  ACCOUNT_PLAIN_PASSWORD_BY_ID: (id: string) => `/accounts/${id}/plain-password`,
  ACCOUNT_PLAIN_PASSWORD_BY_IP: '/accounts/plain-password',

  // ============ 主机侧改密 (SPEC_CHANGE_PASSWORD; 全部方法级 ADMIN+POWER_USER) ============
  /** 目标预解析 (纯 DB, 无副作用): 命中全集 + 无特权账号子集 + 派生 timeoutSec */
  ACCOUNT_CHANGE_PASSWORD_RESOLVE: '/accounts/change-password/resolve',
  /** 生成新密码 (无状态, 产出必过密码策略) */
  ACCOUNT_CHANGE_PASSWORD_GENERATE: '/accounts/change-password/generate',
  ACCOUNT_CHANGE_PASSWORD_SINGLE: (id: string) => `/accounts/${id}/change-password`,
  ACCOUNT_CHANGE_PASSWORD_BATCH: '/accounts/change-password/batch',
  /** 改密预览 Excel (含明文新密码; 服务端即用即弃) */
  ACCOUNT_CHANGE_PASSWORD_EXPORT_PREVIEW: '/accounts/change-password/export-preview',
  /** 按账号的改密历史 (含主机侧改密 + 库内编辑两个来源) */
  ACCOUNT_CHANGE_PASSWORD_HISTORY: (id: string) => `/accounts/${id}/change-password-history`,
  /** 改密子项 (任务详情) */
  ACCOUNT_CHANGE_PASSWORD_ITEMS_BY_TASK: '/accounts/change-password/items',
  ACCOUNT_CHANGE_PASSWORD_ITEM_GET: (itemId: string) => `/accounts/change-password/items/${itemId}`,

  // Import
  IMPORT_TEMPLATE: '/accounts/import/template',
  IMPORT_UPLOAD: '/accounts/import',
  IMPORT_LIST: '/accounts/import',
  IMPORT_ROWS: (taskId: string) => `/accounts/import/${taskId}/rows`,

  // ============ 服务导入 (V21, 一期: 导入建草稿) ============
  PROCESS_IMPORT_TEMPLATE: '/process/import/template',
  PROCESS_IMPORT_UPLOAD: '/process/import',
  PROCESS_IMPORT_LIST: '/process/import',
  PROCESS_IMPORT_ROWS: (taskId: string) => `/process/import/${taskId}/rows`,

  // Task (纯 task 表生命周期, item 查询已下沉到各业务 Controller)
  TASK_PAGE: '/tasks',
  TASK_GET: (id: string) => `/tasks/${id}`,
  TASK_CANCEL: (id: string) => `/tasks/${id}/cancel`,
  TASK_RETRY: (id: string) => `/tasks/${id}/retry`,

  // ============ 鉴权 (AuthFilter 白名单: register/login) ============
  AUTH_REGISTER: '/auth/register',
  AUTH_LOGIN: '/auth/login',
  AUTH_LOGOUT: '/auth/logout',
  AUTH_ME: '/auth/me',
  AUTH_PROFILE: '/auth/profile',
  AUTH_PASSWORD: '/auth/password',

  // ============ 管理员 - 用户 / 会话 / 登录审计 (类级 @RequiresRole(ADMIN)) ============
  ADMIN_USERS: '/admin/users',
  ADMIN_USERS_PENDING: '/admin/users/pending',
  ADMIN_USERS_APPROVE: (id: string) => `/admin/users/${id}/approve`,
  ADMIN_USERS_GET: (id: string) => `/admin/users/${id}`,
  ADMIN_USERS_UPDATE: (id: string) => `/admin/users/${id}`,
  // v3: PUT /admin/users/{id}/role 已随 user.role 列废弃 — 分配统一走 PERM_USER_ROLES (g 行权威)
  ADMIN_SESSIONS: '/admin/sessions',
  ADMIN_SESSIONS_KILL: (sessionId: string) => `/admin/sessions/${sessionId}`,
  /** 批量踢出 login_at 早于 (now - olderThan) 的在线会话 — olderThan 如 '30d' / '72h' / '30m' */
  ADMIN_SESSIONS_KICK_BEFORE: '/admin/sessions/kick-before',
  ADMIN_LOGIN_LOGS: '/admin/login-logs',

  // ============ 管理员 - 角色与授权管理 (类级 admin:role:manage, SPEC_PERMISSION_SYSTEM §5) ============
  PERM_CATALOG: '/admin/permission/catalog',
  PERM_ROLES: '/admin/permission/roles',
  PERM_ROLE_UPDATE: (code: string) => `/admin/permission/roles/${code}`,
  PERM_ROLE_DELETE: (code: string) => `/admin/permission/roles/${code}`,
  PERM_ROLE_GRANTS: (code: string) => `/admin/permission/roles/${code}/grants`,
  // 角色父继承管理 (v3, SPEC §0.2 V6 — PUT 全量替换 + 环检测 43_048; ADMIN 链锁定 43_046/43_049)
  PERM_ROLE_PARENTS: (code: string) => `/admin/permission/roles/${code}/parents`,
  PERM_USER_ROLES: (userId: string) => `/admin/permission/users/${userId}/roles`,
  // 草稿 / 发布 / 快照 (Phase 2)
  PERM_DRAFT_DIFF: '/admin/permission/draft/diff',
  PERM_DRAFT_LINES: '/admin/permission/draft/lines',
  PERM_DRAFT_SAVE: '/admin/permission/draft/save',
  PERM_DRAFT_DISCARD: '/admin/permission/draft/discard',
  PERM_PUBLISH: '/admin/permission/publish',
  PERM_SNAPSHOTS: '/admin/permission/snapshots',
  PERM_SNAPSHOT_RESTORE: (id: string) => `/admin/permission/snapshots/${id}/restore`,
  // 策略检视 (SPEC_POLICY_INSPECTOR: 模型驱动只读视图 + 快照详情/备注治理)
  PERM_POLICY_VIEW: '/admin/permission/policy-view',
  PERM_SNAPSHOT_DETAIL: (id: string) => `/admin/permission/snapshots/${id}`,
  PERM_SNAPSHOT_UPDATE: (id: string) => `/admin/permission/snapshots/${id}`,
  // 正向仿真 (Phase 2) / 反查 + ABAC 元数据 (Phase 3)
  PERM_SIMULATE: '/admin/permission/simulate',
  PERM_EFFECTIVE: '/admin/permission/effective',
  PERM_ATTRIBUTES_METADATA: '/admin/permission/attributes/metadata',

  // ============ 定时调度 (Quartz 闹钟 + 复用 task 链路) ============
  SCHEDULE_PAGE: '/scheduled-tasks',
  SCHEDULE_GET: (id: string) => `/scheduled-tasks/${id}`,
  SCHEDULE_CREATE: '/scheduled-tasks',
  SCHEDULE_UPDATE: (id: string) => `/scheduled-tasks/${id}`,
  SCHEDULE_DELETE: (id: string) => `/scheduled-tasks/${id}`,
  SCHEDULE_ENABLE: (id: string) => `/scheduled-tasks/${id}/enable`,
  SCHEDULE_DISABLE: (id: string) => `/scheduled-tasks/${id}/disable`,
  SCHEDULE_TRIGGER: (id: string) => `/scheduled-tasks/${id}/trigger`,
  SCHEDULE_TASKS: (id: string) => `/scheduled-tasks/${id}/tasks`,
  SCHEDULE_OPERATIONS: '/scheduled-tasks/operations',

  // ============ 进程纳管 (SPEC_PROCESS_MANAGEMENT §7.1) ============
  // 老进程全量 list 端点已随 OPTIONS 通道统一 (SPEC_OPTION_CHANNEL §4.3)
  PROCESS_PAGE: '/process/page',
  PROCESS_STATE_COUNTS: '/process/state-counts',
  PROCESS_GET: (id: string) => `/process/${id}`,
  PROCESS_CREATE: '/process',
  PROCESS_UPDATE: (id: string) => `/process/${id}`,
  PROCESS_DELETE: (id: string) => `/process/${id}`,
  PROCESS_TEST_PATTERNS: (id: string) => `/process/${id}/test-patterns`,
  PROCESS_CHECK_DEPLOY_PATH: '/process/check-deploy-path',
  PROCESS_MATCH_PATTERNS: (id: string) => `/process/${id}/match-patterns`,
  PROCESS_CONFIRM_BIND: (id: string) => `/process/${id}/confirm-bind`,
  PROCESS_HEALTH_CHECK: (id: string) => `/process/${id}/health-check`,
  // 扩展信息采集 (V40, 展示专用): collect-detail=同步采集+落库, extra-info=读存量快照
  PROCESS_COLLECT_DETAIL: (id: string) => `/process/${id}/collect-detail`,
  PROCESS_EXTRA_INFO: (id: string) => `/process/${id}/extra-info`,
  PROCESS_START: (id: string) => `/process/${id}/start`,
  PROCESS_STOP: (id: string) => `/process/${id}/stop`,
  PROCESS_RESTART: (id: string) => `/process/${id}/restart`,
  // 服务批量操作 (2026-10-27, 三段式: /resource/action/batch)
  PROCESS_BATCH_START: '/process/start/batch',
  PROCESS_BATCH_STOP: '/process/stop/batch',
  PROCESS_BATCH_RESTART: '/process/restart/batch',
  PROCESS_BATCH_BIND: '/process/bind/batch',
  // 服务标签绑定 (1:n, 全量替换)
  PROCESS_LABELS_GET: (id: string) => `/process/${id}/labels`,
  PROCESS_LABELS_UPDATE: (id: string) => `/process/${id}/labels`,
  // process op 子项 (任务详情页命令记录)
  PROCESS_OP_ITEMS_BY_TASK: '/process/op-items',
  PROCESS_OP_ITEM_GET: (itemId: string) => `/process/op-items/${itemId}`,

  // ============ systemd 服务纳管 (V10, 与进程纳管平行) ============
  SYSTEMD_PAGE: '/systemd/page',
  SYSTEMD_STATE_COUNTS: '/systemd/state-counts',
  SYSTEMD_GET: (id: string) => `/systemd/${id}`,
  SYSTEMD_CREATE: '/systemd',
  SYSTEMD_UPDATE: (id: string) => `/systemd/${id}`,
  SYSTEMD_DELETE: (id: string) => `/systemd/${id}`,
  // 变更操作 (异步 task)
  SYSTEMD_START: (id: string) => `/systemd/${id}/start`,
  SYSTEMD_STOP: (id: string) => `/systemd/${id}/stop`,
  SYSTEMD_RESTART: (id: string) => `/systemd/${id}/restart`,
  // 同步探活 (阻塞返回最新状态, 失败也返 200 落 lastSyncError)
  SYSTEMD_STATUS_SYNC: (id: string) => `/systemd/${id}/status-sync`,
  // 远端 unit 发现 (纳管创建页候选)
  SYSTEMD_DISCOVER_UNITS: '/systemd/discover-units',
  // 服务标签绑定 (1:n, 全量替换; 共用 process_label 标签定义)
  SYSTEMD_LABELS_GET: (id: string) => `/systemd/${id}/labels`,
  SYSTEMD_LABELS_UPDATE: (id: string) => `/systemd/${id}/labels`,
  // systemd op 子项 (任务详情页命令记录)
  SYSTEMD_OP_ITEMS_BY_TASK: '/systemd/op-items',
  SYSTEMD_OP_ITEM_GET: (itemId: string) => `/systemd/op-items/${itemId}`,

  // ============ 服务标签 (V9: 独立于 host_label / account_label) ============
  // 全量 list 端点已随 OPTIONS 通道统一 (SPEC_OPTION_CHANNEL §4.3); page/CRUD/usage 保留
  PROCESS_LABEL_PAGE: '/process-label/page',
  PROCESS_LABEL_GET: (id: string) => `/process-label/${id}`,
  PROCESS_LABEL_CREATE: '/process-label',
  PROCESS_LABEL_UPDATE: (id: string) => `/process-label/${id}`,
  PROCESS_LABEL_DELETE: (id: string) => `/process-label/${id}`,
  PROCESS_LABEL_USAGE: (id: string) => `/process-label/${id}/usage`,

  // ============ 文件管理 (SPEC_FILE_MANAGEMENT, 全部同步端点, 拒 GUEST) ============
  FILE_SCOPE: '/files/scope',
  FILE_LIST: '/files/list',
  FILE_PREVIEW: '/files/preview',
  /** 大日志末尾快照 (PROPOSAL_FILE_TAIL §9, 只读 + 手动刷新) */
  FILE_TAIL: '/files/tail',
  /** 换一次性下载票据 (走正常 header 鉴权) */
  FILE_DOWNLOAD_TICKET: '/files/download-ticket',
  /** 票据下载 — 浏览器原生导航触发, 无法带 header, 鉴权走 query ticket (与 WS 同机制) */
  FILE_DOWNLOAD: '/files/download',
  FILE_UPLOAD: '/files/upload',
  /** 上传前同名预检 (只发文件名, 不发内容) */
  FILE_UPLOAD_PRECHECK: '/files/upload-precheck',
  FILE_CONTENT: '/files/content',
  FILE_MKDIR: '/files/mkdir',
  FILE_RENAME: '/files/rename',
  /** 复制到指定目录 (文件或目录, 可改名) */
  FILE_COPY: '/files/copy',
  /** 移动到指定目录 (文件或目录, 可改名) */
  FILE_MOVE: '/files/move',
  FILE_CHMOD: '/files/chmod',
  FILE_DELETE_PREVIEW: '/files/delete-preview',
  /** 执行删除 (body 带 confirm=「删除」) */
  FILE_DELETE: '/files',

  // ============ 文件分发 (SPEC_FILE_DISTRIBUTION, distribution/ 包, 拒 GUEST) ============
  FILE_DIST_TEMPLATE: '/file-dist/template',
  FILE_DIST_IMPORT: '/file-dist/import',
  FILE_DIST_TASKS: '/file-dist/tasks',
  FILE_DIST_TASK_GET: (taskId: string) => `/file-dist/${taskId}`,
  FILE_DIST_PREFLIGHT: (taskId: string) => `/file-dist/${taskId}/preflight`,
  FILE_DIST_ROWS: (taskId: string) => `/file-dist/${taskId}/rows`,
  FILE_DIST_SUBMIT: (taskId: string) => `/file-dist/${taskId}/submit`,
  FILE_DIST_ROW_GET: (taskId: string, itemId: string) => `/file-dist/${taskId}/rows/${itemId}`,
  FILE_DIST_CANCEL: (taskId: string) => `/file-dist/${taskId}/cancel`,
  FILE_DIST_DELETE: (taskId: string) => `/file-dist/${taskId}`,

  // ============ 服务拓扑 (SPEC_SERVICE_TOPOLOGY, topology/ 包, 拒 GUEST) ============
  TOPO_OVERVIEW: '/topo/overview',
  TOPO_DOMAIN_LIST: '/topo/domains',
  TOPO_DOMAIN_CREATE: '/topo/domains',
  TOPO_DOMAIN_UPDATE: (id: string) => `/topo/domains/${id}`,
  TOPO_DOMAIN_DELETE: (id: string) => `/topo/domains/${id}`,
  TOPO_DOMAIN_ASSIGN_CLUSTERS: '/topo/domains/clusters/assign',
  TOPO_DOMAIN_ASSIGN_SERVICES: '/topo/domains/services/assign',
  TOPO_CLUSTER_PAGE: '/topo/clusters/page',
  TOPO_CLUSTER_CREATE: '/topo/clusters',
  TOPO_CLUSTER_UPDATE: (id: string) => `/topo/clusters/${id}`,
  TOPO_CLUSTER_DELETE: (id: string) => `/topo/clusters/${id}`,
  TOPO_SERVICE_PAGE: '/topo/services/page',
  TOPO_SERVICE_CREATE: '/topo/services',
  TOPO_SERVICE_UPDATE: (id: string) => `/topo/services/${id}`,
  TOPO_SERVICE_DELETE: (id: string) => `/topo/services/${id}`,
  TOPO_INSTANCES_PAGE: '/topo/instances/page',
  TOPO_INSTANCES_CANDIDATES: '/topo/instances/candidates',
  TOPO_INSTANCE_BIND: '/topo/instances/bind',
  TOPO_INSTANCE_UNBIND: '/topo/instances/unbind',
  TOPO_INSTANCE_UPDATE: (id: string) => `/topo/instances/${id}`,
  TOPO_INSTANCE_MEMBERSHIP_ADD: (id: string) => `/topo/instances/${id}/clusters`,
  TOPO_INSTANCE_MEMBERSHIP_REMOVE: (id: string, clusterId: string) => `/topo/instances/${id}/clusters/${clusterId}`,
  TOPO_INSTANCE_BATCH_CLUSTERS: '/topo/instances/batch-clusters',

  // ============ 服务发版与回滚 (SPEC_RELEASE_ROLLBACK, release/ 包, 拒 GUEST) ============
  RELEASE_TASK_CREATE: '/release/tasks',
  RELEASE_TASK_PAGE: '/release/tasks/page',
  RELEASE_TASK_GET: (id: string) => `/release/tasks/${id}`,
  RELEASE_TASK_ITEMS: (id: string) => `/release/tasks/${id}/items`,
  RELEASE_TASK_ITEM_GET: (id: string, itemId: string) => `/release/tasks/${id}/items/${itemId}`,
  RELEASE_TASK_DISTRIBUTE: (id: string) => `/release/tasks/${id}/distribute`,
  RELEASE_TASK_RESTART: (id: string) => `/release/tasks/${id}/restart`,
  RELEASE_TASK_CANCEL: (id: string) => `/release/tasks/${id}/cancel`,
  RELEASE_TASK_ROLLBACK: (id: string) => `/release/tasks/${id}/rollback`,
  RELEASE_TASK_RECREATE_FAILED: (id: string) => `/release/tasks/${id}/recreate-failed`,
  RELEASE_TASK_DELETE: (id: string) => `/release/tasks/${id}`,
  // 版本包三步流: 建包 → 追加文件 → 定稿 (v2 §3; 向导不再上传)
  RELEASE_ARTIFACT_CREATE: '/release/artifacts',
  RELEASE_ARTIFACT_GET: (id: string) => `/release/artifacts/${id}`,
  RELEASE_ARTIFACT_ADD_FILE: (id: string) => `/release/artifacts/${id}/files`,
  RELEASE_ARTIFACT_REMOVE_FILE: (id: string, fileName: string) =>
    `/release/artifacts/${id}/files/${encodeURIComponent(fileName)}`,
  RELEASE_ARTIFACT_FINALIZE: (id: string) => `/release/artifacts/${id}/finalize`,
  RELEASE_ARTIFACT_PAGE: '/release/artifacts/page',
  RELEASE_ARTIFACT_DELETE: (id: string) => `/release/artifacts/${id}`,
  RELEASE_PREVIEW_RESOLVE: '/release/preview/resolve',
  RELEASE_PREVIEW_LIST_DIRS: '/release/preview/list-dirs',
  RELEASE_PREVIEW_PROBE: '/release/preview/probe',
  RELEASE_CURRENT_VERSIONS: '/release/current-versions',
  // ============ 服务重启 (SPEC_RESTART, restart/ 包, 拒 GUEST) ============
  RESTART_TASK_CREATE: '/restart/tasks',
  RESTART_TASK_PAGE: '/restart/tasks/page',
  RESTART_TASK_GET: (id: string) => `/restart/tasks/${id}`,
  RESTART_TASK_ITEMS: (id: string) => `/restart/tasks/${id}/items`,
  RESTART_TASK_ITEM_GET: (id: string, itemId: string) => `/restart/tasks/${id}/items/${itemId}`,
  RESTART_TASK_START: (id: string) => `/restart/tasks/${id}/start`,
  RESTART_TASK_CANCEL: (id: string) => `/restart/tasks/${id}/cancel`,
  RESTART_TASK_DELETE: (id: string) => `/restart/tasks/${id}`,

  // ============ 引用数据统一查询通道 (SPEC_OPTION_CHANNEL §3; 统一入口 GET /options/{type}, option:read) ============
  OPTIONS: (type: string) => `/options/${type}`,
  OPTION_TYPES: '/options',

  // ============ 工作台 (四域总体统计) ============
  WORKBENCH_OVERVIEW: '/workbench/overview'
} as const
