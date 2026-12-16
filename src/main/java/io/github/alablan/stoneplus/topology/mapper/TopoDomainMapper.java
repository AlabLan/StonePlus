package io.github.alablan.stoneplus.topology.mapper;

import io.github.alablan.stoneplus.topology.entity.TopoDomain;
import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import org.apache.ibatis.annotations.Mapper;

/**
 * 业务域 Mapper — 纯 BaseMapper (查重走 LambdaQueryWrapper, 成员计数在 cluster/service Mapper).
 *
 * @author Yanglf
 */
@Mapper
public interface TopoDomainMapper extends BaseMapper<TopoDomain> {
}
