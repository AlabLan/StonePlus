package io.github.alablan.stoneplus.terminal;

import io.github.alablan.stoneplus.auth.CurrentUser;
import io.github.alablan.stoneplus.config.StonePlusProperties;
import io.github.alablan.stoneplus.ssh.core.FailureCategory;
import io.github.alablan.stoneplus.ssh.core.SshException;
import io.github.alablan.stoneplus.ssh.shell.CloseReason;
import io.github.alablan.stoneplus.terminal.input.CommandExtractor;
import io.github.alablan.stoneplus.terminal.redact.RedactionChain;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.scheduling.concurrent.ThreadPoolTaskExecutor;
import org.springframework.stereotype.Component;
import org.springframework.web.socket.BinaryMessage;
import org.springframework.web.socket.CloseStatus;
import org.springframework.web.socket.TextMessage;
import org.springframework.web.socket.WebSocketSession;
import org.springframework.web.socket.handler.AbstractWebSocketHandler;
import org.springframework.web.socket.handler.ConcurrentWebSocketSessionDecorator;
import org.springframework.web.socket.handler.SessionLimitExceededException;

import java.io.IOException;
import java.net.URI;
import java.net.URLDecoder;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.util.HashMap;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * WebSocket ↔ ShellSession 适配器 — Adapter.
 * <p>
 * 协议设计 (刻意复用 WebSocket 已有的 Text/Binary 区分, 不自造帧格式):
 * <ul>
 *     <li><b>入站 Binary</b> = 用户输入原始字节 → 原样 {@code shell.write},
 *         零编解码 — UTF-8 永不在服务端被拆坏; 同时喂给命令提取管道做审计</li>
 *     <li><b>入站 Text</b> = 控制帧 JSON ({@code {"type":"resize","cols":..,"rows":..}})</li>
 *     <li><b>出站 Binary</b> = 远端输出原始字节 → xterm.js</li>
 *     <li><b>出站 Text</b> = 状态帧 ({@code started} / {@code error})</li>
 * </ul>
 * 控制消息与用户数据在协议层隔离, 不会出现"输入字节恰好撞上控制字节"的经典误判.
 *
 * <h2>线程模型</h2>
 * <ul>
 *     <li>建连: {@code shellExecutor} 异步执行 (阻塞最长 connect-timeout),
 *         握手线程立即返回</li>
 *     <li>出站回调: MINA IO 线程 → {@code sendMessage} (Tomcat 要求同一会话串行发送,
 *         用 synchronized(ws) 收口 — 建连结果帧与输出帧可能来自不同线程)</li>
 *     <li>入站: Tomcat WS 线程</li>
 * </ul>
 *
 * <h2>会话状态存放</h2>
 * <p>
 * 用本类自有的 {@code ConcurrentHashMap} (key = ws.getId()) 而非
 * {@code ws.getAttributes()} — 后者底层是容器实现 (Tomcat 为 CHM, Jetty 为 HashMap),
 * 依赖容器细节不可靠; 自有 Map 语义明确且与生命周期严格同步
 * (closed 时 remove, 不泄漏).
 *
 * @author Yanglf
 */
@Slf4j
@Component
// terminal 开关 (依赖链: Manager → Factory → SshClient; SshClient 单例见 config/SshClientConfig),
// enabled=false 时不创建, 由 TerminalWebSocketConfig 的条件保证端点也不注册
@ConditionalOnProperty(name = "stone-plus.terminal.enabled", havingValue = "true", matchIfMissing = false)
public class TerminalWebSocketHandler extends AbstractWebSocketHandler {

    private final ShellSessionManager manager;
    private final TerminalAccessService accessService;
    private final RedactionChain redactionChain;
    private final ThreadPoolTaskExecutor shellExecutor;
    private final ObjectMapper objectMapper;
    private final StonePlusProperties properties;

    /** wsId → 受管会话 (建连成功后才登记) */
    private final ConcurrentHashMap<String, ManagedSession> sessionsByWsId = new ConcurrentHashMap<>();
    /** wsId → 命令提取器 (每会话独立实例, 持有跨帧/跨行状态) */
    private final ConcurrentHashMap<String, CommandExtractor> extractorsByWsId = new ConcurrentHashMap<>();

    public TerminalWebSocketHandler(ShellSessionManager manager,
                                    TerminalAccessService accessService,
                                    RedactionChain redactionChain,
                                    @Qualifier("shellExecutor") ThreadPoolTaskExecutor shellExecutor,
                                    ObjectMapper objectMapper,
                                    StonePlusProperties properties) {
        this.manager = manager;
        this.accessService = accessService;
        this.redactionChain = redactionChain;
        this.shellExecutor = shellExecutor;
        this.objectMapper = objectMapper;
        this.properties = properties;
    }

    // ============== 生命周期 ==============

    @Override
    public void afterConnectionEstablished(WebSocketSession ws) {
        CurrentUser user = (CurrentUser) ws.getAttributes().get(AuthHandshakeInterceptor.ATTR_CURRENT_USER);
        if (user == null) {
            // 握手拦截器已挡, 兜底
            closeQuietly(ws, CloseStatus.SERVER_ERROR);
            return;
        }
        // 出站会话包装: 背压由 decorator 承担 — 发送缓冲超限或单次发送超时即抛
        // SessionLimitExceededException, Handler 据此按 BACKPRESSURE 收尾
        // (OverflowStrategy.TERMINATE). 没有这道闸, cat 一个大文件就能把堆打爆.
        WebSocketSession out = new ConcurrentWebSocketSessionDecorator(
                ws,
                properties.getTerminal().getSendTimeLimitMs(),
                properties.getTerminal().getSendBufferSizeLimit(),
                ConcurrentWebSocketSessionDecorator.OverflowStrategy.TERMINATE);

        // 建连是阻塞 IO (最长 connect-timeout), 必须丢进 shellExecutor,
        // 不能让 WS 握手线程挂着等 SSH
        shellExecutor.execute(() -> {
            // request 提前解析 — 让 catch 块能稳定拿到 hostId/accountId,
            // 不会再有"buildRequest 抛了, request 还没赋值" 的可见性麻烦
            OpenRequest request = null;
            try {
                request = buildRequest(ws, user);
                ManagedSession managed = manager.open(request);

                // 建连耗时内浏览器可能已关掉连接 — open() 返回后必须先复查 isOpen,
                // 否则会登记一个挂在死 WebSocket 上的 ACTIVE 会话 (幽灵会话),
                // 远端静默时只能靠 idle reaper 慢慢收. 此路径的审计闭环由
                // close → Manager onClosed (CLIENT_CLOSE) 补齐.
                if (!ws.isOpen()) {
                    log.info("[terminal] 建连期间 WebSocket 已关闭 (wsId={}), 释放会话 {}",
                            ws.getId(), managed.getSessionId());
                    managed.getShell().close(CloseReason.CLIENT_CLOSE);
                    return;
                }

                CommandExtractor extractor = new CommandExtractor(redactionChain,
                        (cmd, redacted) -> manager.fireCommand(managed, cmd, redacted));
                // 出站订阅: MINA IO 线程回调, 推给浏览器
                managed.getShell().onOutput((chunk, off, len) -> sendOutput(out, chunk, off, len));
                managed.touch();
                // 先登记 extractor 再登记 managed: afterConnectionClosed 同时清理两张表,
                // 若恰好在两次 put 之间触发, 下方兜底复查会自行摘除, 不产生残留
                extractorsByWsId.put(ws.getId(), extractor);
                sessionsByWsId.put(ws.getId(), managed);
                if (!ws.isOpen()) {
                    // 兜底: 登记窗口内连接被关闭 — 自清 + 释放, 防止残留登记
                    sessionsByWsId.remove(ws.getId());
                    extractorsByWsId.remove(ws.getId());
                    managed.getShell().close(CloseReason.CLIENT_CLOSE);
                    return;
                }
                sendJson(out, Map.of("type", "started", "sessionId", managed.getSessionId()));
            } catch (Exception e) {
                log.warn("[terminal] 会话建立失败 (user={}): {}", user.username(), e.toString());
                // error 帧带 category 给前端 UI 决定怎么引导 (去 SSH 登录校验 / 改密码 / 检查网络 等)
                Map<String, Object> errPayload = new java.util.LinkedHashMap<>();
                errPayload.put("type", "error");
                errPayload.put("message", friendlyMessage(e));
                errPayload.put("category", categorizeError(e).name());
                if (request != null) {
                    errPayload.put("hostId", request.hostId());
                    // OpenRequest 用 hostAccountId 字段 (避免跟 user 概念混淆)
                    errPayload.put("accountId", request.hostAccountId());
                }
                sendJson(out, errPayload);
                closeQuietly(out, CloseStatus.NOT_ACCEPTABLE);
            }
        });
    }

    @Override
    public void afterConnectionClosed(WebSocketSession ws, CloseStatus status) {
        ManagedSession managed = sessionsByWsId.remove(ws.getId());
        extractorsByWsId.remove(ws.getId());
        if (managed != null) {
            // 幂等: 远端 EOF / reaper 可能已先关, 这里再调只是补个 CLIENT_CLOSE 语义,
            // MinaShellSession 的 CAS 保证真正生效的只有第一个
            managed.getShell().close(CloseReason.CLIENT_CLOSE);
        }
    }

    @Override
    public void handleTransportError(WebSocketSession ws, Throwable ex) {
        log.warn("[terminal] WS 传输异常 (wsId={}): {}", ws.getId(), ex.toString());
        ManagedSession managed = sessionsByWsId.get(ws.getId());
        if (managed != null) {
            managed.getShell().close(CloseReason.IO_ERROR);
        }
        // 容器随后会触发 afterConnectionClosed 完成登记清理, 此处不重复 remove
    }

    // ============== 入站 ==============

    @Override
    protected void handleBinaryMessage(WebSocketSession ws, BinaryMessage message) {
        ManagedSession managed = sessionsByWsId.get(ws.getId());
        if (managed == null) {
            // 建连尚未完成, 丢弃早期按键 (不做缓冲回放, 语义简单且符合终端直觉)
            return;
        }
        ByteBuffer payload = message.getPayload();
        // 统一拷贝: payload 可能是 direct buffer (无 backing array),
        // 终端输入是很小的字节块, 一次拷贝换确定性
        byte[] bytes = new byte[payload.remaining()];
        payload.get(bytes);

        managed.touch();
        try {
            managed.getShell().write(bytes);
        } catch (Exception e) {
            log.warn("[terminal] 写入远端失败 (wsId={}): {}", ws.getId(), e.toString());
            managed.getShell().close(CloseReason.IO_ERROR);
            return;
        }
        // 字节已透传给远端, 复制给审计管道 (提取器内部无副作用, 共用数组安全)
        CommandExtractor extractor = extractorsByWsId.get(ws.getId());
        if (extractor != null) {
            extractor.feed(bytes, 0, bytes.length);
        }
    }

    @Override
    protected void handleTextMessage(WebSocketSession ws, TextMessage message) {
        try {
            JsonNode node = objectMapper.readTree(message.getPayload());
            String type = node.path("type").asText("");
            if ("resize".equals(type)) {
                ManagedSession managed = sessionsByWsId.get(ws.getId());
                if (managed != null) {
                    int cols = node.path("cols").asInt(0);
                    int rows = node.path("rows").asInt(0);
                    managed.getShell().resize(cols, rows);
                }
            }
            // 其余类型 (含 ping) 忽略 — 心跳由 WS 容器层 pong 机制承担
        } catch (Exception e) {
            // 控制帧解析失败不影响数据面
            log.debug("[terminal] 控制帧解析失败 (wsId={}): {}", ws.getId(), e.toString());
        }
    }

    // ============== 出站 ==============

    /**
     * 远端输出 → 浏览器.
     * <p>
     * synchronized(ws): MINA IO 线程 (输出帧) 与 shellExecutor 线程 (started 帧)
     * 可能并发发送, Tomcat 的 basic remote 不允许并发写同一会话.
     * 背压与 IO 异常分别映射为 {@link CloseReason#BACKPRESSURE} / {@link CloseReason#IO_ERROR}.
     */
    private void sendOutput(WebSocketSession ws, byte[] chunk, int offset, int length) {
        try {
            synchronized (ws) {
                ws.sendMessage(new BinaryMessage(ByteBuffer.wrap(chunk, offset, length)));
            }
        } catch (SessionLimitExceededException e) {
            // 发送缓冲堆积超限 (cat 大文件) — 主动断开自我保护, 避免拖垮整堆
            log.warn("[terminal] 出站背压超限, 关闭会话 (wsId={})", ws.getId());
            closeWithReason(ws, CloseReason.BACKPRESSURE);
        } catch (IOException e) {
            closeWithReason(ws, CloseReason.IO_ERROR);
        } catch (Exception e) {
            log.warn("[terminal] 出站发送异常 (wsId={}): {}", ws.getId(), e.toString());
        }
    }

    private void sendJson(WebSocketSession ws, Map<String, ?> payload) {
        try {
            String json = objectMapper.writeValueAsString(payload);
            synchronized (ws) {
                ws.sendMessage(new TextMessage(json));
            }
        } catch (Exception e) {
            log.debug("[terminal] 发送控制帧失败 (wsId={}): {}", ws.getId(), e.toString());
        }
    }

    // ============== 内部 ==============

    /**
     * 握手 URL query → {@link OpenRequest}: 解析 hostId/accountId,
     * 经 {@link TerminalAccessService} 校验后组装快照.
     */
    private OpenRequest buildRequest(WebSocketSession ws, CurrentUser user) {
        Map<String, String> params = parseQuery(ws.getUri());
        String hostId = params.get("hostId");
        String accountId = params.get("accountId");
        if (hostId == null || hostId.isBlank() || accountId == null || accountId.isBlank()) {
            throw new IllegalArgumentException("缺少 hostId / accountId 参数");
        }
        String clientIp = ws.getRemoteAddress() != null
                ? ws.getRemoteAddress().getAddress().getHostAddress() : null;
        return accessService.resolve(hostId, accountId, user, clientIp);
    }

    private Map<String, String> parseQuery(URI uri) {
        Map<String, String> params = new HashMap<>();
        if (uri == null || uri.getQuery() == null) {
            return params;
        }
        for (String pair : uri.getQuery().split("&")) {
            int eq = pair.indexOf('=');
            if (eq > 0) {
                params.put(URLDecoder.decode(pair.substring(0, eq), StandardCharsets.UTF_8),
                        URLDecoder.decode(pair.substring(eq + 1), StandardCharsets.UTF_8));
            }
        }
        return params;
    }

    private void closeWithReason(WebSocketSession ws, CloseReason reason) {
        ManagedSession managed = sessionsByWsId.get(ws.getId());
        if (managed != null) {
            managed.getShell().close(reason);
        }
        closeQuietly(ws, CloseStatus.SERVER_ERROR);
    }

    private void closeQuietly(WebSocketSession ws, CloseStatus status) {
        try {
            ws.close(status);
        } catch (Exception ignored) {
        }
    }

    /** 面向前端的错误提示 — 不透出内部异常细节 (堆栈/类名) */
    private String friendlyMessage(Exception e) {
        String msg;
        if (e instanceof io.github.alablan.stoneplus.common.exception.BusinessException be) {
            msg = be.getMessage();
        } else if (e instanceof IllegalArgumentException iae && iae.getMessage() != null) {
            // 参数类错误 (如缺 hostId/accountId) 消息由本服务端控制且可读, 直接透出
            // 便于前端排查 "为什么连不上终端"; 不透出的仍是堆栈/类名等内部细节
            msg = iae.getMessage();
        } else if (e instanceof SshException ssh && ssh.getMessage() != null) {
            // SSH 失败 (连接/认证/网络/超时) — message 是控制好的中文描述 (例如
            // "SSH 认证失败 (auth fail): appuser@203.0.113.10:22"), 直接透出供前端展示.
            // 不透出的是 cause 链 (Stack trace / 类名) — 用户用不到.
            msg = ssh.getMessage();
        } else {
            msg = "终端建立失败, 请稍后重试";
        }
        return msg.length() > 200 ? msg.substring(0, 200) : msg;
    }

    /**
     * 给前端 UI 决定"下一步操作"的归类 — 跟 friendlyMessage 解耦.
     * <p>
     * 优先按异常类型分:
     * <ul>
     *   <li>{@link io.github.alablan.stoneplus.common.exception.BusinessException}
     *       (主机不存在 / 主机已禁用 / 账号不存在 / 单用户超限 等业务规则):
     *       这些不归 SSH 失败分类, 用业务侧 {@link #businessCategory} 映射</li>
     *   <li>{@link SshException} (SSH 连接/认证/网络/超时):
     *       用 {@link MinaErrorClassifier} 按 MINA SSHD 异常类型 + cause 链 message 关键词分类.
     *       注意不直接调 ssh.core 的 {@link FailureCategory#classifyFromThrowable} —
     *       那个假设的是 JSch 文案, 对 MINA 不准.</li>
     *   <li>其他 (缺参数等 IllegalArgumentException):
     *       落 UNKNOWN</li>
     * </ul>
     * <p>
     * 为什么不直接改 SshException 加 category 字段: {@code SshException} 在 {@code ssh.core}
     * 框架包, 被所有 SSH Operation 共用; 改它影响面大. 归类放在 {@code terminal} 包
     * 内自己消化, 零侵入.
     */
    private static FailureCategory categorizeError(Exception e) {
        if (e instanceof io.github.alablan.stoneplus.common.exception.BusinessException be) {
            return businessCategory(be);
        }
        if (e instanceof SshException ssh) {
            // 用 terminal 内部的 MINA 分类器, 不污染 ssh.core
            return MinaErrorClassifier.classify(ssh.getCause() != null ? ssh.getCause() : ssh);
        }
        return FailureCategory.UNKNOWN;
    }

    /**
     * BusinessException → FailureCategory 映射. 只覆盖 WebShell 这条路径常见的业务异常,
     * 命中不到时落 UNKNOWN. 前端按 UNKNOWN 走"通用"提示.
     */
    private static FailureCategory businessCategory(io.github.alablan.stoneplus.common.exception.BusinessException be) {
        String m = be.getMessage();
        if (m == null) {
            return FailureCategory.UNKNOWN;
        }
        if (m.contains("会话数已达上限") || m.contains("终端功能未启用") || m.contains("终端会话未能建立")) {
            // 配额 / 关闭类业务问题 — 不归 SSH 失败, 但前端按 UNKNOWN 处理
            return FailureCategory.UNKNOWN;
        }
        if (m.contains("主机不存在") || m.contains("主机已禁用")) {
            return FailureCategory.UNKNOWN;
        }
        if (m.contains("账号不存在") || m.contains("不属于该主机")) {
            return FailureCategory.UNKNOWN;
        }
        if (m.contains("无法获取主机密码")) {
            return FailureCategory.UNKNOWN;
        }
        return FailureCategory.UNKNOWN;
    }
}
