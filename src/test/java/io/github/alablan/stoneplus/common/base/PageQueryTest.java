package io.github.alablan.stoneplus.common.base;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * {@link PageQuery} 紧凑构造器归一化行为 (2026-10-27 排序功能配套).
 * <p>
 * 重点: orderBy 是客户端可控字符串, 分页拦截器会把它原样拼进 ORDER BY
 * (PaginationInnerInterceptor → new Column(raw)), 构造器做全局字符归一化 —
 * 只放行 [A-Za-z0-9_.] ≤64 字符, 其余一律置 null 回落默认排序 (不抛异常,
 * 探测请求拿默认数据即可). 语义级白名单 (只认哪些键) 在各 service.
 *
 * @author Yanglf
 */
class PageQueryTest {

    private static PageQuery q(String orderBy) {
        return new PageQuery(1L, 10L, orderBy, null);
    }

    @Test
    void orderBy_safeTokens_kept() {
        assertThat(q("uptime").orderBy()).isEqualTo("uptime");
        assertThat(q("process_start_time").orderBy()).isEqualTo("process_start_time");
        assertThat(q("a.b").orderBy()).isEqualTo("a.b");
        assertThat(q("  uptime  ").orderBy()).isEqualTo("uptime");       // trim
        assertThat(q("x".repeat(64)).orderBy()).hasSize(64);             // 64 恰好放行
        assertThat(q("UPPER_case.9").orderBy()).isEqualTo("UPPER_case.9");
    }

    @Test
    void orderBy_unsafeOrOverlong_nulled() {
        // SQL 注入形状全部拒绝 (置 null, 不抛异常)
        assertThat(q("(select sleep(3))").orderBy()).isNull();
        assertThat(q("if(substr(database(),1,1)='s',sleep(2),0)").orderBy()).isNull();
        assertThat(q("a b").orderBy()).isNull();
        assertThat(q("a;--").orderBy()).isNull();
        assertThat(q("a'b").orderBy()).isNull();
        assertThat(q("a\"b").orderBy()).isNull();
        assertThat(q("").orderBy()).isNull();
        assertThat(q("   ").orderBy()).isNull();
        assertThat(q("x".repeat(65)).orderBy()).isNull();                // 超长拒绝
    }

    @Test
    void orderBy_nullInput_staysNull() {
        assertThat(new PageQuery(1L, 10L, null, null).orderBy()).isNull();
    }

    @Test
    void existingDefaults_unchanged() {
        // 既有兜底行为回归 (归一化逻辑不应影响它们)
        PageQuery q = new PageQuery(null, null, null, null);
        assertThat(q.current()).isEqualTo(1L);
        assertThat(q.size()).isEqualTo(10L);
        assertThat(q.asc()).isFalse();                                    // asc 缺省 = false
        assertThat(q.orderBy()).isNull();

        assertThat(new PageQuery(0L, 600L, null, null).size()).isEqualTo(500L);  // size 上限

        // toMybatisPage: orderBy=null → 不携带 OrderItem (wrapper 默认序生效)
        assertThat(new PageQuery(1L, 10L, null, null).toMybatisPage().orders()).isEmpty();
        // 合法 orderBy → 转 OrderItem (方向按 asc)
        assertThat(new PageQuery(1L, 10L, "uptime", true).toMybatisPage().orders())
                .singleElement()
                .satisfies(o -> {
                    assertThat(o.getColumn()).isEqualTo("uptime");
                    assertThat(o.isAsc()).isTrue();
                });
    }
}
