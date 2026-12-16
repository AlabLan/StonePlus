package io.github.alablan.stoneplus.host.mapper;

import io.github.alablan.stoneplus.host.entity.AccountImportTask;
import io.github.alablan.stoneplus.host.entity.ImportTaskStatus;
import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Update;

import java.time.Instant;

@Mapper
public interface AccountImportTaskMapper extends BaseMapper<AccountImportTask> {

    /**
     * 更新导入任务的行处理计数、状态和完成时间.
     * 账号过期时间由账号快照和通用任务系统独立维护.
     */
    @Update("""
            UPDATE account_import_task SET
              status = #{status},
              success_count = #{successCount},
              overwrite_count = #{overwriteCount},
              fail_count = #{failCount},
              finished_at = #{finishedAt}
            WHERE id = #{id}
            """)
    int updateStage1Result(@Param("id") String id,
                            @Param("status") ImportTaskStatus status,
                            @Param("successCount") Integer successCount,
                            @Param("overwriteCount") Integer overwriteCount,
                            @Param("failCount") Integer failCount,
                            @Param("finishedAt") Instant finishedAt);
}
