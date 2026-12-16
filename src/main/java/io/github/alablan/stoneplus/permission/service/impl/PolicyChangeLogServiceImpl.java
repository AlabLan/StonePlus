package io.github.alablan.stoneplus.permission.service.impl;

import io.github.alablan.stoneplus.auth.OperatorUtils;
import io.github.alablan.stoneplus.common.util.JsonUtils;
import io.github.alablan.stoneplus.permission.entity.PolicyChangeType;
import io.github.alablan.stoneplus.permission.entity.SysPolicyChangeLog;
import io.github.alablan.stoneplus.permission.mapper.SysPolicyChangeLogMapper;
import io.github.alablan.stoneplus.permission.service.IPolicyChangeLogService;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/**
 * 策略审计写入实现.
 *
 * @author Yanglf
 */
@Service
@RequiredArgsConstructor
public class PolicyChangeLogServiceImpl implements IPolicyChangeLogService {

    private final SysPolicyChangeLogMapper changeLogMapper;

    @Override
    @Transactional(propagation = Propagation.REQUIRES_NEW, rollbackFor = Exception.class)
    public void log(PolicyChangeType changeType, Object detail) {
        log(changeType, null, detail);
    }

    @Override
    @Transactional(propagation = Propagation.REQUIRES_NEW, rollbackFor = Exception.class)
    public void log(PolicyChangeType changeType, String snapshotId, Object detail) {
        SysPolicyChangeLog row = new SysPolicyChangeLog();
        row.setChangeType(changeType.name());
        row.setOperator(OperatorUtils.currentUsername());
        row.setDetailJson(detail instanceof String s ? s : JsonUtils.toJson(detail));
        row.setSnapshotId(snapshotId);
        changeLogMapper.insert(row);
    }
}
