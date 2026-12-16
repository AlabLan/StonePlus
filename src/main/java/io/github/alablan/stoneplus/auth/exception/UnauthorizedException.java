package io.github.alablan.stoneplus.auth.exception;

import io.github.alablan.stoneplus.common.exception.BusinessException;
import io.github.alablan.stoneplus.common.response.ResultCode;

/**
 * 401 未登录 (SPEC §3.3).
 * <p>
 * 由 {@link AuthFilter} 解析 token 失败时抛出 — 但实际 AuthFilter 直接写
 * JSON response + status=401 兜底, 不会让异常冒到 Controller 层
 * (避免 GlobalExceptionHandler 处理路径与响应格式的不一致).
 * <p>
 * 本异常保留作为契约表达 — 业务代码 / 测试可以引用.
 *
 * @author Yanglf
 */
public class UnauthorizedException extends BusinessException {

    public UnauthorizedException() {
        super(ResultCode.UNAUTHORIZED);
    }
}