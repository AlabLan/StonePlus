package io.github.alablan.stoneplus.process.dto;

import java.time.Instant;

/**
 * 进程扩展信息出参 — {@code GET /process/{id}/extra-info} (读库) 与
 * {@code POST /process/{id}/collect-detail} (采集并落库) 共用.
 * <p>
 * record 直接透出 {@link ProcessDetailSnapshot} 的三块内容 (嵌套 record Jackson
 * 序列化即 JSON 形态), 与 {@code process_extra_info.extra_info_json} 落库形态一致 —
 * 前端对两个端点的解析口径相同.
 *
 * @param processId   纳管 ID
 * @param pid         采集时的 PID
 * @param collectedAt 采集时刻 UTC (null = 从未采集)
 * @param process     进程画像块 (null = 未采集 / 该块全失败)
 * @param host        主机画像块
 * @param env         环境变量块 (key 名单脱敏后)
 * @param diff        差分元数据 (intervalSec=null = 首次采集)
 * @author Yanglf
 */
public record ProcessExtraInfoVO(
        String processId,
        Integer pid,
        Instant collectedAt,
        ProcessDetailSnapshot.ProcessBlock process,
        ProcessDetailSnapshot.HostBlock host,
        ProcessDetailSnapshot.EnvBlock env,
        ProcessDetailSnapshot.DiffMeta diff
) {

    public static ProcessExtraInfoVO of(String processId, ProcessDetailSnapshot s) {
        if (s == null) return null;
        return new ProcessExtraInfoVO(processId, s.pid(), s.collectedAt(),
                s.process(), s.host(), s.env(), s.diff());
    }
}
