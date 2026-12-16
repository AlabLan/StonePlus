package io.github.alablan.stoneplus.terminal;

import io.github.alablan.stoneplus.auth.AuthFilter;
import io.github.alablan.stoneplus.config.StonePlusProperties;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.HttpStatus;
import org.springframework.http.server.ServerHttpRequest;
import org.springframework.http.server.ServerHttpResponse;
import org.springframework.web.socket.WebSocketHandler;
import org.springframework.web.socket.config.annotation.EnableWebSocket;
import org.springframework.web.socket.config.annotation.WebSocketConfigurer;
import org.springframework.web.socket.config.annotation.WebSocketHandlerRegistry;
import org.springframework.web.socket.server.HandshakeInterceptor;
import org.springframework.web.socket.server.standard.ServletServerContainerFactoryBean;

import java.net.URI;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * WebShell WebSocket 端点配置.
 * <p>
 * 注册 {@code /ws/terminal} 端点: 握手先过 {@link AuthHandshakeInterceptor}
 * (认证 + 授权), 连接建立后由 {@link TerminalWebSocketHandler} 承接消息.
 *
 * <h2>Origin 策略 — 自定义守卫, 不用 Spring 默认同源校验</h2>
 * <p>
 * <b>为什么不能依赖 Spring 默认同源校验</b>: {@code AbstractHandshakeHandler}
 * 的 {@code isSameOrigin} 对<b>缺失 Origin 头</b>的请求 (curl / wscat / 服务器直连)
 * 直接放行 — 字面语义 "无 Origin 无从比对", 但对无 Origin 的伪造握手是裸奔.
 * <p>
 * 浏览器对 <b>WebSocket 握手总是携带 Origin 头 (RFC 6454, 同源也带)</b>, 因此
 * 守卫按三态判定:
 * <ul>
 *     <li><b>白名单为空</b> (生产同源部署, 前端打进 jar 的 static) → 同源校验:
 *         Origin 与请求 Host 的 scheme/host/port 一致才放行. 同源部署<b>零配置</b>;
 *         null Origin (curl/wscat) 与跨源一律 403. <b>注意</b>: 若经反向代理 /
 *         CDN / 独立前端域部署, Tomcat 看到的 Host 是内网地址, 同源比对会误拒 —
 *         此时必须显式配置白名单.</li>
 *     <li><b>白名单非空</b> (dev 5173 / 反代 / CDN 场景) → 只认白名单.
 *         元素必须是完整的 {@code scheme://host:port}, hostname 大小写不敏感.</li>
 *     <li><b>null Origin</b> 在任何模式下都 403 — 这是相对 Spring 默认行为
 *         (null 放行) 的关键修复.</li>
 * </ul>
 *
 * <h2>背压参数 (全局容器级)</h2>
 * <p>
 * {@code sendTimeLimit} / {@code sendBufferSizeLimit} 是 Tomcat WS 容器参数:
 * 当出站 (SSH → 浏览器) 的发送缓冲堆积超限且单次发送超时时, 容器抛
 * {@code SessionLimitExceededException} → Handler 捕获后按
 * {@code BACKPRESSURE} 关闭会话. 没有这道闸, {@code cat} 一个大文件就能把堆打爆.
 *
 * @author Yanglf
 */
@Slf4j
@Configuration
@EnableWebSocket
@RequiredArgsConstructor
@ConditionalOnProperty(name = "stone-plus.terminal.enabled", havingValue = "true", matchIfMissing = false)
public class TerminalWebSocketConfig implements WebSocketConfigurer {

    /**
     * WS 端点路径 — 单源在 {@code auth.AuthFilter.WS_TERMINAL_PATH}
     * (auth 是底层包, 由 terminal 引用; 该常量同时是 query token 白名单,
     * 定义在认证侧语义自洽).
     */
    public static final String ENDPOINT = AuthFilter.WS_TERMINAL_PATH;

    private final TerminalWebSocketHandler terminalHandler;
    private final AuthHandshakeInterceptor authHandshakeInterceptor;
    private final StonePlusProperties properties;

    @Override
    public void registerWebSocketHandlers(WebSocketHandlerRegistry registry) {
        // setAllowedOrigins 是修复关键: Spring 的 AbstractWebSocketHandlerRegistration.getInterceptors()
        // 会无条件在 interceptors 链尾部追加一个 OriginHandshakeInterceptor. 如果我们
        // 不调 setAllowedOrigins, 这个内部 interceptor 的 CorsConfiguration 是个空实例 —
        // checkOrigin 一律返回 null, 走到 isSameOrigin 失败(端口/域名匹配不上)后直接拒.
        // 把 properties 里的白名单透传给它, 它的 corsConfiguration 才会带值.
        // 注: originGuard 在它之前跑 (我们 addInterceptors 先于 Spring 的自动追加),
        // 因此 originGuard 的"null Origin 必拒"等自定义语义仍然先于 Spring 执行.
        String[] allowedOrigins = properties.getTerminal().getAllowedOrigins()
                .toArray(new String[0]);
        registry.addHandler(terminalHandler, ENDPOINT)
                .addInterceptors(originGuard(), authHandshakeInterceptor)
                .setAllowedOrigins(allowedOrigins);
    }

    /**
     * Origin 守卫 — 见类注释"Origin 策略"的三态语义.
     * <p>
     * Spring 会另外注册一个 {@code OriginHandshakeInterceptor} (基于配置的 allowedOrigins
     * 决定是否放行), 我们这个拦截器先于它跑, 用来补两条 Spring 没覆盖的语义:
     * <ul>
     *     <li>显式拒绝 {@code null} Origin (RFC 6454 要求浏览器必带; null = curl/wscat 伪造
     *         或代理剥头, 一律拒 — Spring 的 isSameOrigin 对 null 是 return true, 会放行,
     *         与我们的安全策略冲突)</li>
     *     <li>用同源判定而非白名单时, scheme 做 http↔ws / https↔wss 等价 (WS 握手协议层
     *         request URI scheme 已被 Tomcat 规范成 ws/wss, 但 Origin 仍是 http/https,
     *         严格比对永远不等, 跟齐 Spring 自己的 {@code WebUtils.isSameOrigin} 行为)</li>
     * </ul>
     */
    private HandshakeInterceptor originGuard() {
        List<String> allowed = properties.getTerminal().getAllowedOrigins();
        // hostname 匹配大小写不敏感 (DNS 语义) — 白名单统一小写归一化,
        // 避免运维写 https://Your-Domain.com 这类大写导致失配
        List<String> origins = (allowed == null)
                ? List.of()
                : allowed.stream().map(o -> o.toLowerCase(Locale.ROOT)).toList();
        if (origins.isEmpty()) {
            log.info("[terminal] allowed-origins 未配置 — 采用同源校验 (同源部署零配置; "
                    + "null Origin 与跨源均拒绝). 若经反向代理/CDN/独立前端域部署, "
                    + "请在 application.yml 显式配置 allowed-origins, 否则握手会被误拒");
        }
        return new HandshakeInterceptor() {
            @Override
            public boolean beforeHandshake(ServerHttpRequest request, ServerHttpResponse response,
                                           WebSocketHandler wsHandler, Map<String, Object> attributes) {
                String origin = request.getHeaders().getOrigin();
                boolean allowedOrigin;
                if (origin == null) {
                    // RFC 6454 要求 WS 握手必带 Origin; null = curl/wscat 伪造, 任何模式都拒
                    allowedOrigin = false;
                } else if (!origins.isEmpty()) {
                    allowedOrigin = origins.contains(origin.toLowerCase(Locale.ROOT));
                } else {
                    // 白名单空 → 同源校验: scheme/host/port 三者一致 (host 大小写不敏感)
                    allowedOrigin = isSameOrigin(origin, request.getURI());
                }
                if (!allowedOrigin) {
                    // 拒绝时打 warn (含双方地址) — 反代误拒 / 跨站探测都能在服务端一眼定位
                    log.warn("[terminal] WS 握手拒绝 (403): origin={} uri={}",
                            origin, request.getURI());
                    response.setStatusCode(HttpStatus.FORBIDDEN);
                    return false;
                }
                return true;
            }

            @Override
            public void afterHandshake(ServerHttpRequest request, ServerHttpResponse response,
                                       WebSocketHandler wsHandler, Exception exception) {
                // 无清理逻辑
            }
        };
    }

    /**
     * 同源判定: Origin 与请求 URI 的 host/port 一致 (host 大小写不敏感).
     * <p>
     * <b>scheme 不严格比对</b>: WS 握手时 request URI 是 {@code ws://...} 或 {@code wss://...},
     * 而浏览器发的 Origin 总是 {@code http://...} / {@code https://...}. 跟齐 Spring
     * 自身 {@code WebUtils.isSameOrigin} 的处理 — 走 default port 映射
     * ({@code http/ws → 80}, {@code https/wss → 443}), 不做字面 scheme 比对.
     */
    private static boolean isSameOrigin(String origin, URI requestUri) {
        try {
            URI o = new URI(origin);
            if (o.getScheme() == null || o.getHost() == null) {
                return false;
            }
            return o.getHost().equalsIgnoreCase(requestUri.getHost())
                    && effectivePort(o) == effectivePort(requestUri);
        } catch (Exception e) {
            return false;
        }
    }

    private static int effectivePort(URI uri) {
        if (uri.getPort() != -1) {
            return uri.getPort();
        }
        // WS 握手的 requestUri 可能是 ws://host (→80) 或 wss://host (→443),
        // 跟 http://host / https://host default 端口对齐 — Spring 自家 isSameOrigin 同款
        String scheme = uri.getScheme();
        if (scheme == null) {
            return -1;
        }
        if (scheme.equalsIgnoreCase("https") || scheme.equalsIgnoreCase("wss")) {
            return 443;
        }
        if (scheme.equalsIgnoreCase("http") || scheme.equalsIgnoreCase("ws")) {
            return 80;
        }
        return -1;
    }

    /**
     * WS 容器级参数 — 只放消息尺寸上限.
     * <p>
     * 出站背压 (发送超时 / 缓冲上限) 不在这里配: 那两个参数属于
     * {@code ConcurrentWebSocketSessionDecorator} (按会话包装, 而非容器全局),
     * 由 {@code TerminalWebSocketHandler} 在连接建立时应用.
     */
    @Bean
    public ServletServerContainerFactoryBean createWebSocketContainer() {
        ServletServerContainerFactoryBean container = new ServletServerContainerFactoryBean();
        // 单条消息上限: 终端输入是很小的字节块, 512KB 绰绰有余 (含粘贴整段脚本)
        container.setMaxBinaryMessageBufferSize(512 * 1024);
        container.setMaxTextMessageBufferSize(64 * 1024);
        return container;
    }
}
