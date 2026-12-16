package io.github.alablan.stoneplus.user.service;

import io.github.alablan.stoneplus.common.base.PageResult;
import io.github.alablan.stoneplus.user.dto.admin.PageQueryOfUser;
import io.github.alablan.stoneplus.user.dto.admin.UpdateUserRequest;
import io.github.alablan.stoneplus.user.dto.auth.ChangePasswordRequest;
import io.github.alablan.stoneplus.user.dto.auth.LoginRequest;
import io.github.alablan.stoneplus.user.dto.auth.RegisterRequest;
import io.github.alablan.stoneplus.user.dto.auth.UpdateProfileRequest;
import io.github.alablan.stoneplus.user.dto.vo.UserVO;
import io.github.alablan.stoneplus.user.entity.User;

import java.util.List;

/**
 * 用户服务接口 (SPEC §4 + §5).
 *
 * @author Yanglf
 */
public interface IUserService {

    // ============== 注册 / 登录 ==============

    /**
     * 注册新用户 — 默认 {@code status=PENDING_APPROVAL}, 无角色绑定 (v3: GUEST 退役, 天然零权限).
     * <p>
     * 唯一性校验在 service 层抛 {@code USER_*_DUPLICATE}; DB 唯一键兜底.
     */
    User register(RegisterRequest req);

    /**
     * 登录 — 校验用户名密码 + 写 {@code user_login_log} + 创建 {@code user_session}
     * + 更新 {@code user.last_login_at / last_login_ip}.
     * <p>
     * 用户不存在 / 密码错 / LOCKED 统一抛 {@code UNAUTHORIZED}, message="用户名或密码错误"
     * (防枚举); 失败原因由 {@code user_login_log.failure_reason} 区分.
     *
     * @return {@link LoginResult} 包含 user + 新 session, 由 Controller 拿 token
     */
    LoginResult login(LoginRequest req, String ip, String device, String browser, String os);

    // ============== 已登录通用 ==============

    /** 查自己信息 — GUEST 也能调 */
    UserVO getMe(String userId);

    /** 改自己邮箱 / 手机 — 改成功后踢该用户所有 session */
    UserVO updateProfile(String userId, UpdateProfileRequest req);

    /**
     * 改自己密码 — 校验 oldPassword BCrypt + 新密码强度 +
     * 踢该用户所有 session (含当前).
     * <p>
     * GUEST 不能改 (由 {@code @RequiresPermission("auth:profile:edit")} 在 Controller 层兜底).
     */
    UserVO changePassword(String userId, ChangePasswordRequest req);

    /**
     * 管理员重置别人密码 — 不校验 oldPassword (重置语义) +
     * 踢该用户所有 session ({@code logout_reason=ADMIN_PASSWORD_RESET}).
     * <p>
     * admin 重置别人密码**不**删 {@code logs/.admin-password} 文件.
     */
    UserVO changePasswordAdmin(String userId, String newPassword);

    // ============== 管理员 ==============

    PageResult<UserVO> page(PageQueryOfUser query);

    /** 待审核注册分页 — 按 create_time DESC */
    PageResult<UserVO> listPending(PageQueryOfUser query);

    /** 审批注册 — 状态机 PENDING_APPROVAL → ACTIVE + 授予角色集 (v3 多选, 禁含 ADMIN) */
    UserVO approve(String userId, List<String> roles);

    /**
     * 管理员修改任意用户 — 字段可选, 仅更新非 null 字段; LOCKED 自杀类由 operatorId 校验拦截.
     * <p>
     * password 修改 → admin 重置路径 (调 {@link #changePasswordAdmin}).
     */
    UserVO updateUser(String userId, UpdateUserRequest req, String operatorId);

    /** 按 id 查 (管理 / 内部用) — 不存在抛 {@code USER_NOT_FOUND} */
    UserVO getById(String userId);

    // ============== 内部 DTO ==============

    /**
     * 登录结果 — 同时返回 user + 新 session, Controller 取 session.token 拼 LoginResponse.
     */
    record LoginResult(User user, io.github.alablan.stoneplus.user.entity.UserSession session) {
    }
}