package io.github.alablan.stoneplus.systemd.ops.start;

import io.github.alablan.stoneplus.ssh.core.FailureCategory;
import io.github.alablan.stoneplus.ssh.core.ResultHandler;
import io.github.alablan.stoneplus.ssh.core.TaskOutcome;
import io.github.alablan.stoneplus.ssh.core.TaskResult;
import io.github.alablan.stoneplus.systemd.entity.SystemdChangeCode;
import io.github.alablan.stoneplus.systemd.entity.SystemdServiceState;
import io.github.alablan.stoneplus.systemd.ops.SystemdOpSupport;
import io.github.alablan.stoneplus.systemd.service.ISystemdService;
import io.github.alablan.stoneplus.systemd.service.internal.SystemdUnitSnapshot;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

import java.util.Map;

/**
 * systemd 服务纳管 start op 结果处理器.
 * <p>
 * 按 {@link TaskResult#data()} 的 code 反查 {@link SystemdChangeCode} 枚举, 直接拿
 * {@link SystemdChangeCode#businessState()} + {@link SystemdChangeCode#message()} 写库 —
 * 替代原 3 层散落字符串 switch case.
 * <p>
 * onSuccess: 变更结果 4 元组 (START_OK / START_INACTIVE_UNEXPECTED / START_UNIT_FAILED /
 * START_TRANSIENT_TIMEOUT) → 业务态 + message 由枚举自带, applyActionResult 落库.
 * onFailure: 命令级失败 / 门禁拒绝 → 走 {@link SystemdOpSupport#fromFailure} 派生失败族 code
 * (START_AUTH_FAILED / START_NO_PRIVILEGE / START_CMD_FAILED / START_REJECTED),
 * 业务态保持不动 (自愈), 但写 {@code lastSyncSuccess=false} + {@code lastSyncError}.
 *
 * @author Yanglf
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class SystemdStartResultHandler implements ResultHandler<SystemdStartConfig> {

    private final ISystemdService systemdService;

    @Override
    public void onSuccess(TaskOutcome outcome, SystemdStartConfig config) {
        try {
            dispatch(outcome.result(), config.getServiceId());
        } catch (Exception e) {
            log.error("[systemdStart ResultHandler] onSuccess 失败: serviceId={}",
                    config.getServiceId(), e);
        }
    }

    @Override
    public void onFailure(TaskOutcome outcome, SystemdStartConfig config) {
        // 命令级失败 / 门禁拒绝: 业务态保持不动 (自愈), 但失败原因必须落库供用户感知
        TaskResult r = outcome.result();
        log.warn("[systemdStart] 失败: serviceId={} reason={}",
                config.getServiceId(), r.failureReason());
        try {
            // fromFailure 返回 SystemdChangeCode 枚举, markSyncFailure 内部 .name() 落字符串 DB 列
            SystemdChangeCode code = SystemdOpSupport.fromFailure("START", r.category().orElse(null));
            systemdService.markSyncFailure(config.getServiceId(), code.name(), r.failureReason());
        } catch (Exception e) {
            log.error("[systemdStart ResultHandler] 写失败标记异常: serviceId={}",
                    config.getServiceId(), e);
        }
    }

    private void dispatch(TaskResult result, String serviceId) {
        Map<String, Object> data = result.data();
        SystemdChangeCode code = parseCode(
                data.get("code") instanceof String s ? s : null);
        SystemdUnitSnapshot snapshot = data.get("snapshot") instanceof SystemdUnitSnapshot snap
                ? snap : null;
        // 枚举自带 businessState: START_OK → RUNNING, START_INACTIVE_UNEXPECTED → STOPPED,
        // START_UNIT_FAILED → FAILED, START_TRANSIENT_TIMEOUT → TRANSIENT.
        // SYNC_OK / SYNC_UNTRACKED / 失败族 businessState 都为 null, 理论上不会到 dispatch (本 op 不用),
        // 但保持防御性: null 落到 applyActionResult 后调用方应已校验或忽略.
        SystemdServiceState state = code.businessState() != null
                ? code.businessState()
                : SystemdServiceState.TRANSIENT;  // 防御性 fallback
        systemdService.applyActionResult(serviceId, state, code.name(), code.message(), snapshot);
    }

    /**
     * 字符串 → 枚举反查 (防御未知值). 走 {@link SystemdChangeCode#valueOf} (编译期保证枚举存在),
     * 未知字符串降级为 {@link SystemdChangeCode#START_TRANSIENT_TIMEOUT} (业务态暂态, 等下次同步收敛).
     */
    private static SystemdChangeCode parseCode(String s) {
        if (s == null) return SystemdChangeCode.START_TRANSIENT_TIMEOUT;
        try {
            return SystemdChangeCode.valueOf(s);
        } catch (Exception e) {
            log.warn("[systemdStart] 未知 code: {}", s);
            return SystemdChangeCode.START_TRANSIENT_TIMEOUT;
        }
    }
}
