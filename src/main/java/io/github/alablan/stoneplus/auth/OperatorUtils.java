package io.github.alablan.stoneplus.auth;

import io.github.alablan.stoneplus.common.constants.DemoConstants;

/**
 * 当前操作者工具 — 统一"审计字段 / task.operator / creator"的取值.
 * <p>
 * 有登录用户时返回真实 {@code username}; 无登录上下文 (Quartz 线程 / Task Worker 线程 /
 * 种子数据) 兜底 {@link DemoConstants#DEMO_OPERATOR} ("system").
 *
 * @author Yanglf
 */
public final class OperatorUtils {

    private OperatorUtils() {
    }

    /**
     * 当前请求操作者用户名.
     *
     * @return SecurityContext 中的 username; 无登录上下文返回 {@code "system"}
     */
    public static String currentUsername() {
        CurrentUser user = SecurityContext.get();
        return user != null ? user.username() : DemoConstants.DEMO_OPERATOR;
    }
}
