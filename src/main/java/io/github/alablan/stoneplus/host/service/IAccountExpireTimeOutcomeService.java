package io.github.alablan.stoneplus.host.service;

import io.github.alablan.stoneplus.host.entity.HostAccount;
import io.github.alablan.stoneplus.ssh.core.FailureCategory;

import java.time.Instant;

/**
 * getExpireTime 结果统一落库入口.
 * <p>
 * 同步 (Service.queryExpireTime*) 和异步 (TaskService → GenericTaskWorker) 两条路径
 * 共用本接口, 保证两条路径的副作用完全一致:
 * <ul>
 *   <li>{@code host_account.password_expire_time} 更新</li>
 *   <li>{@code host_account.password_expire_pending} 清除 (0)</li>
 *   <li>{@code host_account_check_log} 写入 (含 password 快照与 FailureCategory)</li>
 * </ul>
 * 多次写在同一事务, 任一失败整体回滚, 保证账号过期状态与历史记录同步落库.
 *
 * @author Yanglf
 */
public interface IAccountExpireTimeOutcomeService {

    /**
     * 把 getExpireTime 成功结果同时写回 {@code host_account.password_expire_*} 与
     * {@code host_account_check_log}.
     * <p>
     * 事务边界仅覆盖 DB 写入, <b>不</b>包含 SSH 命令执行 — 调用方应在 Pipeline 的
     * ResultHandler 上下文里调用本方法, 即 SSH 命令已结束、仅剩落库.
     *
     * @param acc         已查询到的账号实体 (ResultHandler 内部按 (ip, user) 重查得到)
     * @param expireTime  解析到的过期时间 (UTC 00:00:00); never 时传 null
     * @param neverExpire <b>documentation aid, 实现里未直接使用</b>: 由 {@code expireTime==null} 隐式编码.
     *                    显式传 {@code true} 表明"已确认是 never, expireTime 必须为 null";
     *                    显式传 {@code false} 表明"expireTime 是真实过期时间 (含过去日期)".
     *                    当前实现不依赖此参数落库, 调用方应保证不变量: neverExpire=true ⇒ expireTime=null.
     */
    void persist(HostAccount acc, Instant expireTime, boolean neverExpire);

    /**
     * 把 getExpireTime 失败结果仅写入 {@code host_account_check_log}, <b>不动</b>
     * {@code password_expire_time} (保留前次值供前端展示), {@code password_expire_pending}
     * 保持不变, 下次重试时 worker 仍能拿到 pending 状态.
     *
     * @param acc     已查询到的账号实体
     * @param message 失败原因 (例如 SSH 错误信息 / chage 解析错误信息)
     * @param cat     失败分类 (例 AUTH_FAIL / NETWORK_ERROR / UNKNOWN)
     */
    void recordFailure(HostAccount acc, String message, FailureCategory cat);
}