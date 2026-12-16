package io.github.alablan.stoneplus.host.service.impl;

import io.github.alablan.stoneplus.common.base.PageQuery;
import io.github.alablan.stoneplus.common.base.PageResult;
import io.github.alablan.stoneplus.host.dto.operation.CheckLogEntry;
import io.github.alablan.stoneplus.host.entity.CheckResult;
import io.github.alablan.stoneplus.host.entity.CheckType;
import io.github.alablan.stoneplus.host.entity.HostAccountCheckLog;
import io.github.alablan.stoneplus.host.mapper.HostAccountCheckLogMapper;
import io.github.alablan.stoneplus.host.service.IAccountHistoryService;
import io.github.alablan.stoneplus.ssh.core.FailureCategory;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.baomidou.mybatisplus.extension.service.impl.ServiceImpl;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;

import java.time.Instant;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

@Service
@RequiredArgsConstructor
public class AccountHistoryServiceImpl extends ServiceImpl<HostAccountCheckLogMapper, HostAccountCheckLog>
        implements IAccountHistoryService {

    @Override
    public void recordCheckSsh(CheckLogEntry entry) {
        HostAccountCheckLog log = new HostAccountCheckLog();
        log.setAccountId(entry.accountId());
        log.setCheckType(CheckType.LOGIN_CHECK);
        log.setCheckTime(Instant.now());
        log.setResult(entry.success() ? CheckResult.SUCCESS : CheckResult.FAILED);

        // category: 成功 = null, 失败 = 枚举 (字符串由 MyBatis-Plus @EnumValue 写)
        FailureCategory cat = null;
        if (!entry.success()) {
            cat = parseCategoryOrUnknown(entry.category());
        }
        log.setCategory(cat);

        // password: 检测时使用的密码 (加密形态, 留作审计)
        log.setPassword(entry.password());

        log.setMessage(entry.message());
        save(log);
    }

    @Override
    public void recordExpireQuery(String accountId, boolean success, Instant expireTime, String message) {
        recordExpireQuery(accountId, success, expireTime, message, null);
    }

    @Override
    public void recordExpireQuery(String accountId, boolean success, Instant expireTime,
                                  String message, String categoryCode) {
        HostAccountCheckLog log = new HostAccountCheckLog();
        log.setAccountId(accountId);
        log.setCheckType(CheckType.EXPIRE_QUERY);
        log.setCheckTime(Instant.now());
        log.setResult(success ? CheckResult.SUCCESS : CheckResult.FAILED);
        log.setExpireTime(expireTime);
        log.setMessage(message);
        // category: 成功 = null; 失败 = 枚举字符串 (parseCategoryOrUnknown 容错)
        log.setCategory(success ? null : parseCategoryOrUnknown(categoryCode));
        save(log);
    }

    
    @Override
    public List<HostAccountCheckLog> listByAccountAndType(String accountId, CheckType checkType, int limit) {
        if (limit <= 0) limit = 50;
        if (limit > 500) limit = 500;
        return baseMapper.selectByAccountAndType(accountId, checkType, limit);
    }

    @Override
    public Map<String, HostAccountCheckLog> latestExpireQueryByAccountIds(List<String> accountIds) {
        // 空入参直接返回: mapper 的 <foreach> IN () 是非法 SQL (与 selectLatestLoginCheckMessages 同契约)
        if (accountIds == null || accountIds.isEmpty()) {
            return Map.of();
        }
        Map<String, HostAccountCheckLog> result = new HashMap<>();
        for (HostAccountCheckLog log : baseMapper.selectLatestExpireQueryRows(accountIds)) {
            // 同一秒多条 (极端并发) 会返回多行, putIfAbsent 取先到一条 —
            // 语义是"最近一次过期查询的大致结果", 不值得为此引入 tiebreak 复杂度
            result.putIfAbsent(log.getAccountId(), log);
        }
        return result;
    }

    @Override
    public PageResult<HostAccountCheckLog> pageByAccountAndType(String accountId, CheckType checkType,
                                                                int current, int size,
                                                                Instant dateFrom, Instant dateTo) {
        if (current <= 0) current = 1;
        if (size <= 0) size = 20;
        // 防御性 size 上限, 防止误传 999 拖慢 count 查询
        if (size > 200) size = 200;
        Page<HostAccountCheckLog> page = new Page<>(current, size);
        return PageResult.of(baseMapper.selectPageByAccountAndType(
                page, accountId, checkType, dateFrom, dateTo));
    }

    /**
     * 将入参 category 字符串解析为枚举; 失败/null/无法识别 -> UNKNOWN.
     * (调用方已保证 success=false, 这里只做字符串 -> 枚举的容错)
     */
    private static FailureCategory parseCategoryOrUnknown(String s) {
        if (s == null || s.isBlank()) return FailureCategory.UNKNOWN;
        try {
            return FailureCategory.valueOf(s);
        } catch (IllegalArgumentException e) {
            return FailureCategory.UNKNOWN;
        }
    }
}
