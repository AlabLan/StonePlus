package io.github.alablan.stoneplus.user.service.impl;

import io.github.alablan.stoneplus.common.base.PageResult;
import io.github.alablan.stoneplus.common.exception.BusinessException;
import io.github.alablan.stoneplus.common.response.ResultCode;
import io.github.alablan.stoneplus.user.dto.admin.PageQueryOfUser;
import io.github.alablan.stoneplus.user.dto.admin.UpdateUserRequest;
import io.github.alablan.stoneplus.user.dto.auth.ChangePasswordRequest;
import io.github.alablan.stoneplus.user.dto.auth.LoginRequest;
import io.github.alablan.stoneplus.user.dto.auth.RegisterRequest;
import io.github.alablan.stoneplus.user.dto.auth.UpdateProfileRequest;
import io.github.alablan.stoneplus.user.dto.vo.UserVO;
import io.github.alablan.stoneplus.user.entity.LoginFailureReason;
import io.github.alablan.stoneplus.user.entity.LogoutReason;
import io.github.alablan.stoneplus.user.entity.User;
import io.github.alablan.stoneplus.user.entity.UserSession;
import io.github.alablan.stoneplus.user.entity.UserStatus;
import io.github.alablan.stoneplus.user.event.UserRoleAssignedEvent;
import io.github.alablan.stoneplus.user.mapper.UserMapper;
import io.github.alablan.stoneplus.user.service.IUserLoginLogService;
import io.github.alablan.stoneplus.user.service.IUserService;
import io.github.alablan.stoneplus.user.service.IUserSessionService;
import io.github.alablan.stoneplus.user.service.UserBootstrap;
import io.github.alablan.stoneplus.auth.PasswordEncoder;
import io.github.alablan.stoneplus.auth.TokenGenerator;
import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.extension.service.impl.ServiceImpl;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.util.List;

/**
 * 用户服务实现 (SPEC §4 + §5).
 * <p>
 * 设计要点:
 * <ul>
 *     <li>register / changePassword / approve / update 等写路径 @Transactional;
 *         login 整体包事务, 但 {@code loginLogService} 内部 try-catch 避免审计日志写失败阻塞主流程</li>
 *     <li>登录失败统一返回 UNAUTHORIZED + message="用户名或密码错误" (防枚举);
 *         底层 {@code loginLogService.logFailure} 区分 USER_NOT_FOUND / PASSWORD_INCORRECT / USER_LOCKED</li>
 *     <li>改密 / 改 profile / admin 重置密码后调 {@link IUserSessionService#kickAllByUserId} 踢该用户所有 session</li>
 *     <li>自杀类操作 (LOCKED 自己) 在 Service 层抛业务异常, 不走 403</li>
 * </ul>
 *
 * @author Yanglf
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class UserServiceImpl extends ServiceImpl<UserMapper, User> implements IUserService {

    private final IUserSessionService sessionService;
    private final IUserLoginLogService loginLogService;
    private final PasswordEncoder passwordEncoder;
    private final TokenGenerator tokenGenerator;
    // 用户域事件出口 (审批授角色) — permission 包监听后同步 casbin g 行,
    // 保持 user 包零反向依赖 permission 包 (SPEC_PERMISSION_SYSTEM §4 依赖方向)
    private final ApplicationEventPublisher eventPublisher;

    // ============== 注册 ==============

    @Override
    @Transactional(rollbackFor = Exception.class)
    public User register(RegisterRequest req) {
        String username = req.username();
        String email = req.email().toLowerCase();   // email 一律 lowercase
        String phone = req.phone();

        // 唯一性校验 — service 层抛 USER_*_DUPLICATE; DB 唯一键兜底
        if (baseMapper.selectByUsername(username) != null) {
            throw new BusinessException(ResultCode.USER_USERNAME_DUPLICATE);
        }
        if (baseMapper.selectByEmail(email) != null) {
            throw new BusinessException(ResultCode.USER_EMAIL_DUPLICATE);
        }
        if (baseMapper.selectByPhone(phone) != null) {
            throw new BusinessException(ResultCode.USER_PHONE_DUPLICATE);
        }

        User user = new User();
        user.setUsername(username);
        user.setPasswordHash(passwordEncoder.encode(req.password()));
        user.setEmail(email);
        user.setPhone(phone);
        // v3: 注册不再绑定任何角色 (GUEST 已退役) — PENDING_APPROVAL 用户天然零权限,
        // 角色绑定完全由审批动作 (approve) 显式授予
        user.setStatus(UserStatus.PENDING_APPROVAL);
        save(user);
        log.info("[user] register: username={} id={}", username, user.getId());
        return user;
    }

    // ============== 登录 ==============

    @Override
    @Transactional(rollbackFor = Exception.class)
    public LoginResult login(LoginRequest req, String ip, String device, String browser, String os) {
        String username = req.username();
        User user = baseMapper.selectByUsername(username);

        // 统一失败路径 — 防枚举
        if (user == null) {
            safeLogFailure(() -> loginLogService.logFailure(
                    username, null, LoginFailureReason.USER_NOT_FOUND, ip, device, browser, os));
            throw new BusinessException(ResultCode.UNAUTHORIZED, "用户名或密码错误");
        }
        if (user.getStatus() == UserStatus.LOCKED) {
            safeLogFailure(() -> loginLogService.logFailure(
                    username, user.getId(), LoginFailureReason.USER_LOCKED, ip, device, browser, os));
            throw new BusinessException(ResultCode.UNAUTHORIZED, "用户名或密码错误");
        }
        if (!passwordEncoder.matches(req.password(), user.getPasswordHash())) {
            safeLogFailure(() -> loginLogService.logFailure(
                    username, user.getId(), LoginFailureReason.PASSWORD_INCORRECT, ip, device, browser, os));
            throw new BusinessException(ResultCode.UNAUTHORIZED, "用户名或密码错误");
        }

        // 成功路径
        String token = tokenGenerator.generate();
        UserSession session = sessionService.create(user, token, ip, device, browser, os);
        safeLogSuccess(() -> loginLogService.logSuccess(user, session, ip, device, browser, os));
        updateLastLogin(user.getId(), ip);
        log.info("[user] login: username={} id={} session={}", username, user.getId(), session.getId());
        return new LoginResult(user, session);
    }

    private void updateLastLogin(String userId, String ip) {
        User existing = getOne(new LambdaQueryWrapper<User>().eq(User::getId, userId));
        if (existing == null) return;
        existing.setLastLoginAt(Instant.now());
        existing.setLastLoginIp(ip);
        // 同步 version 让乐观锁生效
        updateById(existing);
    }

    // ============== 已登录通用 ==============

    @Override
    public UserVO getMe(String userId) {
        User user = getByIdInternal(userId);
        return toVO(user);
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public UserVO updateProfile(String userId, UpdateProfileRequest req) {
        User existing = getByIdInternal(userId);
        if (req.email() != null) {
            String newEmail = req.email().toLowerCase();
            if (!newEmail.equals(existing.getEmail()) && baseMapper.selectByEmail(newEmail) != null) {
                throw new BusinessException(ResultCode.USER_EMAIL_DUPLICATE);
            }
            existing.setEmail(newEmail);
        }
        if (req.phone() != null) {
            if (!req.phone().equals(existing.getPhone()) && baseMapper.selectByPhone(req.phone()) != null) {
                throw new BusinessException(ResultCode.USER_PHONE_DUPLICATE);
            }
            existing.setPhone(req.phone());
        }
        updateById(existing);
        // 踢该用户所有 session — 防 token 泄露后邮箱被换
        sessionService.kickAllByUserId(userId, LogoutReason.PROFILE_CHANGED);
        log.info("[user] updateProfile: id={}", userId);
        return toVO(existing);
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public UserVO changePassword(String userId, ChangePasswordRequest req) {
        User existing = getByIdInternal(userId);
        if (!passwordEncoder.matches(req.oldPassword(), existing.getPasswordHash())) {
            throw new BusinessException(ResultCode.USER_OLD_PASSWORD_INCORRECT);
        }
        // v3: admin 判定改 g 行查询 (user.role 列已退役) — 是 .admin-password 兜底口令文件的属主
        boolean wasAdmin = baseMapper.countAdminBindingOf("u:" + userId) > 0;
        existing.setPasswordHash(passwordEncoder.encode(req.newPassword()));
        updateById(existing);
        // 踢该用户所有 session (含当前) — 用户改密后必须重新登录
        sessionService.kickAllByUserId(userId, LogoutReason.PASSWORD_CHANGED);
        // admin 改密成功后联动删 .admin-password (杨总决策 #12)
        if (wasAdmin) {
            UserBootstrap.deletePasswordFile();
        }
        log.info("[user] changePassword: id={} (admin={})", userId, wasAdmin);
        return toVO(existing);
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public UserVO changePasswordAdmin(String userId, String newPassword) {
        User existing = getByIdInternal(userId);
        existing.setPasswordHash(passwordEncoder.encode(newPassword));
        updateById(existing);
        // admin 重置也踢该用户所有 session, 让用户被迫重新登录
        sessionService.kickAllByUserId(userId, LogoutReason.ADMIN_PASSWORD_RESET);
        log.info("[user] admin reset password: id={}", userId);
        return toVO(existing);
    }

    // ============== 管理员 ==============

    @Override
    public PageResult<UserVO> page(PageQueryOfUser query) {
        LambdaQueryWrapper<User> wrapper = buildUserQueryWrapper(query);
        wrapper.orderByDesc(User::getCreateTime);
        return PageResult.of(baseMapper.selectPage(query.toMybatisPage(), wrapper), this::toVO);
    }

    @Override
    public PageResult<UserVO> listPending(PageQueryOfUser query) {
        PageQueryOfUser pendingQuery = new PageQueryOfUser(
                query.current(), query.size(), null, UserStatus.PENDING_APPROVAL, null);
        LambdaQueryWrapper<User> wrapper = buildUserQueryWrapper(pendingQuery);
        wrapper.orderByDesc(User::getCreateTime);
        return PageResult.of(baseMapper.selectPage(pendingQuery.toMybatisPage(), wrapper), this::toVO);
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public UserVO approve(String userId, List<String> roles) {
        // v3: 审批 = 状态推进 + 角色多选授予 (禁含 ADMIN — 超管只由种子/Bootstrap 链路产生)
        List<String> distinct = roles == null ? List.of()
                : roles.stream().filter(java.util.Objects::nonNull).distinct().toList();
        if (distinct.stream().anyMatch("ADMIN"::equals)) {
            throw new BusinessException(ResultCode.USER_CANNOT_APPROVE_TO_ADMIN);
        }
        // 合法性强校验须在审批事务内完成 (g 行由事件监听 AFTER_COMMIT 补, 事前拒绝才一致)
        if (!distinct.isEmpty()
                && baseMapper.countExistingRoleCodes(distinct) != distinct.size()) {
            throw new BusinessException(ResultCode.ROLE_NOT_FOUND);
        }
        User existing = getByIdInternal(userId);
        if (existing.getStatus() != UserStatus.PENDING_APPROVAL) {
            throw new BusinessException(ResultCode.USER_NOT_PENDING);
        }
        existing.setStatus(UserStatus.ACTIVE);
        updateById(existing);
        eventPublisher.publishEvent(new UserRoleAssignedEvent(userId, distinct));
        log.info("[user] approve: id={} roles={}", userId, distinct);
        return toVO(existing);
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public UserVO updateUser(String userId, UpdateUserRequest req, String operatorId) {
        User existing = getByIdInternal(userId);

        if (req.username() != null && !req.username().equals(existing.getUsername())) {
            if (baseMapper.selectByUsername(req.username()) != null) {
                throw new BusinessException(ResultCode.USER_USERNAME_DUPLICATE);
            }
            existing.setUsername(req.username());
        }
        if (req.email() != null) {
            String newEmail = req.email().toLowerCase();
            if (!newEmail.equals(existing.getEmail()) && baseMapper.selectByEmail(newEmail) != null) {
                throw new BusinessException(ResultCode.USER_EMAIL_DUPLICATE);
            }
            existing.setEmail(newEmail);
        }
        if (req.phone() != null && !req.phone().equals(existing.getPhone())) {
            if (baseMapper.selectByPhone(req.phone()) != null) {
                throw new BusinessException(ResultCode.USER_PHONE_DUPLICATE);
            }
            existing.setPhone(req.phone());
        }
        // 状态修改: 自杀类 (LOCKED 自己) 拦截
        if (req.status() != null) {
            if (req.status() == UserStatus.PENDING_APPROVAL) {
                throw new BusinessException(ResultCode.USER_NOT_PENDING);
            }
            if (req.status() == UserStatus.LOCKED && userId.equals(operatorId)) {
                throw new BusinessException(ResultCode.USER_CANNOT_LOCK_SELF);
            }
            existing.setStatus(req.status());
        }
        updateById(existing);

        // password 走 admin 重置路径 (踢该用户所有 session, logout_reason=ADMIN_PASSWORD_RESET)
        if (req.password() != null) {
            existing.setPasswordHash(passwordEncoder.encode(req.password()));
            updateById(existing);
            sessionService.kickAllByUserId(userId, LogoutReason.ADMIN_PASSWORD_RESET);
        }
        log.info("[user] admin update: id={} operator={}", userId, operatorId);
        return toVO(existing);
    }

    @Override
    public UserVO getById(String userId) {
        return toVO(getByIdInternal(userId));
    }

    // ============== 私有工具 ==============

    /** 按 id 查 (不存在抛 USER_NOT_FOUND) — 内部用 */
    private User getByIdInternal(String userId) {
        User user = getOne(new LambdaQueryWrapper<User>().eq(User::getId, userId));
        if (user == null) {
            throw new BusinessException(ResultCode.USER_NOT_FOUND);
        }
        return user;
    }

    /** 公共 LambdaQueryWrapper 构造 — page + listPending 复用 */
    private LambdaQueryWrapper<User> buildUserQueryWrapper(PageQueryOfUser q) {
        LambdaQueryWrapper<User> wrapper = new LambdaQueryWrapper<>();
        if (q.username() != null && !q.username().isBlank()) {
            wrapper.eq(User::getUsername, q.username());
        }
        if (q.status() != null) {
            wrapper.eq(User::getStatus, q.status());
        }
        if (q.keyword() != null && !q.keyword().isBlank()) {
            String kw = q.keyword();
            wrapper.and(w -> w.like(User::getUsername, kw)
                    .or().like(User::getEmail, kw)
                    .or().like(User::getPhone, kw));
        }
        return wrapper;
    }

    /** Entity → VO (脱敏); roles/permissions 均为 null — 由 Controller 层按场景回填 */
    UserVO toVO(User user) {
        return new UserVO(
                user.getId(),
                user.getUsername(),
                user.getEmail(),
                user.getPhone(),
                null,
                user.getStatus(),
                user.getLastLoginAt(),
                user.getLastLoginIp(),
                user.getCreateTime(),
                null
        );
    }

    /**
     * 审计日志写失败时降级 — 不让 audit DB 故障阻塞登录主流程 (SPEC §2.3).
     * <p>
     * 注意: 这里 catch 所有 Throwable 而非 Exception, 是因为 hutool / jsch 之类的 checked
     * 异常已经被包装为 RuntimeException, 但底层 JDBC 故障可能抛 Error, 也应吞掉.
     */
    private void safeLogSuccess(Runnable action) {
        try {
            action.run();
        } catch (Throwable t) {
            log.error("[user-login-log] 写成功日志失败 (降级忽略)", t);
        }
    }

    private void safeLogFailure(Runnable action) {
        try {
            action.run();
        } catch (Throwable t) {
            log.error("[user-login-log] 写失败日志失败 (降级忽略)", t);
        }
    }
}