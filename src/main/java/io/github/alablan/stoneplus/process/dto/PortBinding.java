package io.github.alablan.stoneplus.process.dto;

/**
 * 单个 TCP 监听绑定 (ip + port) — 替代旧的 {@code Integer} 单端口字段 (2026-09-01).
 * <p>
 * <strong>设计动机</strong>: 旧版只采集端口, 丢掉了监听地址 (e.g. 只监听 127.0.0.1 vs
 * 监听 0.0.0.0 是重要的安全/部署信息). 改为 {@code {ip, port}} 结构保留完整信息.
 *
 * <h2>IP 标准化</h2>
 * <ul>
 *     <li>IPv4: 保持原样 ({@code 0.0.0.0} / {@code 127.0.0.1} / {@code 192.168.1.1})</li>
 *     <li>IPv6: <strong>去方括号</strong> ({@code [::]} → {@code ::}; {@code [::1]} → {@code ::1};
 *     {@code [fe80::1]} → {@code fe80::1}). 前端展示时按需重新加 {@code []}.</li>
 *     <li>netstat 老版本 tcp6 形式 ({@code :::3306}) → {@code ::} (无方括号形式)</li>
 * </ul>
 *
 * <h2>双栈保留两条</h2>
 * 同 pid 同时监听 {@code 0.0.0.0:22} 和 {@code [::]:22} → 保留两个 {@code PortBinding}
 * (IP 协议不同, 安全审计场景需区分; 端口号虽同, 信息无损原则).
 *
 * <h2>去重 + 排序</h2>
 * {@link #compareTo(PortBinding)}: IP 升序 + 端口升序. TreeSet 用此去重, 保证同 pid
 * 多 socket 稳定可测.
 *
 * @param ip   监听 IP (IPv4 字面量 / IPv6 去方括号形式)
 * @param port 监听端口 (1-65535)
 *
 * @author Yanglf
 */
public record PortBinding(String ip, int port) implements Comparable<PortBinding> {

    /** IPv4 通配 (监听所有网卡) */
    public static final String IPV4_WILDCARD = "0.0.0.0";
    /** IPv6 通配 (去方括号形式) */
    public static final String IPV6_WILDCARD = "::";

    @Override
    public int compareTo(PortBinding o) {
        int ipCmp = ip.compareTo(o.ip);
        return ipCmp != 0 ? ipCmp : Integer.compare(port, o.port);
    }
}
