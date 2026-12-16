package io.github.alablan.stoneplus.permission.mapper;

import io.github.alablan.stoneplus.permission.entity.SysRole;
import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import org.apache.ibatis.annotations.Mapper;

/**
 * sys_role Mapper (无自定义 SQL, LambdaQueryWrapper 走 Service 层).
 *
 * @author Yanglf
 */
@Mapper
public interface SysRoleMapper extends BaseMapper<SysRole> {
}
