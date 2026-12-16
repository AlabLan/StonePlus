package io.github.alablan.stoneplus.process.entity;

import io.github.alablan.stoneplus.common.base.BaseEntity;
import com.baomidou.mybatisplus.annotation.FieldStrategy;
import com.baomidou.mybatisplus.annotation.TableField;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;
import lombok.EqualsAndHashCode;

import java.io.Serial;
import java.time.Instant;

/**
 * 远端进程纳管主表 (1 行 = 1 个被纳管的远端进程).
 * <p>
 * 详见 {@code docs/SPEC_PROCESS_MANAGEMENT.md §2.1} — 26 字段,
 * 设计目标: 用最少的业务态覆盖所有远端进程纳管场景
 * (Java / Tomcat / 任何二进制 / 自定义 shell 脚本).
 *
 * <h2>核心字段分组</h2>
 * <ul>
 *     <li>归属: {@code hostId} / {@code accountId}</li>
 *     <li>用户配置: {@code name} / {@code entryMode} / {@code deployPath} /
 *     {@code execStart} / {@code execStop} / {@code matchPatterns}</li>
 *     <li>业务状态: {@code businessState} / {@code mainPid} (DRAFT/READY 阶段为 null)</li>
 *     <li>进程身份 (v2 探活): {@code processUser} / {@code processCwd} /
 *     {@code processStartTime} / {@code pinnedCmdline}</li>
 *     <li>审计: {@code lastMatchCount} / {@code lastChangeCode} /
 *     {@code lastChangeMessage} / {@code lastRestartAt} / {@code lastRestartCount}</li>
 * </ul>
 *
 * <h2>JSON 列</h2>
 * {@code matchPatterns} (JSON 数组, 链式 grep 字符串列表) 由 Service 层用
 * {@link io.github.alablan.stoneplus.common.util.JsonUtils} 序列化/反序列化,
 * 不在 DB 层做 JSON 结构校验.
 *
 * <h2>字段策略</h2>
 * 大部分可空字段使用默认 {@link FieldStrategy#NOT_NULL} (setXxx(null) 不写库).
 * 需要"成功=清空=null"语义时使用 {@link FieldStrategy#ALWAYS},
 * 例如 {@link #lastChangeMessage} 后续重启会刷新.
 *
 * <h2>不维护外键</h2>
 * 无外键约束, 级联删除在 {@code @Transactional} 业务层手工保证
 * (host 删 → 级联清 process_managed; 参考 SPEC §9.3).
 *
 * @author Yanglf
 */
@Data
@EqualsAndHashCode(callSuper = true)
@TableName("process_managed")
public class ProcessManaged extends BaseEntity {

    @Serial
    private static final long serialVersionUID = 1L;

    /** 所属 host.id (逻辑外键) */
    @TableField("host_id")
    private String hostId;

    /** 所属 host_account.id (逻辑外键, SSH 执行账号) */
    @TableField("account_id")
    private String accountId;

    /** 纳管服务名 (同 host 同账号下唯一, 用于 UI 展示; V26 收窄唯一域) */
    @TableField("name")
    private String name;

    /**
     * 创建入口 (running / pending), 仅记录用户创建入口, 不影响状态机.
     * <p>
     * 详见 {@link ProcessEntryMode}.
     */
    @TableField("entry_mode")
    private ProcessEntryMode entryMode;

    /**
     * 部署目录 (CRUD 层校验无空格/特殊字符, 启动时不再 shellQuote).
     * <p>
     * 字段策略强制 ALWAYS: 启动时 update 允许 null 占位 (e.g. 极端场景没有 deploy 目录),
     * 但 v1 业务要求必填, Service 层在 create 阶段硬校验非空.
     */
    @TableField(value = "deploy_path", updateStrategy = FieldStrategy.ALWAYS)
    private String deployPath;

    /** 启动命令 (entry_mode=pending 时必填) */
    @TableField("exec_start")
    private String execStart;

    /** 停止命令 (支持 ${MAIN_PID} 占位符, 可空 = 框架默认 SIGTERM -> SIGKILL) */
    @TableField("exec_stop")
    private String execStop;

    /**
     * 特征数组 (链式 grep, AND 关系), JSON 字符串形式存储.
     * <p>
     * 字段类型 {@code String}, 内部是 JSON 数组 ({@code ["java","-jar","myapp.jar"]}).
     * Service 层用 {@link io.github.alablan.stoneplus.common.util.JsonUtils}
     * 序列化/反序列化 (与 {@code ScheduledTask.targetFilter} 同模式 —
     * MyBatis-Plus 不内置 List 自动 JSON 化).
     * 仅 match_patterns 参与匹配, deploy_path 不作为隐式特征.
     */
    @TableField("match_patterns")
    private String matchPatternsJson;

    /**
     * 排除特征数组 (v2, 2026-09-22) — 与 {@link #matchPatternsJson} 镜像语义: 必须全部"不含".
     * <p>
     * JSON 字符串形式存储 ({@code ["XX1.jar"]}), 可空 = 未配置; 参与远端 {@code grep -v} 链
     * (转义与防自匹配规则同包含特征). Service 层用 {@code JsonUtils} 序列化/反序列化.
     * <p>
     * 字段策略 ALWAYS: 支持"清空排除特征=null"落库 (NOT_NULL 策略下 setNull 不生成 SET 子句).
     */
    @TableField(value = "exclude_patterns", updateStrategy = FieldStrategy.ALWAYS)
    private String excludePatternsJson;

    /**
     * 工作目录特征 (v2, 2026-09-22) — 可空单值, 前缀目录语义:
     * 进程真实工作目录 (readlink /proc/&lt;pid&gt;/cwd) 等于该目录或位于其下.
     * <p>
     * 刻意不做多值 (不同目录即不同服务); <strong>不进 grep 链</strong> — ps 的 cwd 列
     * 部分机器显示 {@code -} 不可靠, 权威值必须先有 PID 才能读, 由
     * {@code ProcessPatternMatcher} 在 Java 侧后过滤 (realCwd 读不到 = 不命中, 宁可失明不可误绑).
     * <p>
     * 字段策略 ALWAYS: 支持"清空工作目录特征=null"落库.
     */
    @TableField(value = "cwd_pattern", updateStrategy = FieldStrategy.ALWAYS)
    private String cwdPattern;

    /** 5 业务态 (DRAFT/READY/ACTIVE/STOPPED/FAILED, 详见 {@link ProcessBusinessState}) */
    @TableField("business_state")
    private ProcessBusinessState businessState;

    /**
     * 当前绑定的主进程 PID (DRAFT/STOPPED/UNTRACKED 必为 null, READY 阶段候选=1
     * 但未 confirm-bind 也为 null).
     * <p>
     * ACTIVE 时有值, confirm-bind 阶段写入.
     * <p>
     * <strong>例外: FAILED 可保留 main_pid</strong> — 停止超时 / 重启 stop 阶段
     * 中止 (ALIVE) 时进程可能仍存活, PID 保留供再次停止与人工定位
     * ({@code applyStopFailure}, v4.1); 此路径同时走 clearIdentity,
     * "只有 ACTIVE 持身份"不变量不受影响.
     * <p>
     * 字段策略强制 ALWAYS: stop 成功 / 探活判定进程死时需"清空=null"落库 —
     * 默认 NOT_NULL 策略下 setMainPid(null) 不生成 SET 子句, DB 残留旧 PID (2026-08-28 实测 bug:
     * FAILED + PROCESS_DIED 但 main_pid 仍是旧值).
     */
    @TableField(value = "main_pid", updateStrategy = FieldStrategy.ALWAYS)
    private Integer mainPid;

    /**
     * 进程用户 (v2 探活身份比对; v1 只记录不消费).
     * <p>
     * 字段策略强制 ALWAYS: 不变量 "只有 ACTIVE 持有进程身份" (v3, 2026-09-09) —
     * 离开 ACTIVE (停止 / 判死 / 转追踪丢失) 时清空=null 落库;
     * 默认 NOT_NULL 策略下 setXxx(null) 不生成 SET 子句, 清空会静默失效.
     */
    @TableField(value = "process_user", updateStrategy = FieldStrategy.ALWAYS)
    private String processUser;

    /** 进程工作目录 (v2 探活身份比对; 同 {@link #processUser} 的 ALWAYS 策略与不变量) */
    @TableField(value = "process_cwd", updateStrategy = FieldStrategy.ALWAYS)
    private String processCwd;

    /**
     * 进程启动时间 UTC (v2 探活身份比对主判据; 同 {@link #processUser} 的 ALWAYS 策略与不变量).
     * <p>
     * 写入用 {@link io.github.alablan.stoneplus.common.handler.UtcInstantTypeHandler}.
     */
    @TableField(value = "process_start_time", updateStrategy = FieldStrategy.ALWAYS)
    private Instant processStartTime;

    /** 完整命令行 (v2 审计; 同 {@link #processUser} 的 ALWAYS 策略与不变量) */
    @TableField(value = "pinned_cmdline", updateStrategy = FieldStrategy.ALWAYS)
    private String pinnedCmdline;

    /**
     * 进程 TCP 监听端口 (JSON 数组字符串, e.g. {@code [8080, 9090]}; {@code null} = 未采集/未知,
     * {@code "[]"} = 进程存活但无可见监听).
     * <p>
     * 三态语义与 {@code process_cwd} 同模式 — <strong>仅展示, 不参与探活身份比对 /
     * 自动重绑判定</strong> (判定只依赖 start_time/user + 候选唯一性, 2026-09-01 设计决策:
     * 随机端口/不监听程序的重绑不应被端口不稳定破坏).
     * <p>
     * 写入: confirm-bind / start 自动绑定 / 探活 ALIVE·REBIND (跟随新 PID 重采);
     * 离开 ACTIVE 时清空 (v3 不变量 "只有 ACTIVE 持有进程身份", 与其他身份字段同策略 ALWAYS).
     * JSON 序列化由 Service 层用 {@code JsonUtils} 完成 (与 matchPatternsJson 同模式).
     */
    @TableField(value = "listening_ports", updateStrategy = FieldStrategy.ALWAYS)
    private String listeningPortsJson;

    /** 最近一次特征匹配候选数 (审计, 状态变更时刷新) */
    @TableField("last_match_count")
    private Integer lastMatchCount;

    /** 最近一次状态变更 code (15 种, 详见 {@link LastChangeCode}) */
    @TableField("last_change_code")
    private LastChangeCode lastChangeCode;

    /**
     * 最近一次状态变更 message.
     * <p>
     * 字段策略强制 ALWAYS: 状态变更允许刷新为空 message (例如单纯维护性更新).
     */
    @TableField(value = "last_change_message", updateStrategy = FieldStrategy.ALWAYS)
    private String lastChangeMessage;

    /**
     * 最近一次探活漂移自动重绑时间 UTC.
     * <p>
     * v3 语义 (2026-09-09): <strong>当前进程任期</strong>内的最后一次自动漂移重绑时刻 —
     * 仅探活漂移重绑 (BIND_REBIND_DRIFT) 写入; 新进程绑定 (start/restart/confirm-bind)
     * 与离开 ACTIVE 时清零=null. 不等于"进程重启时刻", 进程未必真的重启
     * (可能是 PID 复用/身份纠正触发). 用户手动 restart 链路不更新.
     * <p>
     * 字段策略强制 ALWAYS: 清零=null 需要落库 (NOT_NULL 策略下 setNull 不生成 SET 子句).
     * 写入用 {@link io.github.alablan.stoneplus.common.handler.UtcInstantTypeHandler}.
     */
    @TableField(value = "last_restart_at", updateStrategy = FieldStrategy.ALWAYS)
    private Instant lastRestartAt;

    /**
     * 漂移自动重绑累计次数 — v3 语义同 {@link #lastRestartAt}:
     * <strong>当前进程任期</strong>内探活自动重绑的次数, 新进程绑定 / 离开 ACTIVE 时清零.
     */
    @TableField("last_restart_count")
    private Integer lastRestartCount;

    /**
     * 当前运行进程是否以调试模式启动 (2026-09-10) — 三态, 对齐 systemd {@code last_sync_success} 模式:
     * <ul>
     *     <li>{@code null} = 非平台启动 (confirm-bind 强绑 / 守护拉起), 启动方式未知</li>
     *     <li>{@code false} = 正常启动 (stdout/stderr 丢弃)</li>
     *     <li>{@code true} = 调试启动 (输出重定向到部署目录 {@code .stoneplus-debug-start.log},
     *     覆盖写) — 前端据此展示 DEBUG 徽标 + banner 提醒「排障完成后恢复正常启动」</li>
     * </ul>
     * 生命周期挂 v3 任期不变量: 进入 ACTIVE 由启动链路按模式写入 (confirmBind 置 null),
     * 离开 ACTIVE ({@code clearIdentity}) 清空; 探活 ALIVE 刷新身份与 REBIND 换绑<strong>不碰</strong>
     * (REBIND 的新进程由守护拉起, 归属本就模糊, 保守保留提醒).
     * <p>
     * 字段策略强制 ALWAYS: 置 null 需落库 (NOT_NULL 策略下 setNull 不生成 SET 子句).
     */
    @TableField(value = "debug_running", updateStrategy = FieldStrategy.ALWAYS)
    private Boolean debugRunning;

    /**
     * 最近一次探活执行时刻 UTC (2026-09-10, 对齐 systemd {@code last_sync_at} 模式).
     * <p>
     * 语义边界: 表达「最近一次真正执行探测并拿到结论的时刻」 — ALIVE / REBIND / FAILED /
     * DRIFT_MULTI 四种结论都刷新 (进程死亡也是探测的成功答案); SSH 层失败 (连不上/命令失败,
     * 拿不到答案) 与 SKIPPED (非 ACTIVE/无 PID) <strong>不刷新</strong> — 手动与定时探活
     * 收敛到同一组 {@code applyHealthCheck*} 写库方法, 两条入口自动覆盖.
     * <p>
     * 字段策略强制 ALWAYS (快照语义一致性); 写入用
     * {@link io.github.alablan.stoneplus.common.handler.UtcInstantTypeHandler}.
     */
    @TableField(value = "last_health_check_at", updateStrategy = FieldStrategy.ALWAYS)
    private Instant lastHealthCheckAt;
}