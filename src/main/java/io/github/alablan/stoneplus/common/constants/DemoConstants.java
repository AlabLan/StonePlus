package io.github.alablan.stoneplus.common.constants;

/**
 * DEMO 阶段全局常量.
 * <p>
 * 仅 {@link #DEMO_OPERATOR} (无登录用户场景下的统一操作者标识).
 *
 * @author Yanglf
 */
public final class DemoConstants {

    private DemoConstants() {}

    /** DEMO 阶段统一操作者标识. 填 audit 字段 / OperationContext.operator / task.operator. */
    public static final String DEMO_OPERATOR = "system";
}