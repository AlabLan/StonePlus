package io.github.alablan.stoneplus.release.entity;

import io.github.alablan.stoneplus.common.base.BaseEntity;
import io.github.alablan.stoneplus.release.enums.ReleaseArtifactSource;
import io.github.alablan.stoneplus.release.enums.ReleaseArtifactStatus;
import com.baomidou.mybatisplus.annotation.TableField;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;
import lombok.EqualsAndHashCode;

import java.io.Serial;

/**
 * 发版 - 版本包库 (V36 v2, SPEC_RELEASE_ROLLBACK_V2 §2.1).
 * <p>
 * 一个版本 = 一个包, 包内 ≥1 个 jar (fatjar 是单文件包特例).
 * uk(service_id, artifact_version) 同服务集版本号唯一 — MySQL 对 NULL 不去重,
 * DRAFT 期间版本号可空, finalize 时空则自动生成 (撞号检查应用层兜底).
 * <p>
 * 影子制品 (存量入账: DISCOVERED/MANUAL) 的 file_count=0 / manifest/store_path
 * 为 NULL / status=FINALIZED — 可显示/可引用/可作 from, 不可选来发版 (30_170);
 * 后续用户建包填同号 version → 复用影子行转正 (I8).
 * <p>
 * 删除拦截 (I9): 被在途单引用、或仍是某实例当前版本 (I4 派生查询) → 30_162;
 * 真包删库同时删落盘目录 (删失败只记日志不阻断 — 孤儿目录可人工清).
 * <p>
 * 注意: 业务版本号列是 {@code artifact_version} (非 version) — {@code version}
 * 列已被 BaseEntity 乐观锁占用 (全仓库统一语义), 草案同名列冲突按现实消解.
 *
 * @author Yanglf
 */
@Data
@EqualsAndHashCode(callSuper = true)
@TableName("release_artifact")
public class ReleaseArtifact extends BaseEntity {

    @Serial
    private static final long serialVersionUID = 1L;

    /** 逻辑外键 -> topo_service.id */
    @TableField("service_id")
    private String serviceId;

    /** 版本号 (用户可读, 展示与回滚引用的唯一键); NULL = DRAFT 未定稿 */
    @TableField("artifact_version")
    private String artifactVersion;

    /** 平台侧落盘目录 (包根, 布局 {storePath}/{serviceId}/{artifactId}/); 影子 NULL */
    @TableField("store_path")
    private String storePath;

    /** 包内文件数 (影子=0; finalize 要求 ≥1 否则 30_175) */
    @TableField("file_count")
    private Integer fileCount;

    /** 包内文件字节合计 (finalize 时汇总; 影子 NULL) */
    @TableField("total_size")
    private Long totalSize;

    /** DRAFT 建包未定稿 / FINALIZED 已定稿只读 */
    @TableField("status")
    private ReleaseArtifactStatus status;

    /** UPLOADED 上传 / DISCOVERED 探测发现 / MANUAL 手工登记 */
    @TableField("source")
    private ReleaseArtifactSource source;

    /** 包清单 JSON 串 {type:"PACKAGE", files:[{fileName,storePath,sha256,size}]}; 序列化由 Service 层 JsonUtils 完成 */
    @TableField("manifest_json")
    private String manifestJson;

    /** 备注; 影子入账时记探测/登记来源名 */
    @TableField("remark")
    private String remark;
}
