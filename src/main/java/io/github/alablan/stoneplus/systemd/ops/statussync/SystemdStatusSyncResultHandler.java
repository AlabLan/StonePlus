package io.github.alablan.stoneplus.systemd.ops.statussync;

import io.github.alablan.stoneplus.ssh.core.ResultHandler;
import io.github.alablan.stoneplus.ssh.core.TaskOutcome;
import io.github.alablan.stoneplus.ssh.core.TaskResult;
import io.github.alablan.stoneplus.systemd.entity.SystemdChangeCode;
import io.github.alablan.stoneplus.systemd.entity.SystemdServiceState;
import io.github.alablan.stoneplus.systemd.ops.SystemdOpSupport;
import io.github.alablan.stoneplus.systemd.service.ISystemdService;
import io.github.alablan.stoneplus.systemd.service.internal.SystemdCommands;
import io.github.alablan.stoneplus.systemd.service.internal.SystemdUnitSnapshot;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

import java.util.Map;

/**
 * systemd 服务纳管状态同步 op 结果处理器.
 * <p>
 * SYNC_OK → {@code applySnapshot} 全量刷新 (快照字段 + 业务态 + lastSyncAt).
 * 业务态由 {@link SystemdCommands#mapState(String, String)} 从 (LoadState, ActiveState) 映射 —
 * LoadState=not-found/masked 优先短路为 UNTRACKED (追踪丢失), 避免"unit 被删"被误判成 STOPPED.
 * <p>
 * 探测失败走 {@link #onFailure} — <strong>不改业务态</strong> (核心原则: 探测失败不改业务态,
 * 等下次同步自愈), 但写 {@code lastSyncSuccess=false} + {@code lastSyncError}:
 * SSH 连不上、主机不是 systemd 这类错误用户必须能看见, 否则"状态一直不刷新"无从排查.
 * <p>
 * <b>批量探活兼容</b> (2026-09-08): serviceId 优先从 {@code outcome.result().targetId()} 取
 * (批量 Resolver 注入), 兜底 {@code config.getServiceId()} (旧单值路径). 两路径统一.
 *
 * @author Yanglf
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class SystemdStatusSyncResultHandler implements ResultHandler<SystemdStatusSyncConfig> {

    private final ISystemdService systemdService;

    /** 统一取 serviceId: 批量优先 outcome.targetId, 兜底 config 单值. */
    private static String serviceIdOf(TaskResult result, SystemdStatusSyncConfig config) {
        String tid = result.targetId();
        return tid != null ? tid : config.getServiceId();
    }

    @Override
    public void onSuccess(TaskOutcome outcome, SystemdStatusSyncConfig config) {
        String serviceId = serviceIdOf(outcome.result(), config);
        try {
            TaskResult result = outcome.result();
            Map<String, Object> data = result.data();
            SystemdUnitSnapshot snapshot = data.get("snapshot") instanceof SystemdUnitSnapshot snap
                    ? snap : null;
            if (snapshot == null) {
                log.warn("[systemdStatusSync] onSuccess 但快照缺失, 不落库: serviceId={}", serviceId);
                return;
            }
            SystemdServiceState state = SystemdCommands.mapState(
                    snapshot.loadState(), snapshot.activeState(), snapshot.subState());
            // 追踪丢失单独给 code: 探测本身是成功的 (拿到了权威答案), 但答案是"unit 没了" —
            // 不能报 SYNC_OK 让用户以为一切正常
            boolean untracked = state == SystemdServiceState.UNTRACKED;
            SystemdChangeCode syncCode = untracked
                    ? SystemdChangeCode.SYNC_UNTRACKED
                    : SystemdChangeCode.SYNC_OK;
            // 基础语义走枚举 message (与 start/stop/restart 三个 handler 对称);
            // 动态上下文仅追踪丢失补一句原因, 正常同步不加 ActiveState — 业务态标签已表达
            String syncMessage = syncCode.message()
                    + (untracked ? "（远端 unit 不存在、已改名或已被屏蔽）" : "");
            systemdService.applySnapshot(serviceId, snapshot, state,
                    syncCode.name(), syncMessage);
        } catch (Exception e) {
            log.error("[systemdStatusSync ResultHandler] onSuccess 失败: serviceId={}",
                    serviceId, e);
        }
    }

    @Override
    public void onFailure(TaskOutcome outcome, SystemdStatusSyncConfig config) {
        // 探测失败 (SSH 抖动 / 非 systemd 主机 exit 127 / systemctl 报错):
        // 业务态保持不动等下次同步自愈, 但失败原因必须落库 — 用户要能区分
        // "服务真的停了" 和 "平台压根连不上, 状态是过期的"
        String serviceId = serviceIdOf(outcome.result(), config);
        TaskResult r = outcome.result();
        log.warn("[systemdStatusSync] 探测失败: serviceId={} reason={}",
                serviceId, r.failureReason());
        try {
            SystemdChangeCode code = SystemdOpSupport.fromFailure("SYNC", r.category().orElse(null));
            systemdService.markSyncFailure(serviceId, code.name(), r.failureReason());
        } catch (Exception e) {
            log.error("[systemdStatusSync ResultHandler] 写失败标记异常: serviceId={}",
                    serviceId, e);
        }
    }
}
