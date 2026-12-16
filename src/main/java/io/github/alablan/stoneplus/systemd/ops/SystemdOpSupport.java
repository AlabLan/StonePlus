package io.github.alablan.stoneplus.systemd.ops;

import io.github.alablan.stoneplus.host.entity.AccountType;
import io.github.alablan.stoneplus.ssh.core.FailureCategory;
import io.github.alablan.stoneplus.ssh.core.HostIdentity;
import io.github.alablan.stoneplus.ssh.core.SshConnection;
import io.github.alablan.stoneplus.ssh.core.TaskResult;
import io.github.alablan.stoneplus.support.RemoteFailureKeywords;
import io.github.alablan.stoneplus.systemd.entity.SystemdChangeCode;
import io.github.alablan.stoneplus.systemd.entity.SystemdService;
import io.github.alablan.stoneplus.systemd.entity.SystemdServiceState;
import io.github.alablan.stoneplus.systemd.service.internal.SystemdCommands;
import io.github.alablan.stoneplus.systemd.service.internal.SystemdProber;
import io.github.alablan.stoneplus.systemd.service.internal.SystemdUnitSnapshot;
import lombok.extern.slf4j.Slf4j;

import java.util.HashMap;
import java.util.Map;

/**
 * systemd 变更操作 (start / stop / restart) 共用执行逻辑.
 * <p>
 * 三个 op 的执行骨架完全一致, 仅结果 code 前缀不同:
 * <ol>
 *     <li>按账号类型构建 {@code systemctl <action> <unit>} 命令 (ROOT 无前缀 /
 *     SUDO_NOPASS {@code sudo} / SUDO_PASS {@code sudo -S} + stdin 喂密码)</li>
 *     <li>exec (systemctl 阻塞到 job 完成, {@code ACTION_TIMEOUT_MS})</li>
 *     <li>exit != 0 → sudo 认证失败 / 命令失败 (均为命令级失败, 不落业务库)</li>
 *     <li>exit == 0 → {@code systemctl show} 短轮询收敛瞬态 (4 × 1.5s)</li>
 *     <li>按最终 ActiveState 决定业务 code + 携带快照给 ResultHandler</li>
 * </ol>
 *
 * <h2>命令级失败不落库</h2>
 * CMD_FAILED / SUDO_AUTH_FAIL 返回 {@link TaskResult#fail} → onFailure 仅 log,
 * 业务态保持等下次同步自愈 (同进程探活约定).
 *
 * @author Yanglf
 */
@Slf4j
public final class SystemdOpSupport {

    private SystemdOpSupport() {}

    /**
     * 变更操作结果 code 四元组 (按最终 ActiveState 分派, 各 op 注入构造期, 替换原 record(String×4)).
     * <p>
     * 三个 op 共享本 record, 仅枚举值不同:
     * <ul>
     *     <li>start / restart: onActive=*_OK, onInactive=*_INACTIVE_UNEXPECTED, onFailed=*_UNIT_FAILED, onTransient=*_TRANSIENT_TIMEOUT</li>
     *     <li>stop: onActive=STOP_STILL_ACTIVE, onInactive=STOP_OK, onFailed=STOP_UNIT_FAILED, onTransient=STOP_TRANSIENT_TIMEOUT</li>
     * </ul>
     */
    public record OperationCodes(SystemdChangeCode onActive, SystemdChangeCode onInactive,
                                 SystemdChangeCode onFailed, SystemdChangeCode onTransient) {}

    /**
     * 门禁判定基于<em>落库快照</em> (可能滞后): 提交门禁在 Controller 拦一次 (带业务码),
     * task 内异步执行前再查一次 (防御提交后被并发改态), 拒绝走 {@link TaskResult#fail}
     * → onFailure 仅 log, 主表业务态不动.
     *
     * @param rejectRunning  start 用: RUNNING 拒绝 (幂等无意义); restart 传 false
     * @param rejectStopped  stop 用: STOPPED 拒绝 (systemctl stop 幂等但提交端已拦); 其余传 false
     * @param allowTransient restart 用: TRANSIENT 中放行 (重启是收敛瞬态的手段); 其余拒绝
     * @return null = 放行; 否则携带拒绝原因的 {@link TaskResult#fail}
     */
    public static TaskResult checkCommonGates(HostIdentity identity, SystemdService service,
                                              AccountType accountType, String action,
                                              boolean rejectRunning, boolean rejectStopped,
                                              boolean allowTransient) {
        SystemdServiceState state = service.getServiceState();
        String id = service.getId();
        // 大门槛: UNKNOWN (服务未装) / UNTRACKED (unit 已丢失) 只可探活, 启停重启无对象
        if (!state.actionable()) {
            return TaskResult.fail(identity,
                    "当前业务态=" + state + " (仅可探活), 拒绝 " + action
                            + (state == SystemdServiceState.UNTRACKED
                            ? "; 远端 unit 已不存在, 请确认是否被删除或改名"
                            : "; 服务可能尚未安装 (TO_INSTALL 入口), 请先去主机安装后再探活"),
                    FailureCategory.UNKNOWN, id);
        }
        if (rejectRunning && state == SystemdServiceState.RUNNING) {
            return TaskResult.fail(identity, "当前业务态=RUNNING, 拒绝 " + action,
                    FailureCategory.UNKNOWN, id);
        }
        if (rejectStopped && state == SystemdServiceState.STOPPED) {
            return TaskResult.fail(identity, "当前业务态=STOPPED, 拒绝 " + action,
                    FailureCategory.UNKNOWN, id);
        }
        if (!allowTransient && state == SystemdServiceState.TRANSIENT) {
            return TaskResult.fail(identity, "当前业务态=TRANSIENT (变更中), 拒绝 " + action,
                    FailureCategory.UNKNOWN, id);
        }
        if (isUnmanageable(service)) {
            return TaskResult.fail(identity,
                    "unit 不可管理 (LoadState=" + service.getLoadState()
                            + ", UnitFileState=" + service.getUnitFileState() + "), 拒绝 " + action,
                    FailureCategory.UNKNOWN, id);
        }
        if (accountType == AccountType.NORMAL) {
            return TaskResult.fail(identity,
                    "账号类型 NORMAL 无权限执行 systemctl " + action + " (需 ROOT/SUDO_NOPASS/SUDO_PASS)",
                    FailureCategory.NO_PRIVILEGED_ACCOUNT, id);
        }
        return null;
    }

    /**
     * 快照字段判定"不可变更": LoadState ∈ {not-found, masked} 或 UnitFileState == masked.
     * 未探测过 (字段为 null) 视为可操作 — 门禁不依赖远端实时状态.
     * <p>
     * 注: UNMANAGEABLE_LOAD_STATES 是 {@code Set.of()} 不可变 set, {@code contains(null)}
     * 会抛 NPE — 而 applyActionResult 快照缺失时只写业务态、不动 loadState,
     * 会出现 RUNNING + loadState=null 的合法组合, 必须先判 null.
     */
    public static boolean isUnmanageable(SystemdService service) {
        String loadState = service.getLoadState();
        return (loadState != null && SystemdCommands.UNMANAGEABLE_LOAD_STATES.contains(loadState))
                || "masked".equals(service.getUnitFileState());
    }

    /**
     * 失败族 code 委托给 {@link SystemdChangeCode#fromFailure}, 本类不再提供字符串拼接.
     * <p>
     * 保留此方法作为薄封装是历史 API 兼容 (ResultHandler 的 onFailure 通过它调
     * {@link SystemdChangeCode#fromFailure}), 无外部调用方. 也可由调用方直接调
     * {@link SystemdChangeCode#fromFailure(String, FailureCategory)}.
     */
    public static SystemdChangeCode fromFailure(String prefix, FailureCategory category) {
        return SystemdChangeCode.fromFailure(prefix, category);
    }

    /**
     * 执行变更命令 + 瞬态收尾轮询.
     *
     * @param action        systemctl 子命令 (start / stop / restart)
     * @param sudoPassword  SUDO_PASS 账号密码 (其他类型为 null)
     */
    public static TaskResult executeAction(SshConnection connection, HostIdentity identity,
                                    SystemdService service, AccountType accountType,
                                    String sudoPassword, String action,
                                    SystemdProber prober, OperationCodes codes) {
        boolean isRoot = accountType == AccountType.ROOT;
        boolean isSudoPass = accountType == AccountType.SUDO_PASS;
        String cmd = SystemdCommands.buildActionCommand(action, service.getUnitName(), isRoot, isSudoPass);
        String input = isSudoPass ? (sudoPassword + "\n") : null;

        SshConnection.CommandResult r;
        try {
            r = connection.exec(cmd, input, SystemdCommands.ACTION_TIMEOUT_MS);
        } catch (Exception e) {
            log.warn("[systemd {}] exec 异常 -> {} cmd={}", action, identity, cmd, e);
            return TaskResult.fail(identity, "systemctl " + action + " exec 异常: " + e.getMessage(),
                    FailureCategory.classifyFromThrowable(e), service.getId());
        }

        if (!r.isSuccess()) {
            if (RemoteFailureKeywords.isSudoAuthFailure(r.stderr())) {
                return TaskResult.fail(identity,
                        "sudo 认证失败: exit=" + r.exitCode() + " stderr=" + r.stderr(),
                        FailureCategory.AUTH_FAIL, service.getId());
            }
            return TaskResult.fail(identity,
                    "systemctl " + action + " 失败: exit=" + r.exitCode() + " stderr=" + r.stderr(),
                    FailureCategory.COMMAND_FAILED, service.getId());
        }

        // 命令成功 → 短轮询收敛瞬态 (systemctl 已阻塞到 job 完成, 多数情况首探即收敛)
        SystemdUnitSnapshot snapshot = pollConverged(connection, service.getUnitName(), prober);

        Map<String, Object> data = new HashMap<>(4, 1.0f);
        data.put("code", decideCode(snapshot, codes).name());
        if (snapshot != null) {
            data.put("snapshot", snapshot);
        }
        return TaskResult.success(identity, data, service.getId());
    }

    /**
     * 首探 + 最多 {@code POLL_MAX_ROUNDS} 轮等待收敛.
     * <p>
     * 探测异常 (SSH 抖动) 不中断轮询; 全部失败返回 null (调用方按未收敛处理).
     */
    private static SystemdUnitSnapshot pollConverged(SshConnection connection, String unitName,
                                                     SystemdProber prober) {
        SystemdUnitSnapshot snapshot = probeQuietly(connection, unitName, prober);
        if (isConverged(snapshot)) {
            return snapshot;
        }
        for (int round = 0; round < SystemdCommands.POLL_MAX_ROUNDS; round++) {
            try {
                Thread.sleep(SystemdCommands.POLL_INTERVAL_MS);
            } catch (InterruptedException ie) {
                Thread.currentThread().interrupt();
                return snapshot;
            }
            SystemdUnitSnapshot next = probeQuietly(connection, unitName, prober);
            if (next != null) {
                snapshot = next;
            }
            if (isConverged(snapshot)) {
                return snapshot;
            }
        }
        return snapshot;
    }

    private static SystemdUnitSnapshot probeQuietly(SshConnection connection, String unitName,
                                                    SystemdProber prober) {
        try {
            return prober.probe(connection, unitName);
        } catch (Exception e) {
            log.warn("[systemd] 操作后回查失败 (不影响命令结果): unit={} error={}", unitName, e.getMessage());
            return null;
        }
    }

    private static boolean isConverged(SystemdUnitSnapshot snapshot) {
        return snapshot != null
                && snapshot.activeState() != null
                && SystemdCommands.CONVERGED_ACTIVE_STATES.contains(snapshot.activeState());
    }

    /**
     * 按最终快照决定业务 code.
     * <p>
     * 快照缺失 (回查全失败) / 仍处瞬态 (含 AUTO_RESTARTING 循环) / 未知值 → onTransient
     * (落 TRANSIENT, 下次同步收敛 — 自动重启循环场景由下次同步识别为 AUTO_RESTARTING).
     */
    private static SystemdChangeCode decideCode(SystemdUnitSnapshot snapshot, OperationCodes codes) {
        if (snapshot == null) {
            return codes.onTransient();
        }
        SystemdServiceState state = SystemdCommands.mapState(
                snapshot.loadState(), snapshot.activeState(), snapshot.subState());
        return switch (state) {
            case RUNNING -> codes.onActive();
            case STOPPED -> codes.onInactive();
            case FAILED -> codes.onFailed();
            // UNTRACKED (unit 在操作过程中消失) 落到这里只是防御: systemctl 对 not-found
            // unit 必然 exit != 0, 正常路径已在 exec 处判失败, 走不到 decideCode.
            // AUTO_RESTARTING: 操作后仍在自动重启循环 → 归变更中 (下次同步识别为循环态)
            default -> codes.onTransient();
        };
    }
}
