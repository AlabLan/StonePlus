package io.github.alablan.stoneplus.release.dto;

import io.github.alablan.stoneplus.release.enums.ReleaseArtifactSource;
import io.github.alablan.stoneplus.release.enums.ReleaseArtifactStatus;

import java.time.Instant;

/**
 * 制品包 VO (SPEC_RELEASE_ROLLBACK_V2 §3 / §9.1 制品库 Tab)。
 * <p>
 * v2 增强 (2026-11-24): serviceName/domainName 批量反查填充 (域经服务集派生,
 * 不落库); manifestJson 仅详情端点带 (列表 VO 置 null — 列表行不需要背包清单)。
 *
 * @param id               制品包 id
 * @param serviceId        服务集 id
 * @param serviceName      服务集名 (联查填充; 服务集被删时 null)
 * @param domainName       所属业务域名 (经 topo_service.domain_id 派生; 未归属 null)
 * @param artifactVersion  版本号 (null = DRAFT 未定稿, finalize 时自动生成)
 * @param storePath        平台侧落盘目录 (影子 null)
 * @param fileCount        包内文件数 (影子 0)
 * @param totalSize        包内文件字节合计 (影子 / DRAFT 未定稿 null — finalize 汇总)
 * @param status           DRAFT / FINALIZED
 * @param source           UPLOADED / DISCOVERED / MANUAL
 * @param sourceLabel      三态展示词: 正式 / 存量 (§10.2 台账展示语义)
 * @param shadow           true = 影子 (平台无文件, 不可选来发版 30_170)
 * @param excessLabel      超出保留上限提示词 (非超额 null; keepVersions ≤ 0 恒 null)
 * @param manifestJson     包清单 JSON 串 (仅详情端点返回; 影子 null)
 * @param remark           备注
 * @param createTime       入库时间
 * @param createBy         创建人
 * @author Yanglf
 */
public record ReleaseArtifactVO(
        String id,
        String serviceId,
        String serviceName,
        String domainName,
        String artifactVersion,
        String storePath,
        Integer fileCount,
        Long totalSize,
        ReleaseArtifactStatus status,
        ReleaseArtifactSource source,
        String sourceLabel,
        boolean shadow,
        String excessLabel,
        String manifestJson,
        String remark,
        Instant createTime,
        String createBy
) {
}
