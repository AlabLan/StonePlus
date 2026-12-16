package io.github.alablan.stoneplus.process.mapper;

import io.github.alablan.stoneplus.process.entity.ProcessExtraInfo;
import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;

/**
 * 进程扩展信息快照 Mapper.
 * <p>
 * 仅 1:1 快速路径 ({@link #selectByProcessId}); 批量删除走 Service 层
 * LambdaQueryWrapper (无自定义 SQL, 遵守 #{} 红线).
 *
 * @author Yanglf
 */
public interface ProcessExtraInfoMapper extends BaseMapper<ProcessExtraInfo> {

    /** 按纳管 ID 取唯一快照 (uk_process_id), 无则 null */
    @Select("SELECT * FROM process_extra_info WHERE process_id = #{processId} LIMIT 1")
    ProcessExtraInfo selectByProcessId(@Param("processId") String processId);
}
