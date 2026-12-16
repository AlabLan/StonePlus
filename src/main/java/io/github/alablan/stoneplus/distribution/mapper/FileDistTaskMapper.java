package io.github.alablan.stoneplus.distribution.mapper;

import io.github.alablan.stoneplus.distribution.entity.FileDistTask;
import io.github.alablan.stoneplus.distribution.enums.FileDistPreflightStatus;
import io.github.alablan.stoneplus.distribution.enums.FileDistTaskStatus;
import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;
import org.apache.ibatis.annotations.Update;

import java.time.Instant;
import java.util.List;

/**
 * file_dist_task mapper.
 * <p>
 * CAS 操作 (claimRunning / submit / cancel) 用 {@code @Update} 注解写乐观条件,
 * 与通用 task 的 TaskMapper 同款; 时间参数应用层传 {@link Instant} 走
 * UtcInstantTypeHandler 写 UTC 字面量, 严禁 MySQL NOW().
 *
 * @author Yanglf
 */
@Mapper
public interface FileDistTaskMapper extends BaseMapper<FileDistTask> {

    /** Worker 抢锁: PENDING → RUNNING. 返回 1=抢到, 0=已被抢走/已取消. */
    @Update("""
            UPDATE file_dist_task
            SET status = 'RUNNING', started_at = #{startedAt}, error_message = NULL
            WHERE id = #{id} AND status = 'PENDING'
            """)
    int claimRunning(@Param("id") String id, @Param("startedAt") Instant startedAt);

    /** 提交执行: DRAFT → PENDING (需已预检由 service 层判定, 这里只保证状态条件). */
    @Update("""
            UPDATE file_dist_task
            SET status = 'PENDING'
            WHERE id = #{id} AND status = 'DRAFT'
            """)
    int submit(@Param("id") String id);

    /** poll 一条 PENDING 任务 (按创建时间先进先出). */
    @Select("""
            SELECT * FROM file_dist_task
            WHERE status = 'PENDING'
            ORDER BY create_time ASC
            LIMIT #{limit}
            """)
    List<FileDistTask> findPending(@Param("limit") int limit);

    /** 崩溃恢复: RUNNING 任务回 PENDING (执行意图已持久化, 重启后 worker 照常认领). */
    @Update("""
            UPDATE file_dist_task
            SET status = 'PENDING', error_message = '服务重启, 任务恢复执行'
            WHERE status = 'RUNNING'
            """)
    int resetRunningTasks();

    /** 任务终态汇总 (不带 CAS — 抢到 RUNNING 后唯一执行者). */
    @Update("""
            UPDATE file_dist_task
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
                     @Param("status") FileDistTaskStatus status,
                     @Param("successCount") int successCount,
                     @Param("failedCount") int failedCount,
                     @Param("skippedCount") int skippedCount,
                     @Param("cancelledCount") int cancelledCount,
                     @Param("errorMessage") String errorMessage,
                     @Param("finishedAt") Instant finishedAt,
                     @Param("durationMs") long durationMs);

    /**
     * 取消: PENDING/RUNNING → CANCELLED. CAS 条件 (终态/草稿不可取消).
     * 返回 0 = 状态已变化 (如恰好被 worker 认领后已跑完), 调用方按失败处理.
     */
    @Update("""
            UPDATE file_dist_task
            SET status = 'CANCELLED', finished_at = #{finishedAt}
            WHERE id = #{id} AND status IN ('PENDING', 'RUNNING')
            """)
    int cancel(@Param("id") String id, @Param("finishedAt") Instant finishedAt);

    /** 预检结果落库 (仅 DRAFT 态可预检 — CAS 防止对已提交任务写预检结果). */
    @Update("""
            UPDATE file_dist_task
            SET preflight_status = #{preflightStatus}, preflight_at = #{preflightAt}
            WHERE id = #{id} AND status = 'DRAFT'
            """)
    int updatePreflight(@Param("id") String id,
                        @Param("preflightStatus") FileDistPreflightStatus preflightStatus,
                        @Param("preflightAt") Instant preflightAt);

    /** 预检后刷新行数汇总 (预检会把 PENDING 行翻 INVALID, 任务表快照必须跟随, 仅 DRAFT 态). */
    @Update("""
            UPDATE file_dist_task
            SET valid_count = #{validCount}, invalid_count = #{invalidCount}
            WHERE id = #{id} AND status = 'DRAFT'
            """)
    int updateRowCounts(@Param("id") String id,
                        @Param("validCount") int validCount,
                        @Param("invalidCount") int invalidCount);

    /** 重传覆盖后刷新行数汇总 (仅 DRAFT 态); task_name 仅在传了新名称时更新 (COALESCE 保持旧值). */
    @Update("""
            UPDATE file_dist_task
            SET row_count = #{rowCount}, valid_count = #{validCount}, invalid_count = #{invalidCount},
                preflight_status = 'NONE', preflight_at = NULL,
                upload_file_name = #{uploadFileName},
                task_name = COALESCE(#{taskName}, task_name)
            WHERE id = #{id} AND status = 'DRAFT'
            """)
    int refreshAfterReimport(@Param("id") String id,
                             @Param("rowCount") int rowCount,
                             @Param("validCount") int validCount,
                             @Param("invalidCount") int invalidCount,
                             @Param("uploadFileName") String uploadFileName,
                             @Param("taskName") String taskName);
}
