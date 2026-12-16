package io.github.alablan.stoneplus.user.service.impl;

import io.github.alablan.stoneplus.common.base.PageResult;
import io.github.alablan.stoneplus.user.dto.vo.LoginLogVO;
import io.github.alablan.stoneplus.user.entity.LoginFailureReason;
import io.github.alablan.stoneplus.user.entity.User;
import io.github.alablan.stoneplus.user.entity.UserLoginLog;
import io.github.alablan.stoneplus.user.entity.UserSession;
import io.github.alablan.stoneplus.user.mapper.UserLoginLogMapper;
import io.github.alablan.stoneplus.user.service.IUserLoginLogService;
import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.baomidou.mybatisplus.extension.service.impl.ServiceImpl;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;

/**
 * 登录审计服务实现 (SPEC §2.3 + §4.3).
 * <p>
 * 写日志不加事务 — 调用方决定是否在事务内.
 *
 * @author Yanglf
 */
@Slf4j
@Service
public class UserLoginLogServiceImpl
        extends ServiceImpl<UserLoginLogMapper, UserLoginLog>
        implements IUserLoginLogService {

    @Override
    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public void logSuccess(User user, UserSession session,
                           String ip, String device, String browser, String os) {
        UserLoginLog log = new UserLoginLog();
        log.setUserId(user.getId());
        log.setUsername(user.getUsername());
        log.setSuccess(Boolean.TRUE);
        log.setIp(ip);
        log.setDevice(device);
        log.setBrowser(browser);
        log.setOs(os);
        log.setSessionId(session != null ? session.getId() : null);
        log.setLoginAt(Instant.now());
        save(log);
    }

    @Override
    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public void logFailure(String username, String userId, LoginFailureReason reason,
                           String ip, String device, String browser, String os) {
        UserLoginLog log = new UserLoginLog();
        log.setUserId(userId);
        log.setUsername(username);
        log.setSuccess(Boolean.FALSE);
        log.setFailureReason(reason);
        log.setIp(ip);
        log.setDevice(device);
        log.setBrowser(browser);
        log.setOs(os);
        // sessionId 留 null — 失败登录没有 session
        log.setLoginAt(Instant.now());
        save(log);
    }

    @Override
    public PageResult<LoginLogVO> page(Page<?> page, String username, Boolean success,
                                       String userId, LoginFailureReason failureReason,
                                       Instant dateFrom, Instant dateTo) {
        LambdaQueryWrapper<UserLoginLog> wrapper = new LambdaQueryWrapper<>();
        if (username != null && !username.isBlank()) wrapper.eq(UserLoginLog::getUsername, username);
        if (userId != null && !userId.isBlank()) wrapper.eq(UserLoginLog::getUserId, userId);
        if (success != null) wrapper.eq(UserLoginLog::getSuccess, success);
        if (failureReason != null) wrapper.eq(UserLoginLog::getFailureReason, failureReason);
        // SPEC §4.3 GET /admin/login-logs: dateFrom / dateTo 半开区间过滤
        if (dateFrom != null && dateTo != null) {
            wrapper.between(UserLoginLog::getLoginAt, dateFrom, dateTo);
        } else if (dateFrom != null) {
            wrapper.ge(UserLoginLog::getLoginAt, dateFrom);
        } else if (dateTo != null) {
            wrapper.le(UserLoginLog::getLoginAt, dateTo);
        }
        wrapper.orderByDesc(UserLoginLog::getLoginAt);

        @SuppressWarnings("unchecked")
        Page<UserLoginLog> typedPage = (Page<UserLoginLog>) page;
        Page<UserLoginLog> result = baseMapper.selectPage(typedPage, wrapper);
        return new PageResult<>(
                result.getTotal(), result.getCurrent(), result.getSize(), result.getPages(),
                result.getRecords().stream().map(this::toVO).toList()
        );
    }

    @Override
    public LoginLogVO toVO(UserLoginLog log) {
        return new LoginLogVO(
                log.getId(),
                log.getUserId(),
                log.getUsername(),
                log.getSuccess(),
                log.getFailureReason(),
                log.getIp(),
                log.getDevice(),
                log.getBrowser(),
                log.getOs(),
                log.getLoginAt()
        );
    }
}