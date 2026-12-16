package io.github.alablan.stoneplus.host.service;

import io.github.alablan.stoneplus.host.entity.HostAccount;
import io.github.alablan.stoneplus.ssh.core.FailureCategory;

/**
 * checkSsh 结果统一落库入口.
 * <p>
 * 同步 (Service.checkBatch) 和异步 (TaskService → GenericTaskWorker) 两条路径
 * 共用 {@code ResultHandler → persist}, 保证两条路径的副作用完全一致:
 * <ul>
 *     <li>{@code host_account.last_check_*} 更新</li>
 *     <li>{@code host_account_check_log} 写入 (含 password 快照与 FailureCategory)</li>
 * </ul>
 * 两次写在同一事务, 任一失败整体回滚, 保证账号最近检查状态与历史记录同步落库.
 *
 * @author Yanglf
 */
public interface ICheckSshOutcomeService {

    /**
     * 把单台账号的 check 结果同时写回 {@code host_account.last_check_*} 与
     * {@code host_account_check_log}.
     * <p>
     * 事务边界仅覆盖两次 DB 写入, <b>不</b>包含 SSH 命令执行 — 调用方应在
     * Pipeline 的 ResultHandler 上下文里调用本方法, 即 SSH 命令已结束、仅剩落库.
     *
     * @param acc     已查询到的账号实体 (ResultHandler 内部按 (ip, user) 重查得到)
     * @param ok      true = 成功 / false = 失败
     * @param message 失败原因 (成功时传 null)
     * @param cat     失败分类 (成功时传 null, 由实现负责把 DB 列写为 NULL)
     */
    void persist(HostAccount acc, boolean ok, String message, FailureCategory cat);
}