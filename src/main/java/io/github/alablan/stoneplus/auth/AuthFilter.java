package io.github.alablan.stoneplus.auth;

import io.github.alablan.stoneplus.common.response.Result;
import io.github.alablan.stoneplus.common.response.ResultCode;
import io.github.alablan.stoneplus.common.util.JsonUtils;
import io.github.alablan.stoneplus.user.entity.UserStatus;
import io.github.alablan.stoneplus.user.service.IUserSessionService;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.Optional;

/**
 * 鉴权 Filter (SPEC §3.3).
 * <p>
 * 流程:
 * <ol>
 *     <li>白名单路径直接放行 (不填 SecurityContext)</li>
 *     <li>解析 token — 常规请求走 {@code Authorization: Bearer <token>};
 *         WebSocket 握手 (浏览器 API 无法自定义 header) 额外允许 query param {@code ?token=},
 *         校验流程与常规请求<b>完全一致</b>, 无 token 或校验失败 → 401 直接写 JSON</li>
 *     <li>查 user_session WHERE token=? AND logout_at IS NULL, 未命中 → 401</li>
 *     <li>命中后查 user: LOCKED → 401; PENDING_APPROVAL/ACTIVE 放行 (v3 起不再降角色, 零绑定=零权限)</li>
 *     <li>填 SecurityContext → Controller</li>
 *     <li>finally 块 clear() ThreadLocal — 防 Tomcat 线程复用泄漏</li>
 * </ol>
 * <p>
 * 401 message 统一为 "未登录或登录已过期", 不区分 "token 失效" / "账号 LOCKED"
 * (防被攻击者用作枚举接口).
 *
 * @author Yanglf
 */
@Slf4j
@Component
@ConditionalOnProperty(name = "stone-plus.auth.filter-enabled", havingValue = "true", matchIfMissing = true)
@Order(Ordered.HIGHEST_PRECEDENCE + 10)
@RequiredArgsConstructor
public class AuthFilter extends OncePerRequestFilter {

    private static final String BEARER_PREFIX = "Bearer ";
    private static final int BEARER_PREFIX_LEN = BEARER_PREFIX.length();

    /** WebSocket 握手专用的 token query 参数名 */
    private static final String WS_TOKEN_PARAM = "token";

    /**
     * 接受 query token 的 WS 端点路径 — <b>单一事实来源</b>,
     * {@code TerminalWebSocketConfig.ENDPOINT} 引用本常量.
     * <p>
     * 定义在 auth 包而非 terminal 包: auth 是底层包 (user/host/terminal 都依赖它),
     * 常量放 terminal 会让 auth 反向依赖 terminal 形成包环; 且 query token 白名单
     * 本身是认证语义, 归 auth 自洽.
     */
    public static final String WS_TERMINAL_PATH = "/ws/terminal";

    /**
     * 接受 query 票据的文件下载端点 — <b>路径精确匹配</b>, 与 {@link #WS_TERMINAL_PATH}
     * 同一收敛哲学. 常量放 auth 包的理由同上: 避免依赖 file 包成环.
     */
    public static final String FILE_DOWNLOAD_PATH = "/files/download";

    /** 文件下载一次性票据的 query 参数名 */
    private static final String DOWNLOAD_TICKET_PARAM = "ticket";

    private final IUserSessionService sessionService;
    /** 票据认证 SPI 实现 (file 包提供; 无实现时票据分支整体不生效) */
    private final ObjectProvider<QueryTicketAuthenticator> ticketAuthenticator;

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
            throws ServletException, IOException {
        if (isWhitelisted(request.getRequestURI())) {
            // 白名单: 不填 SecurityContext (这些接口自行校验 body)
            chain.doFilter(request, response);
            return;
        }
        // 文件下载票据分支: 浏览器原生下载是顶层导航, 无法携带 Authorization header,
        // 只能走 query 票据. 票据本身即短期凭证 (服务端签发 + 60s TTL + 单次使用),
        // 认证逻辑由 file 包的 QueryTicketAuthenticator 实现 — 这里只负责"以票据建立上下文".
        // 注意收敛: 仅当 query 里真的带了 ticket 才走本分支 (带 header 的程序化下载走常规解析);
        // 票据无效直接 401, 不再回退到 header 解析 (防止"票据过期却因缓存 header 蒙混过关"的歧义).
        if (FILE_DOWNLOAD_PATH.equals(request.getRequestURI())
                && request.getParameter(DOWNLOAD_TICKET_PARAM) != null) {
            CurrentUser ticketUser = authenticateByTicket(request.getParameter(DOWNLOAD_TICKET_PARAM));
            if (ticketUser == null) {
                writeUnauthorized(response);
                return;
            }
            try {
                SecurityContext.set(ticketUser);
                chain.doFilter(request, response);
            } finally {
                SecurityContext.clear();
            }
            return;
        }
        try {
            CurrentUser user = resolveToken(request);
            if (user == null) {
                writeUnauthorized(response);
                return;
            }
            SecurityContext.set(user);
            chain.doFilter(request, response);
        } finally {
            // 必须: 防止 Tomcat 线程复用泄漏到下个请求 (最严重的越权来源之一)
            SecurityContext.clear();
        }
    }

    /**
     * 提取 token — 常规请求只认 {@code Authorization} header;
     * WebSocket 握手请求额外允许 query param.
     * <p>
     * <b>为什么 WS 握手要走 query</b>: 浏览器 WebSocket API 无法自定义请求头,
     * {@code Authorization: Bearer} 传不出去, 只能退而求其次.
     * <p>
     * <b>为什么限定在 WS 端点 + 升级请求内 (双重收敛)</b>: 普通 REST 请求绝不接受
     * URL 传 token — URL 会被各级访问日志 / 浏览器历史 / Referer 记录, 一旦放开
     * 等于给 "token 泄露" 开了一条旁路. 而"WS 三头" (Upgrade/Connection/
     * Sec-WebSocket-Key) 只是浏览器行为, curl 等 HTTP 客户端完全能伪造 —
     * 只判头会把旁路扩大到任意 GET. 因此 query token 必须同时满足:
     * ① 命中 WS 升级三头; ② 路径恰好是终端 WS 端点 {@link #WS_TERMINAL_PATH}.
     * 显式列端点而非前缀匹配: 未来新增 /ws/xxx 端点默认不走 query token (安全默认).
     */
    private String extractToken(HttpServletRequest req) {
        String auth = req.getHeader("Authorization");
        if (auth != null && auth.startsWith(BEARER_PREFIX)) {
            return auth.substring(BEARER_PREFIX_LEN).trim();
        }
        if (isWebSocketUpgrade(req) && WS_TERMINAL_PATH.equals(req.getRequestURI())) {
            String t = req.getParameter(WS_TOKEN_PARAM);
            return (t == null || t.isBlank()) ? null : t.trim();
        }
        return null;
    }

    /**
     * 以一次性下载票据建立身份 — 委托 {@link QueryTicketAuthenticator} (file 包实现).
     * 无实现 bean 或校验失败均返回 null.
     */
    private CurrentUser authenticateByTicket(String ticket) {
        QueryTicketAuthenticator authenticator = ticketAuthenticator.getIfAvailable();
        if (authenticator == null) {
            log.debug("[auth] 无 QueryTicketAuthenticator 实现, 拒绝票据认证");
            return null;
        }
        try {
            return authenticator.authenticate(ticket);
        } catch (Exception e) {
            log.debug("[auth] 票据认证异常 (按无效处理): {}", e.toString());
            return null;
        }
    }

    /**
     * 是否为 WebSocket 升级握手请求 (RFC 6455 §4.1).
     * <p>
     * 三个判定缺一不可: 只判 {@code Upgrade: websocket} 太松 — 任意 GET 请求
     * 带上该头就能走 query token 验证, 等于把"query 传 token"这条旁路从 WS 握手
     * 扩大到了所有 GET. 浏览器 WebSocket API 强制携带 {@code Connection: Upgrade}
     * 与 {@code Sec-WebSocket-Key}, 加上这两个判定不会误伤正常握手.
     */
    private boolean isWebSocketUpgrade(HttpServletRequest req) {
        String upgrade = req.getHeader("Upgrade");
        if (upgrade == null || !upgrade.equalsIgnoreCase("websocket")) {
            return false;
        }
        String connection = req.getHeader("Connection");
        if (connection == null || !connection.toLowerCase().contains("upgrade")) {
            return false;
        }
        // Sec-WebSocket-Key 是 RFC 6455 握手必需的 challenge, 普通 HTTP 请求不会带
        return req.getHeader("Sec-WebSocket-Key") != null;
    }

    /**
     * 解析 token → {@link CurrentUser}. 任一失败返回 null (Filter 直接 401).
     * <p>
     * <b>校验逻辑只有一份</b>: 无论 token 来自 header 还是 query, 后续都走
     * 同一套 {@code sessionService.findActiveByToken} — 不存在"WS 握手另开白名单"这回事,
     * 那等于把未鉴权的 shell 端点暴露给任何访客.
     */
    private CurrentUser resolveToken(HttpServletRequest req) {
        String token = extractToken(req);
        if (token == null || token.isEmpty()) {
            return null;
        }

        Optional<IUserSessionService.ActiveSessionView> viewOpt = sessionService.findActiveByToken(token);
        if (viewOpt.isEmpty()) {
            log.debug("[auth] token not found or already logged out");
            return null;
        }
        IUserSessionService.ActiveSessionView view = viewOpt.get();

        // session 是逻辑外键 userId; LEFT JOIN 拿到的 username/status 可能为 null (user 被真删)
        String userId = view.session().getUserId();
        String username = view.username();
        String statusStr = view.status();
        if (username == null || statusStr == null) {
            log.warn("[auth] session {} 关联 user {} 缺失 (user 被物理删除)", view.session().getId(), userId);
            return null;
        }
        UserStatus status;
        try {
            status = UserStatus.valueOf(statusStr);
        } catch (IllegalArgumentException e) {
            log.warn("[auth] 非法 status: userId={} status={}", userId, statusStr);
            return null;
        }

        // LOCKED 用户直接 401
        if (status == UserStatus.LOCKED) {
            log.debug("[auth] user {} is LOCKED, reject", userId);
            return null;
        }

        // v3: PENDING_APPROVAL 正常放行 — 该用户没有任何 g 角色绑定 (注册不再绑 GUEST),
        // 天然零权限, 由 @RequiresPermission 在业务接口层 403 (data.roles=[]).
        return new CurrentUser(
                userId,
                username,
                view.session().getToken(),
                view.session().getId()
        );
    }

    /**
     * 白名单 — 无需 token 直接放行.
     * <p>
     * 路径顺序很重要: 先匹配更具体的, 再匹配前缀.
     */
    private boolean isWhitelisted(String uri) {
        if (uri == null) return false;
        // 注册 / 登录
        if (uri.equals("/auth/register") || uri.equals("/auth/login")) return true;
        // 前端 SPA 静态资源 (生产 fatjar 模式)
        if (uri.equals("/app") || uri.startsWith("/app/")) return true;
        if (uri.equals("/index.html") || uri.startsWith("/assets/")) return true;
        // 根路径放行 — 让请求进 DispatcherServlet 路由到 SpaFallbackController.rootRedirect
        // 302 重定向到 /app/, 否则 AuthFilter 在 FilterChain 中抢先返回 10002 (杨总 2026-08-28 反馈)
        if (uri.equals("/")) return true;
        // Actuator 健康检查 (K8s liveness probe 需要公开)
        if (uri.equals("/actuator/health")) return true;
        // 系统公共特性探测 (无鉴权) — 用于登录前的"功能是否启用"预判
        // (例: WebShell 硬开关关闭时, 远程终端菜单置灰 + 提示"功能暂未启用")
        // 白名单精确路径, 避免 /system/** 通配把未来内部端点也放出去
        if (uri.equals("/system/features")) return true;
        // /actuator/info 不放行 — 暴露 java/os 技术栈指纹给未登录访问者, 需登录后才能看
        // /v3/api-docs + /swagger-ui 不放行 — 暴露完整 API 契约, 需登录后才能看;
        // 前端 /system/api-docs 路由以 ADMIN 身份内嵌 swagger-ui 访问
        return false;
    }

    /**
     * 写 401 JSON 响应 — 不进 Controller, 直接 Filter 兜底.
     * <p>
     * message 统一为 "未登录或登录已过期".
     */
    private void writeUnauthorized(HttpServletResponse response) throws IOException {
        response.setStatus(HttpStatus.UNAUTHORIZED.value());
        response.setContentType(MediaType.APPLICATION_JSON_VALUE);
        response.setCharacterEncoding(StandardCharsets.UTF_8.name());
        Result<Void> body = Result.fail(ResultCode.UNAUTHORIZED);
        response.getWriter().write(JsonUtils.toJson(body));
    }
}