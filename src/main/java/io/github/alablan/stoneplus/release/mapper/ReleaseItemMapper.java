package io.github.alablan.stoneplus.release.mapper;

import io.github.alablan.stoneplus.release.entity.ReleaseItem;
import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import org.apache.ibatis.annotations.Insert;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;
import org.apache.ibatis.annotations.Update;

import java.util.List;

/**
 * 实例行 Mapper (SPEC_RELEASE_ROLLBACK §3.2/§6.2/§6.5).
 * <p>
 * 常规读写走 BaseMapper (insert / selectById / updateById — 行 runner 单写者模型);
 * 这里只放跨行批量操作、轻量进度回写与版本账本反查.
 * <p>
 * <b>批量 insert 必须显式 setCreateTime</b> (自定义 batchInsert 不走 AuditFillHandler,
 * TopologyServiceImpl L350-351 先例).
 *
 * @author Yanglf
 */
@Mapper
public interface ReleaseItemMapper extends BaseMapper<ReleaseItem> {

    /**
     * 创建冻结时批量落行 (uk_release_process DB 兜底).
     * create_time 显式取实体值 — 调用方必须 setCreateTime (不走 AuditFillHandler).
     */
    @Insert("""
            <script>
            INSERT INTO release_item (id, release_id, batch_id, row_num, process_id,
                host_id, account_id, ip, username, deploy_path, service_id,
                cluster_names_json, placement_json, resolved_json,
                from_artifact_id, from_version, to_artifact_id, to_version,
                status, bytes_transferred, backup_root, backup_manifest_json,
                after_snapshot_json, create_time)
            VALUES
            <foreach collection="list" item="r" separator=",">
                (#{r.id}, #{r.releaseId}, #{r.batchId}, #{r.rowNum}, #{r.processId},
                 #{r.hostId}, #{r.accountId}, #{r.ip}, #{r.username}, #{r.deployPath}, #{r.serviceId},
                 #{r.clusterNamesJson}, #{r.placementJson}, #{r.resolvedJson},
                 #{r.fromArtifactId}, #{r.fromVersion}, #{r.toArtifactId}, #{r.toVersion},
                 #{r.status}, #{r.bytesTransferred}, #{r.backupRoot}, #{r.backupManifestJson},
                 #{r.afterSnapshotJson}, #{r.createTime})
            </foreach>
            </script>
            """)
    int batchInsert(@Param("list") List<ReleaseItem> list);

    /** 发布单全部行 (按行号排序 — 喂入顺序与展示顺序的唯一真相源). */
    @Select("""
            SELECT * FROM release_item
            WHERE release_id = #{releaseId}
            ORDER BY row_num ASC
            """)
    List<ReleaseItem> selectByReleaseId(@Param("releaseId") String releaseId);

    /**
     * 版本账本反查 (I4): 该实例最新 SUCCESS 行 = 当前版本
     * (idx_process_status 支撑; 制品删除拦截 / 台账当前版本列共用).
     * finished_at 是秒级 DATETIME — 同秒内两次发版 (回滚紧随正向) 会并列,
     * 追加 id DESC (雪花单调) 作确定性 tiebreaker.
     */
    @Select("""
            SELECT * FROM release_item
            WHERE process_id = #{processId} AND status = 'SUCCESS'
            ORDER BY finished_at DESC, id DESC
            LIMIT 1
            """)
    ReleaseItem selectLatestSuccessByProcessId(@Param("processId") String processId);

    /**
     * 制品删除拦截 (I9/I4 派生): 该制品仍是某实例的当前版本
     * (存在 to_artifact_id 命中且 status=SUCCESS 的账本行 → 删了它台账断链).
     */
    @Select("""
            SELECT COUNT(*) FROM release_item
            WHERE to_artifact_id = #{toArtifactId} AND status = 'SUCCESS'
            LIMIT 1
            """)
    long countSuccessByToArtifact(@Param("toArtifactId") String toArtifactId);

    /**
     * 总进度带分段计数 (SPEC §9.3 / V2 §2.3): 以 stage_states_json 的阶段边界为准,
     * 兼容 DISTRIBUTED 静止态 (stage 列被 markDistributed 清空, 不能靠 stage 判).
     * <p>
     * JSON_UNQUOTE(JSON_EXTRACT(...)) 对 NULL / 坏 JSON 返回 NULL → CASE 走 ELSE 0,
     * 不需要额外判空. 返回单行两列 (用 Map 接, 避免 record 构造器列名映射坑).
     */
    @Select("""
            SELECT
              COALESCE(SUM(CASE WHEN status = 'DISTRIBUTED'
                  OR JSON_UNQUOTE(JSON_EXTRACT(stage_states_json, '$.TRANSFER.status')) = 'SUCCESS'
                THEN 1 ELSE 0 END), 0) AS distribution_done,
              COALESCE(SUM(CASE WHEN status = 'SUCCESS'
                  OR JSON_UNQUOTE(JSON_EXTRACT(stage_states_json, '$.VERIFY.status')) = 'SUCCESS'
                THEN 1 ELSE 0 END), 0) AS restart_done
            FROM release_item WHERE release_id = #{releaseId}
            """)
    java.util.Map<String, Object> selectPhaseCounts(@Param("releaseId") String releaseId);

    /** 取消时把 DB 里还在排队的行翻成 CANCELLED (RUNNING 行由 runner 收尾). */
    @Update("""
            UPDATE release_item
            SET status = 'CANCELLED'
            WHERE release_id = #{releaseId} AND status = 'PENDING'
            """)
    int cancelPendingRows(@Param("releaseId") String releaseId);

    /** TRANSFER 进度节流回写 (时间+字节双阈值由执行器控制, 这里只做单列 UPDATE). */
    @Update("""
            UPDATE release_item
            SET bytes_transferred = #{bytes}
            WHERE id = #{id}
            """)
    int updateProgress(@Param("id") String id, @Param("bytes") long bytes);

    /** 阶段全景回写 (stage_states_json, 阶段边界由执行器调). */
    @Update("""
            UPDATE release_item
            SET stage_states_json = #{statesJson}
            WHERE id = #{id}
            """)
    int updateStageStates(@Param("id") String id, @Param("statesJson") String statesJson);

    /**
     * PAUSED 重试失败项 (§6.5): FAILED 行回 PENDING、失败痕迹清空.
     * 重跑路径: 重启段协调者对 PENDING 行统一补分发 (重建被 REPLACE 消费的 tmp,
     * 幂等) → 批循环从 STOP 重启 — 不是直接重跑重启段.
     */
    @Update("""
            UPDATE release_item
            SET status = 'PENDING', stage = NULL, fail_stage = NULL,
                error_category = NULL, error_message = NULL,
                stage_states_json = NULL
            WHERE release_id = #{releaseId} AND status = 'FAILED'
            """)
    int resetFailedRows(@Param("releaseId") String releaseId);

    /** TRANSFER 成功后置 DISTRIBUTED (v2 分发完成静止态; 重启开始回 RUNNING). */
    @Update("""
            UPDATE release_item
            SET status = 'DISTRIBUTED', stage = NULL
            WHERE id = #{id} AND status = 'RUNNING'
            """)
    int markDistributed(@Param("id") String id);

    /**
     * 分发段收口 (有失败): 全部行回 PENDING (成功行也复位 — 整体重分发一致性,
     * 成功行将幂等跳过传输).
     */
    @Update("""
            UPDATE release_item
            SET status = 'PENDING', stage = NULL
            WHERE release_id = #{releaseId} AND status IN ('DISTRIBUTED', 'RUNNING')
            """)
    int resetDistributedRowsOf(@Param("releaseId") String releaseId);

    /** 崩溃恢复 (v2 两段): RUNNING 行回 PENDING (分发/重启段共用 — 行执行器幂等续跑). */
    @Update("""
            UPDATE release_item
            SET status = 'PENDING', stage = NULL, stage_states_json = NULL
            WHERE status = 'RUNNING'
            """)
    int resetRunningRows();

    /** 崩溃恢复: DISTRIBUTED 行回 PENDING (重启段复位 — 等人工重按「开始重启」). */
    @Update("""
            UPDATE release_item
            SET status = 'PENDING', stage = NULL, stage_states_json = NULL
            WHERE status = 'DISTRIBUTED'
            """)
    int resetDistributedRows();
}
