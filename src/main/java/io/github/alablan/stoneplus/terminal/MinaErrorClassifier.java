package io.github.alablan.stoneplus.terminal;

import io.github.alablan.stoneplus.ssh.core.FailureCategory;
import org.apache.sshd.common.SshException;
import org.apache.sshd.common.RuntimeSshException;

import java.net.ConnectException;
import java.net.NoRouteToHostException;
import java.net.SocketTimeoutException;
import java.net.UnknownHostException;

/**
 * WebShell (Apache MINA SSHD) 异常归类器 — terminal 包内部工具.
 * <p>
 * <b>跟 {@link FailureCategory#classifyFromThrowable} 的关系</b>:
 * <ul>
 *   <li>{@code FailureCategory.classifyFromThrowable} 是 ssh.core 框架的<b>通用</b>分类器,
 *       关键词假设的是 JSch (老 SSH 库) 的 message 文案 — "auth fail" / "permission denied" /
 *       "connection refused" / "timeout" 等</li>
 *   <li>本类专为 Apache MINA SSHD 设计, 走<b>异常类型 + MINA 习惯 message</b>双轨:
 *       <ul>
 *         <li>先按 cause 链的异常<b>具体类型</b>判断 (SocketTimeoutException / UnknownHostException /
 *             ConnectException 等) — 跨 SSH 客户端通用, 不依赖文案</li>
 *         <li>再按 MINA 实际抛的英文 message 关键词 — 适配 MINA 文案习惯
 *             (例如 "No more authentication methods available" 表示 auth fail)</li>
 *       </ul>
 *   </li>
 * </ul>
 * <p>
 * <b>放在 terminal 包内不污染 ssh.core</b>: ssh.core 是 SSH 框架基类, WebShell
 * 是它的消费方. 框架不该知道具体业务 (terminal) 的归类偏好.
 *
 * @author Yanglf
 */
final class MinaErrorClassifier {

    /** MINA SSH 客户端常见的认证失败 message 标志 (大小写不敏感匹配) */
    private static final String[] AUTH_FAIL_MARKERS = {
            "auth fail",                  // JSch 风格, MINA 也会输出
            "auth failed",
            "no more authentication",     // MINA 习惯: "No more authentication methods available"
            "userauth failed",
            "permission denied",          // 公私钥不匹配
            "public key denied"
    };

    /** MINA SSH 客户端常见的连接失败 message 标志 */
    private static final String[] CONNECT_FAIL_MARKERS = {
            "connection refused",
            "connection reset",
            "connection closed",
            "no route to host",
            "network is unreachable"
    };

    /** MINA 密码过期/被锁的标志 (远端服务器发送 SSH_MSG_USERAUTH_CHANGE_REQUEST) */
    private static final String[] PASSWORD_CHANGE_MARKERS = {
            "password has expired",
            "password must be changed",
            "password change required",
            "account is locked",
            "too many authentication failures"
    };

    private MinaErrorClassifier() {
    }

    /**
     * 分类一个异常 (含 cause 链) — 优先按异常类型, 再按 message 关键词.
     *
     * @param t 异常 (可为 null, null 落 UNKNOWN)
     * @return 分类结果
     */
    static FailureCategory classify(Throwable t) {
        if (t == null) {
            return FailureCategory.UNKNOWN;
        }

        // 1. 异常类型优先 — 跨 SSH 客户端通用
        FailureCategory byType = classifyByType(t);
        if (byType != FailureCategory.UNKNOWN) {
            return byType;
        }

        // 2. message 关键词兜底 — MINA 文案习惯
        String joined = FailureCategory.joinCauseMessages(t).toLowerCase();
        if (joined.isEmpty()) {
            return FailureCategory.UNKNOWN;
        }
        for (String marker : PASSWORD_CHANGE_MARKERS) {
            if (joined.contains(marker)) {
                // 优先区分密码过期 vs 锁定/被拒, 都是 PASSWORD_EXPIRED / TOO_MANY_AUTH_FAILURES
                if (marker.contains("too many")) {
                    return FailureCategory.TOO_MANY_AUTH_FAILURES;
                }
                return FailureCategory.PASSWORD_EXPIRED;
            }
        }
        for (String marker : AUTH_FAIL_MARKERS) {
            if (joined.contains(marker)) {
                return FailureCategory.AUTH_FAIL;
            }
        }
        for (String marker : CONNECT_FAIL_MARKERS) {
            if (joined.contains(marker)) {
                return FailureCategory.NETWORK_ERROR;
            }
        }
        // 通用 "timeout" 关键词兜底
        if (joined.contains("timeout")) {
            return FailureCategory.CONNECT_TIMEOUT;
        }
        return FailureCategory.UNKNOWN;
    }

    /**
     * 按 cause 链的具体异常类型判断.
     * <p>
     * 早于关键词匹配 — 网络层异常 (SocketTimeoutException / ConnectException 等)
     * 在任何 SSH 客户端里都是同一类问题, 没必要再走 message 匹配.
     */
    private static FailureCategory classifyByType(Throwable t) {
        for (Throwable cur = t; cur != null; cur = cur.getCause()) {
            if (cur instanceof SocketTimeoutException) {
                return FailureCategory.CONNECT_TIMEOUT;
            }
            if (cur instanceof UnknownHostException) {
                return FailureCategory.NETWORK_ERROR;
            }
            if (cur instanceof ConnectException) {
                return FailureCategory.NETWORK_ERROR;
            }
            if (cur instanceof NoRouteToHostException) {
                return FailureCategory.NETWORK_ERROR;
            }
            // MINA 自己的异常类型
            if (cur instanceof RuntimeSshException || cur instanceof SshException) {
                // SshException 太宽 — 直接看它的 message (不递归, cause 已被外层遍历)
                String msg = cur.getMessage();
                if (msg != null) {
                    String lower = msg.toLowerCase();
                    if (lower.contains("timeout")) {
                        return FailureCategory.CONNECT_TIMEOUT;
                    }
                    if (lower.contains("no more authentication")
                            || lower.contains("userauth")
                            || lower.contains("auth fail")
                            || lower.contains("auth failed")) {
                        return FailureCategory.AUTH_FAIL;
                    }
                }
                // MINA SshException 但 message 不命中关键词 — 让外层走关键词兜底
                continue;
            }
        }
        return FailureCategory.UNKNOWN;
    }
}
