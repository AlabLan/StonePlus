package io.github.alablan.stoneplus.common.response;

import lombok.Getter;

/**
 * 业务响应码枚举.
 * <p>
 * 编码规则:
 * <ul>
 *     <li>0      - 成功</li>
 *     <li>1xxxx  - 通用 HTTP / 系统错误</li>
 *     <li>3xxxx  - 主机 / SSH 错误</li>
 * </ul>
 *
 * <h2>关于下划线数字字面量 (e.g. {@code 10_000})</h2>
 * <p>
 * Java 7+ 支持在数字字面量中用 {@code _} 分隔, 编译器会直接忽略, 不影响值:
 * <ul>
 *     <li>{@code 10_000} 等于 {@code 10000}</li>
 *     <li>{@code 30_000} 等于 {@code 30000}</li>
 * </ul>
 * <p>
 * 本类大量使用 {@code 1_xxxx} / {@code 3_xxxx} 形式书写错误码, 纯粹是为了把
 * "5 位编码 (首位=大类, 后 4 位=具体)" 对齐, 一眼看清数值. 实际值与不用下划线无任何差异.
 * <p>
 * 约束: 下划线只能放在数字之间, 不能在开头/结尾/小数点旁.
 *
 * @author Yanglf
 */
@Getter
public enum ResultCode {

    SUCCESS(0, "操作成功"),
    FAIL(1, "操作失败"),

    // ============ 1xxxx 通用 ============
    BAD_REQUEST(10_000, "请求参数错误"),
    VALIDATION_ERROR(10_001, "参数校验失败"),
    UNAUTHORIZED(10_002, "未登录或登录已过期"),
    FORBIDDEN(10_003, "无访问权限"),
    NOT_FOUND(10_004, "资源不存在"),
    METHOD_NOT_ALLOWED(10_005, "请求方法不被允许"),
    INTERNAL_ERROR(10_006, "服务器内部错误"),
    SERVICE_UNAVAILABLE(10_007, "服务暂不可用"),
    RATE_LIMIT(10_008, "请求过于频繁"),

    // ============ 3xxxx 主机 / SSH ============
    HOST_NOT_FOUND(30_000, "主机不存在"),
    HOST_IP_DUPLICATE(30_001, "主机 IP 已存在"),
    HOST_ACCOUNT_NOT_FOUND(30_010, "主机账号不存在"),
    HOST_ACCOUNT_DUPLICATE(30_011, "该机器上已存在同名账号"),
    HOST_ACCOUNT_TYPE_REQUIRED(30_012, "账号类型必填"),
    /**
     * 密码为空或仅含空白字符.
     * <p>
     * 判定在 {@code HostCredentialService.encrypt} 收口点执行 —— 该处会先去除首尾
     * "空白类"字符 (含全角空格 U+3000、NBSP U+00A0 等 {@code String.trim()} 覆盖不到的),
     * 再去后为空即拒绝. 见该方法的 javadoc.
     */
    HOST_ACCOUNT_PASSWORD_BLANK(30_013, "密码不能为空或仅含空白字符"),
    NO_SUDO_OPERATOR(30_020, "无可用账号执行特权操作"),
    IMPORT_TASK_NOT_FOUND(30_030, "导入任务不存在"),
    IMPORT_FILE_INVALID(30_031, "Excel 文件无效或无数据"),
    HOST_LABEL_NOT_FOUND(30_040, "主机标签不存在"),
    HOST_LABEL_NAME_DUPLICATE(30_041, "标签名称已存在"),
    ACCOUNT_LABEL_NOT_FOUND(30_042, "账号标签不存在"),
    ACCOUNT_LABEL_NAME_DUPLICATE(30_043, "账号标签名称已存在"),
    PROCESS_LABEL_NOT_FOUND(30_044, "服务标签不存在"),
    PROCESS_LABEL_NAME_DUPLICATE(30_045, "服务标签名称已存在"),
    HOST_CONNECT_FAILED(30_100, "SSH 连接失败"),
    HOST_AUTH_FAILED(30_101, "SSH 认证失败"),
    HOST_TIMEOUT(30_102, "SSH 操作超时"),
    HOST_EXEC_FAILED(30_103, "命令执行失败"),
    HOST_PERMISSION_DENIED(30_104, "主机权限不足"),
    // ============ 30_05x 通用任务 ============
    TASK_NOT_FOUND(30_050, "任务不存在"),
    TASK_NOT_RETRYABLE(30_051, "任务不可重试 (状态非 FAILED 或已达 max_retry)"),
    TASK_NOT_CANCELLABLE(30_052, "任务不可取消 (状态非 PENDING/RUNNING)"),
    TASK_OPERATION_NOT_FOUND(30_053, "未注册的 SshOperation"),
    TASK_ITEM_NOT_FOUND(30_054, "任务子项不存在"),
    TASK_CONFIG_INVALID(30_055, "任务 config 无效"),
    // ============ 30_06x 定时调度 ============
    SCHEDULE_NOT_FOUND(30_060, "定时调度不存在"),
    SCHEDULE_CRON_INVALID(30_061, "cron 表达式非法"),
    SCHEDULE_TARGET_INVALID(30_062, "定时调度目标不合法"),
    // ============ 30_07x 进程纳管 (process_managed, SPEC §2) ============
    PROCESS_MANAGED_NOT_FOUND(30_070, "进程纳管不存在"),
    PROCESS_MANAGED_NAME_DUPLICATE(30_071, "同主机同账号下已存在同名纳管"),
    PROCESS_MANAGED_DEPLOY_PATH_INVALID(30_072, "部署路径含空格或 shell 元字符"),
    PROCESS_MANAGED_HOST_DISABLED(30_073, "主机已禁用, 不可纳管"),
    PROCESS_MANAGED_ACCOUNT_NOT_BELONG(30_074, "账号不属于指定主机"),
    PROCESS_MANAGED_ACTIVE_CANNOT_DELETE(30_075, "运行中进程请先停止再删除"),  // v4 (2026-09-01) 不再抛: 任何状态均可强制删除 (前端确认框提示孤儿语义); 保留枚举兼容存量引用
    PROCESS_MANAGED_EXEC_START_REQUIRED(30_076, "纳管后启动模式必须填写启动命令"),
    PROCESS_MANAGED_PATTERNS_EMPTY(30_077, "特征不能为空"),
    PROCESS_MANAGED_NOT_READY(30_078, "纳管不处于 READY 状态, 不可 confirm-bind"),
    PROCESS_MANAGED_CONFIRM_BIND_REJECTED(30_079, "服务端再匹候选数 ≠ 1, 拒绝绑定"),
    PROCESS_MANAGED_ACTIVE_CANNOT_START(30_080, "进程已在运行, 不可重复启动"),
    PROCESS_MANAGED_NOT_ACTIVE_CANNOT_STOP(30_081, "纳管不处于 ACTIVE 状态, 不可停止"),
    PROCESS_MANAGED_NOT_RESTARTABLE(30_082, "当前状态不可重启 (仅 ACTIVE/READY/STOPPED/FAILED)"),
    PROCESS_MANAGED_PATTERNS_NOT_UNIQUE(30_083, "服务端再匹候选数 ≠ 1, 拒绝保存特征"),
    PROCESS_MANAGED_NAME_INVALID(30_084, "服务名不能为空"),
    PROCESS_STOP_OBSERVE_SECONDS_INVALID(30_085, "停止观察秒数非法 (仅支持 0 = 不观察, 或 1-120)"),
    PROCESS_MANAGED_PATTERNS_INVALID(30_086, "特征配置不合法"),
    PROCESS_MANAGED_DEPLOY_PATH_IMMUTABLE(30_087, "部署路径不可修改, 如需迁移请删除后重新纳管"),
    PROCESS_MANAGED_DEPLOY_PATH_DUPLICATE(30_088, "该主机该账号下已有服务纳管了此部署路径"),
    /**
     * 单删纳管被服务拓扑拦截 (V32): 该纳管已归属拓扑服务, 直接删除会留下悬空归属.
     * 消息带绑定摘要 (服务名 + 集群), 引导先解绑; 主机/账号级联删除不走此拦截 (静默清理).
     */
    PROCESS_TOPOLOGY_BOUND(30_089, "该实例已加入服务集，请先移出后再删除"),
    // ============ 30_09x systemd 服务纳管 (systemd_service) ============
    SYSTEMD_SERVICE_NOT_FOUND(30_090, "systemd 服务纳管不存在"),
    SYSTEMD_UNIT_NAME_INVALID(30_091, "unit 名非法 (字符集 [A-Za-z0-9@:_.-], 不以 -/. 开头, ≤255)"),
    SYSTEMD_UNIT_DUPLICATE(30_092, "同主机下已纳管相同 unit"),
    SYSTEMD_ACCOUNT_NO_PRIVILEGE(30_093, "账号无 sudo/root 权限, 不可执行启停重启"),
    SYSTEMD_ALREADY_RUNNING(30_094, "服务已在运行, 不可重复启动"),
    SYSTEMD_ALREADY_STOPPED(30_095, "服务已停止, 不可重复停止"),
    SYSTEMD_UNIT_UNMANAGEABLE(30_096, "unit 不可管理 (not-found / masked), 不可变更"),
    SYSTEMD_STATE_NOT_ACTIONABLE(30_097, "当前业务态仅可探活 (UNKNOWN 未安装 / UNTRACKED 已丢失), 不可启停重启"),
    SYSTEMD_STATE_TRANSIENT(30_098, "服务处于变更中 (TRANSIENT), 请等待收敛后再操作"),
    SYSTEMD_RUNNING_CANNOT_DELETE(30_099, "运行中服务请先停止再删除"),  // v4 (2026-09-01) 不再抛: 任何状态可强制删除 (unit 由 systemd 托管, 删除记录只是平台不再管理); 保留枚举兼容存量引用
    // ============ 30_11x 文件管理 (file/, SPEC_FILE_MANAGEMENT §5.3) ============
    FILE_NOT_FOUND(30_110, "文件或目录不存在"),
    FILE_PERMISSION_DENIED(30_111, "权限不足"),
    FILE_OPERATION_FAILED(30_112, "文件操作失败"),
    FILE_PATH_INVALID(30_113, "路径不合法"),
    FILE_PATH_OUT_OF_SCOPE(30_114, "路径超出允许范围"),
    FILE_ALREADY_EXISTS(30_115, "同名文件已存在"),
    FILE_NOT_TEXT(30_116, "这是二进制文件, 无法在线编辑"),
    FILE_TYPE_UNDETECTED(30_117, "无法判断此文件是否为文本文件, 已阻止编辑以避免损坏"),
    FILE_CONTENT_CONFLICT(30_118, "文件自打开后已被修改, 请刷新后重试"),
    FILE_TOO_LARGE(30_119, "文件过大, 请下载后本地编辑"),
    FILE_DELETE_TOO_MANY(30_120, "待删条目过多, 请通过终端处理"),
    FILE_CONFIRM_REQUIRED(30_121, "删除确认词不正确"),
    FILE_NO_SPACE(30_122, "磁盘空间不足"),
    FILE_OP_UNSUPPORTED(30_123, "服务器不支持此操作"),
    FILE_SCOPE_UNRESOLVED(30_124, "无法确定文件入口根目录"),
    // ============ 30_12x 文件管理 · sudo 高权限通道 (V13.5) ============
    /**
     * 账号类型为 NORMAL — 没有 sudo 能力, 高权限文件操作不可用.
     * <p>
     * 判定口径与 {@link #SYSTEMD_ACCOUNT_NO_PRIVILEGE}(30_093) 完全一致: 只读
     * {@code host_account.account_type}, 不做运行时探测. 前端据此置灰菜单项,
     * 后端每次请求独立复核 (不信任前端传来的 elevated 标记).
     */
    FILE_NO_SUDO_PRIVILEGE(30_125, "账号无 sudo/root 权限, 不可使用高权限文件操作"),
    /**
     * sudo 认证失败 (stderr 出现 "incorrect password" / "sorry, try again").
     * <p>
     * 注意: 登录本身已成功 —— 出现此错说明该账号的 sudo 密码与登录密码不一致,
     * 或 sudoers 要求了其它认证方式 (如 OTP). 文案必须说清, 否则用户会以为"密码填错了".
     */
    FILE_SUDO_AUTH_FAILED(30_126, "sudo 认证失败: 该账号的 sudo 密码与登录密码不一致, 或需要其它认证方式"),
    /**
     * 远端 sudoers 配置了 {@code Defaults requiretty} — 非交互通道拿不到 tty, sudo 直接拒绝.
     * <p>
     * 这是主机侧配置, 平台不做解法建议 (与 SPEC §5.3 一致), 只说明事实并引导走远程终端.
     */
    FILE_SUDO_REQUIRE_TTY(30_127, "远端 sudo 要求交互终端 (Defaults requiretty), 本功能无法提权, 请使用远程终端"),
    // ============ 30_13x 主机侧改密 (changePassword, SPEC_CHANGE_PASSWORD §5) ============
    /**
     * 新密码不满足 {@code PasswordPolicy} (长度 6-64 / 大小写数字各 ≥1, 符号可选 / 禁 {@code :} 与换行控制字符).
     * <p>
     * 刻意不复用 {@link #USER_PASSWORD_WEAK}(40_011): 那是<b>平台登录密码</b>域 (8 位 + 字母数字),
     * 与主机侧 chpasswd 的复杂度要求是两套规则 —— 复用会把"主机密码策略"的报错说成"平台账号密码太弱",
     * 让用户改错地方.
     */
    CHANGE_PASSWORD_POLICY_INVALID(30_130, "新密码不满足密码策略"),
    /** 目标清单为空 (batch 未传 targets / 解析后无账号). */
    CHANGE_PASSWORD_TARGET_EMPTY(30_131, "改密目标为空"),
    /** 导出预览无可写行 (targets 为空, 或不满足策略的行全部被拒). */
    CHANGE_PASSWORD_EXPORT_EMPTY(30_132, "没有可导出的改密目标"),
    // ============ 30_14x 文件分发 (distribution/, SPEC_FILE_DISTRIBUTION) ============
    /** 分发任务不存在 (含 id 写错 / 已删除) */
    FILE_DIST_TASK_NOT_FOUND(30_140, "分发任务不存在"),
    /** 状态不允许该操作 (如非 DRAFT 提交执行 / 非 DRAFT 覆盖重传 / 终态取消) */
    FILE_DIST_INVALID_STATE(30_141, "当前状态不允许此操作"),
    /** Excel 文件无效 (读不了 / 无数据行 / 超行数上限) */
    FILE_DIST_IMPORT_INVALID(30_142, "Excel 文件无效"),
    /** 从未预检 (或最近一次预检后行集已变化) 时提交执行被拒 */
    FILE_DIST_PREFLIGHT_REQUIRED(30_143, "请先完成预检再提交执行"),
    /** 没有任何可执行行 (全部 INVALID) */
    FILE_DIST_NO_EXECUTABLE_ROW(30_144, "没有可执行的行, 请修正后重新上传 Excel"),
    /** 行不存在 */
    FILE_DIST_ROW_NOT_FOUND(30_145, "分发行不存在"),
    // ============ 30_15x 服务拓扑 (topology/, SPEC_SERVICE_TOPOLOGY) ============
    /** 集群不存在 (含 id 写错 / 已删除) */
    TOPOLOGY_CLUSTER_NOT_FOUND(30_150, "集群不存在"),
    /** 逻辑服务不存在 (含 id 写错 / 已删除) */
    TOPOLOGY_SERVICE_NOT_FOUND(30_151, "服务集不存在"),
    /** 实例绑定不存在 (含 id 写错 / 已解绑) */
    TOPOLOGY_INSTANCE_NOT_FOUND(30_152, "实例不存在"),
    /** 集群名重复 (uk_cluster_name 前置查重, DB uk 兜底) */
    TOPOLOGY_CLUSTER_NAME_DUPLICATE(30_153, "集群名称已存在"),
    /** 服务名重复 (uk_service_name 前置查重, DB uk 兜底) */
    TOPOLOGY_SERVICE_NAME_DUPLICATE(30_154, "服务集名称已存在"),
    /** 删集群拦截: 集群下仍有成员关系, 先移出再删 (无 force 参数, 对齐仓库删除语义) */
    TOPOLOGY_CLUSTER_NOT_EMPTY(30_155, "集群上仍有实例，请先移出后再删除"),
    /** 删服务拦截: 服务下仍有实例绑定, 先解绑再删 */
    TOPOLOGY_SERVICE_NOT_EMPTY(30_156, "服务集下仍有实例，请先移出后再删除"),
    /** 绑定拦截: 纳管已归属其他服务 (uk_process_id 全局唯一, 一个部署路径只属一个服务) */
    TOPOLOGY_PROCESS_ALREADY_BOUND(30_157, "该实例已加入其他服务集，请先调整所属服务集"),
    /** 绑定行级跳过: 目标纳管不存在 (可能已删除) */
    TOPOLOGY_PROCESS_NOT_FOUND(30_158, "通用服务不存在"),
    /** 成员关系不存在 (移除时配对缺失) */
    TOPOLOGY_MEMBER_NOT_FOUND(30_159, "实例不在该集群中"),
    // ============ 30_16x 服务发版 (release/, SPEC_RELEASE_ROLLBACK) ============
    /** 制品不存在 (含 id 写错 / 已删除) */
    RELEASE_ARTIFACT_NOT_FOUND(30_160, "制品不存在"),
    /** 同服务集版本号已存在 (uk_service_version 前置查重; 影子制品撞号走转正不走此码) */
    RELEASE_ARTIFACT_VERSION_DUPLICATE(30_161, "同服务集版本号已存在"),
    /** 删除拦截: 被在途单引用 / 仍是某实例当前版本 (I4 派生查询) */
    RELEASE_ARTIFACT_IN_USE(30_162, "制品仍被引用，无法删除"),
    /** 该服务集已有在途发布单 (I3, 在途态互斥), 提示单号 */
    RELEASE_SERVICE_BUSY(30_163, "该服务集已有在途发布单"),
    /** 状态机非法操作 (非 DRAFT 提交 / 状态已变化等) */
    RELEASE_INVALID_STATE(30_164, "当前状态不允许此操作"),
    /** 范围解析为空 (全被 DISABLED/不存在过滤) */
    RELEASE_SCOPE_EMPTY(30_165, "发版范围为空"),
    /** 范围非法 (跨服务集 / 含 DISABLED / 超上限 / CUSTOM id 不属该服务集) */
    RELEASE_SCOPE_INVALID(30_166, "发版范围非法"),
    /** 终解析与试算确认不一致 (漂移 / 有未确认多命中 / 有未解析行), 引导回试算 */
    RELEASE_RESOLVE_STALE(30_167, "远端实况已变化，请重新探测后再生成发布单"),
    /** 无任何可回滚行 (全部行无文件且无备份 manifest) */
    RELEASE_NOT_ROLLBACKABLE(30_168, "没有可回滚的实例行"),
    /** 闸门操作与批次状态不符 */
    RELEASE_BATCH_STATE_INVALID(30_169, "闸门操作与批次状态不符"),
    /** 影子制品 (无文件) 被选为发版目标 */
    RELEASE_ARTIFACT_FILE_MISSING(30_170, "该制品为存量登记（平台无文件），不能作为发版目标"),
    /** 引用未定稿/空包 (I10: 仅 FINALIZED 且 file_count ≥ 1 可作发版目标) */
    RELEASE_ARTIFACT_NOT_FINALIZED(30_174, "制品包未定稿或为空，不能作为发版目标"),
    /** finalize 时包内无文件 */
    RELEASE_ARTIFACT_EMPTY(30_175, "制品包内没有文件，无法定稿"),
    /** 同包文件名重复 (追加文件 / DRAFT 防重) */
    RELEASE_ARTIFACT_FILE_CONFLICT(30_176, "包内已存在同名文件"),
    // ============ 30_17x 业务域 (topology/, SPEC_SERVICE_DOMAIN) ============
    // 号段避开 30_16x 发版域 (并行分支合并撞号, 2026-11-23 合并时重排; 发版 v2
    // 续用 30_174-176, 30_171-173 归 topology 域)
    /** 业务域不存在 */
    TOPOLOGY_DOMAIN_NOT_FOUND(30_171, "业务域不存在"),
    /** 业务域名重复 (uk_domain_name 前置查重, DB uk 兜底) */
    TOPOLOGY_DOMAIN_NAME_DUPLICATE(30_172, "业务域名称已存在"),
    /** 删域拦截: 域下仍有集群或服务集, 先改归属再删 */
    TOPOLOGY_DOMAIN_NOT_EMPTY(30_173, "业务域下仍有集群或服务集，请先改归属后再删除"),
    // ============ 30_18x 服务重启 (restart/, SPEC_RESTART) ============
    /** 状态机违例 (非 DRAFT 开始重启 / 非 RUNNING 取消 / 单不存在) */
    RESTART_INVALID_STATE(30_180, "当前状态不允许此操作"),
    /** I3-R: 同服务集已有在途重启单或发布单 (双向互斥) */
    RESTART_SERVICE_BUSY(30_181, "该服务集已有在途重启单或发布单"),
    /** 范围解析结果为空 */
    RESTART_SCOPE_EMPTY(30_182, "重启范围为空"),
    /** 范围非法 (超上限 / CUSTOM 越界) */
    RESTART_SCOPE_INVALID(30_183, "重启范围非法"),

    PASSWORD_DECRYPT_FAILED(30_200, "密码解密失败"),
    PASSWORD_ENCRYPT_FAILED(30_201, "密码加密失败"),

    // ============ 4xxxx 用户 / 鉴权 (SPEC §7) ============
    /** 内部用 — 登录失败统一返回 UNAUTHORIZED 不暴露此码给前端 (防枚举) */
    USER_NOT_FOUND(40_000, "用户不存在"),
    USER_USERNAME_DUPLICATE(40_001, "用户名已存在"),
    USER_EMAIL_DUPLICATE(40_002, "邮箱已被注册"),
    USER_PHONE_DUPLICATE(40_003, "手机号已被注册"),
    USER_USERNAME_INVALID(40_010, "用户名格式不合法"),
    USER_PASSWORD_WEAK(40_011, "密码强度不足 (至少 8 位, 含字母与数字)"),
    USER_EMAIL_INVALID(40_012, "邮箱格式不合法"),
    USER_PHONE_INVALID(40_013, "手机号格式不合法"),
    USER_NOT_PENDING(40_020, "该用户不处于待审核状态"),
    USER_CANNOT_APPROVE_TO_ADMIN(40_021, "不能批准为管理员角色"),
    USER_CANNOT_LOCK_SELF(40_022, "不能锁定自己的账号"),
    USER_CANNOT_KICK_SELF(40_023, "不能强制下线自己"),
    // v3: 自杀保护语义已迁移到 ROLE_CANNOT_REMOVE_OWN_ADMIN (43_044), 40_024/40_025 退役.
    SESSION_KICK_BEFORE_INVALID(40_026, "批量踢出时长非法, 需大于 0 (支持 30d / 72h / 30m / 45s 或 ISO PT30M)"),
    USER_OLD_PASSWORD_INCORRECT(40_040, "原密码错误"),

    // ============ 43_04x 角色 (permission/, SPEC_PERMISSION_SYSTEM §5) ============
    /** 角色码不存在 (sys_role 查无此行). */
    ROLE_NOT_FOUND(43_040, "角色不存在"),
    /** 创建角色时 code 已被占用. */
    ROLE_CODE_DUPLICATE(43_041, "角色码已存在"),
    /** 内置角色 (GUEST/USER/POWER_USER/ADMIN) 不可改 code / 不可删除. */
    ROLE_BUILTIN_IMMUTABLE(43_042, "内置角色不可修改角色码或删除"),
    /** 角色码格式不合法 (大写字母/数字/下划线, 2-64 位). */
    ROLE_CODE_INVALID(43_043, "角色码格式不合法 (大写字母/数字/下划线, 2-64 位)"),
    /** 自杀保护: 不得移除自己全部 ADMIN 绑定. */
    ROLE_CANNOT_REMOVE_OWN_ADMIN(43_044, "不能移除自己的管理员角色绑定"),
    /** 分配的目标用户不存在. */
    ROLE_ASSIGN_USER_NOT_FOUND(43_045, "目标用户不存在"),
    /** v3: ADMIN 是唯一特殊角色, 角色定义不可修改或删除. */
    ROLE_ADMIN_IMMUTABLE(43_046, "ADMIN 角色不可修改或删除"),
    /** v3: 超管授权在任何授权编辑路径拒写 (grants 直改 / 草稿整集 / 快照恢复). */
    ROLE_ADMIN_GRANTS_IMMUTABLE(43_047, "超管授权不可编辑"),
    /** v3: 角色继承编辑形成环 (DFS 检测). */
    ROLE_INHERIT_CYCLE(43_048, "角色继承设置存在循环, 请调整后重试"),
    /** v3: ADMIN 不可作为父角色被继承. */
    ROLE_ADMIN_INHERIT_FORBIDDEN(43_049, "ADMIN 角色不可被继承, 不能作为父角色设置"),

    // ============ 43_05x 策略 (permission/, SPEC_PERMISSION_SYSTEM §5) ============
    /** 策略行不存在. */
    POLICY_NOT_FOUND(43_050, "策略不存在"),
    /** PUBLISHED 集内重复 (policy_type, sub_code, obj_code, rule_expr, eft) — Service 层强校验. */
    POLICY_DUPLICATE(43_051, "策略已存在 (重复授权)"),
    /** 权限点编码不在目录内 (含非法通配形式). */
    POLICY_PERM_CODE_INVALID(43_052, "权限点编码不存在或非法"),
    /** 已发布策略不可原地修改 (编辑须先克隆草稿 — Phase 2; Phase 1 仅整集直改). */
    POLICY_PUBLISHED_IMMUTABLE(43_053, "已发布策略不可修改"),
    /** 发布/仿真 DRAFT scope 时草稿区为空. */
    POLICY_NO_DRAFT(43_054, "草稿区为空, 没有可发布/预演的内容"),
    /** 草稿乐观锁冲突: 他人已改动草稿, 客户端 token 过期. */
    POLICY_DRAFT_CONFLICT(43_055, "草稿已被他人修改, 请刷新后重试"),
    /** 草稿内容为空集 (不允许把草稿清成全空后再发布). */
    POLICY_DRAFT_EMPTY(43_056, "草稿策略集不能为空"),
    /** 快照不存在. */
    SNAPSHOT_NOT_FOUND(43_057, "快照不存在"),
    /** 快照数据损坏 (JSON 解析失败/形态非法). */
    SNAPSHOT_DATA_INVALID(43_058, "快照数据损坏, 无法恢复"),

    // ============ 43_06x 仿真 (permission/, SPEC_PERMISSION_SYSTEM §5) ============
    /** 仿真目标不合法 (用户不存在/角色不存在/targetType 非法). */
    SIMULATE_TARGET_INVALID(43_060, "仿真目标不合法"),
    /** scope 非法 (仅 DRAFT / PUBLISHED). */
    SIMULATE_SCOPE_INVALID(43_061, "仿真 scope 非法 (仅 DRAFT / PUBLISHED)"),

    // ============ 43_06x 条件 (permission/, Phase 3 ABAC) ============
    /** 条件语法树非法或编译失败 (condition_json). */
    CONDITION_INVALID(43_062, "条件语法树非法或编译失败"),

    // ============ 43_06x 进程扩展信息采集 (process/, 展示专用) ============
    /** 扩展信息只对"运行中且有 PID"的纳管有意义 (非 ACTIVE / main_pid 空 → 无从采集). */
    PROCESS_DETAIL_COLLECT_NOT_ACTIVE(43_063, "纳管不处于 ACTIVE 状态或未绑定 PID, 无扩展信息可采集");

    private final int code;
    private final String message;

    ResultCode(int code, String message) {
        this.code = code;
        this.message = message;
    }
}
