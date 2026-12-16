package io.github.alablan.stoneplus.host.dto.account;

/**
 * 明文密码查询匹配状态 (用于 {@code GET /accounts/plain-password} 区分业务"无数据"语义).
 * <p>
 * 接口 2 (按 ip; 可选 username) 用此枚举区分两种"空结果"业务场景, 前端按 {@code status}
 * 字段展示不同提示文字, 不用走错误码分支.
 *
 * @author Yanglf
 */
public enum MatchStatus {

    /** 找到账号 (count >= 1) */
    OK,

    /**
     * 传了 {@code username} 但账号不存在.
     * <p>
     * 注: 接口 1 (按 id) 找不到账号仍抛 {@code HOST_ACCOUNT_NOT_FOUND} —
     * "精确定位不到"是错误语义, 走异常分支; 这里 "ip+username 范围查询" 无结果是业务"无数据".
     */
    USERNAME_NOT_FOUND,

    /** 没传 {@code username} 但该 IP 下没有任何账号 */
    IP_HAS_NO_ACCOUNTS
}
