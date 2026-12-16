package io.github.alablan.stoneplus.permission.ctx;

import jakarta.servlet.http.HttpServletRequest;
import org.springframework.web.context.request.RequestContextHolder;
import org.springframework.web.context.request.ServletRequestAttributes;

/**
 * 取当前线程的 HTTP 请求 (仿真/反查在服务层装配 env 维度用); 无线程请求返回 null.
 *
 * @author Yanglf
 */
public final class CurrentHttpRequest {

    private CurrentHttpRequest() {
    }

    public static HttpServletRequest get() {
        if (RequestContextHolder.getRequestAttributes() instanceof ServletRequestAttributes attrs) {
            return attrs.getRequest();
        }
        return null;
    }
}
