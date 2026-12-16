package io.github.alablan.stoneplus.host.mapper;

import io.github.alablan.stoneplus.host.entity.HostLabelRelation;
import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import org.apache.ibatis.annotations.Delete;
import org.apache.ibatis.annotations.Insert;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;

import java.util.List;

@Mapper
public interface HostLabelRelationMapper extends BaseMapper<HostLabelRelation> {

    @Select("SELECT label_id FROM host_label_relation WHERE host_id = #{hostId}")
    List<String> selectLabelIdsByHostId(@Param("hostId") String hostId);

    @Select("SELECT host_id FROM host_label_relation WHERE label_id = #{labelId}")
    List<String> selectHostIdsByLabelId(@Param("labelId") String labelId);

    @Select("SELECT COUNT(*) FROM host_label_relation WHERE label_id = #{labelId}")
    long countByLabelId(@Param("labelId") String labelId);

    @Insert("""
            <script>
            INSERT INTO host_label_relation (id, host_id, label_id, create_time) VALUES
            <foreach collection="list" item="r" separator=",">
                (#{r.id}, #{r.hostId}, #{r.labelId}, #{r.createTime})
            </foreach>
            </script>
            """)
    int batchInsert(@Param("list") List<HostLabelRelation> list);

    @Delete("DELETE FROM host_label_relation WHERE host_id = #{hostId}")
    int deleteByHostId(@Param("hostId") String hostId);

    @Delete("DELETE FROM host_label_relation WHERE label_id = #{labelId}")
    int deleteByLabelId(@Param("labelId") String labelId);

    @Select("""
            <script>
            SELECT host_id, label_id FROM host_label_relation WHERE host_id IN
            <foreach collection="list" item="id" open="(" separator="," close=")">
                #{id}
            </foreach>
            </script>
            """)
    List<HostLabelRelation> selectByHostIds(@Param("list") List<String> hostIds);
}