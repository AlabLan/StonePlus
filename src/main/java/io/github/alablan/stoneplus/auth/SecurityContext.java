package io.github.alablan.stoneplus.auth;

/**
 * ThreadLocal holder for {@link CurrentUser}.
 * <p>
 * 生命周期: {@link AuthFilter#doFilterInternal} 入口 {@code set}, 出口 {@code clear}
 * (写在 finally 块 — 这是 ThreadLocal 在 Servlet 容器下唯一安全的清理方式;
 * 漏写会让下一个请求的当前线程拿到上一个用户的身份, 最严重的越权来源之一).
 *
 * @author Yanglf
 */
public final class SecurityContext {

    private static final ThreadLocal<CurrentUser> HOLDER = new ThreadLocal<>();

    private SecurityContext() {
    }

    /** 设置当前请求的用户身份. 仅 {@link AuthFilter} 调用. */
    public static void set(CurrentUser user) {
        HOLDER.set(user);
    }

    /** 获取当前请求的用户身份; 未登录返回 {@code null}. */
    public static CurrentUser get() {
        return HOLDER.get();
    }

    /** 清理 ThreadLocal — {@link AuthFilter} finally 块必须调用. */
    public static void clear() {
        HOLDER.remove();
    }
}