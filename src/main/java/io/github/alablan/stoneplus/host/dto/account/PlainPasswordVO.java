package io.github.alablan.stoneplus.host.dto.account;

/**
 * 账号明文密码 VO.
 * <p>
 * 用于查询类接口出参:
 * <ul>
 *     <li>{@code GET /accounts/{id}/plain-password} — 按账号 id 查询单个账号的明文密码</li>
 *     <li>{@code GET /accounts/plain-password?ip=X&username=Y} — 按 ip (+ 可选 username) 查询;
 *         username 缺省时返回该 IP 下所有账号的明文密码列表</li>
 * </ul>
 * <p>
 * <strong>高敏字段</strong>: password 为明文, 仅供运维排障 / SSH 接管场景使用.
 * 接口已加 {@code @RequiresPermission("account:password:view")} 收紧 (种子挂 POWER_USER), 操作日志将被记录.
 *
 * @author Yanglf
 */
public record PlainPasswordVO(
        String id,
        String username,
        String password
) {}
