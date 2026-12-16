package io.github.alablan.stoneplus.host.ops.collecthostinfo;

import io.github.alablan.stoneplus.host.dto.operation.CollectionInfo;
import io.github.alablan.stoneplus.host.entity.Host;
import io.github.alablan.stoneplus.host.service.IHostService;
import io.github.alablan.stoneplus.ssh.core.FailureCategory;
import io.github.alablan.stoneplus.ssh.core.HostIdentity;
import io.github.alablan.stoneplus.ssh.core.ResultHandler;
import io.github.alablan.stoneplus.ssh.core.TaskOutcome;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

/**
 * collectHostInfo Operation 结果处理器.
 * <p>
 * 把单台 host 采集结果落库:
 * <ul>
 *   <li>{@link #onSuccess} → {@code IHostService.markVerified(id, CollectionInfo)} —
 *       写 14 字段 + status=VERIFIED + 清 error</li>
 *   <li>{@link #onFailure} → {@code IHostService.markFailed(id, error, cat)} —
 *       仅改 status + lastCollectError, 保留上次成功数据</li>
 * </ul>
 * <p>
 * 来源: 原 {@code CollectHostInfoTask.doExecute} 内的 {@code hostMapper.updateById}
 * 直接调用. 事务边界上移到 Service (markVerified / markFailed), 与 P-100 原子性诉求一致.
 * <p>
 * 取 host.id 路径: Task 仅暴露 HostIdentity (ip, user, port); 通过
 * {@code hostService.getByIp(ip)} 反查 id.
 *
 * @author Yanglf
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class CollectHostInfoResultHandler implements ResultHandler<CollectHostInfoConfig> {

    private final IHostService hostService;

    @Override
    public void onSuccess(TaskOutcome outcome, CollectHostInfoConfig config) {
        HostIdentity identity = outcome.result().identity();
        // data 中携带 CollectionInfo (由 CollectHostInfoTask 写入)
        Object infoRaw = outcome.result().data().get(CollectHostInfoOperation.CollectHostInfoTask.DATA_KEY_COLLECTION);
        if (!(infoRaw instanceof CollectionInfo info)) {
            log.warn("[collectHostInfo] onSuccess 缺 CollectionInfo data (identity={})", identity);
            return;
        }
        // Tier 2 部分缺失提示 (可选, 仅 Task 在 success 且 tier2 有错误时填入)
        String tier2Note = (String) outcome.result().data().get(
                CollectHostInfoOperation.CollectHostInfoTask.DATA_KEY_TIER2_NOTE);
        try {
            Host host = hostService.getByIp(identity.ip());
            hostService.markVerified(host.getId(), info, tier2Note);
        } catch (Exception we) {
            log.warn("[collectHostInfo] ResultHandler onSuccess 写回 host 失败: {}", identity, we);
        }
    }

    @Override
    public void onFailure(TaskOutcome outcome, CollectHostInfoConfig config) {
        HostIdentity identity = outcome.result().identity();
        FailureCategory cat = outcome.result().category().orElse(FailureCategory.UNKNOWN);
        String error = outcome.result().failureReason() != null
                ? outcome.result().failureReason()
                : "未知失败";
        try {
            Host host = hostService.getByIp(identity.ip());
            hostService.markFailed(host.getId(), error, cat);
        } catch (Exception we) {
            log.warn("[collectHostInfo] ResultHandler onFailure 写回 host 失败: {}", identity, we);
        }
    }
}