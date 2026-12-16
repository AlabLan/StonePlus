package io.github.alablan.stoneplus.release.enums;

/**
 * 制品包状态 (release_artifact.status, SPEC_RELEASE_ROLLBACK_V2 §2.1).
 * <p>
 * DRAFT = 建包后可追加/删文件 (向导不可选, I10);
 * FINALIZED = 定稿只读 (可选来发版)。影子与存量入账直接 FINALIZED
 * (file_count=0, 不可选来发版走 30_170 老门).
 *
 * @author Yanglf
 */
public enum ReleaseArtifactStatus {
    DRAFT,
    FINALIZED
}
