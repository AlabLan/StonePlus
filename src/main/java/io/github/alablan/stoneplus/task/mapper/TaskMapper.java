package io.github.alablan.stoneplus.task.mapper;

import io.github.alablan.stoneplus.task.entity.Task;
import io.github.alablan.stoneplus.task.enums.TaskStatus;
import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;
import org.apache.ibatis.annotations.Update;

import java.time.Instant;
import java.util.List;

/**
 * task 表 mapper.
 * <p>
 * 关键 CAS 操作 (claimRunning / cancelById / markFinished) 用 {@code @Update} 注解
 * 写乐观条件, Worker 多实例并发安全.
 * <p>
 * 时间字段 (started_at / finished_at) 由应用层 {@link Instant} 参数传入, 走
 * {@code UtcInstantTypeHandler} 写 UTC 字符串字面量; 严禁 MySQL {@code NOW()}.
 *
 * @author Yanglf
 */
@Mapper
public interface TaskMapper extends BaseMapper<Task> {

    /** Worker 抢锁: PENDING → RUNNING. 返回 1=抢到, 0=已被抢走. */
    @Update("""
            UPDATE task
            SET status = 'RUNNING', started_at = #{startedAt}
            WHERE id = #{id} AND status = 'PENDING'
            """)
    int claimRunning(@Param("id") String id, @Param("startedAt") Instant startedAt);

    /** Worker 完成时: 标记最终状态. 不带 CAS (抢到 RUNNING 后唯一执行). */
    @Update("""
            <script>
            UPDATE task
            SET status = #{status},
                total_count = #{successCount} + #{failedCount} + #{skippedCount},
                success_count = #{successCount},
                failed_count = #{failedCount},
                skipped_count = #{skippedCount},
                error_message = #{errorMessage},
                finished_at = #{finishedAt}
            WHERE id = #{id}
            </script>
            """)
    int markFinished(@Param("id") String id,
                     @Param("status") TaskStatus status,
                     @Param("successCount") Integer successCount,
                     @Param("failedCount") Integer failedCount,
                     @Param("skippedCount") Integer skippedCount,
                     @Param("errorMessage") String errorMessage,
                     @Param("finishedAt") Instant finishedAt);

    /**
     * 取消任务: PENDING / RUNNING → CANCELLED. CAS 条件.
     * <p>
     * 不动 started_at: PENDING→CANCELLED 保持 NULL, RUNNING→CANCELLED 保留 claimRunning 已写入值.
     */
    @Update("""
            UPDATE task
            SET status = 'CANCELLED', finished_at = #{finishedAt}
            WHERE id = #{id} AND status IN ('PENDING', 'RUNNING')
            """)
    int cancelById(@Param("id") String id, @Param("finishedAt") Instant finishedAt);

    /**
     * Worker poll: 拉取 PENDING 任务, 按 create_time 升序 (FIFO), 限数量.
     */
    @Select("""
            SELECT * FROM task
            WHERE status = 'PENDING'
            ORDER BY create_time ASC
            LIMIT #{limit}
            """)
    List<Task> findPending(@Param("limit") int limit);

    /**
     * 按 scheduled_task_id 反查最近一次执行任务 (定时调度执行历史 + 防重入 skipIfRunning 判定),
     * 走 idx_scheduled_task 索引. 含空集 SKIPPED 终态行.
     */
    @Select("""
            SELECT * FROM task
            WHERE scheduled_task_id = #{scheduledTaskId}
            ORDER BY create_time DESC, id DESC
            LIMIT 1
            """)
    Task findLatestByScheduledTaskId(@Param("scheduledTaskId") String scheduledTaskId);

    /**
     * 按 op_name + status 列表 (分页), 走 idx_status_op 索引.
     */
    @Select("""
            <script>
            SELECT * FROM task
            <where>
                <if test="opName != null and opName != ''">op_name = #{opName}</if>
                <if test="status != null">AND status = #{status}</if>
            </where>
            ORDER BY create_time DESC
            </script>
            """)
    List<Task> listByOpAndStatus(@Param("opName") String opName,
                                 @Param("status") TaskStatus status);

    // ============== 工作台聚合 ==============

    /** 工作台: 按状态分组计数 (status 为 name 字符串) */
    @Select("SELECT status AS k, COUNT(*) AS c FROM task GROUP BY status")
    List<KeyCount> countGroupByStatus();

    /** 工作台: 按触发类型分组计数 (trigger_type 为 name 字符串) */
    @Select("SELECT trigger_type AS k, COUNT(*) AS c FROM task GROUP BY trigger_type")
    List<KeyCount> countGroupByTriggerType();

    /** 工作台: 按作业类型 (op_name) 计数 Top N */
    @Select("SELECT op_name AS k, COUNT(*) AS c FROM task GROUP BY op_name ORDER BY c DESC LIMIT #{limit}")
    List<KeyCount> countGroupByOpName(@Param("limit") int limit);

    /**
     * 工作台: 按 UTC 日聚合近 N 天任务数.
     * <p>
     * {@code fromUtc} 传 "yyyy-MM-dd HH:mm:ss" UTC 字符串 (同 {@code HostMapper.countCreatedByDay} 约定).
     * 返回按日升序, 缺日由 Service 端补零.
     */
    @Select("""
            SELECT DATE_FORMAT(create_time, '%Y-%m-%d') AS day, COUNT(*) AS c
            FROM task
            WHERE create_time >= #{fromUtc}
            GROUP BY day
            ORDER BY day
            """)
    List<DayCount> countByDay(@Param("fromUtc") String fromUtc);

    /** 通用 (key, count) 投影 */
    record KeyCount(String k, long c) {
    }

    /** 按日 (key = 'yyyy-MM-dd' UTC) 投影 */
    record DayCount(String day, long c) {
    }
}