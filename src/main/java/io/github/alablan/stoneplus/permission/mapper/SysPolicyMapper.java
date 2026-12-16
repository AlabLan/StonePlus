package io.github.alablan.stoneplus.permission.mapper;

import io.github.alablan.stoneplus.permission.entity.SysPolicy;
import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import org.apache.ibatis.annotations.Mapper;

/**
 * sys_policy Mapper (无自定义 SQL; PUBLISHED 查询走 LambdaQueryWrapper).
 *
 * @author Yanglf
 */
@Mapper
public interface SysPolicyMapper extends BaseMapper<SysPolicy> {
}
