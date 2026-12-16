package io.github.alablan.stoneplus.permission.mapper;

import io.github.alablan.stoneplus.permission.entity.SysPolicySnapshot;
import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import org.apache.ibatis.annotations.Mapper;

/**
 * sys_policy_snapshot Mapper (insert + 查询 + is_head 指针翻转).
 *
 * @author Yanglf
 */
@Mapper
public interface SysPolicySnapshotMapper extends BaseMapper<SysPolicySnapshot> {
}
