package io.github.alablan.stoneplus.distribution.mapper;

import io.github.alablan.stoneplus.distribution.entity.FileDistItem;
import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;
import org.apache.ibatis.annotations.Update;

import java.util.List;

/**
 * file_dist_item mapper.
 * <p>
 * 常规读写走 BaseMapper (insert / selectById / updateById — 行 runner 单写者模型);
 * 这里只放跨行批量操作与轻量进度回写 (避免整行 UPDATE 撞 command_log 大列).
 *
 * @author Yanglf
 */
@Mapper
public interface FileDistItemMapper extends BaseMapper<FileDistItem> {

    /** 任务全部行 (按行号排序 — 喂入顺序与展示顺序的唯一真相源). */
    @Select("""
            SELECT * FROM file_dist_item
            WHERE task_id = #{taskId}
            ORDER BY row_num ASC
            """)
    List<FileDistItem> selectByTaskId(@Param("taskId") String taskId);

    /** TRANSFER 进度节流回写 — 只碰一列, 不重写整行. */
    @Update("""
            UPDATE file_dist_item
            SET bytes_transferred = #{bytes}
            WHERE id = #{id}
            """)
    int updateProgress(@Param("id") String id, @Param("bytes") long bytes);

    /** 崩溃恢复: RUNNING 行回 PENDING (全局; 行级续跑 — 已终态行不重跑). */
    @Update("""
            UPDATE file_dist_item
            SET status = 'PENDING', stage = NULL
            WHERE status = 'RUNNING'
            """)
    int resetRunningRows();

    /** 取消时把 DB 里还在排队的行翻成 CANCELLED (RUNNING 行由 runner 收尾). */
    @Update("""
            UPDATE file_dist_item
            SET status = 'CANCELLED'
            WHERE task_id = #{taskId} AND status = 'PENDING'
            """)
    int cancelPendingRows(@Param("taskId") String taskId);
}
