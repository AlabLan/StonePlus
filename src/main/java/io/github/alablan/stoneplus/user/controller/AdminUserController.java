package io.github.alablan.stoneplus.user.controller;

import io.github.alablan.stoneplus.auth.CurrentUser;
import io.github.alablan.stoneplus.permission.annotation.RequiresPermission;
import io.github.alablan.stoneplus.auth.SecurityContext;
import io.github.alablan.stoneplus.common.base.PageResult;
import io.github.alablan.stoneplus.common.exception.BusinessException;
import io.github.alablan.stoneplus.common.response.Result;
import io.github.alablan.stoneplus.common.response.ResultCode;
import io.github.alablan.stoneplus.permission.service.IUserRoleBindingService;
import io.github.alablan.stoneplus.user.dto.admin.ApproveUserRequest;
import io.github.alablan.stoneplus.user.dto.admin.PageQueryOfUser;
import io.github.alablan.stoneplus.user.dto.admin.UpdateUserRequest;
import io.github.alablan.stoneplus.user.dto.vo.LoginLogVO;
import io.github.alablan.stoneplus.user.dto.vo.SessionVO;
import io.github.alablan.stoneplus.user.dto.vo.UserVO;
import io.github.alablan.stoneplus.user.entity.LoginFailureReason;
import io.github.alablan.stoneplus.user.entity.LogoutReason;
import io.github.alablan.stoneplus.user.service.IUserLoginLogService;
import io.github.alablan.stoneplus.user.service.IUserService;
import io.github.alablan.stoneplus.user.service.IUserSessionService;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.boot.convert.DurationStyle;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.time.Duration;
import java.time.Instant;

/**
 * 管理员用户管理 Controller (SPEC §4.3).
 * <p>
 * 类级 {@code @RequiresPermission("admin:user:manage")}; sessions 三端点方法级 {@code admin:session:manage}, login-logs 方法级 {@code admin:log:view} — 三点均挂 ADMIN, GUEST/USER/POWER_USER 一律 403.
 * 自杀类操作 (改自己 role / LOCKED 自己 / KICK 自己) 在 Service 层抛业务异常
 * (不归 403, 归 HTTP 200 + code != 0).
 *
 * @author Yanglf
 */
@Slf4j
@Tag(name = "管理员 - 用户管理")
@RestController
@RequestMapping("/admin")
@RequiredArgsConstructor
@RequiresPermission("admin:user:manage")
public class AdminUserController {

    private final IUserService userService;
    private final IUserSessionService sessionService;
    private final IUserLoginLogService loginLogService;
    /** v3: 用户-角色绑定查询 (roles 回填; roles 权威 = casbin g 行) */
    private final IUserRoleBindingService bindingService;

    // ============== 用户管理 ==============

    @Operation(summary = "分页查用户 (admin)")
    @GetMapping("/users")
    public Result<PageResult<UserVO>> listUsers(PageQueryOfUser query) {
        PageResult<UserVO> page = userService.page(query);
        return Result.ok(page.map(u -> u.withRoles(
                bindingService.rolesOfUsers(page.records().stream().map(UserVO::id).toList())
                        .getOrDefault(u.id(), java.util.List.of()))));
    }

    @Operation(summary = "分页查待审核注册申请 (admin)")
    @GetMapping("/users/pending")
    public Result<PageResult<UserVO>> listPending(PageQueryOfUser query) {
        PageResult<UserVO> page = userService.listPending(query);
        return Result.ok(page.map(u -> u.withRoles(
                bindingService.rolesOfUsers(page.records().stream().map(UserVO::id).toList())
                        .getOrDefault(u.id(), java.util.List.of()))));
    }

    @Operation(summary = "审批注册 (PENDING_APPROVAL → ACTIVE + 授予角色集; 禁含 ADMIN)")
    @PostMapping("/users/{id}/approve")
    public Result<UserVO> approve(@PathVariable String id, @RequestBody @Valid ApproveUserRequest req) {
        UserVO vo = userService.approve(id, req.roles());
        return Result.ok(vo.withRoles(bindingService.getUserRoleCodes(id)));
    }

    @Operation(summary = "管理员修改任意用户 (拒绝注册 / 锁定 / 重置密码)")
    @PutMapping("/users/{id}")
    public Result<UserVO> updateUser(@PathVariable String id, @RequestBody @Valid UpdateUserRequest req) {
        CurrentUser operator = SecurityContext.get();
        UserVO vo = userService.updateUser(id, req, operator.userId());
        return Result.ok(vo.withRoles(bindingService.getUserRoleCodes(id)));
    }

    // v3: PUT /admin/users/{id}/role 已随 user.role 列一同废弃 —
    // 用户-角色分配统一走 /admin/permission/users/{userId}/roles (g 行权威, 多角色).

    // ============== 在线会话 ==============

    @Operation(summary = "在线用户列表 (logout_at IS NULL)")
    @GetMapping("/sessions")
    @RequiresPermission("admin:session:manage")
    public Result<PageResult<SessionVO>> listSessions(
            @RequestParam(required = false) String userId,
            PageQueryOfUser query) {
        Page<?> page = query.toMybatisPage();
        PageResult<SessionVO> result = sessionService.listActive(page, userId);
        var rolesMap = bindingService.rolesOfUsers(
                result.records().stream().map(SessionVO::userId).toList());
        return Result.ok(result.map(s -> s.withRoles(
                rolesMap.getOrDefault(s.userId(), java.util.List.of()))));
    }

    @Operation(summary = "强制下线 (幂等)")
    @DeleteMapping("/sessions/{sessionId}")
    @RequiresPermission("admin:session:manage")
    public Result<Void> forceLogout(@PathVariable String sessionId) {
        CurrentUser operator = SecurityContext.get();
        // 自杀类: KICK 自己
        if (operator.sessionId().equals(sessionId)) {
            throw new BusinessException(ResultCode.USER_CANNOT_KICK_SELF);
        }
        sessionService.forceLogout(sessionId);
        return Result.ok();
    }

    /**
     * 批量踢出 — 所有 login_at 早于 {@code now - olderThan} 的在线会话一次性下线.
     * <p>
     * {@code olderThan} 支持简单后缀格式 (Spring DurationStyle): {@code 30d} / {@code 72h} /
     * {@code 30m} / {@code 45s} / {@code 500ms}, 或 ISO-8601 ({@code PT30M} / {@code P30D}).
     * 必须 &gt; 0. 会一并踢掉 admin 自己的旧会话 (语义: 清理所有超过时长的在线会话).
     *
     * @param olderThan 保留窗口; 会话登录时间早于该窗口即被踢
     * @return 被踢出的会话数
     */
    @Operation(summary = "批量踢出 login_at 早于 (now - olderThan) 的在线会话")
    @PostMapping("/sessions/kick-before")
    @RequiresPermission("admin:session:manage")
    public Result<Integer> kickSessionsBefore(@RequestParam String olderThan) {
        Duration duration;
        try {
            duration = DurationStyle.detectAndParse(olderThan);
        } catch (Exception e) {
            throw new BusinessException(ResultCode.SESSION_KICK_BEFORE_INVALID);
        }
        if (duration == null || duration.isNegative() || duration.isZero()) {
            throw new BusinessException(ResultCode.SESSION_KICK_BEFORE_INVALID);
        }
        Instant cutoff = Instant.now().minus(duration);
        int count = sessionService.kickBefore(cutoff, LogoutReason.ADMIN_BATCH_KICK);
        CurrentUser operator = SecurityContext.get();
        log.info("[admin] {} batch kick older-than={} cutoff={} affected={}",
                operator.username(), duration, cutoff, count);
        return Result.ok(count);
    }

    // ============== 登录审计 ==============

    @Operation(summary = "登录审计 (含失败)")
    @GetMapping("/login-logs")
    @RequiresPermission("admin:log:view")
    public Result<PageResult<LoginLogVO>> listLoginLogs(
            @RequestParam(required = false) String username,
            @RequestParam(required = false) Boolean success,
            @RequestParam(required = false) String userId,
            @RequestParam(required = false) LoginFailureReason failureReason,
            @RequestParam(required = false) java.time.Instant dateFrom,
            @RequestParam(required = false) java.time.Instant dateTo,
            PageQueryOfUser query) {
        Page<?> page = query.toMybatisPage();
        return Result.ok(loginLogService.page(page, username, success, userId, failureReason, dateFrom, dateTo));
    }
}