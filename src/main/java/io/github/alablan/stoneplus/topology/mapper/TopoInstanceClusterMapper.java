package io.github.alablan.stoneplus.topology.mapper;

import io.github.alablan.stoneplus.topology.entity.TopoInstanceCluster;
import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import org.apache.ibatis.annotations.Delete;
import org.apache.ibatis.annotations.Insert;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;

import java.util.List;

/**
 * 实例-集群成员关系 Mapper (镜像 ProcessLabelRelationMapper 的关联表写法).
 * <p>
 * uk(instance_id, cluster_id) DB 层兜底, Java 侧去重是双保险;
 * 级联删除入口: 解绑实例 (按 instance) / 批量进程级联 (按 instanceIds).
 *
 * @author Yanglf
 */
@Mapper
public interface TopoInstanceClusterMapper extends BaseMapper<TopoInstanceCluster> {

    @Select("SELECT cluster_id AS clusterId FROM topo_instance_cluster WHERE instance_id = #{instanceId}")
    List<String> selectClusterIdsByInstanceId(@Param("instanceId") String instanceId);

    @Select("""
            <script>
            SELECT instance_id AS instanceId, cluster_id AS clusterId
            FROM topo_instance_cluster
            WHERE instance_id IN
            <foreach collection="list" item="id" open="(" separator="," close=")">
                #{id}
            </foreach>
            </script>
            """)
    List<TopoInstanceCluster> selectByInstanceIds(@Param("list") List<String> instanceIds);

    @Select("SELECT COUNT(*) FROM topo_instance_cluster WHERE cluster_id = #{clusterId}")
    long countByClusterId(@Param("clusterId") String clusterId);

    /** 总览/列表批量取每个集群的成员数 (防 N+1, 服务层一次查全量再分组). */
    @Select("SELECT cluster_id AS clusterId, COUNT(*) AS cnt FROM topo_instance_cluster GROUP BY cluster_id")
    List<ClusterMemberCount> countGroupByCluster();

    @Insert("""
            <script>
            INSERT INTO topo_instance_cluster (id, instance_id, cluster_id, create_time) VALUES
            <foreach collection="list" item="r" separator=",">
                (#{r.id}, #{r.instanceId}, #{r.clusterId}, #{r.createTime})
            </foreach>
            </script>
            """)
    int batchInsert(@Param("list") List<TopoInstanceCluster> list);

    @Delete("DELETE FROM topo_instance_cluster WHERE instance_id = #{instanceId}")
    int deleteByInstanceId(@Param("instanceId") String instanceId);

    @Delete("""
            <script>
            DELETE FROM topo_instance_cluster WHERE instance_id IN
            <foreach collection="list" item="id" open="(" separator="," close=")">
                #{id}
            </foreach>
            </script>
            """)
    int deleteByInstanceIds(@Param("list") List<String> instanceIds);

    /** (key, count) 投影 — 记录列序与组件序一致 (MyBatis record 构造器按位映射, 见 ProcessManagedMapper.KeyCount 先例). */
    record ClusterMemberCount(String clusterId, long cnt) {
    }

    /** 目录列: 每个集群覆盖的 distinct 服务集数 (JOIN topo_instance 取归属). */
    @Select("""
            SELECT ic.cluster_id AS clusterId, COUNT(DISTINCT t.service_id) AS cnt
            FROM topo_instance_cluster ic
            JOIN topo_instance t ON t.id = ic.instance_id
            GROUP BY ic.cluster_id
            """)
    List<ClusterServiceCount> countDistinctServiceGroupByCluster();

    record ClusterServiceCount(String clusterId, long cnt) {
    }
}
