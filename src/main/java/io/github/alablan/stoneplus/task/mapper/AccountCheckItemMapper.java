package io.github.alablan.stoneplus.task.mapper;

import io.github.alablan.stoneplus.task.entity.AccountCheckItem;
import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import org.apache.ibatis.annotations.Insert;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;

import java.util.List;

/**
 * account_check_item 表 mapper (checkSsh / getExpireTime 共用).
 * <p>
 * batchInsert 手写 SQL 不触发 AuditFillHandler, 调用方需显式 set createTime.
 *
 * @author Yanglf
 */
@Mapper
public interface AccountCheckItemMapper extends BaseMapper<AccountCheckItem> {

    /**
     * 批量插入 (Worker 写 item 时, 单 SQL 多行 INSERT).
     * <p>
     * createTime 由调用方在 Worker 端显式填值; 严禁 MySQL NOW() 兜底.
     */
    @Insert("""
            <script>
            INSERT INTO account_check_item
                (id, task_id, account_id, host_id, ip, username, port,
                 success, category, error_message, result_data, command_log,
                 elapsed_ms, started_at, finished_at, create_time)
            VALUES
            <foreach collection="items" item="it" separator=",">
                (#{it.id}, #{it.taskId}, #{it.accountId}, #{it.hostId}, #{it.ip}, #{it.username}, #{it.port},
                 #{it.success}, #{it.category}, #{it.errorMessage}, #{it.resultData}, #{it.commandLog},
                 #{it.elapsedMs}, #{it.startedAt}, #{it.finishedAt}, #{it.createTime})
            </foreach>
            </script>
            """)
    int batchInsert(@Param("items") List<AccountCheckItem> items);

    /**
     * 按 task_id 查所有 item, 按 create_time 升序.
     */
    @Select("""
            SELECT * FROM account_check_item
            WHERE task_id = #{taskId}
            ORDER BY create_time ASC
            """)
    List<AccountCheckItem> listByTaskId(@Param("taskId") String taskId);

    /**
     * 反查: 账号最近一次指定 op 的任务 ID.
     * <p>
     * 联合索引 (account_id, create_time DESC) 命中; op_name 过滤在 join 后.
     */
    @Select("""
            SELECT i.task_id FROM account_check_item i
            JOIN task t ON t.id = i.task_id
            WHERE i.account_id = #{accountId} AND t.op_name = #{opName}
            ORDER BY i.create_time DESC, i.id DESC
            LIMIT 1
            """)
    String findLatestTaskIdByAccount(@Param("accountId") String accountId,
                                     @Param("opName") String opName);
}
