package io.github.alablan.stoneplus.restart.mapper;

import io.github.alablan.stoneplus.restart.entity.RestartBatch;
import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;
import org.apache.ibatis.annotations.Update;

import java.util.List;

/**
 * 重启批次 Mapper (SPEC_RESTART §3.1) — 镜像 {@code ReleaseBatchMapper}.
 * <p>
 * 常规读写走 BaseMapper (insert / updateById — 任务协调者单写者模型);
 * 这里只放按单查询与崩溃恢复.
 *
 * @author Yanglf
 */
@Mapper
public interface RestartBatchMapper extends BaseMapper<RestartBatch> {

    /** 单张重启单的全部批次 (按序号 — 展示与批循环推进顺序的唯一真相源). */
    @Select("""
            SELECT * FROM restart_batch
            WHERE restart_id = #{restartId}
            ORDER BY seq ASC
            """)
    List<RestartBatch> selectByRestartId(@Param("restartId") String restartId);

    /** 崩溃恢复: 非终态批回 PENDING (先 item 后 batch 后 task — RestartStartupCleaner 三段顺序). */
    @Update("""
            UPDATE restart_batch
            SET status = 'PENDING'
            WHERE status = 'RUNNING'
            """)
    int resetRunningBatches();
}
