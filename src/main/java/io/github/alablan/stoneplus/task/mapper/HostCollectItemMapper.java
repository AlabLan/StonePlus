package io.github.alablan.stoneplus.task.mapper;

import io.github.alablan.stoneplus.task.entity.HostCollectItem;
import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import org.apache.ibatis.annotations.Insert;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;

import java.util.List;

/**
 * host_collect_item 表 mapper (collectHostInfo).
 * <p>
 * batchInsert 手写 SQL 不触发 AuditFillHandler, 调用方需显式 set createTime.
 *
 * @author Yanglf
 */
@Mapper
public interface HostCollectItemMapper extends BaseMapper<HostCollectItem> {

    /**
     * 批量插入 (Worker 写 item 时, 单 SQL 多行 INSERT).
     */
    @Insert("""
            <script>
            INSERT INTO host_collect_item
                (id, task_id, host_id, ip, used_account_id,
                 success, category, error_message, result_data, command_log,
                 elapsed_ms, started_at, finished_at, create_time)
            VALUES
            <foreach collection="items" item="it" separator=",">
                (#{it.id}, #{it.taskId}, #{it.hostId}, #{it.ip}, #{it.usedAccountId},
                 #{it.success}, #{it.category}, #{it.errorMessage}, #{it.resultData}, #{it.commandLog},
                 #{it.elapsedMs}, #{it.startedAt}, #{it.finishedAt}, #{it.createTime})
            </foreach>
            </script>
            """)
    int batchInsert(@Param("items") List<HostCollectItem> items);

    /**
     * 按 task_id 查所有 item, 按 create_time 升序.
     */
    @Select("""
            SELECT * FROM host_collect_item
            WHERE task_id = #{taskId}
            ORDER BY create_time ASC
            """)
    List<HostCollectItem> listByTaskId(@Param("taskId") String taskId);

    /**
     * 反查: 主机最近一次 collectHostInfo 的任务 ID.
     */
    @Select("""
            SELECT i.task_id FROM host_collect_item i
            JOIN task t ON t.id = i.task_id
            WHERE i.host_id = #{hostId} AND t.op_name = #{opName}
            ORDER BY i.create_time DESC, i.id DESC
            LIMIT 1
            """)
    String findLatestTaskIdByHost(@Param("hostId") String hostId,
                                  @Param("opName") String opName);
}
