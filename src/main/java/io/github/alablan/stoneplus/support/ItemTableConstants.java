package io.github.alablan.stoneplus.support;

/**
 * 跨包共享的 item 表列名常量.
 * <p>
 * 用途: op_item / collect_item / check_item 等"每 op 一张子项表"在 Controller 分页查询时
 * 普遍需要排除大字段 ({@code command_log} — JSON 大对象, 列表页只回 ID / 摘要).
 * Lambda 写法 {@code f -> !f.getColumn().equals("command_log")} 的字面量在 4 个 Controller
 * 6 处重复, 易拼写漂移 (e.g. 写成 "commandLog" / "command_log " 多空格), 集中到此处引用.
 *
 * <h2>不覆盖</h2>
 * {@code @TableField("command_log")} 注解 (4 个 entity) 保持字面量: MyBatis-Plus 启动期
 * 反射读该注解, 改引用需要重启 + 验证映射一致性, 收益小风险大. Lambda 排除是动态拼写错的
 * 痛点, 才需要集中.
 *
 * @author Yanglf
 */
public final class ItemTableConstants {

    private ItemTableConstants() {}

    /** 命令日志 JSON 列名 (4 个 op_item 表共用). */
    public static final String COMMAND_LOG = "command_log";
}
