package io.github.alablan.stoneplus.topology.mapper;

import io.github.alablan.stoneplus.topology.entity.TopoCluster;
import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import org.apache.ibatis.annotations.Mapper;

/**
 * 集群 Mapper — 纯 BaseMapper (查重/存在性走 LambdaQueryWrapper, 成员计数在关系表 Mapper).
 *
 * @author Yanglf
 */
@Mapper
public interface TopoClusterMapper extends BaseMapper<TopoCluster> {
}
