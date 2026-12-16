package io.github.alablan.stoneplus.release.service;

import io.github.alablan.stoneplus.auth.OperatorUtils;
import io.github.alablan.stoneplus.common.base.PageQuery;
import io.github.alablan.stoneplus.common.base.PageResult;
import io.github.alablan.stoneplus.common.exception.BusinessException;
import io.github.alablan.stoneplus.common.response.ResultCode;
import io.github.alablan.stoneplus.common.util.JsonUtils;
import io.github.alablan.stoneplus.config.StonePlusProperties;
import io.github.alablan.stoneplus.release.dto.ReleaseArtifactDetailVO;
import io.github.alablan.stoneplus.release.dto.ReleaseArtifactVO;
import io.github.alablan.stoneplus.release.entity.ReleaseArtifact;
import io.github.alablan.stoneplus.release.enums.ReleaseArtifactSource;
import io.github.alablan.stoneplus.release.enums.ReleaseArtifactStatus;
import io.github.alablan.stoneplus.release.mapper.ReleaseArtifactMapper;
import io.github.alablan.stoneplus.release.mapper.ReleaseItemMapper;
import io.github.alablan.stoneplus.release.mapper.ReleaseTaskMapper;
import io.github.alablan.stoneplus.topology.entity.TopoDomain;
import io.github.alablan.stoneplus.topology.entity.TopoService;
import io.github.alablan.stoneplus.topology.mapper.TopoDomainMapper;
import io.github.alablan.stoneplus.topology.mapper.TopoServiceMapper;
import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.toolkit.IdWorker;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.multipart.MultipartFile;

import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.DigestInputStream;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.ZoneId;
import java.time.ZonedDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;

/**
 * 制品包库服务 (SPEC_RELEASE_ROLLBACK_V2 §3, I8/I9/I10) — v2 包模型.
 * <p>
 * 生命周期: {@link #createPackage} 建包 (DRAFT, version 可空) →
 * {@link #addFile} 追加文件 (仅 DRAFT, 随流 sha256 + 落盘 + 写 manifest) →
 * {@link #finalizePackage} 定稿 (file_count ≥ 1; version 为空自动生成
 * {@code yyyyMMdd-HHmmss-聚合指纹前8}, 撞号追加 -2) → FINALIZED 只读.
 * <p>
 * 落盘布局 {@code {storePath}/{serviceId}/{artifactId}/{fileName}}
 * (id 落库前先发雪花, 路径即确定).
 * 影子转正 (I8) v2 语义: 建包填的 version 命中存量影子 → 复用影子行 id 作包 id
 * (继续追加文件, finalize 时 source→UPLOADED); 命中正式包 → 30_161.
 * <p>
 * 删除拦截 (I9): 在途单引用 / 仍是某实例当前版本 (I4 派生 countSuccessByToArtifact)
 * → 30_162; 真包删库同时删落盘目录 (删失败只记日志不阻断 — 孤儿目录可人工清).
 *
 * @author Yanglf
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class ArtifactService {

    /** 包 manifest 类型标记 (v2 多文件形状, ArtifactFileEntry 为 manifest 专有形状) */
    private static final String MANIFEST_TYPE_PACKAGE = "PACKAGE";
    /** 自动版本号: 日期时间段格式 (finalize 时区 = backupTimestampZone 同源) */
    private static final DateTimeFormatter AUTO_VERSION_TS =
            DateTimeFormatter.ofPattern("yyyyMMdd-HHmmss");
    /** 自动版本号撞号时的序号后缀上限 (防极端反复撞号死循环) */
    private static final int AUTO_VERSION_MAX_SUFFIX = 50;

    private final ReleaseArtifactMapper artifactMapper;
    private final ReleaseTaskMapper taskMapper;
    private final ReleaseItemMapper itemMapper;
    private final TopoServiceMapper topoServiceMapper;
    private final TopoDomainMapper topoDomainMapper;
    private final StonePlusProperties properties;

    // ============== 建包 ==============

    /**
     * 建包 (DRAFT). version 可空 (finalize 时自动生成);
     * 撞影子 → 复用影子行 (I8 转正路径的 v2 形态), 撞正式包 → 30_161.
     */
    @Transactional(rollbackFor = Exception.class)
    public ReleaseArtifactVO createPackage(String serviceId, String version, String remark) {
        if (serviceId == null || serviceId.isBlank()) {
            throw new BusinessException(ResultCode.VALIDATION_ERROR, "serviceId 不能为空");
        }
        if (topoServiceMapper.selectById(serviceId) == null) {
            throw new BusinessException(ResultCode.TOPOLOGY_SERVICE_NOT_FOUND);
        }
        String ver = version == null || version.isBlank() ? null : version.trim();
        if (ver != null && ver.length() > 64) {
            throw new BusinessException(ResultCode.VALIDATION_ERROR, "版本号最长 64 字符");
        }

        if (ver != null) {
            ReleaseArtifact existing = artifactMapper.selectByServiceAndVersion(serviceId, ver);
            if (existing != null) {
                if (existing.getSource() == ReleaseArtifactSource.UPLOADED) {
                    throw new BusinessException(ResultCode.RELEASE_ARTIFACT_VERSION_DUPLICATE,
                            "服务集已存在版本 " + ver + " 的制品包");
                }
                // 影子复用 (I8 v2): 用户建的包接着影子版本号继续走 —
                // 原行补 DRAFT 状态, 引用它的历史 from/to 链 (artifactId) 保持稳定
                NameMaps shadowNames = fullNames(existing.getServiceId());
                return toVO(promoteShadow(existing, remark), null,
                        shadowNames.serviceMap(), shadowNames.domainNames(), true);
            }
        }

        ReleaseArtifact artifact = new ReleaseArtifact();
        artifact.setId(String.valueOf(IdWorker.getId()));
        artifact.setServiceId(serviceId);
        artifact.setArtifactVersion(ver);
        // 包根先于文件落盘确定 (布局 {storeRoot}/{serviceId}/{artifactId}/)
        artifact.setStorePath(Path.of(properties.getRelease().getStorePath(),
                serviceId, artifact.getId()).toString());
        artifact.setFileCount(0);
        artifact.setStatus(ReleaseArtifactStatus.DRAFT);
        artifact.setSource(ReleaseArtifactSource.UPLOADED);
        artifact.setRemark(remark);
        try {
            artifactMapper.insert(artifact);
        } catch (DuplicateKeyException e) {
            // 并发建包撞 uk_service_version (check-then-act 的窗口) → 业务码而非 500
            throw new BusinessException(ResultCode.RELEASE_ARTIFACT_VERSION_DUPLICATE,
                    "服务集已存在版本 " + ver + " 的制品包 (并发冲突)");
        }
        log.info("[release] 制品包已建: id={}, serviceId={}, version={} (DRAFT)",
                artifact.getId(), serviceId, ver);
        NameMaps names = fullNames(artifact.getServiceId());
        return toVO(artifact, null, names.serviceMap(), names.domainNames(), true);
    }

    /** 影子复用: 原行转 DRAFT 包 (文件后续追加, finalize 时 source→UPLOADED) */
    private ReleaseArtifact promoteShadow(ReleaseArtifact shadow, String remark) {
        // 幂等: 已转正且仍处于 DRAFT 的包再次 createPackage(同 version) 时不得二次清空 —
        // 否则已落盘文件从 manifest 消失成孤儿 (评审 P2). 只在首次真影子(非 DRAFT)时初始化.
        boolean alreadyPromoted = shadow.getStatus() == ReleaseArtifactStatus.DRAFT;
        if (!alreadyPromoted) {
            shadow.setFileCount(0);
            shadow.setManifestJson(null);
            // 包根路径补齐 (影子原本无文件无目录)
            shadow.setStorePath(Path.of(properties.getRelease().getStorePath(),
                    shadow.getServiceId(), shadow.getId()).toString());
        }
        shadow.setStatus(ReleaseArtifactStatus.DRAFT);
        if (shadow.getRemark() == null || shadow.getRemark().isBlank()) {
            shadow.setRemark(remark != null && !remark.isBlank() ? remark : "由存量登记转正");
        }
        shadow.setUpdateBy(OperatorUtils.currentUsername());
        artifactMapper.updateById(shadow);
        log.info("[release] 影子制品复用为 DRAFT 包: id={}, serviceId={}, version={}",
                shadow.getId(), shadow.getServiceId(), shadow.getArtifactVersion());
        return shadow;
    }

    // ============== 追加 / 删文件 (仅 DRAFT) ==============

    /**
     * 追加文件 (仅 DRAFT): 随流 sha256 + 落盘 + 更新 manifest.
     * 同包文件名重复 → 30_176.
     */
    @Transactional(rollbackFor = Exception.class)
    public ReleaseArtifactVO addFile(String id, MultipartFile file) {
        ReleaseArtifact artifact = requireDraft(id);
        if (file == null || file.isEmpty()) {
            throw new BusinessException(ResultCode.VALIDATION_ERROR, "制品文件不能为空");
        }
        String fileName = sanitizeFileName(file.getOriginalFilename());

        List<ArtifactFileEntry> files = parseFiles(artifact);
        if (files.stream().anyMatch(f -> f.fileName().equals(fileName))) {
            throw new BusinessException(ResultCode.RELEASE_ARTIFACT_FILE_CONFLICT,
                    "包内已存在同名文件: " + fileName);
        }
        StoredFile stored = storeFile(file, artifact.getServiceId(), id, fileName);
        files.add(new ArtifactFileEntry(fileName, stored.storePath(), stored.sha256(), stored.size()));

        artifact.setManifestJson(JsonUtils.toJson(new ArtifactManifest(MANIFEST_TYPE_PACKAGE, files)));
        artifact.setFileCount(files.size());
        artifact.setUpdateBy(OperatorUtils.currentUsername());
        artifactMapper.updateById(artifact);
        log.info("[release] 包内文件已追加: artifactId={}, file={} ({} B, {} 个文件)",
                id, fileName, stored.size(), files.size());
        NameMaps names = fullNames(artifact.getServiceId());
        return toVO(artifact, null, names.serviceMap(), names.domainNames(), true);
    }

    /**
     * 删包内文件 (仅 DRAFT): 同步删落盘 + 更新 manifest.
     */
    @Transactional(rollbackFor = Exception.class)
    public ReleaseArtifactVO removeFile(String id, String fileName) {
        ReleaseArtifact artifact = requireDraft(id);
        String name = sanitizeFileName(fileName);
        List<ArtifactFileEntry> files = new ArrayList<>(parseFiles(artifact));
        boolean removed = files.removeIf(f -> f.fileName().equals(name));
        if (!removed) {
            throw new BusinessException(ResultCode.RELEASE_ARTIFACT_FILE_MISSING,
                    "包内不存在文件: " + name);
        }
        try {
            Files.deleteIfExists(Path.of(artifact.getStorePath()).resolve(name));
        } catch (IOException e) {
            // 删失败不阻断 — manifest 已不含它, 孤儿文件按平台目录可人工清
            log.warn("[release] 包内文件落盘删除失败 (孤儿文件): artifactId={}, file={}", id, name, e);
        }
        artifact.setManifestJson(JsonUtils.toJson(new ArtifactManifest(MANIFEST_TYPE_PACKAGE, files)));
        artifact.setFileCount(files.size());
        artifact.setUpdateBy(OperatorUtils.currentUsername());
        artifactMapper.updateById(artifact);
        log.info("[release] 包内文件已删除: artifactId={}, file={} (剩 {} 个)", id, name, files.size());
        NameMaps names = fullNames(artifact.getServiceId());
        return toVO(artifact, null, names.serviceMap(), names.domainNames(), true);
    }

    // ============== finalize ==============

    /**
     * 定稿 (仅 DRAFT, file_count ≥ 1 否则 30_175): version 为空 → 自动生成
     * {@code {yyyyMMdd-HHmmss}-{聚合指纹前8位}} (所有文件 sha256 按<b>落位名</b>排序拼接后
     * 整体 sha256 前 8 位, 同内容包 → 同指纹); 撞号追加 {@code -2} 起递增.
     * DRAFT → FINALIZED.
     */
    @Transactional(rollbackFor = Exception.class)
    public ReleaseArtifactVO finalizePackage(String id) {
        ReleaseArtifact artifact = requireDraft(id);
        List<ArtifactFileEntry> files = parseFiles(artifact);
        if (files.isEmpty()) {
            throw new BusinessException(ResultCode.RELEASE_ARTIFACT_EMPTY,
                    "制品包内没有文件, 请先上传 jar 后再定稿");
        }
        long totalSize = 0;
        for (ArtifactFileEntry f : files) {
            // 定稿时校验落盘文件真实存在 — 否则包定稿成功却到 TRANSFER 才暴露 (评审 P2).
            // manifest 的 storePath = "含根完整相对路径"(相对工作目录), 与追加时落盘同一基准.
            if (!Files.isRegularFile(Path.of(f.storePath()))) {
                throw new BusinessException(ResultCode.RELEASE_ARTIFACT_FILE_MISSING,
                        "包内文件落盘缺失, 请重新上传: " + f.fileName());
            }
            totalSize += Math.max(0, f.size());
        }

        if (artifact.getArtifactVersion() == null || artifact.getArtifactVersion().isBlank()) {
            artifact.setArtifactVersion(generateVersion(artifact.getServiceId(), files));
        }
        // 撞号兜底 (uk 对 NULL 不去重, 这里已非 NULL — 应用层前置查一次)
        ReleaseArtifact dup = artifactMapper.selectByServiceAndVersion(
                artifact.getServiceId(), artifact.getArtifactVersion());
        if (dup != null && !dup.getId().equals(id)) {
            throw new BusinessException(ResultCode.RELEASE_ARTIFACT_VERSION_DUPLICATE,
                    "服务集已存在版本 " + artifact.getArtifactVersion() + " 的制品包");
        }

        artifact.setTotalSize(totalSize);
        artifact.setStatus(ReleaseArtifactStatus.FINALIZED);
        artifact.setSource(ReleaseArtifactSource.UPLOADED);
        artifact.setUpdateBy(OperatorUtils.currentUsername());
        try {
            artifactMapper.updateById(artifact);
        } catch (DuplicateKeyException e) {
            // 并发定稿撞 uk (两包同秒同内容选同一自动版本号) → 业务码而非 500
            throw new BusinessException(ResultCode.RELEASE_ARTIFACT_VERSION_DUPLICATE,
                    "服务集已存在版本 " + artifact.getArtifactVersion() + " 的制品包 (并发定稿冲突)");
        }
        log.info("[release] 制品包已定稿: id={}, version={}, files={}, totalSize={}",
                id, artifact.getArtifactVersion(), files.size(), totalSize);
        NameMaps names = fullNames(artifact.getServiceId());
        return toVO(artifact, null, names.serviceMap(), names.domainNames(), true);
    }

    /** 自动版本号: {yyyyMMdd-HHmmss}-{聚合指纹前8}; 撞号追加 -2..-N */
    private String generateVersion(String serviceId, List<ArtifactFileEntry> files) {
        String fingerprint = aggregateFingerprint(files);
        ZonedDateTime now = ZonedDateTime.now(ZoneId.of(
                properties.getRelease().getBackupTimestampZone().getId()));
        String base = now.format(AUTO_VERSION_TS) + "-" + fingerprint;
        if (artifactMapper.selectByServiceAndVersion(serviceId, base) == null) {
            return base;
        }
        // 后缀 -2..-N: 每个候选先检查再递增 (评审 P2: 原实现最后一个候选 base-N 从未被检查)
        for (int i = 2; i <= AUTO_VERSION_MAX_SUFFIX; i++) {
            String candidate = base + "-" + i;
            if (artifactMapper.selectByServiceAndVersion(serviceId, candidate) == null) {
                return candidate;
            }
        }
        throw new BusinessException(ResultCode.RELEASE_ARTIFACT_VERSION_DUPLICATE,
                "自动版本号连续撞号 " + AUTO_VERSION_MAX_SUFFIX + " 次, 请手填版本号");
    }

    /** 包聚合指纹: 文件 sha256 按 fileName 排序拼接后整体 sha256 前 8 位 */
    static String aggregateFingerprint(List<ArtifactFileEntry> files) {
        String joined = files.stream()
                .sorted(Comparator.comparing(ArtifactFileEntry::fileName))
                .map(ArtifactFileEntry::sha256)
                .collect(Collectors.joining());
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            return HexFormat.of().formatHex(digest.digest(joined.getBytes(java.nio.charset.StandardCharsets.UTF_8)))
                    .substring(0, 8);
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("JVM 缺少 SHA-256", e);
        }
    }

    // ============== 分页 / 详情 ==============

    /**
     * 制品分页 (keyword 模糊匹配版本号; domainId 业务域切片, NONE = 未归属;
     * status 服务端过滤 — 前端当前页假筛选已废; excess=超出保留上限的旧版本,
     * 纯派生不自动删). 默认入库时间倒序, order=createTime & asc=true 时升序.
     * <p>
     * serviceName/domainName 批量反查填充 (域经 topo_service.domain_id 派生,
     * 不落库 — 域归属可改, 落库即过期快照).
     */
    public PageResult<ReleaseArtifactVO> page(PageQuery query, String serviceId,
                                              String keyword, String domainId, String status) {
        String kw = keyword == null || keyword.isBlank() ? null : keyword.trim();
        String dom = domainId == null || domainId.isBlank() ? null : domainId.trim();
        ReleaseArtifactStatus st = parseStatus(status);
        boolean unassigned = "NONE".equals(dom);
        boolean hasDomainFilter = dom != null;

        LambdaQueryWrapper<ReleaseArtifact> wrapper = new LambdaQueryWrapper<ReleaseArtifact>()
                .eq(serviceId != null && !serviceId.isBlank(),
                        ReleaseArtifact::getServiceId, serviceId)
                .eq(st != null, ReleaseArtifact::getStatus, st)
                .like(kw != null, ReleaseArtifact::getArtifactVersion, kw);
        // 排序只由 wrapper 控制 (白名单: 仅 createTime; asc=true 升序, 缺省倒序),
        // 不经 query.toMybatisPage() 的 OrderItem — 避免 ORDER BY 重复拼接;
        // id 雪花单调恒作确定性 tiebreaker (finished_at 同秒先例同款手法)
        boolean ascTime = "createTime".equals(query.orderBy())
                && Boolean.TRUE.equals(query.asc());
        wrapper.orderBy(true, ascTime, ReleaseArtifact::getCreateTime)
                .orderByDesc(ReleaseArtifact::getId);
        if (hasDomainFilter) {
            // 域不在本表 — 先按域反查服务集 id 集合再 IN 过滤 (NONE = 未归属 IS NULL);
            // 反查集合可能为空 → 直接空页, 不发 IN ()
            List<String> serviceIds = unassigned
                    ? topoServiceMapper.selectList(
                            new LambdaQueryWrapper<TopoService>()
                                    .isNull(TopoService::getDomainId))
                            .stream().map(TopoService::getId).toList()
                    : topoServiceMapper.selectList(
                            new LambdaQueryWrapper<TopoService>()
                                    .eq(TopoService::getDomainId, dom))
                            .stream().map(TopoService::getId).toList();
            if (serviceIds.isEmpty()) {
                return PageResult.empty();
            }
            wrapper.in(ReleaseArtifact::getServiceId, serviceIds);
        }
        // 分页对象不带 OrderItem (排序已在 wrapper), 只要 current/size
        PageResult<ReleaseArtifact> page = PageResult.of(artifactMapper.selectPage(
                new com.baomidou.mybatisplus.extension.plugins.pagination.Page<>(
                        query.current(), query.size()), wrapper));

        Map<String, Integer> excessRanks = excessRanks(page.records());
        Map<String, TopoService> svcMap = serviceMap(
                page.records().stream().map(ReleaseArtifact::getServiceId).toList());
        Map<String, String> domNames = domainNameMap(svcMap);
        List<ReleaseArtifactVO> vos = page.records().stream()
                .map(a -> toVO(a, excessRanks.get(a.getId()), svcMap, domNames, false))
                .toList();
        return new PageResult<>(page.total(), page.current(), page.size(), page.pages(), vos);
    }

    /**
     * 制品包详情: 基本信息 (manifestJson 完整) + 引用状态两计数
     * (在途单引用数 / 现行版本账本行数 — 删除拦截 I9 的透明化).
     */
    public ReleaseArtifactDetailVO detail(String id) {
        ReleaseArtifact artifact = artifactMapper.selectById(id);
        if (artifact == null) {
            throw new BusinessException(ResultCode.RELEASE_ARTIFACT_NOT_FOUND);
        }
        Map<String, TopoService> svcMap = serviceMap(List.of(artifact.getServiceId()));
        return new ReleaseArtifactDetailVO(
                toVO(artifact, null, svcMap, domainNameMap(svcMap), true),
                taskMapper.countActiveByArtifactId(id),
                itemMapper.countSuccessByToArtifact(id));
    }

    /** status 参数解析 (null/空/非法 → null; 非法不报错按不过滤 — 与 keyword 同宽容度) */
    private static ReleaseArtifactStatus parseStatus(String status) {
        if (status == null || status.isBlank()) {
            return null;
        }
        try {
            return ReleaseArtifactStatus.valueOf(status.trim());
        } catch (IllegalArgumentException e) {
            return null;
        }
    }

    /**
     * 保留策略标记 (§10.1「超出保留上限」提示): 每服务按入库时间倒序排名,
     * 排名 ≥ keepVersions 的旧版本 = excess. keepVersions ≤ 0 = 关闭提示.
     */
    private Map<String, Integer> excessRanks(List<ReleaseArtifact> rows) {
        int keep = properties.getRelease().getKeepVersions();
        if (keep <= 0 || rows.isEmpty()) {
            return Map.of();
        }
        Map<String, Integer> ranks = new HashMap<>();
        Set<String> serviceIds = rows.stream().map(ReleaseArtifact::getServiceId).collect(Collectors.toSet());
        for (String sid : serviceIds) {
            List<String> orderedIds = artifactMapper.selectList(
                            new com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper<ReleaseArtifact>()
                                    .eq(ReleaseArtifact::getServiceId, sid)
                                    .eq(ReleaseArtifact::getStatus, ReleaseArtifactStatus.FINALIZED)
                                    .orderByDesc(ReleaseArtifact::getCreateTime)
                                    .orderByDesc(ReleaseArtifact::getId))
                    .stream().map(ReleaseArtifact::getId).toList();
            for (int i = 0; i < orderedIds.size(); i++) {
                if (i >= keep) {
                    ranks.put(orderedIds.get(i), i);
                }
            }
        }
        return ranks;
    }

    /** 实体 → VO (sourceLabel / shadow 单一来源; manifestJson 仅详情带; 名字从预查 map 取) */
    ReleaseArtifactVO toVO(ReleaseArtifact a, Integer excessRank,
                           Map<String, TopoService> serviceMap, Map<String, String> domainNames,
                           boolean withManifest) {
        TopoService svc = serviceMap.get(a.getServiceId());
        String domainId = svc == null ? null : svc.getDomainId();
        return new ReleaseArtifactVO(a.getId(), a.getServiceId(),
                svc == null ? null : svc.getName(),
                domainId == null ? null : domainNames.get(domainId),
                a.getArtifactVersion(),
                a.getStorePath(), a.getFileCount(), a.getTotalSize(), a.getStatus(), a.getSource(),
                a.getSource() == ReleaseArtifactSource.UPLOADED ? "正式" : "存量",
                a.getSource() != ReleaseArtifactSource.UPLOADED,
                excessRank == null ? null : "超出保留上限 (第 " + (excessRank + 1) + " 新)",
                withManifest ? a.getManifestJson() : null,
                a.getRemark(), a.getCreateTime(), a.getCreateBy());
    }

    /** 批量反查服务集实体 (id → entity; 单 SQL selectBatchIds, 不逐行查) */
    private Map<String, TopoService> serviceMap(List<String> serviceIds) {
        if (serviceIds.isEmpty()) {
            return Map.of();
        }
        return topoServiceMapper.selectBatchIds(serviceIds).stream()
                .collect(Collectors.toMap(TopoService::getId, s -> s, (x, y) -> x));
    }

    /**
     * 单包名字反查 (变更端点返回当前包时用): serviceId → {id → 实体} 单条 map +
     * 域名 map, 直配 {@link #toVO} 的双 map 入参.
     */
    private record NameMaps(Map<String, TopoService> serviceMap, Map<String, String> domainNames) {
    }

    private NameMaps fullNames(String serviceId) {
        Map<String, TopoService> svcMap = serviceMap(List.of(serviceId));
        return new NameMaps(svcMap, domainNameMap(svcMap));
    }

    /** 批量反查域名 (domainId → name; 未归属不出现) */
    private Map<String, String> domainNameMap(Map<String, TopoService> serviceMap) {
        Set<String> domainIds = serviceMap.values().stream()
                .map(TopoService::getDomainId)
                .filter(d -> d != null && !d.isBlank())
                .collect(Collectors.toSet());
        if (domainIds.isEmpty()) {
            return Map.of();
        }
        return topoDomainMapper.selectBatchIds(domainIds).stream()
                .collect(Collectors.toMap(TopoDomain::getId, TopoDomain::getName, (x, y) -> x));
    }

    // ============== 删除 ==============

    /**
     * 删除制品包 (I9): 在途单引用 / 仍是某实例当前版本 → 30_162; 影子同检查后直接删;
     * 真包删库同时删落盘目录 (目录删失败仅记日志 — DB 已删, 孤儿目录不阻断).
     */
    @Transactional(rollbackFor = Exception.class)
    public void delete(String id) {
        ReleaseArtifact artifact = artifactMapper.selectById(id);
        if (artifact == null) {
            throw new BusinessException(ResultCode.RELEASE_ARTIFACT_NOT_FOUND);
        }
        if (taskMapper.countActiveByArtifactId(id) > 0) {
            throw new BusinessException(ResultCode.RELEASE_ARTIFACT_IN_USE, "制品被在途发布单引用");
        }
        if (itemMapper.countSuccessByToArtifact(id) > 0) {
            throw new BusinessException(ResultCode.RELEASE_ARTIFACT_IN_USE, "制品仍是某些实例的当前版本 (账本 SUCCESS 行引用)");
        }
        artifactMapper.deleteById(id);
        if (artifact.getStorePath() != null) {
            try (var stream = Files.walk(Path.of(artifact.getStorePath()))) {
                stream.sorted(java.util.Comparator.reverseOrder()).forEach(p -> {
                    try {
                        Files.deleteIfExists(p);
                    } catch (IOException e) {
                        log.warn("[release] 制品包落盘删除失败 (孤儿): {}", p);
                    }
                });
            } catch (IOException e) {
                log.warn("[release] 制品包落盘目录遍历失败: {}", artifact.getStorePath(), e);
            }
        }
        log.info("[release] 制品包删除: id={}, serviceId={}, version={}, shadow={}",
                id, artifact.getServiceId(), artifact.getArtifactVersion(),
                artifact.getStorePath() == null);
    }

    // ============== manifest 形状 (包清单, 行执行器/预演消费) ==============

    /** 包 manifest 形状 (v2 多文件; files[].storePath 为落盘相对名, 绝对路径 = 包根 join) */
    record ArtifactManifest(String type, List<ArtifactFileEntry> files) {
    }

    /** 包内单文件条目 (v2 专有形状 — 不复用 ReleaseSnapshots.FileEntry: 形状不同) */
    record ArtifactFileEntry(String fileName, String storePath, String sha256, long size) {
    }

    static List<ArtifactFileEntry> parseManifest(String manifestJson) {
        if (manifestJson == null || manifestJson.isBlank()) {
            return List.of();
        }
        ArtifactManifest manifest = JsonUtils.fromJson(manifestJson, ArtifactManifest.class);
        if (manifest == null || manifest.files() == null) {
            return List.of();
        }
        return manifest.files();
    }

    private List<ArtifactFileEntry> parseFiles(ReleaseArtifact artifact) {
        return new ArrayList<>(parseManifest(artifact.getManifestJson()));
    }

    /** DRAFT 门 (30_174): 追加/删文件/finalize 只对 DRAFT 合法 */
    private ReleaseArtifact requireDraft(String id) {
        ReleaseArtifact artifact = artifactMapper.selectById(id);
        if (artifact == null) {
            throw new BusinessException(ResultCode.RELEASE_ARTIFACT_NOT_FOUND);
        }
        if (artifact.getStatus() != ReleaseArtifactStatus.DRAFT) {
            throw new BusinessException(ResultCode.RELEASE_ARTIFACT_NOT_FINALIZED,
                    "制品包已定稿 (FINALIZED), 不可再修改; 如需变更请新建包");
        }
        return artifact;
    }

    // ============== 落盘 ==============

    private record StoredFile(String storePath, long size, String sha256) {
    }

    /**
     * 流式落盘 + 随流 sha256 (DigestInputStream 单遍双消费, 与 file-dist 传输随流算 md5 同范式).
     * 布局 {@code {storeRoot}/{serviceId}/{artifactId}/{fileName}}; 中途失败清掉半截文件.
     */
    private StoredFile storeFile(MultipartFile file, String serviceId, String artifactId, String fileName) {
        Path root = Path.of(properties.getRelease().getStorePath(), serviceId, artifactId);
        Path target = root.resolve(fileName);
        MessageDigest digest;
        try {
            digest = MessageDigest.getInstance("SHA-256");
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("JVM 缺少 SHA-256", e);
        }
        try {
            Files.createDirectories(root);
            long size = 0;
            try (InputStream in = file.getInputStream();
                 DigestInputStream din = new DigestInputStream(in, digest);
                 var out = Files.newOutputStream(target)) {
                byte[] buf = new byte[8192];
                int n;
                while ((n = din.read(buf)) != -1) {
                    out.write(buf, 0, n);
                    size += n;
                }
            }
            return new StoredFile(target.toString(), size, HexFormat.of().formatHex(digest.digest()));
        } catch (IOException e) {
            try {
                Files.deleteIfExists(target);
            } catch (IOException ignored) {
                // 半截文件清理失败仅记日志 (磁盘问题会持续暴露)
                log.warn("[release] 半截制品文件清理失败: {}", target);
            }
            throw new BusinessException(ResultCode.INTERNAL_ERROR, "制品落盘失败: " + e.getMessage());
        }
    }

    /** 文件名清洗: 取 basename, 禁路径分隔与点目录 (防上传名带路径逃出制品目录) */
    private static String sanitizeFileName(String original) {
        if (original == null || original.isBlank()) {
            throw new BusinessException(ResultCode.VALIDATION_ERROR, "制品文件名为空");
        }
        String name = original.replace('\\', '/');
        name = name.substring(name.lastIndexOf('/') + 1).trim();
        if (name.isEmpty() || ".".equals(name) || "..".equals(name) || name.length() > 255) {
            throw new BusinessException(ResultCode.VALIDATION_ERROR, "制品文件名非法: " + original);
        }
        return name;
    }
}
