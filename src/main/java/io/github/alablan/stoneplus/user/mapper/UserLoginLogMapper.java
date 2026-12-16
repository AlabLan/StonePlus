package io.github.alablan.stoneplus.user.mapper;

import io.github.alablan.stoneplus.user.entity.UserLoginLog;
import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import org.apache.ibatis.annotations.Mapper;

/**
 * 登录尝试日志 Mapper (含失败).
 * <p>
 * 仅用 MyBatis-Plus {@link BaseMapper} 通用 CRUD, 复杂查询在 Service 层用
 * {@code LambdaQueryWrapper} 组装; 不写自定义 SQL 以保持简单.
 *
 * @author Yanglf
 */
@Mapper
public interface UserLoginLogMapper extends BaseMapper<UserLoginLog> {
}