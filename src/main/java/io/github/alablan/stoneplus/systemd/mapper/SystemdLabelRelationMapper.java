package io.github.alablan.stoneplus.systemd.mapper;

import io.github.alablan.stoneplus.systemd.entity.SystemdLabelRelation;
import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import org.apache.ibatis.annotations.Delete;
import org.apache.ibatis.annotations.Insert;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;

import java.util.List;

/**
 * systemd 服务-标签关联 Mapper (镜像 {@code ProcessLabelRelationMapper}).
 * <p>
 * 标签定义共用 {@code process_label}; 关系表独立, 本表是
 * {@code ProcessLabelServiceImpl.delete/countUsage} 需双挂清理的第二张关系表.
 *
 * @author Yanglf
 */
@Mapper
public interface SystemdLabelRelationMapper extends BaseMapper<SystemdLabelRelation> {

    @Select("SELECT label_id FROM systemd_label_relation WHERE service_id = #{serviceId}")
    List<String> selectLabelIdsByServiceId(@Param("serviceId") String serviceId);

    @Select("SELECT service_id FROM systemd_label_relation WHERE label_id = #{labelId}")
    List<String> selectServiceIdsByLabelId(@Param("labelId") String labelId);

    @Select("SELECT COUNT(*) FROM systemd_label_relation WHERE label_id = #{labelId}")
    long countByLabelId(@Param("labelId") String labelId);

    @Insert("""
            <script>
            INSERT INTO systemd_label_relation (id, service_id, label_id, create_time) VALUES
            <foreach collection="list" item="r" separator=",">
                (#{r.id}, #{r.serviceId}, #{r.labelId}, #{r.createTime})
            </foreach>
            </script>
            """)
    int batchInsert(@Param("list") List<SystemdLabelRelation> list);

    @Delete("DELETE FROM systemd_label_relation WHERE service_id = #{serviceId}")
    int deleteByServiceId(@Param("serviceId") String serviceId);

    @Delete("""
            <script>
            DELETE FROM systemd_label_relation WHERE service_id IN
            <foreach collection="list" item="id" open="(" separator="," close=")">
                #{id}
            </foreach>
            </script>
            """)
    int deleteByServiceIds(@Param("list") List<String> serviceIds);

    @Delete("DELETE FROM systemd_label_relation WHERE label_id = #{labelId}")
    int deleteByLabelId(@Param("labelId") String labelId);

    @Select("""
            <script>
            SELECT service_id, label_id FROM systemd_label_relation WHERE service_id IN
            <foreach collection="list" item="id" open="(" separator="," close=")">
                #{id}
            </foreach>
            </script>
            """)
    List<SystemdLabelRelation> selectByServiceIds(@Param("list") List<String> serviceIds);
}
