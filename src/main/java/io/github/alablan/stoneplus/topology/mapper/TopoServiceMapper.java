package io.github.alablan.stoneplus.topology.mapper;

import io.github.alablan.stoneplus.topology.entity.TopoService;
import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import org.apache.ibatis.annotations.Mapper;

/**
 * 逻辑服务 Mapper — 纯 BaseMapper (查重/存在性走 LambdaQueryWrapper, 实例计数在实例 Mapper).
 *
 * @author Yanglf
 */
@Mapper
public interface TopoServiceMapper extends BaseMapper<TopoService> {
}
