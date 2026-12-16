package io.github.alablan.stoneplus.schedule.mapper;

import io.github.alablan.stoneplus.schedule.entity.ScheduledTask;
import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import org.apache.ibatis.annotations.Mapper;

/**
 * scheduled_task 业务表 mapper (唯一真相源). 无自定义 SQL, BaseMapper CRUD 即可.
 *
 * @author Yanglf
 */
@Mapper
public interface ScheduledTaskMapper extends BaseMapper<ScheduledTask> {
}
