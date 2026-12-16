package io.github.alablan.stoneplus.topology.mapper;

import io.github.alablan.stoneplus.process.entity.ProcessBusinessState;
import io.github.alablan.stoneplus.topology.entity.TopoInstance;
import io.github.alablan.stoneplus.topology.entity.TopoInstanceStatus;
import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;

import java.time.Instant;
import java.util.List;

/**
 * 实例归属绑定 Mapper.
 * <p>
 * 联表读 (host/account/process_managed) 只服务两类只读场景: 归组候选列表
 * (candidates) 与拓扑实例分页 (instances/page) —— 显示字段走 SQL JOIN 聚合投影,
 * 不返回实体 (对齐 HostAccountMapper.selectEnabledAccounts 先例);
 * 写路径与级联清理全部走实体 + Wrapper.
 *
 * @author Yanglf
 */
@Mapper
public interface TopoInstanceMapper extends BaseMapper<TopoInstance> {

    @Select("SELECT * FROM topo_instance WHERE process_id = #{processId} LIMIT 1")
    TopoInstance selectByProcessId(@Param("processId") String processId);

    @Select("SELECT COUNT(*) FROM topo_instance WHERE service_id = #{serviceId}")
    long countByServiceId(@Param("serviceId") String serviceId);

    /**
     * 加入候选 / 实例分页 / 批量加入页共用联表查询.
     * <p>
     * bound 三态: null=全部 (批量页默认, 不可加入行照常展示但前端锁定),
     * true=仅已绑 (instances/page 存量语义), false=仅未绑 (覆盖率下钻 / 批量加入服务集).
     * unclustered=true 时只留「已绑且无任何集群成员」的行 (批量加入集群的"仅看未指定集群").
     * processIds 非空时按纳管 id 集反查 (通用服务清单「所属服务集」列回填, 一页一次,
     * 规模由调用方分页约束); 其余过滤条件与之 AND 组合.
     * uptimeOrder: null=按服务名 (存量默认); "asc"/"desc"=按「已运行」时长排序 —
     * 语义口径与 ProcessManagedServiceImpl orderBy=uptime 完全一致 (asc=刚启动在前):
     * 时长序 = 启动时刻反序, ISNULL 键让非运行中 (NULL) 行两个方向都垫底;
     * 方向写死在 &lt;when&gt; 分支里 (白名单 + 常量模板, 不含用户输入 — 与「禁止 ${}」同源的零注入约束).
     * labelIds 非空 = 服务标签筛选 (挂 processId, 与绑定无关 — 未绑行照常参与, 批量加入页主筛选):
     * ALL=逐标签 EXISTS AND (交集) / ANY=单 EXISTS + label_id IN (并集), 口径同
     * ProcessManagedServiceImpl 内存交集/并集; labelMatch 只由 Service 层归一传入 "ALL"/"ANY".
     * 列序必须与 {@link InstanceRow} 组件序一致 (MyBatis record 构造器按位映射).
     */
    @Select("""
            <script>
            SELECT p.id AS processId, p.name AS processName, p.deploy_path AS deployPath,
                   p.business_state AS businessState, h.ip AS ip, a.username AS username,
                   t.id AS instanceId, t.service_id AS serviceId, t.status AS status, t.remark AS remark,
                   t.create_time AS createTime, t.update_time AS updateTime,
                   p.process_start_time AS processStartTime, p.listening_ports AS listeningPortsJson,
                   p.main_pid AS mainPid, p.exec_start AS execStart, p.exec_stop AS execStop,
                   p.debug_running AS debugRunning, p.last_match_count AS lastMatchCount,
                   p.last_health_check_at AS lastHealthCheckAt
            FROM process_managed p
            JOIN host h ON h.id = p.host_id
            JOIN host_account a ON a.id = p.account_id
            LEFT JOIN topo_instance t ON t.process_id = p.id
            <where>
                <if test="serviceId != null and serviceId != ''"> t.service_id = #{serviceId} </if>
                <if test="clusterId != null and clusterId != ''">
                    AND EXISTS (SELECT 1 FROM topo_instance_cluster ic
                                WHERE ic.instance_id = t.id AND ic.cluster_id = #{clusterId})
                </if>
                <if test="status != null"> AND t.status = #{status} </if>
                <if test="bound != null and bound"> AND t.id IS NOT NULL </if>
                <if test="bound != null and !bound"> AND t.id IS NULL </if>
                <if test="unclustered != null and unclustered">
                    AND t.id IS NOT NULL
                    AND NOT EXISTS (SELECT 1 FROM topo_instance_cluster ic2
                                    WHERE ic2.instance_id = t.id)
                </if>
                <if test="processIds != null and processIds.size() > 0">
                    AND p.id IN
                    <foreach collection="processIds" item="pid" open="(" separator="," close=")">
                        #{pid}
                    </foreach>
                </if>
                <if test="keyword != null and keyword != ''">
                    AND (p.name LIKE CONCAT('%', #{keyword}, '%')
                         OR h.ip LIKE CONCAT('%', #{keyword}, '%')
                         OR a.username LIKE CONCAT('%', #{keyword}, '%')
                         OR p.deploy_path LIKE CONCAT('%', #{keyword}, '%'))
                </if>
                <if test="labelIds != null and labelIds.size() > 0">
                    <choose>
                        <when test="labelMatch == 'ANY'">
                            AND EXISTS (SELECT 1 FROM process_label_relation plr
                                        WHERE plr.process_id = p.id
                                        AND plr.label_id IN
                                        <foreach collection="labelIds" item="lid" open="(" separator="," close=")">
                                            #{lid}
                                        </foreach>)
                        </when>
                        <otherwise>
                            <foreach collection="labelIds" item="lid">
                                AND EXISTS (SELECT 1 FROM process_label_relation plr
                                            WHERE plr.process_id = p.id AND plr.label_id = #{lid})
                            </foreach>
                        </otherwise>
                    </choose>
                </if>
            </where>
            <choose>
                <when test="uptimeOrder == 'asc'">
                    ORDER BY ISNULL(p.process_start_time), p.process_start_time DESC, p.id ASC
                </when>
                <when test="uptimeOrder == 'desc'">
                    ORDER BY ISNULL(p.process_start_time), p.process_start_time ASC, p.id ASC
                </when>
                <otherwise>
                    ORDER BY p.name ASC, p.id ASC
                </otherwise>
            </choose>
            </script>
            """)
    Page<InstanceRow> selectRowPage(Page<InstanceRow> page, @Param("keyword") String keyword,
            @Param("bound") Boolean bound, @Param("unclustered") Boolean unclustered,
            @Param("serviceId") String serviceId,
            @Param("clusterId") String clusterId, @Param("status") TopoInstanceStatus status,
            @Param("processIds") List<String> processIds,
            @Param("uptimeOrder") String uptimeOrder,
            @Param("labelIds") List<String> labelIds, @Param("labelMatch") String labelMatch);

    /** 覆盖率: 未归组纳管数 (LEFT JOIN 反连接). */
    @Select("""
            SELECT COUNT(*) FROM process_managed p
            LEFT JOIN topo_instance t ON t.process_id = p.id
            WHERE t.id IS NULL
            """)
    long countUnboundProcesses();

    /** 总览: 服务维度的业务态分布 (含未挂任何集群的实例). */
    @Select("""
            SELECT t.service_id AS serviceId, p.business_state AS state, COUNT(*) AS cnt
            FROM topo_instance t
            JOIN process_managed p ON p.id = t.process_id
            GROUP BY t.service_id, p.business_state
            """)
    List<ServiceStateCount> countGroupByServiceState();

    /** 总览: 矩阵格子 (服务 × 集群) 的业务态分布 (无集群成员的实例不出现, 由服务维度行兜住). */
    @Select("""
            SELECT t.service_id AS serviceId, ic.cluster_id AS clusterId, p.business_state AS state, COUNT(*) AS cnt
            FROM topo_instance t
            JOIN topo_instance_cluster ic ON ic.instance_id = t.id
            JOIN process_managed p ON p.id = t.process_id
            GROUP BY t.service_id, ic.cluster_id, p.business_state
            """)
    List<CellStateCount> countGroupByServiceClusterState();

    /** 候选/实例列表联表投影 — 列序 = 组件序 (按位映射, 见 ProcessManagedMapper.KeyCount 先例);
     *  尾段 6 列为进程身份/状态字段透传 (启停确认层 name/mainPid/execStart/execStop 四元 +
     *  状态角标 debugRunning/lastMatchCount + 最近探活), 口径与 ProcessManagedVO 同名列一致. */
    record InstanceRow(String processId, String processName, String deployPath,
            ProcessBusinessState businessState, String ip, String username,
            String instanceId, String serviceId, TopoInstanceStatus status, String remark,
            Instant createTime, Instant updateTime,
            Instant processStartTime, String listeningPortsJson,
            Integer mainPid, String execStart, String execStop,
            Boolean debugRunning, Integer lastMatchCount, Instant lastHealthCheckAt) {
    }

    /** (serviceId, count) 投影 — 服务集目录列的两个 distinct 聚合共用形状. */
    record ServiceClusterCount(String serviceId, long cnt) {
    }

    /** 目录列: 每个服务集实例部署的 distinct 集群数 (无集群成员的服务集不出现 → 目录侧补 0). */
    @Select("""
            SELECT t.service_id AS serviceId, COUNT(DISTINCT ic.cluster_id) AS cnt
            FROM topo_instance t
            JOIN topo_instance_cluster ic ON ic.instance_id = t.id
            GROUP BY t.service_id
            """)
    List<ServiceClusterCount> countDistinctClusterGroupByService();

    /** 目录列: 每个服务集「未指定集群」实例数 (NOT EXISTS 反连接, 部署登记缺口). */
    @Select("""
            SELECT t.service_id AS serviceId, COUNT(*) AS cnt
            FROM topo_instance t
            WHERE NOT EXISTS (SELECT 1 FROM topo_instance_cluster ic WHERE ic.instance_id = t.id)
            GROUP BY t.service_id
            """)
    List<ServiceClusterCount> countUnclusteredGroupByService();

    record ServiceStateCount(String serviceId, ProcessBusinessState state, long cnt) {
    }

    record CellStateCount(String serviceId, String clusterId, ProcessBusinessState state, long cnt) {
    }
}
