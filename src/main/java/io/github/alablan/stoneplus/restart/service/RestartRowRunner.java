package io.github.alablan.stoneplus.restart.service;

import io.github.alablan.stoneplus.common.util.JsonUtils;
import io.github.alablan.stoneplus.config.StonePlusProperties;
import io.github.alablan.stoneplus.host.entity.Host;
import io.github.alablan.stoneplus.host.entity.HostAccount;
import io.github.alablan.stoneplus.host.entity.HostStatus;
import io.github.alablan.stoneplus.host.mapper.HostAccountMapper;
import io.github.alablan.stoneplus.host.mapper.HostMapper;
import io.github.alablan.stoneplus.process.entity.ProcessManaged;
import io.github.alablan.stoneplus.release.enums.ReleaseStopMode;
import io.github.alablan.stoneplus.release.enums.ReleaseErrorCategory;
import io.github.alablan.stoneplus.release.enums.ReleaseItemStage;
import io.github.alablan.stoneplus.release.service.ProcessRestartSteps;
import io.github.alablan.stoneplus.release.service.ReleaseRowSignals;
import io.github.alablan.stoneplus.release.service.ReleaseSshConnector;
import io.github.alablan.stoneplus.release.support.ReleaseCommandLog;
import io.github.alablan.stoneplus.release.support.ReleaseTimeBudget;
import io.github.alablan.stoneplus.restart.entity.RestartItem;
import io.github.alablan.stoneplus.restart.entity.RestartTask;
import io.github.alablan.stoneplus.restart.enums.RestartItemStage;
import io.github.alablan.stoneplus.restart.enums.RestartItemStatus;
import io.github.alablan.stoneplus.restart.mapper.RestartItemMapper;
import io.github.alablan.stoneplus.restart.mapper.RestartTaskMapper;
import io.github.alablan.stoneplus.ssh.core.CommandRecord;
import io.github.alablan.stoneplus.ssh.core.HostIdentity;
import io.github.alablan.stoneplus.ssh.core.LoggingSshConnection;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

import java.time.Instant;
import java.util.List;

/**
 * 重启行执行器 (SPEC_RESTART §4) — 发版 {@code RestartRowExecutor} 的裁剪复刻
 * (类名 Runner 避让发版域同名类): STOP (六态门) → START (D13) → VERIFY (probe ×N) → SUCCESS.
 * <p>
 * 与发版执行器的差: 无 RESOLVE/TRANSFER/BACKUP/REPLACE — 重启不动远端任何文件,
 * 无 transport 通道, 无 I12 补偿, 无回滚分支; 无「续写分发段日志/预载前段全景」
 * 两段衔接 (单段模型, 命令日志与阶段全景从零起).
 * <p>
 * 三阶段执行体 = 公共组件 {@link ProcessRestartSteps} (发版重启段同源, 第二步抽取):
 * 本类只保留重启域的编排 (复核装载 / 状态门收口 / 行终态写库), 策略原值
 * (force/observeSeconds/probes) 按 restart 单字段就地解析.
 * <p>
 * 幂等续跑 (崩溃恢复): 行复位回 PENDING 后重跑, 状态门天然自愈 — 已 STOPPED 的
 * 实例 STOP 步 no-op 直达 START; 已 ACTIVE 的实例 START 步 no-op 直达 VERIFY.
 *
 * @author Yanglf
 */
@Slf4j
@Component
public class RestartRowRunner {

    private static final int MESSAGE_LIMIT = 1000;

    private final RestartItemMapper itemMapper;
    private final RestartTaskMapper taskMapper;
    private final ReleaseSshConnector sshConnector;
    private final HostMapper hostMapper;
    private final HostAccountMapper accountMapper;
    private final ProcessRestartSteps restartSteps;
    private final StonePlusProperties properties;

    public RestartRowRunner(RestartItemMapper itemMapper, RestartTaskMapper taskMapper,
                              ReleaseSshConnector sshConnector, HostMapper hostMapper,
                              HostAccountMapper accountMapper, ProcessRestartSteps restartSteps,
                              StonePlusProperties properties) {
        this.itemMapper = itemMapper;
        this.taskMapper = taskMapper;
        this.sshConnector = sshConnector;
        this.hostMapper = hostMapper;
        this.accountMapper = accountMapper;
        this.restartSteps = restartSteps;
        this.properties = properties;
    }

    /** 重启行执行入口 — STOP → START → VERIFY → SUCCESS */
    public void run(RestartItem item, RestartRunContext ctx) {
        long startMs = System.currentTimeMillis();
        ReleaseCommandLog logs = new ReleaseCommandLog();
        StageTimeline timeline = new StageTimeline(item.getId(), itemMapper);
        LoggingSshConnection sshConn = null;
        RestartItemStage currentStage = RestartItemStage.STOP;
        int sshDrained = 0;

        item.setStatus(RestartItemStatus.RUNNING);
        item.setStartedAt(Instant.ofEpochMilli(startMs));
        try {
            // ---- 执行期复核 + 依赖装载 ----
            HostIdentity identity = recheck(item);
            ProcessManaged process = restartSteps.loadProcessById(item.getProcessId());
            if (process == null) {
                throw new ReleaseRowSignals.RowFail(ReleaseItemStage.STOP,
                        ReleaseErrorCategory.RESOLVE_UNRESOLVED,
                        "纳管记录不存在: " + item.getProcessId());
            }
            RestartTask task = taskMapper.selectById(item.getRestartId());
            long rowDeadline = rowDeadlineOf(task, startMs, ctx);

            // ---- 1 STOP (ssh 通道; 六态非 {STOPPED, ALREADY_DEAD} → 行失败, 文件零改动语义天然成立) ----
            currentStage = RestartItemStage.STOP;
            timeline.enter(RestartItemStage.STOP);
            stage(item, RestartItemStage.STOP);
            sshConn = openSsh(identity);
            int drainedBeforeStop = sshDrained;
            process = restartSteps.stopPhase(item.getId(), process,
                    task != null && task.getStopMode() == ReleaseStopMode.FORCE,
                    task == null || task.getStopObserveSeconds() == null
                            ? properties.getProcess().getStopReviveWatchSeconds()
                            : task.getStopObserveSeconds(),
                    sshConn, logs);
            sshDrained = drainSshRecords(sshConn, drainedBeforeStop, RestartItemStage.STOP, logs);
            timeline.success(RestartItemStage.STOP);
            checkDeadline(rowDeadline, RestartItemStage.STOP);
            ctx.checkCancel();

            // ---- 2 START (ssh 通道; D13: START_PRE_MATCH_READY → FAILED) ----
            currentStage = RestartItemStage.START;
            timeline.enter(RestartItemStage.START);
            stage(item, RestartItemStage.START);
            int drainedBeforeStart = sshDrained;
            process = restartSteps.startPhase(item.getId(), process, identity, sshConn, logs);
            sshDrained = drainSshRecords(sshConn, drainedBeforeStart, RestartItemStage.START, logs);
            timeline.success(RestartItemStage.START);
            checkDeadline(rowDeadline, RestartItemStage.START);
            ctx.checkCancel();

            // ---- 3 VERIFY (ssh 通道; probe ×N 连续 ALIVE → SUCCESS) ----
            currentStage = RestartItemStage.VERIFY;
            timeline.enter(RestartItemStage.VERIFY);
            stage(item, RestartItemStage.VERIFY);
            restartSteps.verifyPhase(item.getId(), process, sshConn, logs, sshDrained,
                    probesOf(task), "");

            item.setStatus(RestartItemStatus.SUCCESS);
            timeline.success(RestartItemStage.VERIFY);
        } catch (ReleaseRowSignals.RowCancelled e) {
            item.setStatus(RestartItemStatus.CANCELLED);
            timeline.failed(toReleaseStage(currentStage));
        } catch (ReleaseRowSignals.RowFail e) {
            item.setStatus(RestartItemStatus.FAILED);
            item.setFailStage(fromReleaseStage(e.stage()));
            item.setErrorCategory(e.category());
            item.setErrorMessage(truncate(e.getMessage()));
            timeline.failed(e.stage() != null ? e.stage() : toReleaseStage(currentStage));
        } catch (Exception e) {
            log.error("[restart] 重启行执行未预期异常: restartId={}, rowNum={}",
                    item.getRestartId(), item.getRowNum(), e);
            item.setStatus(RestartItemStatus.FAILED);
            item.setFailStage(currentStage);
            item.setErrorCategory(ReleaseErrorCategory.INTERNAL);
            item.setErrorMessage(truncate("重启过程出现未预期错误: " + rootMessage(e)));
            timeline.failed(toReleaseStage(currentStage));
        } finally {
            if (sshConn != null) {
                sshConn.close();
            }
            item.setDurationMs(System.currentTimeMillis() - startMs);
            item.setFinishedAt(Instant.now());
            item.setCommandLog(logs.toJson());
            // 快照对象带出的旧 stage_states_json 必须清空 — 否则 MP 非空更新
            // 会把阶段边界 flush 写好的全景覆盖回旧值 (发版 v2 实证坑, 同款防御)
            item.setStageStatesJson(null);
            itemMapper.updateById(item);
        }
    }

    // ============== 前置复核与装载 ==============

    private HostIdentity recheck(RestartItem item) {
        Host host = hostMapper.selectById(item.getHostId());
        if (host == null || host.getStatus() == HostStatus.DISABLED) {
            throw new ReleaseRowSignals.RowFail(ReleaseItemStage.STOP,
                    ReleaseErrorCategory.TARGET_CONNECT,
                    "目标主机 " + item.getIp() + " 已被禁用或已删除, 无法重启");
        }
        HostAccount account = accountMapper.selectById(item.getAccountId());
        if (account == null) {
            throw new ReleaseRowSignals.RowFail(ReleaseItemStage.STOP,
                    ReleaseErrorCategory.TARGET_AUTH,
                    "目标账号 " + item.getUsername() + "@" + item.getIp() + " 已被删除, 无法重启");
        }
        int port = host.getSshPort() != null ? host.getSshPort() : 22;
        return new HostIdentity(item.getIp(), item.getUsername(), port);
    }

    private LoggingSshConnection openSsh(HostIdentity identity) {
        return sshConnector.connect(identity);
    }

    /** 行级生效 deadline = min(start + 行预算, 任务级 deadline); 重启行无传输 (size null) */
    private long rowDeadlineOf(RestartTask task, long startMs, RestartRunContext ctx) {
        long budgetMs = ReleaseTimeBudget.rowBudget(properties.getRelease(),
                properties.getProcess(), null,
                task == null ? null : task.getStopObserveSeconds()).toMillis();
        return Math.min(startMs + budgetMs, ctx.deadline.toEpochMilli());
    }

    /** 探活次数: 单级显式值(&gt;0) 优先, 回退全局 verify-probe-count (对齐发版) */
    private int probesOf(RestartTask task) {
        return task != null && task.getVerifyProbeCount() != null && task.getVerifyProbeCount() > 0
                ? task.getVerifyProbeCount() : properties.getRelease().getVerifyProbeCount();
    }

    // ============== 行写库与工具 (镜像 ReleaseRowSupport 的 restart 子集) ==============

    void stage(RestartItem item, RestartItemStage stage) {
        item.setStage(stage);
        itemMapper.updateById(item);
    }

    void checkDeadline(long rowDeadline, RestartItemStage stage) {
        if (System.currentTimeMillis() > rowDeadline) {
            throw new ReleaseRowSignals.RowFail(toReleaseStage(stage), ReleaseErrorCategory.TIMEOUT,
                    "执行超时 (行级超时上限), 已停止");
        }
    }

    /** LoggingSshConnection 记录汇入命令日志 (offset 追加 — drainRecords 不清空, 全量返回) */
    private int drainSshRecords(LoggingSshConnection conn, int consumed, RestartItemStage stage,
                                ReleaseCommandLog logs) {
        List<CommandRecord> records = conn.drainRecords();
        for (int i = consumed; i < records.size(); i++) {
            CommandRecord r = records.get(i);
            logs.add(stage.name(), r.cmd(), r.exit(), r.stdout(), r.stderr(), r.ms(),
                    ReleaseCommandLog.SOURCE_PLATFORM);
        }
        return records.size();
    }

    /** restart 阶段 → release 信号阶段 (同名映射; RowFail.stage() 收口用) */
    static ReleaseItemStage toReleaseStage(RestartItemStage stage) {
        return stage == null ? null : ReleaseItemStage.valueOf(stage.name());
    }

    /** release 信号阶段 → restart 阶段 (同名映射; RowFail.stage() 落 fail_stage 用) */
    static RestartItemStage fromReleaseStage(ReleaseItemStage stage) {
        return stage == null ? null : RestartItemStage.valueOf(stage.name());
    }

    static String rootMessage(Throwable e) {
        String msg = e.getMessage();
        return msg == null || msg.isBlank() ? e.getClass().getSimpleName() : msg;
    }

    static String truncate(String s) {
        if (s == null || s.length() <= MESSAGE_LIMIT) {
            return s;
        }
        return s.substring(0, MESSAGE_LIMIT);
    }

    // ============== 阶段全景 (stage_states_json) ==============

    /**
     * 行内阶段时间线 — 逐阶段 status/startedAt/finishedAt, 阶段边界落库
     * (镜像 {@code ReleaseRowSupport.StageTimeline}: Jackson 序列化走 public 字段,
     * Entry 三字段必须 public).
     */
    static final class StageTimeline {
        private final java.util.Map<String, Entry> entries = new java.util.LinkedHashMap<>();
        private final String itemId;
        private final RestartItemMapper itemMapper;

        StageTimeline(String itemId, RestartItemMapper itemMapper) {
            this.itemId = itemId;
            this.itemMapper = itemMapper;
        }

        void enter(RestartItemStage stage) {
            entries.put(stage.name(), new Entry("RUNNING", Instant.now().toString(), null));
            flush();
        }

        void success(RestartItemStage stage) {
            Entry e = entries.get(stage.name());
            if (e != null) {
                e.status = "SUCCESS";
                e.finishedAt = Instant.now().toString();
            }
            flush();
        }

        void failed(ReleaseItemStage stage) {
            Entry e = stage == null ? null : entries.get(stage.name());
            if (e != null) {
                e.status = "FAILED";
                e.finishedAt = Instant.now().toString();
            } else if (stage != null) {
                entries.put(stage.name(), new Entry("FAILED", Instant.now().toString(), Instant.now().toString()));
            }
            flush();
        }

        private void flush() {
            try {
                itemMapper.updateStageStates(itemId, JsonUtils.toJson(entries));
            } catch (Exception e) {
                log.warn("[restart] stage_states_json 落库失败 (不影响执行): itemId={}, err={}",
                        itemId, e.toString());
            }
        }

        static final class Entry {
            /** Jackson 序列化走 public 字段 (无 getter) — 三字段必须 public */
            public String status;
            public String startedAt;
            public String finishedAt;

            Entry(String status, String startedAt, String finishedAt) {
                this.status = status;
                this.startedAt = startedAt;
                this.finishedAt = finishedAt;
            }
        }
    }
}
