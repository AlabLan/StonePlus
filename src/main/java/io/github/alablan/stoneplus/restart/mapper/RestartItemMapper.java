package io.github.alablan.stoneplus.restart.mapper;

import io.github.alablan.stoneplus.restart.entity.RestartItem;
import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import org.apache.ibatis.annotations.Insert;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;
import org.apache.ibatis.annotations.Update;

import java.util.List;

/**
 * 重启实例行 Mapper (SPEC_RESTART §3.2) — 镜像 {@code ReleaseItemMapper}
 * (去版本账本/分发/备份/进度回写; 重启不传输文件).
 * <p>
 * <b>批量 insert 必须显式 setCreateTime</b> (自定义 batchInsert 不走 AuditFillHandler,
 * TopologyServiceImpl L350-351 先例).
 *
 * @author Yanglf
 */
@Mapper
public interface RestartItemMapper extends BaseMapper<RestartItem> {

    /**
     * 创建冻结时批量落行 (uk_restart_process DB 兜底).
     * create_time 显式取实体值 — 调用方必须 setCreateTime (不走 AuditFillHandler).
     */
    @Insert("""
            <script>
            INSERT INTO restart_item (id, restart_id, batch_id, row_num, process_id,
                host_id, account_id, ip, username, deploy_path, service_id,
                cluster_names_json, status, create_time)
            VALUES
            <foreach collection="list" item="r" separator=",">
                (#{r.id}, #{r.restartId}, #{r.batchId}, #{r.rowNum}, #{r.processId},
                 #{r.hostId}, #{r.accountId}, #{r.ip}, #{r.username}, #{r.deployPath}, #{r.serviceId},
                 #{r.clusterNamesJson}, #{r.status}, #{r.createTime})
            </foreach>
            </script>
            """)
    int batchInsert(@Param("list") List<RestartItem> list);

    /** 重启单全部行 (按行号排序 — 喂入顺序与展示顺序的唯一真相源). */
    @Select("""
            SELECT * FROM restart_item
            WHERE restart_id = #{restartId}
            ORDER BY row_num ASC
            """)
    List<RestartItem> selectByRestartId(@Param("restartId") String restartId);

    /** 阶段全景回写 (stage_states_json, 阶段边界由执行器调). */
    @Update("""
            UPDATE restart_item
            SET stage_states_json = #{statesJson}
            WHERE id = #{id}
            """)
    int updateStageStates(@Param("id") String id, @Param("statesJson") String statesJson);

    /** 取消时把 DB 里还在排队的行翻成 CANCELLED (RUNNING 行由 runner 收尾). */
    @Update("""
            UPDATE restart_item
            SET status = 'CANCELLED'
            WHERE restart_id = #{restartId} AND status = 'PENDING'
            """)
    int cancelPendingRows(@Param("restartId") String restartId);

    /** 崩溃恢复: RUNNING 行回 PENDING (行执行器幂等续跑: STOP 已执行过的行重跑时状态门 no-op 直达 START). */
    @Update("""
            UPDATE restart_item
            SET status = 'PENDING', stage = NULL, stage_states_json = NULL
            WHERE status = 'RUNNING'
            """)
    int resetRunningRows();
}
