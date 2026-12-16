package io.github.alablan.stoneplus.systemd.ops.stop;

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
 * systemd 服务纳管 stop op 结果处理器.
 * <p>
 * 按 {@link TaskResult#data()} 的 code 反查 {@link SystemdChangeCode} 枚举, 直接拿
 * {@link SystemdChangeCode#businessState()} + {@link SystemdChangeCode#message()} 写库 —
 * 替代原 3 层散落字符串 switch case.
 * <p>
 * 变更结果 4 元组 (STOP_OK / STOP_STILL_ACTIVE / STOP_UNIT_FAILED / STOP_TRANSIENT_TIMEOUT)
 * + 失败族 4 值 (STOP_AUTH_FAILED / STOP_NO_PRIVILEGE / STOP_CMD_FAILED / STOP_REJECTED),
 * 共 8 个枚举值; 失败族由 {@link SystemdOpSupport#fromFailure} 派生.
 *
 * @author Yanglf
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class SystemdStopResultHandler implements ResultHandler<SystemdStopConfig> {

    private final ISystemdService systemdService;

    @Override
    public void onSuccess(TaskOutcome outcome, SystemdStopConfig config) {
        try {
            dispatch(outcome.result(), config.getServiceId());
        } catch (Exception e) {
            log.error("[systemdStop ResultHandler] onSuccess 失败: serviceId={}",
                    config.getServiceId(), e);
        }
    }

    @Override
    public void onFailure(TaskOutcome outcome, SystemdStopConfig config) {
        TaskResult r = outcome.result();
        log.warn("[systemdStop] 失败: serviceId={} reason={}",
                config.getServiceId(), r.failureReason());
        try {
            SystemdChangeCode code = SystemdOpSupport.fromFailure("STOP", r.category().orElse(null));
            systemdService.markSyncFailure(config.getServiceId(), code.name(), r.failureReason());
        } catch (Exception e) {
            log.error("[systemdStop ResultHandler] 写失败标记异常: serviceId={}",
                    config.getServiceId(), e);
        }
    }

    private void dispatch(TaskResult result, String serviceId) {
        Map<String, Object> data = result.data();
        SystemdChangeCode code = parseCode(
                data.get("code") instanceof String s ? s : null);
        SystemdUnitSnapshot snapshot = data.get("snapshot") instanceof SystemdUnitSnapshot snap
                ? snap : null;
        SystemdServiceState state = code.businessState() != null
                ? code.businessState()
                : SystemdServiceState.TRANSIENT;  // 防御性 fallback
        systemdService.applyActionResult(serviceId, state, code.name(), code.message(), snapshot);
    }

    private static SystemdChangeCode parseCode(String s) {
        if (s == null) return SystemdChangeCode.STOP_TRANSIENT_TIMEOUT;
        try {
            return SystemdChangeCode.valueOf(s);
        } catch (Exception e) {
            log.warn("[systemdStop] 未知 code: {}", s);
            return SystemdChangeCode.STOP_TRANSIENT_TIMEOUT;
        }
    }
}
