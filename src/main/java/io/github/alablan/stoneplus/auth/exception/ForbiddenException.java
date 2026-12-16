package io.github.alablan.stoneplus.auth.exception;

import io.github.alablan.stoneplus.common.exception.BusinessException;
import io.github.alablan.stoneplus.common.response.ResultCode;

import java.util.List;

/**
 * 403 无权访问 (SPEC §3.4 / §3.5).
 * <p>
 * 由权限切面抛出, 由 {@code GlobalExceptionHandler} 翻译为
 * {@code Result.fail(FORBIDDEN, message, data={roles})} — v3 起 data 携带
 * 当前用户的<b>角色码列表</b> (casbin g 行权威), 前端可基于角色集决定跳页 / 弹窗.
 *
 * @author Yanglf
 */
public class ForbiddenException extends BusinessException {

    /** 当前请求用户的角色码列表, 供 GlobalExceptionHandler 写入 403 响应的 data 字段 */
    private final List<String> roles;

    public ForbiddenException(String message, List<String> roles) {
        super(ResultCode.FORBIDDEN, message);
        this.roles = roles == null ? null : List.copyOf(roles);
    }

    public List<String> getRoles() {
        return roles;
    }
}
