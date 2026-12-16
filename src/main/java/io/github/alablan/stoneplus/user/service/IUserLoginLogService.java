package io.github.alablan.stoneplus.user.service;

import io.github.alablan.stoneplus.common.base.PageResult;
import io.github.alablan.stoneplus.user.dto.vo.LoginLogVO;
import io.github.alablan.stoneplus.user.entity.LoginFailureReason;
import io.github.alablan.stoneplus.user.entity.User;
import io.github.alablan.stoneplus.user.entity.UserLoginLog;
import io.github.alablan.stoneplus.user.entity.UserSession;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;

import java.time.Instant;

/**
 * 登录审计服务接口 (SPEC §2.3 + §4.3).
 *
 * @author Yanglf
 */
public interface IUserLoginLogService {

    /**
     * 写登录成功日志 — {@code success=1, failure_reason=NULL, session_id=新 session.id}.
     * <p>
     * 失败抛 DB 异常时冒到 Service 层, 由调用方决定是否吞 (一般冒到 Controller 兜底).
     */
    void logSuccess(User user, UserSession session, String ip, String device, String browser, String os);

    /**
     * 写登录失败日志 — {@code success=0, failure_reason=...}.
     * <p>
     * 用户名不存在时 {@code userId=null} (但 {@code username} 仍记).
     */
    void logFailure(String username, String userId, LoginFailureReason reason,
                    String ip, String device, String browser, String os);

    /**
     * 分页查询 — 全部过滤可选.
     * <p>
     * dateFrom / dateTo 半开区间过滤 (SPEC §4.3 GET /admin/login-logs), null 表示不限制.
     */
    PageResult<LoginLogVO> page(Page<?> page, String username, Boolean success,
                                String userId, LoginFailureReason failureReason,
                                Instant dateFrom, Instant dateTo);

    /** 用于内部: 实体 → VO 转换 (impl 暴露给 controller 调用更间接) */
    LoginLogVO toVO(UserLoginLog log);
}