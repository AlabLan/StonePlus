package io.github.alablan.stoneplus.user.mapper;

import io.github.alablan.stoneplus.user.entity.UserSession;
import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;
import org.apache.ibatis.annotations.Update;

import java.time.Instant;

/**
 * 活跃会话 Mapper.
 * <p>
 * 提供按 token 查询 (AuthFilter O(1) 入口) + 改密/改 profile 时按 userId 批量踢下线 + 管理员强制下线.
 *
 * @author Yanglf
 */
@Mapper
public interface UserSessionMapper extends BaseMapper<UserSession> {

    /** AuthFilter 主入口: 按 token 查未登出 session. v3 起 LEFT JOIN 只取 username/status (user.role 列已退役). */
    @Select("""
            SELECT s.*, u.username AS username, u.status AS status
            FROM user_session s
            LEFT JOIN user u ON u.id = s.user_id
            WHERE s.token = #{token} AND s.logout_at IS NULL
            LIMIT 1
            """)
    SessionWithUser selectByTokenWithUser(@Param("token") String token);

    /**
     * 踢该用户所有未登出的 session (改密 / 改 profile 时调).
     * <p>
     * 返回受影响行数 — 调用方可记录日志.
     */
    @Update("""
            UPDATE user_session
            SET logout_at = #{logoutAt}, logout_reason = #{reason}
            WHERE user_id = #{userId} AND logout_at IS NULL
            """)
    int kickAllByUserId(@Param("userId") String userId,
                        @Param("logoutAt") Instant logoutAt,
                        @Param("reason") String reason);

    /**
     * 管理员强制下线单 session.
     * <p>
     * 幂等: 重复调用对已 logout_at 写入的 session 返回 0 (UPDATE 0 行), 不抛错.
     */
    @Update("""
            UPDATE user_session
            SET logout_at = #{logoutAt}, logout_reason = #{reason}
            WHERE id = #{sessionId} AND logout_at IS NULL
            """)
    int forceLogout(@Param("sessionId") String sessionId,
                    @Param("logoutAt") Instant logoutAt,
                    @Param("reason") String reason);

    /**
     * 管理员批量踢出: 所有 login_at 早于 cutoff 的在线 session 一次性下线.
     * <p>
     * cutoff 由调用方计算 (如 {@code now - 30 天}); 已登出的 session 不受影响.
     * 返回受影响行数 — 调用方记录日志.
     */
    @Update("""
            UPDATE user_session
            SET logout_at = #{logoutAt}, logout_reason = #{reason}
            WHERE logout_at IS NULL AND login_at < #{cutoff}
            """)
    int kickBefore(@Param("cutoff") Instant cutoff,
                   @Param("logoutAt") Instant logoutAt,
                   @Param("reason") String reason);

    /**
     * AuthFilter 用 — 带用户信息的 session 投影 (user.username / user.status).
     * <p>
     * v3: user.role 已从 SELECT 与投影中移除 (列随 V29 退役; 角色集由 permission 包现查 g 行).
     */
    record SessionWithUser(
            String id,
            String userId,
            String token,
            String ip,
            String device,
            String browser,
            String os,
            Instant loginAt,
            Instant logoutAt,
            String logoutReason,
            Instant createTime,
            String username,
            String status
    ) {
    }
}
