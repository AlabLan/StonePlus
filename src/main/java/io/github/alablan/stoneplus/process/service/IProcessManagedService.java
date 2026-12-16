package io.github.alablan.stoneplus.process.service;

import io.github.alablan.stoneplus.common.base.PageQuery;
import io.github.alablan.stoneplus.common.base.PageResult;
import io.github.alablan.stoneplus.common.enums.LabelMatchMode;
import io.github.alablan.stoneplus.process.dto.PortFilterMode;
import io.github.alablan.stoneplus.process.dto.ProcessCandidateVO;
import io.github.alablan.stoneplus.process.entity.LastChangeCode;
import io.github.alablan.stoneplus.process.entity.ProcessBusinessState;
import io.github.alablan.stoneplus.process.entity.ProcessEntryMode;
import io.github.alablan.stoneplus.process.entity.ProcessManaged;
import io.github.alablan.stoneplus.process.service.internal.ProcessCandidate;

import java.util.List;
import java.util.Map;

/**
 * 远端进程纳管服务.
 * <p>
 * 范围: 进程纳管 (process_managed) 表的 CRUD + 校验 + 查询.
 * 启停 / 特征匹配 / PID 绑定见后续 v1 task 链路实现 (本次仅交付 CRUD 基线).
 * <p>
 * 删除语义: 真删 + 业务层级联.
 * <ul>
 *     <li>{@link #delete(String)} 真删单条 (ACTIVE 状态拒绝, 防孤儿进程)</li>
 *     <li>{@link #deleteByHostId(String)} host 删除时级联清该 host 下所有纳管 (内部用)</li>
 *     <li>{@link #deleteByAccountId(String)} account 删除时级联清该 account 下所有纳管 (内部用)</li>
 * </ul>
 *
 * <h2>v1 字段落库边界 (本次实现)</h2>
 * <ul>
 *     <li>create/update 只写用户配置 (hostId / accountId / name / entryMode / deployPath / execStart / execStop / matchPatterns)</li>
 *     <li>业务态字段 (businessState / mainPid / processUser / processCwd / processStartTime / pinnedCmdline / lastMatchCount / lastChangeCode / lastChangeMessage / lastRestartAt / lastRestartCount) 由 start/confirm-bind/stop/探活 链路写入</li>
 *     <li>lastRestartAt / lastRestartCount = PID 重绑时刻/次数, 写入场景: confirm-bind BIND_REBIND (手动 restart 后再次绑定) + 探活漂移重绑 BIND_REBIND_DRIFT; 首次绑定 BIND_FIRST 不计</li>
 *     <li>初始 businessState 必为 DRAFT (Service 层硬约束, 不接受外部覆盖)</li>
 * </ul>
 *
 * @author Yanglf
 */
public interface IProcessManagedService {

    /**
     * 创建纳管.
     * <p>
     * 字段白名单: 仅用户配置字段 (hostId / accountId / name / entryMode / deployPath /
     * execStart / execStop / matchPatterns). 业务态字段一律由 Service 默认填充:
     * <ul>
     *     <li>{@code businessState} = DRAFT (创建默认态)</li>
     *     <li>{@code lastRestartCount} = 0 (v1 始终 0)</li>
     *     <li>其他业务态字段一律 NULL</li>
     * </ul>
     * 业务校验:
     * <ul>
     *     <li>host 存在 + 未禁用 (DISABLED 拒绝)</li>
     *     <li>account 存在 + 归属 host_id 与上面一致</li>
     *     <li>name 同 host 同账号下唯一 (V26 收窄; DB uk_host_account_name 兜底)</li>
     *     <li>deployPath 校验无空格/特殊字符 (启动时不再 shellQuote)</li>
     *     <li>entryMode=PENDING 时 execStart 必填</li>
     * </ul>
     */
    ProcessManaged create(ProcessManaged entity);

    /**
     * 更新纳管配置.
     * <p>
     * 字段白名单: 仅允许改 entryMode / deployPath / execStart / execStop.
     * hostId / accountId / name 不可改 (改归属等于删了重建); <strong>特征不在白名单</strong>
     * (v2 收口: 特征写入走唯一专用端点 {@link #updateMatchPatterns}, 此前 update 接受
     * matchPatterns 但前端从未使用, 属潜在后门已删).
     * 业务态字段由启停链路维护, Controller 不接受外部覆盖.
     */
    ProcessManaged update(String id, ProcessManaged entity);

    /**
     * 仅更新特征 (v2 三组特征: 包含 / 排除 / 工作目录) — 与配置编辑 {@link #update} 解耦.
     * <p>
     * 语义:
     * <ul>
     *     <li>只动 match_patterns / exclude_patterns / cwd_pattern 三列,
     *     不触碰 entryMode / deployPath / execStart / execStop / 业务态字段</li>
     *     <li>任意状态 (含 ACTIVE) 允许 — 不打断运行中进程 (SPEC §1.3 #18);
     *     ACTIVE 态的后果提示由前端确认弹窗承担, 后端不拦</li>
     *     <li><strong>结构校验照拦</strong>: 包含特征非空 / 包含∩排除为空 (同串既含又排恒 0 候选) /
     *     cwdPattern 必须绝对路径</li>
     *     <li><strong>服务端再匹只记录不拦截</strong> (v2, 2026-09-22 放开 =1 硬门槛):
     *     同步 SSH 匹配, 真实候选数回填 lastMatchCount 供审计与前端即时反馈;
     *     保存 =1 与否不影响落库; SSH 失败仍抛异常事务回滚 (连不上机器不该改它的特征).
     *     唯一性守门在消费点 — confirm-bind (候选=1 才绑) / 探活 / 启动预匹配</li>
     * </ul>
     */
    ProcessManaged updateMatchPatterns(String id,
                                       io.github.alablan.stoneplus.process.service.internal.ProcessPatternSpec spec);

    /**
     * 真删单条.
     * <p>
     * <strong>ACTIVE 状态拒绝删除</strong> — 防孤儿进程 (进程在远端跑但本平台无纳管记录).
     * 非 ACTIVE (DRAFT/READY/STOPPED/FAILED) 可删.
     */
    void delete(String id);

    /**
     * 通过主键查 (不存在抛 PROCESS_MANAGED_NOT_FOUND).
     */
    ProcessManaged getById(String id);

    /**
     * 按 id 列表批量查 (宽容, selectBatchIds 静默忽略已删 ID).
     */
    List<ProcessManaged> listByIds(List<String> ids);

    /**
     * 按 host_id 列某 host 下所有纳管 (宽容, 静默忽略 hostId 异常).
     */
    List<ProcessManaged> listByHostId(String hostId);

    /**
     * 按 account_id 列某 account 下所有纳管 (宽容, 静默忽略 accountId 异常).
     */
    List<ProcessManaged> listByAccountId(String accountId);

    /**
     * 按业务态列出纳管 (探活调度 ALL 模式用: 全量 ACTIVE 纳管).
     *
     * @param state 业务态过滤; null = 全部
     */
    List<ProcessManaged> listByState(ProcessBusinessState state);

    /**
     * 全局按业务态分组计数 (清单页头部状态统计条用).
     * <p>
     * 返回 Map 保证 6 态键齐全 (mapper 只返回有数据的态, 缺失的补 0) —
     * 前端按固定顺序渲染 chip, 不需要兜缺失键.
     */
    Map<ProcessBusinessState, Long> countByState();

    /**
     * host 删除时级联清该 host 下所有纳管 (内部用, 不做 ACTIVE 校验 —
     * host 被删时远端机器本身就不存在了, 纳管记录没意义保留).
     */
    void deleteByHostId(String hostId);

    /**
     * account 删除时级联清该 account 下所有纳管 (内部用, 同上语义).
     */
    void deleteByAccountId(String accountId);

    // ============== 服务标签 (1:n, process_label_relation) ==============

    /**
     * 查询服务已绑定的标签 id 列表.
     * <p>
     * 校验服务存在 (不存在抛 {@code PROCESS_MANAGED_NOT_FOUND}).
     * 未绑定任何标签时返回空列表.
     */
    List<String> getLabelIds(String id);

    /**
     * 绑定服务标签 (1:n, <strong>全量替换</strong>): 先清空该服务全部关联, 再批量插入.
     * <p>
     * {@code labelIds} 为 null / 空 = 清空该服务标签; 内部 {@code distinct} 去重
     * (DB 唯一键 {@code uk_process_label_rel} 兜底).
     * 仅维护关联表, 不改动纳管配置与业务态 (任意状态含 ACTIVE 均可绑定, 不打断运行中进程).
     */
    void updateLabels(String id, List<String> labelIds);

    /**
     * 批量查询 id → labelIds 映射 (分页 / 列表组装用, 一次 IN 查询避免 N+1).
     */
    Map<String, List<String>> mapLabelIds(List<String> ids);

    /**
     * 全局分页查询.
     * <p>
     * filter 维度:
     * <ul>
     *     <li>hostId / accountId — 任一为空则不参与过滤</li>
     *     <li>entryMode / businessState — 任一为空则不参与过滤</li>
     *     <li>keyword — 模糊匹配 name (前端搜索框)</li>
     *     <li>labelIds + labelMatch — 服务标签筛选 (2026-09-09): labelIds 空/不传不过滤;
     *         {@link LabelMatchMode#ALL} 同时含全部所选标签 (交集, 任一标签空集即短路空页),
     *         {@link LabelMatchMode#ANY} 含任一 (并集); labelMatch null 默认 ALL</li>
     * </ul>
     * 默认按 update_time DESC 排序 (最近变更在前).
     */
    PageResult<ProcessManaged> page(PageQuery query, String hostId, String accountId,
                                    ProcessEntryMode entryMode, ProcessBusinessState businessState,
                                    String keyword, List<String> labelIds, LabelMatchMode labelMatch);

    /**
     * 全局分页查询 — 多值业务态筛选 (批量操作候选列表, 2026-10-27).
     * <p>
     * 与 {@link #page(PageQuery, String, String, ProcessEntryMode, ProcessBusinessState,
     * String, List, LabelMatchMode)} 同参, 差异仅在 {@code businessStates}:
     * 非空时走 {@code IN} 查询 (批量页操作条选中后一次拉出该操作全部候选状态,
     * 分页场景不能前端过滤). 与单值 {@code businessState} 同传时取并集
     * (Controller 保证二选一, 防御性不互斥).
     */
    PageResult<ProcessManaged> page(PageQuery query, String hostId, String accountId,
                                    ProcessEntryMode entryMode, ProcessBusinessState businessState,
                                    List<ProcessBusinessState> businessStates,
                                    String keyword, List<String> labelIds, LabelMatchMode labelMatch);

    /**
     * 全局分页查询 — 监听端口筛选 (2026-11-10).
     * <p>
     * 与 {@link #page(PageQuery, String, String, ProcessEntryMode, ProcessBusinessState,
     * List, String, List, LabelMatchMode)} 同参, 追加:
     * <ul>
     *     <li>{@code portFilter} — 端口筛选模式 ({@link PortFilterMode}, null=不筛):
     *     口径与清单页「监听端口」列渲染对齐 (2026-11-10 UI 合并 NULL/[] 为「未知」),
     *     ANY=有监听 (JSON_LENGTH &gt; 0), NONE=未知/未监听 (ACTIVE 且 NULL 或 []),
     *     EQ 为包含指定端口.</li>
     *     <li>{@code port} — EQ 模式的目标端口号, 越界 (非 1-65535) 抛 VALIDATION_ERROR.</li>
     * </ul>
     */
    PageResult<ProcessManaged> page(PageQuery query, String hostId, String accountId,
                                    ProcessEntryMode entryMode, ProcessBusinessState businessState,
                                    List<ProcessBusinessState> businessStates,
                                    String keyword, List<String> labelIds, LabelMatchMode labelMatch,
                                    PortFilterMode portFilter, Integer port);

    /**
     * 实时测试特征 — SSH 跑 ps+grep 链式过滤, 返回候选.
     * <p>
     * 不修改业务态; 只用于 UI 调特征时实时反馈候选.
     * <p>
     * 注意 — 测试用 spec 不持久化, 仅本次调用跑匹配. 持久化请走
     * {@link #updateMatchPatterns} (三组特征专用端点).
     * <p>
     * 实现要求:
     * <ul>
     *     <li>调用前校验 {@link ProcessManaged} 存在 (不存在抛 {@code PROCESS_MANAGED_NOT_FOUND})</li>
     *     <li>调用 {@link io.github.alablan.stoneplus.process.service.internal.ProcessPatternMatcher#match}</li>
     *     <li>5s 超时 (SSH 单独超时, 见 SPEC §6.3)</li>
     * </ul>
     */
    List<ProcessCandidateVO> testPatterns(String id,
                                          io.github.alablan.stoneplus.process.service.internal.ProcessPatternSpec spec);

    /**
     * confirm-bind / 强绑 — <strong>任意状态</strong>服务端再匹, 候选=1 才绑 PID → ACTIVE
     * (v3 强绑扩展, 2026-09-09: 追踪彻底乱后用户通过特征匹配兜底恢复追踪).
     * <p>
     * 流程:
     * <ol>
     *     <li>校验 entity 存在 (状态不限 — DRAFT/READY/UNTRACKED/STOPPED/FAILED 正常绑定,
     *     ACTIVE 按命中 PID 分流, 见下)</li>
     *     <li>用现有 {@code matchPatternsJson} 跑服务端再匹</li>
     *     <li>候选 != 1 → 拒绝 (400, {@code PROCESS_MANAGED_CONFIRM_BIND_REJECTED})</li>
     *     <li>候选=1 按 (业务态, 命中 PID vs 当前 main_pid) 分流:
     *     <ul>
     *         <li>ACTIVE 且命中 PID == 当前 main_pid → <strong>no-op 不落库</strong>
     *         (noop=true, 对齐探活 ALIVE 不落库防刷屏; 前端已在测试层预判, 此处兜竞态窗口)</li>
     *         <li>非 ACTIVE 或命中 PID 不同 → 绑定: 先清后填重建身份 (v3 不变量) +
     *         漂移重绑计数清零 (强绑 = 从零追踪一个进程, 不计自动漂移重绑) +
     *         {@code business_state → ACTIVE} + code 按 main_pid 原值分派
     *         (null → BIND_FIRST / 非空 → BIND_REBIND, 不新增枚举)</li>
     *     </ul></li>
     * </ol>
     *
     * @return 绑定结果 (process + noop + message; message 为用户可读说明, 前端直接 toast)
     */
    ConfirmBindResult confirmBind(String id);

    // ============== 异步启停 ResultHandler 写库入口 (范式 A) ==============

    /**
     * start 成功 — 写业务态字段 (按候选数决定 newState).
     * <p>
     * 三个候选场景 (SPEC §3.4):
     * <ul>
     *     <li>matchCount=0 → newState=FAILED, code=START_NO_MATCH_TIMEOUT</li>
     *     <li>matchCount=1 → newState=READY, code=START_PRE_MATCH_READY, 填 winner/meta —
     *     <strong>仅限「预匹配发现进程已在运行」</strong>: 未执行启动命令, 留给 confirm-bind 接管</li>
     *     <li>matchCount=N → newState=DRAFT, code=START_MATCH_MULTI</li>
     * </ul>
     *
     * <strong>关键</strong>: 候选=1 且 newState=READY 时<strong>不写 main_pid</strong> —
     * 留给 confirm-bind 区分 {@code BIND_FIRST} vs {@code BIND_REBIND}.
     * <p>
     * v3 不变量 (2026-09-09): READY/DRAFT/FAILED 都非运行态 → main_pid 清空 + 身份字段 /
     * 漂移重绑计数全清, <strong>不写 fillIdentity</strong> (确认绑定页展示的是实时候选列表,
     * 不消费库里的身份字段). winner/meta 参数仅为签名兼容, 实现不再消费.
     */
    ProcessManaged applyStartResult(String id, int matchCount, ProcessBusinessState newState,
                                    LastChangeCode code, String message,
                                    ProcessCandidate winner, ProcessCandidate.Meta meta);

    /**
     * start 命中候选=1 → <strong>自动绑定 PID → ACTIVE (运行态)</strong>.
     * <p>
     * v2 (2026-09-01): 启动命令<strong>已执行</strong>后轮询命中唯一候选 — 进程是我们亲手拉起的,
     * 无需用户再确认绑定, 直接写 {@code main_pid} + 身份字段 + {@code business_state=ACTIVE},
     * code 走 {@code START_MATCH_ACTIVE}. 与 {@link #applyStartResult} (READY 等确认) 语义区分:
     * 「已执行命令并命中」 vs 「启动前就发现进程在运行」.
     * <p>
     * v3 不变量 (2026-09-09): 进入 ACTIVE = 身份重建 (先清后填, 读不到的字段=null) +
     * 漂移重绑计数清零 — count 只反映当前进程任期内的探活自动重绑次数,
     * 仅探活漂移重绑 (BIND_REBIND_DRIFT) 时 +1.
     *
     * @param debugStart 调试启动模式 (2026-09-10) — 按本次启动方式写 {@code debug_running}:
     *                   true = 调试启动 (前端展示 DEBUG 徽标 + banner), false = 正常启动
     */
    ProcessManaged applyStartAutoBind(String id, int matchCount, LastChangeCode code, String message,
                                      ProcessCandidate winner, ProcessCandidate.Meta meta,
                                      boolean debugStart);

    /**
     * start 失败 (exec_start 命令本身执行失败, 或业务态校验拒绝).
     * <p>
     * 写 {@code business_state=FAILED} + {@code last_change_code=START_EXEC_FAILED} + message.
     * v3 不变量: FAILED 非运行态, 身份字段 + 漂移重绑计数一并清空.
     */
    ProcessManaged applyStartFailure(String id, int matchCount, LastChangeCode code, String message);

    /**
     * stop 成功 — 写 {@code business_state=STOPPED} + code (STOPPED_BY_USER / STOPPED_FORCE /
     * STOP_ALREADY_DEAD) + message, <strong>清空 main_pid</strong> (进程已死).
     * v3 不变量: 非 ACTIVE 不持有身份 — 身份字段 + 漂移重绑计数一并清空.
     */
    ProcessManaged applyStopResult(String id, LastChangeCode code, String message);

    /**
     * stop 失败 — 写 {@code business_state=FAILED} + code (STOP_TIMEOUT / STOP_EXEC_FAILED) + message,
     * 不动 main_pid.
     */
    ProcessManaged applyStopFailure(String id, LastChangeCode code, String message);

    /**
     * 停止后验证失败 — stop 命令执行成功但进程仍存活 (被 systemctl / 守护进程自动拉起, 或 stop 未生效).
     * <p>
     * <strong>不标 STOPPED</strong>: 业务态保持 ACTIVE (进程事实仍在运行), 明确告警,
     * 防止"以为停了实际没停"的假象. 写入:
     * <ul>
     *     <li>{@code business_state} 保持 ACTIVE (防御性 set, 不依赖调用方)</li>
     *     <li>{@code main_pid} — 候选唯一 ({@code newPid} 非空) 时更新为新 PID, 让后续探活身份比对对齐;
     *     候选≠1 时保留旧值 (多实例/匹配过宽, 由探活漂移检测兜底)</li>
     *     <li>{@code last_match_count} / {@code last_change_code} / {@code last_change_message}</li>
     * </ul>
     * v3 不变量: 换绑新 PID 时身份整体重建 — winner/meta 非空则先清后填 (对齐探活漂移重绑,
     * 无 "ACTIVE + 身份待探活补齐" 空窗); winner/meta 为空 (验证异常等) 时仅清身份留 null,
     * 由下一轮探活 ALIVE 全量刷新补齐. 候选≠1 (newPid=null) 时 PID 与身份都不动 (旧进程仍在).
     * 不动 {@code last_restart_at} / {@code last_restart_count} (这不是漂移重绑).
     */
    ProcessManaged applyStopVerifiedFailed(String id, int matchCount, LastChangeCode code,
                                           String message, Integer newPid,
                                           ProcessCandidate winner, ProcessCandidate.Meta meta);

    /**
     * restart 成功 — stop + start 都成功后由 restart ResultHandler 调用,
     * 状态由 start 阶段决定 (READY/FAILED/DRAFT), code 是 start 阶段的 code.
     */
    ProcessManaged applyRestartResult(String id, int matchCount, ProcessBusinessState newState,
                                      LastChangeCode code, String message,
                                      ProcessCandidate winner, ProcessCandidate.Meta meta);

    // v4 移除 applyRestartFailure — 旧语义"stop 已清理 → 落 STOPPED"在双 outcome 下
    // 不再成立: stop 中止意味着进程可能仍活, 统一走 applyStopFailure (FAILED + 保留 main_pid)

    // ============== 探活 apply 方法 (v2) ==============

    /**
     * 探活 ALIVE — PID 存活且身份一致, 保持 ACTIVE.
     * <p>
     * 顺带补写缺失身份字段: v1 confirm-bind 未写 process_start_time, 探活读到了就补上
     * (此后身份比对有据可比). meta 可为 null (读不到时不强求).
     */
    ProcessManaged applyHealthCheckAlive(String id, ProcessCandidate.Meta meta, String message);

    /**
     * 探活漂移自动重绑 — PID 死 + 候选=1 → 绑新 PID, 保持 ACTIVE.
     * <p>
     * 写 {@code main_pid}=新 PID + 身份字段刷新 + {@code business_state=ACTIVE} +
     * {@code last_change_code=BIND_REBIND_DRIFT} + {@code last_restart_at}=now +
     * {@code last_restart_count++} (重启审计, SPEC §10.2).
     */
    ProcessManaged applyHealthCheckRebind(String id, ProcessCandidate winner,
                                          ProcessCandidate.Meta meta, String message);

    /**
     * 探活失败 — PID 死且候选≠1, 按 code 决定终态:
     * <ul>
     *     <li>{@code PROCESS_DIED} → {@code business_state=FAILED} (候选=0, 进程死亡)</li>
     *     <li>{@code PROCESS_DRIFT_MULTI} → {@code business_state=UNTRACKED} (候选=N, 追踪丢失)</li>
     * </ul>
     * 两种情况都清 {@code main_pid} (进程已死, PID 无意义; 与 applyStopResult 语义一致) +
     * v3 不变量: 身份字段 + 漂移重绑计数全清 (非运行态不持有身份).
     */
    ProcessManaged applyHealthCheckFailed(String id, int matchCount, LastChangeCode code, String message);

    // ============== 批量绑定 apply 方法 (processBindBatch, 2026-10-27) ==============

    /**
     * 批量绑定成功 (候选=1) — 复用 confirm-bind 的绑定语义:
     * 先清后填重建身份 (v3 不变量) + {@code business_state=ACTIVE} +
     * code 按 main_pid 原值分派 (null → BIND_FIRST / 非空 → BIND_REBIND) +
     * 漂移重绑计数清零 + debugRunning=null (非平台启动).
     * <p>
     * 与 confirm-bind 的差异: 候选匹配发生在批量 op 侧 (复用 Pipeline 连接),
     * 本方法只负责"候选已唯一"后的落库; 调用方保证 winner 非 null.
     */
    ProcessManaged applyBatchBindOk(String id, ProcessCandidate winner,
                                    ProcessCandidate.Meta meta, String message);

    /**
     * 批量绑定未落定 (候选=N / 候选=0) — <strong>不落业务态</strong>,
     * 只回填 {@code last_match_count} (真实快照数, 0/N 都有信息量;
     * 与 updateMatchPatterns 的"只回填不拦截"口径一致).
     */
    ProcessManaged applyBatchBindMiss(String id, int matchCount);

    // ============== 手动探活 (同步端点, v2) ==============

    /**
     * 手动探活 (同步) — {@code POST /process/{id}/health-check}.
     * <p>
     * 自建 SSH 连接跑 {@code kill -0 + 身份比对 + 特征匹配}, 按结果落库:
     * <ul>
     *     <li>ALIVE → 保持 ACTIVE (顺带补写缺失身份字段)</li>
     *     <li>REBIND → 自动重绑新 PID (BIND_REBIND_DRIFT, restart_count++)</li>
     *     <li>FAILED → PROCESS_DIED (候选=0)</li>
     *     <li>DRIFT_MULTI → DRAFT (候选=N)</li>
     *     <li>SKIPPED → 非 ACTIVE / 未绑 PID, 不落库</li>
     * </ul>
     * 同步执行, 等待 SSH 结果后返回 (与 test-patterns / confirm-bind 同风格).
     *
     * @param id 纳管记录 ID
     * @return 探活结果 (更新后的 entity + 状态判定 + 说明)
     */
    ProcessHealthCheckResult healthCheck(String id);
}