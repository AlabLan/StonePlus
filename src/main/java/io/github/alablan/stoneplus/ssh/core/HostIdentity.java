package io.github.alablan.stoneplus.ssh.core;

import java.io.Serial;
import java.io.Serializable;
import java.util.Objects;

/**
 * 主机账号标识 - (ip, user) 二元组.
 * <p>
 * 作为 {@link SshTask} 的唯一标识, 用于日志追踪和结果汇总.
 * <p>
 * 设计要点:
 * <ul>
 *     <li>Java 21 record 不可变</li>
 *     <li>基于 ip + user 的 equals/hashCode</li>
 *     <li>实现 {@link Serializable} 便于跨节点传递</li>
 * </ul>
 *
 * @param ip   主机 IP 地址
 * @param user SSH 用户名
 * @param port SSH 端口, 缺省 22
 * @author Yanglf
 */
public record HostIdentity(String ip, String user, int port) implements Serializable {

    @Serial
    private static final long serialVersionUID = 1L;

    public HostIdentity {
        Objects.requireNonNull(ip, "ip must not be null");
        Objects.requireNonNull(user, "user must not be null");
        if (port <= 0 || port > 65535) {
            port = 22;
        }
    }

    public HostIdentity(String ip, String user) {
        this(ip, user, 22);
    }

    @Override
    public String toString() {
        return user + "@" + ip + ":" + port;
    }
}
