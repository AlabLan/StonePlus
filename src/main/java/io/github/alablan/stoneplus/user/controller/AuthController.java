package io.github.alablan.stoneplus.user.controller;

import io.github.alablan.stoneplus.auth.ClientInfoExtractor;
import io.github.alablan.stoneplus.auth.CurrentUser;
import io.github.alablan.stoneplus.auth.SecurityContext;
import io.github.alablan.stoneplus.auth.UserAgentParser;
import io.github.alablan.stoneplus.common.response.Result;
import io.github.alablan.stoneplus.permission.annotation.RequiresPermission;
import io.github.alablan.stoneplus.permission.annotation.PermissionChecker;
import io.github.alablan.stoneplus.user.dto.auth.ChangePasswordRequest;
import io.github.alablan.stoneplus.user.dto.auth.LoginRequest;
import io.github.alablan.stoneplus.user.dto.auth.LoginResponse;
import io.github.alablan.stoneplus.user.dto.auth.RegisterRequest;
import io.github.alablan.stoneplus.user.dto.auth.UpdateProfileRequest;
import io.github.alablan.stoneplus.user.dto.vo.UserVO;
import io.github.alablan.stoneplus.user.entity.User;
import io.github.alablan.stoneplus.user.service.IUserService;
import io.github.alablan.stoneplus.user.service.IUserService.LoginResult;
import io.github.alablan.stoneplus.user.service.IUserSessionService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;

import java.util.List;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * 鉴权 Controller (SPEC §4.1 / §4.2).
 * <p>
 * 注册 / 登录 / logout / me / profile / password 共 6 个接口.
 * <ul>
 *     <li>{@code POST /auth/register} 与 {@code POST /auth/login} 由 AuthFilter 白名单放行</li>
 *     <li>{@code POST /auth/logout} 与 {@code GET /auth/me} 任何已登录用户都能调 (含 GUEST)</li>
 *     <li>{@code PUT /auth/profile} 标 {@code @RequiresPermission("auth:profile:edit")} /
 *         {@code PUT /auth/password} 标 {@code @RequiresPermission("auth:password:edit")},
 *         种子挂 USER (GUEST 无), 与历史角色档 {USER,POWER_USER,ADMIN} 行为一致</li>
 * </ul>
 *
 * @author Yanglf
 */
@Tag(name = "鉴权")
@RestController
@RequestMapping("/auth")
@RequiredArgsConstructor
public class AuthController {

    private final IUserService userService;
    private final IUserSessionService sessionService;
    private final ClientInfoExtractor clientInfoExtractor;
    private final UserAgentParser userAgentParser;
    private final PermissionChecker permissionChecker;

    @Operation(summary = "用户注册 (GUEST + PENDING_APPROVAL)")
    @PostMapping("/register")
    public Result<UserVO> register(@RequestBody @Valid RegisterRequest req) {
        User user = userService.register(req);
        return Result.ok(toVO(user));
    }

    @Operation(summary = "用户登录 (返回 token + roles + permissions)")
    @PostMapping("/login")
    public Result<LoginResponse> login(@RequestBody @Valid LoginRequest req, HttpServletRequest httpReq) {
        String ip = clientInfoExtractor.extractIp(httpReq);
        String ua = clientInfoExtractor.extractUserAgent(httpReq);
        UserAgentParser.Parsed parsed = userAgentParser.parse(ua);
        LoginResult result = userService.login(req, ip, parsed.device(), parsed.browser(), parsed.os());
        String userId = result.user().getId();
        return Result.ok(new LoginResponse(
                result.session().getToken(),
                userId,
                result.user().getUsername(),
                // v3: 角色集 = g 行现查 (多角色)
                permissionChecker.currentRoleCodes(userId),
                result.user().getStatus(),
                // D15: 登录即下发权限点全集 (catalog 全量 × 权威通道判定)
                permissionChecker.listGranted(userId)
        ));
    }

    @Operation(summary = "登出 (幂等)")
    @PostMapping("/logout")
    public Result<Void> logout() {
        CurrentUser user = SecurityContext.get();
        if (user != null) {
            sessionService.logoutCurrent(user.sessionId());
        }
        return Result.ok();
    }

    @Operation(summary = "查看自己信息 (任意已登录; 附 roles + permissions)")
    @GetMapping("/me")
    public Result<UserVO> me() {
        CurrentUser user = SecurityContext.get();
        UserVO vo = userService.getMe(user.userId())
                .withRoles(permissionChecker.currentRoleCodes(user.userId()));
        return Result.ok(vo.withPermissions(permissionChecker.listGranted(user.userId())));
    }

    @Operation(summary = "改自己邮箱 / 手机 (踢全部 session)")
    @PutMapping("/profile")
    @RequiresPermission("auth:profile:edit")
    public Result<UserVO> updateProfile(@RequestBody @Valid UpdateProfileRequest req) {
        CurrentUser user = SecurityContext.get();
        return Result.ok(userService.updateProfile(user.userId(), req));
    }

    @Operation(summary = "改自己密码 (踢全部 session, 用户需重新登录)")
    @PutMapping("/password")
    @RequiresPermission("auth:password:edit")
    public Result<UserVO> changePassword(@RequestBody @Valid ChangePasswordRequest req) {
        CurrentUser user = SecurityContext.get();
        return Result.ok(userService.changePassword(user.userId(), req));
    }

    private UserVO toVO(User user) {
        return new UserVO(
                user.getId(),
                user.getUsername(),
                user.getEmail(),
                user.getPhone(),
                List.of(), // 注册响应: PENDING 用户无任何角色绑定 (空集, 非 null)
                user.getStatus(),
                user.getLastLoginAt(),
                user.getLastLoginIp(),
                user.getCreateTime(),
                null
        );
    }
}
