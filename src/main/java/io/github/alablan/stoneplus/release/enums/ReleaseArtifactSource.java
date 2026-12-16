package io.github.alablan.stoneplus.release.enums;

import com.baomidou.mybatisplus.annotation.EnumValue;
import com.fasterxml.jackson.annotation.JsonValue;

/**
 * 制品来源 (release_artifact.source, SPEC_RELEASE_ROLLBACK §5.5).
 * <p>
 * 三态展示: 正式 ({@link #UPLOADED}, 平台手里有文件) / 存量 (影子: {@link #DISCOVERED}
 * 探测补账 或 {@link #MANUAL} 手工登记, store_path=NULL — 可显示/可引用/可作 from,
 * 不可选来发版 30_170); 后续上传同号真制品 → 影子转正 (I8).
 *
 * @author Yanglf
 */
public enum ReleaseArtifactSource {
    /** 用户上传 (有文件, 占盘) */
    UPLOADED,
    /** 探测发现 (存量入账, 无文件) */
    DISCOVERED,
    /** 手工登记 (存量入账, 无文件) */
    MANUAL;

    @EnumValue
    @JsonValue
    private final String code;

    ReleaseArtifactSource() {
        this.code = name();
    }

    public String getCode() {
        return code;
    }
}
