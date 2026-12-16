package io.github.alablan.stoneplus.user.service;

import io.github.alablan.stoneplus.common.base.PageResult;
import io.github.alablan.stoneplus.user.dto.vo.SessionVO;
import io.github.alablan.stoneplus.user.entity.LogoutReason;
import io.github.alablan.stoneplus.user.entity.User;
import io.github.alablan.stoneplus.user.entity.UserSession;

import java.time.Instant;
import java.util.Optional;

/**
 * 用户会话服务接口 (SPEC §2.2 + §4.2 + §4.3).
 *
 * @author Yanglf
 */
public interface IUserSessionService {

    /**
     * AuthFilter 主入口 — 按 token 查未登出 session, 同时 LEFT JOIN 拿 user.username / user.status.
     * <p>
     * 返回 {@link ActiveSessionView} 而非裸 UserSession; v3 起不再 JOIN user.role
     * (列随 V29 退役), AuthFilter 只需 status 决定放行, 角色集由 permission 包现查 g 行.
     */
    Optional<ActiveSessionView> findActiveByToken(String token);

    /**
     * 创建新 session — 登录成功后调用. {@code logoutAt = null}.
     */
    UserSession create(User user, String token, String ip, String device, String browser, String os);

    /**
     * 当前用户登出 — 按 sessionId 写 {@code logout_at} + {@code logout_reason=USER_LOGOUT}.
     * <p>
     * 幂等: 重复登出对已 logout 的 session 不报错.
     */
    void logoutCurrent(String sessionId);

    /**
     * 踢某用户所有未登出的 session — 改密 / 改 profile 时调用.
     *
     * @return 受影响行数
     */
    int kickAllByUserId(String userId, LogoutReason reason);

    /**
     * 管理员强制下线单 session — 幂等.
     *
     * @return 受影响行数
     */
    int forceLogout(String sessionId);

    /**
     * 管理员批量踢出: 所有 login_at 早于 cutoff 的在线 session 一次性下线.
     *
     * @param cutoff 截止时间点 (login_at &lt; cutoff 的会话被踢)
     * @param reason 登出原因 (写 logout_reason)
     * @return 被踢出的 session 数
     */
    int kickBefore(Instant cutoff, LogoutReason reason);

    /**
     * 在线会话列表 — {@code logout_at IS NULL}, 关联 user 拿 username
     * (role 列已退役; roles 由 Controller 层经 permission 绑定服务回填).
     *
     * @param userId 可选过滤; null = 全部
     */
    PageResult<SessionVO> listActive(com.baomidou.mybatisplus.extension.plugins.pagination.Page<?> page, String userId);

    /**
     * AuthFilter 用 — 带用户信息的 session 视图 (含 user.username / status).
     */
    record ActiveSessionView(
            UserSession session,
            String username,
            String status
    ) {
    }
}