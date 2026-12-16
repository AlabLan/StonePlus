package io.github.alablan.stoneplus.host.dto.account;

import java.util.List;

/**
 * 账号明文密码列表 VO (按 ip 查询包装).
 * <p>
 * 用于 {@code GET /accounts/plain-password?ip=X[&username=Y]} 接口出参.
 * <p>
 * <strong>统一数组响应</strong>: 无论是否传 {@code username}, data 始终为 {@link PlainPasswordListVO};
 * 传了 username 返回单元素数组, 不传返回该 IP 下全部账号.
 * <p>
 * <strong>区分"无数据"业务语义</strong>: 通过 {@link MatchStatus} 区分三种状态, 前端按 {@code status}
 * 展示不同提示文字, 不用走错误码分支. {@code accounts} 永远为 list (空时 = {@code []}).
 * <p>
 * 注: 密文损坏仍走 {@code PASSWORD_DECRYPT_FAILED} 业务异常 (系统级错误, 不归 {@code status}).
 *
 * @author Yanglf
 */
public record PlainPasswordListVO(
        /** 查询条件: 主机 IP (回显) */
        String ip,
        /** 查询条件: SSH 用户名 (回显; null = 未传) */
        String requestedUsername,
        /** 匹配状态: OK / USERNAME_NOT_FOUND / IP_HAS_NO_ACCOUNTS */
        MatchStatus status,
        /** 账号数量 (空集合时 = 0) */
        int count,
        /** 账号明文密码列表 (高敏, 仅供运维排障 / SSH 接管场景使用; 密文损坏时 password=null) */
        List<PlainPasswordVO> accounts
) {}
