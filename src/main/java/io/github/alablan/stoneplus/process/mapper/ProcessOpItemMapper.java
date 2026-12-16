package io.github.alablan.stoneplus.process.mapper;

import io.github.alablan.stoneplus.process.entity.ProcessOpItem;
import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import org.apache.ibatis.annotations.Insert;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;

import java.util.List;

/**
 * process_op_item 表 mapper (processStart / processStop / processRestart 共用).
 * <p>
 * batchInsert 手写 SQL 不触发 AuditFillHandler, 调用方需显式 set createTime.
 *
 * @author Yanglf
 */
@Mapper
public interface ProcessOpItemMapper extends BaseMapper<ProcessOpItem> {

    /**
     * 批量插入 (Worker 写 item 时, 单 SQL 多行 INSERT).
     */
    @Insert("""
            <script>
            INSERT INTO process_op_item
                (id, task_id, op_name, process_id, host_id, ip, username,
                 success, category, error_message, result_data, command_log,
                 elapsed_ms, started_at, finished_at, create_time)
            VALUES
            <foreach collection="items" item="it" separator=",">
                (#{it.id}, #{it.taskId}, #{it.opName}, #{it.processId}, #{it.hostId}, #{it.ip}, #{it.username},
                 #{it.success}, #{it.category}, #{it.errorMessage}, #{it.resultData}, #{it.commandLog},
                 #{it.elapsedMs}, #{it.startedAt}, #{it.finishedAt}, #{it.createTime})
            </foreach>
            </script>
            """)
    int batchInsert(@Param("items") List<ProcessOpItem> items);

    /**
     * 按 task_id 查所有 item, 按 create_time 升序.
     */
    @Select("""
            SELECT * FROM process_op_item
            WHERE task_id = #{taskId}
            ORDER BY create_time ASC
            """)
    List<ProcessOpItem> listByTaskId(@Param("taskId") String taskId);

    /**
     * 按 process_id 反查最近一次 op 记录 (进程详情页"最近一次启停"用).
     */
    @Select("""
            SELECT * FROM process_op_item
            WHERE process_id = #{processId}
            ORDER BY create_time DESC
            LIMIT #{limit}
            """)
    List<ProcessOpItem> listByProcessId(@Param("processId") String processId,
                                        @Param("limit") int limit);
}
