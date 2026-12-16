package io.github.alablan.stoneplus.config;

import jakarta.servlet.http.HttpServletRequest;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Profile;
import org.springframework.stereotype.Controller;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.servlet.config.annotation.CorsRegistry;
import org.springframework.web.servlet.config.annotation.WebMvcConfigurer;

/**
 * Web 层配置:
 * <ul>
 *   <li>SPA fallback — 访问 {@code /app/**} 一律 forward 到 {@code index.html},
 *       让前端 Vue Router (history 模式) 接管客户端路由. 加 {@code /app/} 前缀是
 *       为了和后端 {@code @RequestMapping("/host")} {@code /accounts} 等冲突路径隔开
 *       (例如前端 /app/host/list 与后端 /host/list 共存)</li>
 *   <li>根路径 {@code /} 302 重定向到 {@code /app/} — 用户习惯输入根 URL,
 *       直接暴露根会让 AuthFilter 拦截 (白名单仅 /auth/** /app/** /actuator/health),
 *       302 是 prod 模式下让输根也能进 SPA 的最简方案 (dev 模式 base 是 /, 无此问题)</li>
 *   <li>CORS — 仅 {@code dev} profile 启用, 给 vite dev server (5173) 调用后端 (8080) 用;
 *       生产单 jar / nginx 同源部署无需 CORS</li>
 * </ul>
 *
 * @author Yanglf
 */
@Configuration
public class WebMvcConfig {

    /**
     * SPA fallback controller — 接管根路径重定向 + {@code /app/**} forward.
     * <p>非 /app 路径按 Spring 默认处理 (静态资源 / controller / 404).
     */
    @Controller
    static class SpaFallbackController {

        /**
         * 根路径重定向 — 让输 {@code http://host/} 也能进 SPA (否则 AuthFilter 拦截).
         */
        @GetMapping("/")
        public String rootRedirect() {
            return "redirect:/app/";
        }

        /**
         * SPA fallback — {@code /app/**} 一律 forward 到 {@code index.html}, Vue Router 接管.
         */
        @GetMapping(value = {"/app", "/app/**"})
        public String fallback(HttpServletRequest request) {
            return "forward:/index.html";
        }
    }

    /**
     * CORS 配置 — 仅 dev profile (vite dev server 跨域调用后端).
     * <p>生产部署 (单 jar / nginx 同源) 不需要 CORS.
     */
    @Configuration
    @Profile("dev")
    static class DevCorsConfig implements WebMvcConfigurer {
        @Override
        public void addCorsMappings(CorsRegistry registry) {
            registry.addMapping("/**")
                    .allowedOriginPatterns("*")
                    .allowedMethods("GET", "POST", "PUT", "DELETE", "OPTIONS", "PATCH")
                    .allowedHeaders("*")
                    .allowCredentials(true)
                    .maxAge(3600);
        }
    }
}
