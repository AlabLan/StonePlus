package io.github.alablan.stoneplus.systemd.mapper;

import io.github.alablan.stoneplus.systemd.entity.SystemdOpItem;
import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import org.apache.ibatis.annotations.Insert;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;

import java.util.List;

/**
 * systemd_op_item 表 mapper (systemdStart / systemdStop / systemdRestart / systemdStatusSync 共用).
 * <p>
 * batchInsert 手写 SQL 不触发 AuditFillHandler, 调用方需显式 set createTime.
 * 与 {@code ProcessOpItemMapper} 同模式.
 *
 * @author Yanglf
 */
@Mapper
public interface SystemdOpItemMapper extends BaseMapper<SystemdOpItem> {

    /**
     * 批量插入 (Worker 写 item 时, 单 SQL 多行 INSERT).
     */
    @Insert("""
            <script>
            INSERT INTO systemd_op_item
                (id, task_id, op_name, service_id, host_id, ip, username,
                 success, category, error_message, result_data, command_log,
                 elapsed_ms, started_at, finished_at, create_time)
            VALUES
            <foreach collection="items" item="it" separator=",">
                (#{it.id}, #{it.taskId}, #{it.opName}, #{it.serviceId}, #{it.hostId}, #{it.ip}, #{it.username},
                 #{it.success}, #{it.category}, #{it.errorMessage}, #{it.resultData}, #{it.commandLog},
                 #{it.elapsedMs}, #{it.startedAt}, #{it.finishedAt}, #{it.createTime})
            </foreach>
            </script>
            """)
    int batchInsert(@Param("items") List<SystemdOpItem> items);

    /**
     * 按 task_id 查所有 item, 按 create_time 升序.
     */
    @Select("""
            SELECT * FROM systemd_op_item
            WHERE task_id = #{taskId}
            ORDER BY create_time ASC
            """)
    List<SystemdOpItem> listByTaskId(@Param("taskId") String taskId);

    /**
     * 按 service_id 反查最近一次操作记录 (详情页"最近一次操作"用).
     */
    @Select("""
            SELECT * FROM systemd_op_item
            WHERE service_id = #{serviceId}
            ORDER BY create_time DESC
            LIMIT #{limit}
            """)
    List<SystemdOpItem> listByServiceId(@Param("serviceId") String serviceId,
                                        @Param("limit") int limit);
}
