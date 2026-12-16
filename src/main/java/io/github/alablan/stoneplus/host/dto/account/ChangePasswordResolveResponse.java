package io.github.alablan.stoneplus.host.dto.account;

import java.util.List;

/**
 * 改密目标预解析响应.
 * <p>
 * 三件事一次答完, 让向导不必自己拼:
 * <ol>
 *   <li>{@link #accountIds} — 命中集合的<b>全量</b> ID (不分页), 供「全部密码错误账号 (N)」这类
 *       快捷选择直接勾上; 候选表的展示仍走现有 {@code /accounts} 分页</li>
 *   <li>{@link #noPrivilegedAccountIds} — 所属主机<b>没有</b>任何可用特权账号的账号 ⇒
 *       这批注定 NO_PRIVILEGED_ACCOUNT 快速失败. 向导据此在右栏打琥珀警示, 让用户在执行前
 *       就知道"这些会失败", 而不是跑完任务才看到一堆红</li>
 *   <li>{@link #timeoutSec} — 后端按规模派生的任务死线 (与真实提交同一公式),
 *       供 Step3 展示"预计耗时"; <b>前端不自算</b> —— 并发参数 (sshExecutor core-size) 只有后端知道</li>
 * </ol>
 *
 * @param totalCount              命中账号数
 * @param accountIds              命中账号 ID 全量列表
 * @param noPrivilegedAccountIds  无可用特权账号的账号 ID 列表 (子集)
 * @param timeoutSec              按本次规模派生的任务级超时 (秒)
 * @param passwordPolicy          密码策略说明 (与生成接口同源, 前端预校验文案对齐用)
 * @author Yanglf
 */
public record ChangePasswordResolveResponse(
        int totalCount,
        List<String> accountIds,
        List<String> noPrivilegedAccountIds,
        Integer timeoutSec,
        String passwordPolicy
) {
}
