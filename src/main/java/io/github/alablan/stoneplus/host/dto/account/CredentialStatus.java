package io.github.alablan.stoneplus.host.dto.account;

/**
 * 改密目标的"凭据状态"筛选 (向导 Step1 快捷 chip + 候选表状态下拉的统一取值).
 * <p>
 * 与 {@code AccountListView} 的"最近校验 / 失败分类"两级筛选是同一条数据
 * ({@code host_account.last_check_result} / {@code last_check_category}), 这里把它收敛成
 * 单值枚举, 让"全部密码错误账号"这种常用快捷选择一次点清.
 * <p>
 * 映射关系:
 * <ul>
 *   <li>{@link #PASSWORD_WRONG} → FAILED + AUTH_FAIL (选这个的典型场景: 密码被改过/记错了)</li>
 *   <li>{@link #PASSWORD_EXPIRED} → FAILED + PASSWORD_EXPIRED (过期账号改密通常与延期一起做)</li>
 *   <li>{@link #UNCHECKED} → last_check_result IS NULL</li>
 *   <li>{@link #OK} → SUCCESS</li>
 * </ul>
 */
public enum CredentialStatus {

    /** 不筛选 */
    ALL,
    /** 最近一次校验失败且分类为密码错误 */
    PASSWORD_WRONG,
    /** 最近一次校验失败且分类为密码过期 */
    PASSWORD_EXPIRED,
    /** 从未校验过 */
    UNCHECKED,
    /** 最近一次校验成功 */
    OK
}
