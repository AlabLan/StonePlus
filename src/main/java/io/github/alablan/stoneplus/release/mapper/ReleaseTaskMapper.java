package io.github.alablan.stoneplus.release.mapper;

import io.github.alablan.stoneplus.release.entity.ReleaseTask;
import io.github.alablan.stoneplus.release.enums.ReleasePhase;
import io.github.alablan.stoneplus.release.enums.ReleaseTaskStatus;
import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;
import org.apache.ibatis.annotations.Update;

import java.time.Instant;
import java.util.List;

/**
 * 发布单 Mapper (SPEC_RELEASE_ROLLBACK_V2 §5.1, v2 两阶段).
 * <p>
 * CAS 操作 (distribute/restart/cancel 等) 用 {@code @Update} 注解写乐观条件,
 * 与 FileDistTaskMapper 同款; 时间参数应用层传 {@link Instant} 走
 * UtcInstantTypeHandler 写 UTC 字面量, 严禁 MySQL NOW().
 *
 * @author Yanglf
 */
@Mapper
public interface ReleaseTaskMapper extends BaseMapper<ReleaseTask> {

    /** 同服务集在途单数 (I3 互斥: 五态最多一张, 创建与分发双时点校验). */
    @Select("""
            SELECT COUNT(*) FROM release_task
            WHERE service_id = #{serviceId}
              AND status IN ('DISTRIBUTING', 'DISTRIBUTED', 'RESTARTING')
            """)
    long countActiveByServiceId(@Param("serviceId") String serviceId);

    /** 同服务集在途单 id (I3 互斥 30_163 提示在途单号用; 先进先出取最早一张). */
    @Select("""
            SELECT id FROM release_task
            WHERE service_id = #{serviceId}
              AND status IN ('DISTRIBUTING', 'DISTRIBUTED', 'RESTARTING')
            ORDER BY create_time ASC
            LIMIT 1
            """)
    String selectActiveTaskId(@Param("serviceId") String serviceId);

    /**
     * 制品删除拦截 (I9): 仍被在途单引用 (artifact_id 含 kind=ROLLBACK 的回退目标引用).
     * 在途五态外的引用 (DRAFT/终态单) 不拦 — DRAFT 可删, 终态单是历史账本.
     */
    @Select("""
            SELECT COUNT(*) FROM release_task
            WHERE artifact_id = #{artifactId}
              AND status IN ('DISTRIBUTING', 'DISTRIBUTED', 'RESTARTING')
            LIMIT 1
            """)
    long countActiveByArtifactId(@Param("artifactId") String artifactId);

    /**
     * 分发开始: DRAFT → DISTRIBUTING (CAS, v2 两段第一段).
     * current_phase 同步置 DISTRIBUTION, started_at 在此起算.
     */
    @Update("""
            UPDATE release_task
            SET status = 'DISTRIBUTING', current_phase = 'DISTRIBUTION',
                started_at = #{startedAt}, error_message = NULL
            WHERE id = #{id} AND status = 'DRAFT'
            """)
    int claimDistributing(@Param("id") String id, @Param("startedAt") Instant startedAt);

    /**
     * 分发段收口 (DISTRIBUTING → DISTRIBUTED/回 DRAFT): 行终态后由协调者统一调,
     * allDistributed=true → DISTRIBUTED (待重启静止态); false → 回 DRAFT
     * (失败行可重新分发, error_message 带失败计数).
     */
    @Update("""
            UPDATE release_task
            SET status = #{target}, current_phase = 'DISTRIBUTION', error_message = #{errorMessage}
            WHERE id = #{id} AND status = 'DISTRIBUTING'
            """)
    int finishDistributing(@Param("id") String id, @Param("target") String target,
                           @Param("errorMessage") String errorMessage);

    /**
     * 重启开始: DISTRIBUTED → RESTARTING (CAS, v2 两段第二段; I11 分布门).
     * current_phase 同步置 RESTART.
     */
    @Update("""
            UPDATE release_task
            SET status = 'RESTARTING', current_phase = 'RESTART'
            WHERE id = #{id} AND status = 'DISTRIBUTED'
            """)
    int claimRestarting(@Param("id") String id);

    /** 任务终态汇总 (不带 CAS — 协调者唯一执行者; deriveFinalStatus 原样 file-dist). */
    @Update("""
            UPDATE release_task
            SET status = #{status},
                success_count = #{successCount},
                failed_count = #{failedCount},
                skipped_count = #{skippedCount},
                cancelled_count = #{cancelledCount},
                error_message = #{errorMessage},
                finished_at = #{finishedAt},
                duration_ms = #{durationMs}
            WHERE id = #{id} AND status IN ('RESTARTING', 'DISTRIBUTING')
            """)
    int markFinished(@Param("id") String id,
                     @Param("status") ReleaseTaskStatus status,
                     @Param("successCount") int successCount,
                     @Param("failedCount") int failedCount,
                     @Param("skippedCount") int skippedCount,
                     @Param("cancelledCount") int cancelledCount,
                     @Param("errorMessage") String errorMessage,
                     @Param("finishedAt") Instant finishedAt,
                     @Param("durationMs") long durationMs);

    /** 取消: 五态 → CANCELLED. CAS 条件 (终态/草稿不可取消). */
    @Update("""
            UPDATE release_task
            SET status = 'CANCELLED', current_phase = COALESCE(current_phase, 'DISTRIBUTION'),
                finished_at = #{finishedAt}
            WHERE id = #{id}
              AND status IN ('DISTRIBUTING', 'DISTRIBUTED', 'RESTARTING')
            """)
    int cancel(@Param("id") String id, @Param("finishedAt") Instant finishedAt);

    /**
     * 崩溃恢复: DISTRIBUTING 单回 DRAFT (行复位后可重新分发);
     * RESTARTING 单回 DISTRIBUTED (行复位后等人工重按「开始重启」).
     */
    @Update("""
            UPDATE release_task
            SET status = 'DRAFT', error_message = '服务重启, 发布单恢复草稿 (可重新分发)'
            WHERE status = 'DISTRIBUTING'
            """)
    int resetDistributingTasks();

    @Update("""
            UPDATE release_task
            SET status = 'DISTRIBUTED', error_message = '服务重启, 发布单恢复待重启 (请重新开始重启)'
            WHERE status = 'RESTARTING'
            """)
    int resetRestartingTasks();

    /**
     * 被回滚徽标回填 (I5 只写一次): 回滚单跑到 SUCCESS 后把源单 rolled_back_by 指向回滚单.
     * SQL 带 {@code rolled_back_by IS NULL} 守卫 — 重复回填静默 0 行, 不抛错.
     */
    @Update("""
            UPDATE release_task
            SET rolled_back_by = #{rollbackTaskId}
            WHERE id = #{sourceId} AND rolled_back_by IS NULL
            """)
    int backfillRolledBackBy(@Param("sourceId") String sourceId,
                             @Param("rollbackTaskId") String rollbackTaskId);
}
