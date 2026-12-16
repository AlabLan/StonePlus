package io.github.alablan.stoneplus.terminal;

import io.github.alablan.stoneplus.auth.CurrentUser;
import io.github.alablan.stoneplus.auth.SecurityContext;
import io.github.alablan.stoneplus.permission.annotation.PermissionChecker;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.http.HttpStatus;
import org.springframework.http.server.ServerHttpRequest;
import org.springframework.http.server.ServerHttpResponse;
import org.springframework.stereotype.Component;
import org.springframework.web.socket.WebSocketHandler;
import org.springframework.web.socket.server.HandshakeInterceptor;

import java.util.Map;

/**
 * WebSocket 握手鉴权拦截器.
 * <p>
 * {@link io.github.alablan.stoneplus.auth.AuthFilter} 只回答"你是谁" (认证),
 * 本拦截器补上"你能不能开 shell" (授权) — 两道闸都通过, 才轮到建立 SSH 连接.
 *
 * <h2>时序依赖 (为什么这里能读到用户)</h2>
 * <p>
 * Spring 的 WS 握手发生在 {@code DispatcherServlet} 内部, 即仍在
 * {@code AuthFilter} 的 filter 链<b>之内</b> — 此时 {@code SecurityContext}
 * (ThreadLocal) 尚未被 finally 块 clear, 可以直接取到 {@link CurrentUser}.
 *
 * <h2>为什么必须在这一步抓走用户</h2>
 * <p>
 * {@code SecurityContext} 是 ThreadLocal, 握手结束后就被 clear;
 * 而 {@code afterConnectionEstablished} / {@code handleMessage} 跑在与握手
 * <b>不同的线程</b>上, 再读 ThreadLocal 只会拿到 null (然后所有审计记录都变成
 * 匿名). 所以必须现在取出、存入 WebSocketSession 的 attributes —
 * 那才是随会话生命周期存活的存储.
 *
 * <h2>无 terminal:use 权限必须显式拒绝 (真实漏洞点)</h2>
 * <p>
 * {@code AuthFilter} 会把 {@code PENDING_APPROVAL} 状态的用户降级为
 * {@code GUEST} 并<b>放行</b>, 期望靠业务接口的鉴权注解拦截.
 * 但注解是 AOP 切面, <b>切不到 WebSocket 生命周期方法</b>
 * (不走 Spring 代理). 若这里不显式拒绝无 {@code terminal:use} 权限的用户 (GUEST 首当其冲),
 * 一个刚注册、管理员尚未审批的账号就能直接开任意一台纳管主机的 shell.
 * 判定走 {@link PermissionChecker} (SPEC_PERMISSION_SYSTEM D17), 与注解同一条权威通道.
 *
 * @author Yanglf
 */
@Slf4j
@Component
@RequiredArgsConstructor
// 跟随功能开关: enabled=false 时 WS 端点不注册, 握手拦截器也无引用方
@ConditionalOnProperty(name = "stone-plus.terminal.enabled", havingValue = "true", matchIfMissing = false)
public class AuthHandshakeInterceptor implements HandshakeInterceptor {

    /** WebSocketSession attributes 中当前用户的 key — Handler 侧从这里取 */
    public static final String ATTR_CURRENT_USER = "stonePlus.currentUser";

    /** 授权判定 (SPEC_PERMISSION_SYSTEM D17): 显式角色判断 → perm terminal:use */
    private final PermissionChecker permissionChecker;

    @Override
    public boolean beforeHandshake(ServerHttpRequest request, ServerHttpResponse response,
                                   WebSocketHandler wsHandler, Map<String, Object> attributes) {
        CurrentUser user = SecurityContext.get();
        if (user == null) {
            // 理论上 AuthFilter 已挡掉 (401); 这里兜底, 防止 filter 被配置关闭时裸奔
            log.warn("[terminal] 握手拒绝: 无用户身份 (uri={})", request.getURI());
            response.setStatusCode(HttpStatus.UNAUTHORIZED);
            return false;
        }
        if (!permissionChecker.isAllowed(user, "terminal:use")) {
            // PENDING_APPROVAL 用户在 v3 下无任何角色绑定 (天然零权限) — shell 是极高危
            // 操作, 必须在这里显式挡住; AOP 切不到 WS 生命周期, 改走 permission 判定 (D17).
            log.info("[terminal] 握手拒绝: 用户 {} 无 terminal:use", user.username());
            response.setStatusCode(HttpStatus.FORBIDDEN);
            return false;
        }
        attributes.put(ATTR_CURRENT_USER, user);
        log.info("[terminal] 握手通过: user={}", user.username());
        return true;
    }

    @Override
    public void afterHandshake(ServerHttpRequest request, ServerHttpResponse response,
                               WebSocketHandler wsHandler, Exception exception) {
        // 握手后无需处理 — 用户身份已在 attributes 里, 会话级清理由 Handler 的
        // afterConnectionClosed 负责
    }
}
