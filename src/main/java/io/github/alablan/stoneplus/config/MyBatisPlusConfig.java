package io.github.alablan.stoneplus.config;

import io.github.alablan.stoneplus.common.handler.UtcInstantTypeHandler;
import com.baomidou.mybatisplus.annotation.DbType;
import com.baomidou.mybatisplus.autoconfigure.ConfigurationCustomizer;
import com.baomidou.mybatisplus.extension.plugins.MybatisPlusInterceptor;
import com.baomidou.mybatisplus.extension.plugins.inner.BlockAttackInnerInterceptor;
import com.baomidou.mybatisplus.extension.plugins.inner.OptimisticLockerInnerInterceptor;
import com.baomidou.mybatisplus.extension.plugins.inner.PaginationInnerInterceptor;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/**
 * MyBatis-Plus 配置.
 * <p>
 * 启用:
 * <ul>
 *     <li>分页插件 (MySQL)</li>
 *     <li>乐观锁插件</li>
 *     <li>防全表更新插件</li>
 * </ul>
 * 审计字段自动填充器由 {@code AuditFillHandler} 上的 {@code @Component} 注册.
 *
 * <h2>自定义 TypeHandler</h2>
 * 通过 {@link ConfigurationCustomizer} 注册 {@link UtcInstantTypeHandler}, 使所有
 * {@link java.time.Instant} 字段在读写 MySQL {@code DATETIME} 列时由 Java 端显式控制 UTC
 * 字符串字面量, 不依赖 DB / JDBC 时区参数.
 *
 * @author Yanglf
 */
@Configuration
public class MyBatisPlusConfig {

    @Bean
    public MybatisPlusInterceptor mybatisPlusInterceptor() {
        MybatisPlusInterceptor interceptor = new MybatisPlusInterceptor();
        interceptor.addInnerInterceptor(new PaginationInnerInterceptor(DbType.MYSQL));
        interceptor.addInnerInterceptor(new OptimisticLockerInnerInterceptor());
        interceptor.addInnerInterceptor(new BlockAttackInnerInterceptor());
        return interceptor;
    }

    /**
     * 注册自定义 TypeHandler 到 MyBatis 全局 TypeHandlerRegistry.
     */
    @Bean
    public ConfigurationCustomizer utcInstantTypeHandlerCustomizer() {
        return configuration -> configuration.getTypeHandlerRegistry()
                .register(new UtcInstantTypeHandler());
    }
}
