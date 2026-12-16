package io.github.alablan.stoneplus.release.mapper;

import io.github.alablan.stoneplus.release.entity.ReleaseBatch;
import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;
import org.apache.ibatis.annotations.Update;

import java.util.List;

/**
 * 灰度批次 Mapper (SPEC_RELEASE_ROLLBACK §6.1/§6.5).
 * <p>
 * 常规读写走 BaseMapper (insert / updateById — 任务协调者单写者模型);
 * 这里只放按单查询与崩溃恢复.
 *
 * @author Yanglf
 */
@Mapper
public interface ReleaseBatchMapper extends BaseMapper<ReleaseBatch> {

    /** 单张发布单的全部批次 (按序号 — 展示与批循环推进顺序的唯一真相源). */
    @Select("""
            SELECT * FROM release_batch
            WHERE release_id = #{releaseId}
            ORDER BY seq ASC
            """)
    List<ReleaseBatch> selectByReleaseId(@Param("releaseId") String releaseId);

    /** 崩溃恢复: 非终态批回 PENDING (先 item 后 batch 后 task — ReleaseStartupCleaner 三段顺序). */
    @Update("""
            UPDATE release_batch
            SET status = 'PENDING'
            WHERE status = 'RUNNING'
            """)
    int resetRunningBatches();
}
