package io.github.alablan.stoneplus.config;

import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Configuration;

/**
 * 启用业务配置类.
 *
 * @author Yanglf
 */
@Configuration
@EnableConfigurationProperties(StonePlusProperties.class)
public class PropertiesConfig {
}
