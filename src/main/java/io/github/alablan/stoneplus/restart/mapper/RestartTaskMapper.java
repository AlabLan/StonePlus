package io.github.alablan.stoneplus.restart.mapper;

import io.github.alablan.stoneplus.restart.entity.RestartTask;
import io.github.alablan.stoneplus.restart.enums.RestartTaskStatus;
import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;
import org.apache.ibatis.annotations.Update;

import java.time.Instant;

/**
 * 重启单 Mapper (SPEC_RESTART §3.1) — 镜像 {@code ReleaseTaskMapper} (去两段 CAS
 * 与回滚链; 单段模型只有 claim/markFinished/cancel).
 * <p>
 * CAS 操作用 {@code @Update} 注解写乐观条件, 与 FileDistTaskMapper 同款;
 * 时间参数应用层传 {@link Instant} 走 UtcInstantTypeHandler 写 UTC 字面量,
 * 严禁 MySQL NOW().
 *
 * @author Yanglf
 */
@Mapper
public interface RestartTaskMapper extends BaseMapper<RestartTask> {

    /** 同服务集在途重启单数 (I3-R 互斥的 restart 侧; 创建与启动双时点校验). */
    @Select("""
            SELECT COUNT(*) FROM restart_task
            WHERE service_id = #{serviceId}
              AND status = 'RUNNING'
            """)
    long countActiveByServiceId(@Param("serviceId") String serviceId);

    /** 同服务集在途重启单 id (I3-R 互斥提示单号用; 先进先出取最早一张). */
    @Select("""
            SELECT id FROM restart_task
            WHERE service_id = #{serviceId}
              AND status = 'RUNNING'
            ORDER BY create_time ASC
            LIMIT 1
            """)
    String selectActiveTaskId(@Param("serviceId") String serviceId);

    /**
     * 开始重启: DRAFT → RUNNING (CAS, 单段模型唯一执行门).
     * started_at 在此起算.
     */
    @Update("""
            UPDATE restart_task
            SET status = 'RUNNING', started_at = #{startedAt}, error_message = NULL
            WHERE id = #{id} AND status = 'DRAFT'
            """)
    int claimRunning(@Param("id") String id, @Param("startedAt") Instant startedAt);

    /** 任务终态汇总 (不带 CAS — 协调者唯一执行者; deriveFinalStatus 原样 file-dist). */
    @Update("""
            UPDATE restart_task
            SET status = #{status},
                success_count = #{successCount},
                failed_count = #{failedCount},
                skipped_count = #{skippedCount},
                cancelled_count = #{cancelledCount},
                error_message = #{errorMessage},
                finished_at = #{finishedAt},
                duration_ms = #{durationMs}
            WHERE id = #{id} AND status = 'RUNNING'
            """)
    int markFinished(@Param("id") String id,
                     @Param("status") RestartTaskStatus status,
                     @Param("successCount") int successCount,
                     @Param("failedCount") int failedCount,
                     @Param("skippedCount") int skippedCount,
                     @Param("cancelledCount") int cancelledCount,
                     @Param("errorMessage") String errorMessage,
                     @Param("finishedAt") Instant finishedAt,
                     @Param("durationMs") long durationMs);

    /** 取消: RUNNING → CANCELLED. CAS 条件 (DRAFT 由 Service 层单独删/终态不可取消). */
    @Update("""
            UPDATE restart_task
            SET status = 'CANCELLED', finished_at = #{finishedAt}
            WHERE id = #{id} AND status = 'RUNNING'
            """)
    int cancel(@Param("id") String id, @Param("finishedAt") Instant finishedAt);

    /** 崩溃恢复: RUNNING 单回 DRAFT (行复位后可重新开始重启). */
    @Update("""
            UPDATE restart_task
            SET status = 'DRAFT', error_message = '服务重启, 重启单恢复草稿 (可重新开始重启)'
            WHERE status = 'RUNNING'
            """)
    int resetRunningTasks();
}
