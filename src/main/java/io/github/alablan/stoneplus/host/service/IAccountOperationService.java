package io.github.alablan.stoneplus.host.service;

import io.github.alablan.stoneplus.host.entity.HostAccount;
import io.github.alablan.stoneplus.host.entity.HostStatus;
import io.github.alablan.stoneplus.task.dto.TaskVO;
import io.github.alablan.stoneplus.task.enums.TaskTriggerReason;

import java.util.List;

/**
 * 账号操作服务 - SSH Operation 的业务包装层.
 * <p>
 * 入口只有两个方法: {@code submitCheck} 和 {@code submitExpire}, 都按"账号 ID 列表 / 标签列表 / 主机状态过滤 / 触发原因"
 * 四元组构造操作配置, 再交由通用任务系统异步执行.
 * <ul>
 *   <li>{@code accountIds == null / empty} 且 {@code labelIds == null / empty} → 全集 (按 {@code hostStatusFilter} 过滤, 默认 UNVERIFIED+VERIFIED+FAILED 排除 DISABLED)</li>
 *   <li>{@code labelIds} 非空 → 按账号标签选目标 (OR 语义), 与 {@code accountIds} 取<b>并集</b>; 标签无命中账号直接 400</li>
 *   <li>{@code accountIds.size() == 1}     → 单条</li>
 *   <li>{@code accountIds.size() >  1}     → 批量 (内部静默去重 + 拒绝空 + 拒绝不存在 ID + DISABLED host 拦截)</li>
 * </ul>
 * 全部走 task 系统异步提交, 立即返回 {@link TaskVO#pending}.
 * <p>
 * 反压由基础设施 (task worker 池 + sshExecutor + Pipeline Semaphore) 承担, 不在业务层硬限 batch size.
 *
 * @author Yanglf
 */
public interface IAccountOperationService {

    /**
     * 提交 checkSsh 任务.
     *
     * @param accountIds       账号 ID 列表; null/empty = 无显式目标 (走标签或全集)
     * @param labelIds         账号标签 ID 列表; 非空 = 按标签选目标, 与 accountIds 取并集; null/empty = 不参与
     * @param hostStatusFilter 全集模式下的 host.status 单值过滤; null = op 默认 (UNVERIFIED+VERIFIED+FAILED 排除 DISABLED)
     * @param reason           触发原因 (写入 task.attributes_json.trigger 供审计)
     */
    TaskVO submitCheck(List<String> accountIds, List<String> labelIds, HostStatus hostStatusFilter, TaskTriggerReason reason);

    /** 提交 getExpireTime 任务, 契约同 {@link #submitCheck}. */
    TaskVO submitExpire(List<String> accountIds, List<String> labelIds, HostStatus hostStatusFilter, TaskTriggerReason reason);

    /**
     * 提交 resetExpiry 任务 (重置账号密码过期时间).
     * <p>
     * 契约同 {@link #submitCheck}, 额外行为:
     * <ul>
     *   <li>单个操作时, 若目标账号所属主机无特权账号, 直接抛 400 (不提交 task)</li>
     *   <li>批量操作时, 无特权账号的 item 在 Task 执行时快速失败 (NO_PRIVILEGED_ACCOUNT)</li>
     * </ul>
     */
    TaskVO submitResetExpiry(List<String> accountIds, List<String> labelIds, HostStatus hostStatusFilter, TaskTriggerReason reason);

    /**
     * 提交主机侧改密任务 (changePassword, SPEC_CHANGE_PASSWORD).
     * <p>
     * 与其它三个账号 op 的关键差异:
     * <ul>
     *   <li>目标必须<b>逐账号带密码</b> (统一密码模式由前端铺平), 因此入口是 targets 而不是 accountIds</li>
     *   <li>密码在提交侧就加密进 config, 明文不进入 task 链路 (§1.4)</li>
     *   <li>不做"单目标特权账号预校验" —— 无特权账号由
     *       {@code ChangePasswordTargetResolver} 标记快速失败 (批量语义一致, 免得单台/批量两条口径)</li>
     * </ul>
     *
     * @param targets 目标清单 (账号 + 新密码明文); 空清单 → {@code CHANGE_PASSWORD_TARGET_EMPTY}
     * @param reason  触发原因 (手动固定 {@code MANUAL_HOST_CHANGE_PASSWORD})
     * @throws io.github.alablan.stoneplus.common.exception.BusinessException 密码不满足 {@code PasswordPolicy}
     *         ({@code CHANGE_PASSWORD_POLICY_INVALID}) / 账号不存在 / 账号所属主机已禁用 / 同一账号重复提交
     */
    TaskVO submitChangePassword(List<io.github.alablan.stoneplus.host.dto.account.ChangePasswordTarget> targets,
                                TaskTriggerReason reason);

    /**
     * 改密密码的规整 + 策略校验 <b>唯一收口</b> (SPEC §1.5 P1-8).
     * <p>
     * 三条入口共用同一份规则: 单台提交 / 批量提交 / 导出预览 —— 分别写三遍必然漂移
     * (典型漂移形态: 其中一条忘了 normalize, 于是"平台存的密码"与"主机上生效的密码"
     * 差一个首尾空格, 用户按平台查到的那份永远登不上).
     *
     * @param targets 目标清单
     * @return accountId → <b>规整后</b>的明文密码 (顺序与入参一致)
     * @throws io.github.alablan.stoneplus.common.exception.BusinessException 策略不通过
     *         ({@code CHANGE_PASSWORD_POLICY_INVALID}) 或同一账号重复提交 ({@code VALIDATION_ERROR})
     */
    java.util.Map<String, String> normalizeAndValidatePasswords(
            List<io.github.alablan.stoneplus.host.dto.account.ChangePasswordTarget> targets);

    /**
     * 改密目标预解析 (SPEC §5 {@code /accounts/change-password/resolve}).
     * <p>
     * 纯 DB 查询, 秒回, 不产生任何副作用 (不建连、不改状态), 供向导 Step1 快捷选择与 Step3 预检反复调用:
     * 返回命中账号全集 + 无特权账号子集 (注定快速失败, 提前警示) + 按规模派生的任务超时.
     */
    io.github.alablan.stoneplus.host.dto.account.ChangePasswordResolveResponse resolveChangePasswordTargets(
            io.github.alablan.stoneplus.host.dto.account.ChangePasswordResolveRequest req);

    // ============== 定时调度专用 (targets 已由调度侧宽容解析, 不再走三态入口) ==============

    /**
     * 定时提交 checkSsh 任务 (trigger_type=SCHEDULED).
     *
     * @param targets         调度侧已解析的目标账号 (宽容: SPECIFY 部分已删已过滤; 不做存在性/DISABLED 拦截)
     * @param scheduledTaskId 调度 ID (写入 task.scheduled_task_id 供历史反查)
     * @param operator        触发操作者 (调度创建者, 审计可追溯到人)
     */
    TaskVO submitCheckScheduled(List<HostAccount> targets, String scheduledTaskId, String operator);

    /** 定时提交 getExpireTime 任务, 契约同 {@link #submitCheckScheduled}. */
    TaskVO submitExpireScheduled(List<HostAccount> targets, String scheduledTaskId, String operator);

    /**
     * 定时提交 resetExpiry 任务.
     * <p>
     * 与手动路径差异: <b>跳过单目标特权账号预校验</b> — 对齐批量快速失败语义
     * (无特权账号的 item 在 Task 执行时 NO_PRIVILEGED_ACCOUNT 兜底), 定时任务
     * 重复执行特性下目标账号状态可能随时变化, 预校验会误伤整次触发.
     */
    TaskVO submitResetExpiryScheduled(List<HostAccount> targets, String scheduledTaskId, String operator);
}
