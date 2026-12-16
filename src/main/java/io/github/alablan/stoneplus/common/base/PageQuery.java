package io.github.alablan.stoneplus.common.base;

import com.baomidou.mybatisplus.core.metadata.OrderItem;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;

import java.util.Collections;
import java.util.List;

/**
 * 通用分页查询条件.
 * <p>
 * 配合 {@link PageResult} 使用, 转换 MyBatis-Plus Page 对象.
 *
 * @author Yanglf
 */
public record PageQuery(
        Long current,
        Long size,
        String orderBy,
        Boolean asc
) {

    public PageQuery {
        // current/size 用包装类型, 允许 Spring 绑定 null (不传参时)
        // 紧凑构造器兜底默认值, toMybatisPage() 取值时一定非 null
        if (current == null || current < 1) current = 1L;
        if (size == null || size < 1) size = 10L;
        if (size > 500) size = 500L;
        if (asc == null) asc = Boolean.FALSE;
        // 安全加固 (2026-10-27): orderBy 是客户端可控字符串, 分页拦截器会把它
        // 原样拼进 ORDER BY (PaginationInnerInterceptor.concatOrderBy →
        // new Column(raw)), 语义级白名单只能由各 service 自行把关
        // (如 process page 仅认 "uptime"), 这里做全局字符归一化兜底:
        // 只放行 [字母数字下划线点] ≤64 字符, 其余 (空格/括号/引号等 SQL 元字符)
        // 一律置 null → 各接口回落默认排序. 归一而非报错: 该参数当前仅
        // process page 消费, 探测请求拿到默认数据即可, 不需要 400 信号面.
        if (orderBy != null) {
            String trimmed = orderBy.trim();
            orderBy = trimmed.matches("[A-Za-z0-9_.]{1,64}") ? trimmed : null;
        }
    }

    public static PageQuery of(long current, long size) {
        return new PageQuery(current, size, null, false);
    }

    public static PageQuery defaultPage() {
        return new PageQuery(1L, 10L, null, false);
    }

    /**
     * 转换为 MyBatis-Plus 分页对象.
     */
    public <T> Page<T> toMybatisPage() {
        Page<T> page = new Page<>(current, size);
        if (orderBy != null && !orderBy.isBlank()) {
            List<OrderItem> orders = asc
                    ? Collections.singletonList(OrderItem.asc(orderBy))
                    : Collections.singletonList(OrderItem.desc(orderBy));
            page.setOrders(orders);
        }
        return page;
    }
}
