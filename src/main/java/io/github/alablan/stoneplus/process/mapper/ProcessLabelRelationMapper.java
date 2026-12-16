package io.github.alablan.stoneplus.process.mapper;

import io.github.alablan.stoneplus.process.entity.ProcessLabelRelation;
import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import org.apache.ibatis.annotations.Delete;
import org.apache.ibatis.annotations.Insert;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;

import java.util.List;

/**
 * 服务-标签关联 Mapper (镜像 {@code HostLabelRelationMapper}).
 */
@Mapper
public interface ProcessLabelRelationMapper extends BaseMapper<ProcessLabelRelation> {

    @Select("SELECT label_id FROM process_label_relation WHERE process_id = #{processId}")
    List<String> selectLabelIdsByProcessId(@Param("processId") String processId);

    @Select("SELECT process_id FROM process_label_relation WHERE label_id = #{labelId}")
    List<String> selectProcessIdsByLabelId(@Param("labelId") String labelId);

    @Select("SELECT COUNT(*) FROM process_label_relation WHERE label_id = #{labelId}")
    long countByLabelId(@Param("labelId") String labelId);

    @Insert("""
            <script>
            INSERT INTO process_label_relation (id, process_id, label_id, create_time) VALUES
            <foreach collection="list" item="r" separator=",">
                (#{r.id}, #{r.processId}, #{r.labelId}, #{r.createTime})
            </foreach>
            </script>
            """)
    int batchInsert(@Param("list") List<ProcessLabelRelation> list);

    @Delete("DELETE FROM process_label_relation WHERE process_id = #{processId}")
    int deleteByProcessId(@Param("processId") String processId);

    @Delete("""
            <script>
            DELETE FROM process_label_relation WHERE process_id IN
            <foreach collection="list" item="id" open="(" separator="," close=")">
                #{id}
            </foreach>
            </script>
            """)
    int deleteByProcessIds(@Param("list") List<String> processIds);

    @Delete("DELETE FROM process_label_relation WHERE label_id = #{labelId}")
    int deleteByLabelId(@Param("labelId") String labelId);

    @Select("""
            <script>
            SELECT process_id, label_id FROM process_label_relation WHERE process_id IN
            <foreach collection="list" item="id" open="(" separator="," close=")">
                #{id}
            </foreach>
            </script>
            """)
    List<ProcessLabelRelation> selectByProcessIds(@Param("list") List<String> processIds);
}
