package io.github.alablan.stoneplus.user.service.impl;

import io.github.alablan.stoneplus.common.base.PageResult;
import io.github.alablan.stoneplus.user.dto.vo.SessionVO;
import io.github.alablan.stoneplus.user.entity.LogoutReason;
import io.github.alablan.stoneplus.user.entity.User;
import io.github.alablan.stoneplus.user.entity.UserSession;
import io.github.alablan.stoneplus.user.mapper.UserMapper;
import io.github.alablan.stoneplus.user.mapper.UserSessionMapper;
import io.github.alablan.stoneplus.user.service.IUserSessionService;
import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.baomidou.mybatisplus.extension.service.impl.ServiceImpl;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.function.Function;
import java.util.stream.Collectors;

/**
 * 用户会话服务实现 (SPEC §2.2 + §4.2 + §4.3).
 * <p>
 * 不缓存明文 / 不依赖 UserService — AuthFilter / Controller / Service 平行调用.
 *
 * @author Yanglf
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class UserSessionServiceImpl
        extends ServiceImpl<UserSessionMapper, UserSession>
        implements IUserSessionService {

    private final UserMapper userMapper;

    @Override
    public Optional<ActiveSessionView> findActiveByToken(String token) {
        UserSessionMapper.SessionWithUser row = baseMapper.selectByTokenWithUser(token);
        if (row == null) return Optional.empty();

        UserSession session = new UserSession();
        session.setId(row.id());
        session.setUserId(row.userId());
        session.setToken(row.token());
        session.setIp(row.ip());
        session.setDevice(row.device());
        session.setBrowser(row.browser());
        session.setOs(row.os());
        session.setLoginAt(row.loginAt());
        session.setLogoutAt(row.logoutAt());
        session.setLogoutReason(row.logoutReason() != null
                ? LogoutReason.valueOf(row.logoutReason())
                : null);
        session.setCreateTime(row.createTime());
        return Optional.of(new ActiveSessionView(session, row.username(), row.status()));
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public UserSession create(User user, String token, String ip, String device, String browser, String os) {
        UserSession session = new UserSession();
        session.setUserId(user.getId());
        session.setToken(token);
        session.setIp(ip);
        session.setDevice(device);
        session.setBrowser(browser);
        session.setOs(os);
        session.setLoginAt(Instant.now());
        // logoutAt / logoutReason 留 null = 在线
        save(session);
        return session;
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public void logoutCurrent(String sessionId) {
        int affected = baseMapper.forceLogout(sessionId, Instant.now(), LogoutReason.USER_LOGOUT.name());
        log.info("[session] logout: id={} affected={}", sessionId, affected);
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public int kickAllByUserId(String userId, LogoutReason reason) {
        int affected = baseMapper.kickAllByUserId(userId, Instant.now(), reason.name());
        if (affected > 0) {
            log.info("[session] kick all by userId: userId={} reason={} affected={}", userId, reason, affected);
        }
        return affected;
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public int forceLogout(String sessionId) {
        int affected = baseMapper.forceLogout(sessionId, Instant.now(), LogoutReason.ADMIN_FORCE.name());
        log.info("[session] admin force logout: id={} affected={}", sessionId, affected);
        return affected;
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public int kickBefore(Instant cutoff, LogoutReason reason) {
        int affected = baseMapper.kickBefore(cutoff, Instant.now(), reason.name());
        log.info("[session] batch kick before: cutoff={} reason={} affected={}", cutoff, reason, affected);
        return affected;
    }

    /**
     * 在线会话列表 — 关联 user 表拿 username (roles 由 Controller 经绑定服务回填).
     * <p>
     * 走 MyBatis-Plus Page + 二次 in 查询, 避免自定义 XML JOIN. 在线会话通常 < 1000,
     * 二次 in 查询一次往返, 可接受.
     */
    @Override
    public PageResult<SessionVO> listActive(Page<?> page, String userId) {
        LambdaQueryWrapper<UserSession> wrapper = new LambdaQueryWrapper<>();
        wrapper.isNull(UserSession::getLogoutAt);
        if (userId != null && !userId.isBlank()) {
            wrapper.eq(UserSession::getUserId, userId);
        }
        wrapper.orderByDesc(UserSession::getLoginAt);

        @SuppressWarnings("unchecked")
        Page<UserSession> typedPage = (Page<UserSession>) page;
        Page<UserSession> result = baseMapper.selectPage(typedPage, wrapper);
        List<UserSession> sessions = result.getRecords();
        if (sessions.isEmpty()) {
            return new PageResult<>(result.getTotal(), result.getCurrent(), result.getSize(), result.getPages(), Collections.emptyList());
        }

        // 批量查 user 拿 username
        Set<String> userIds = sessions.stream().map(UserSession::getUserId).collect(Collectors.toSet());
        List<User> users = userMapper.selectBatchIds(userIds);
        Map<String, User> userMap = users.stream()
                .collect(Collectors.toMap(User::getId, Function.identity()));

        List<SessionVO> vos = sessions.stream()
                .map(s -> toVO(s, userMap.get(s.getUserId())))
                .collect(Collectors.toList());
        return new PageResult<>(result.getTotal(), result.getCurrent(), result.getSize(), result.getPages(), vos);
    }

    private SessionVO toVO(UserSession s, User u) {
        String masked = s.getToken() != null && s.getToken().length() >= 8
                ? s.getToken().substring(0, 8)
                : s.getToken();
        return new SessionVO(
                s.getId(),
                masked,
                s.getUserId(),
                u != null ? u.getUsername() : null,
                // roles 不在这里拼装 (user 包不反查 permission 层 g 行),
                // AdminUserController.listSessions 经绑定服务批量回填
                null,
                s.getIp(),
                s.getDevice(),
                s.getBrowser(),
                s.getOs(),
                s.getLoginAt(),
                s.getLogoutAt(),
                s.getLogoutReason()
        );
    }
}