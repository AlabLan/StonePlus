package io.github.alablan.stoneplus.release.mapper;

import io.github.alablan.stoneplus.release.entity.ReleaseArtifact;
import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;

/**
 * 版本化制品库 Mapper (SPEC_RELEASE_ROLLBACK §3.1/§5.5).
 * <p>
 * 常规读写走 BaseMapper; 影子转正 (I8) 的 uk 撞号复用查这里的
 * {@link #selectByServiceAndVersion} 前置定位.
 *
 * @author Yanglf
 */
@Mapper
public interface ReleaseArtifactMapper extends BaseMapper<ReleaseArtifact> {

    /** uk(service_id, artifact_version) 命中行 (上传撞号判定 / 影子转正复用). */
    @Select("""
            SELECT * FROM release_artifact
            WHERE service_id = #{serviceId} AND artifact_version = #{artifactVersion}
            LIMIT 1
            """)
    ReleaseArtifact selectByServiceAndVersion(@Param("serviceId") String serviceId,
            @Param("artifactVersion") String artifactVersion);

    /** 制品库规模提示 (保留最近 N 版清理提示用). */
    @Select("SELECT COUNT(*) FROM release_artifact WHERE service_id = #{serviceId}")
    long countByServiceId(@Param("serviceId") String serviceId);
}
