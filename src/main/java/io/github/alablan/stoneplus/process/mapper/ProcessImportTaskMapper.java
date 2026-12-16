package io.github.alablan.stoneplus.process.mapper;

import io.github.alablan.stoneplus.host.entity.ImportTaskStatus;
import io.github.alablan.stoneplus.process.entity.ProcessImportTask;
import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Update;

import java.time.Instant;

@Mapper
public interface ProcessImportTaskMapper extends BaseMapper<ProcessImportTask> {

    /**
     * 更新导入任务的行处理计数、状态和完成时间 (与账号导入 updateStage1Result 同款).
     */
    @Update("""
            UPDATE process_import_task SET
              status = #{status},
              success_count = #{successCount},
              skip_count = #{skipCount},
              fail_count = #{failCount},
              finished_at = #{finishedAt}
            WHERE id = #{id}
            """)
    int updateStage1Result(@Param("id") String id,
                           @Param("status") ImportTaskStatus status,
                           @Param("successCount") Integer successCount,
                           @Param("skipCount") Integer skipCount,
                           @Param("failCount") Integer failCount,
                           @Param("finishedAt") Instant finishedAt);
}
