package io.github.alablan.stoneplus.host.service;

import io.github.alablan.stoneplus.common.base.PageResult;
import io.github.alablan.stoneplus.host.dto.operation.CheckLogEntry;
import io.github.alablan.stoneplus.host.entity.CheckType;
import io.github.alablan.stoneplus.host.entity.HostAccountCheckLog;

import java.time.Instant;
import java.util.List;
import java.util.Map;

/**
 * 账号历史服务 - 查写 {@code host_account_check_log}.
 * <p>
 * 该表是 checkSsh / getExpireTime 两类操作的统一历史表, 用 {@code check_type} 区分.
 *
 * @author Yanglf
 */
public interface IAccountHistoryService {

    /** 记录 checkSsh 结果 (type=LOGIN_CHECK) */
    void recordCheckSsh(CheckLogEntry entry);

    /** 记录 getExpireTime 结果 (type=EXPIRE_QUERY) */
    void recordExpireQuery(String accountId, boolean success, Instant expireTime, String message);

    /**
     * 记录 getExpireTime 结果 (type=EXPIRE_QUERY, 带失败分类).
     * <p>
     * 成功路径 category=null; 失败路径 category=FailureCategory.name() —
     * getExpireTime 失败时把 SSH 错误分类写入 history, 便于审计还原失败原因.
     *
     * @param categoryCode {@link io.github.alablan.stoneplus.ssh.core.FailureCategory#name()} (可为 null)
     */
    void recordExpireQuery(String accountId, boolean success, Instant expireTime,
                           String message, String categoryCode);

    /** 查某账号指定 type 的历史 (倒序, limit 截断). 调用量小 / 列表上限已知时使用. */
    List<HostAccountCheckLog> listByAccountAndType(String accountId, CheckType checkType, int limit);

    /**
     * 批量取每个账号最近一条 {@code EXPIRE_QUERY} 历史 (同秒多行取先到一条).
     * <p>
     * 临期页/账号清单「查询失败」标注的数据源: result=FAILED → 该账号当前
     * {@code password_expire_time} 是上次成功查询的旧值 (主机实况未知, 可能已过时).
     * 无历史 = 不在返回 map (调用方以 null 表示「从未查询」); 空入参 → 空 map.
     */
    Map<String, HostAccountCheckLog> latestExpireQueryByAccountIds(List<String> accountIds);

    /**
     * 按 (accountId, type) 分页查询历史.
     * <p>
     * 配合 MyBatis-Plus IPage 完成 count + 翻页, 前端历史列表 / 滚动加载走这条.
     * dateFrom / dateTo 按 check_time 半开区间过滤 (null = 不限制, 对齐 login-logs 口径).
     */
    PageResult<HostAccountCheckLog> pageByAccountAndType(String accountId, CheckType checkType,
                                                         int current, int size,
                                                         Instant dateFrom, Instant dateTo);
}