package io.github.alablan.stoneplus.terminal;

import io.github.alablan.stoneplus.auth.CurrentUser;

/**
 * 开启终端会话的请求参数.
 * <p>
 * 由 {@code TerminalWebSocketHandler} 从握手参数 + 握手 attributes 构建.
 * 字段全部是审计快照所需的扁平值, 不传实体 — 避免把 {@code host} /
 * {@code host_account} 实体直接拖进会话生命周期 (实体可能被并发更新,
 * 快照语义要求"建立那一刻"的值).
 *
 * @param user           发起者 (来自握手拦截器存入的 attributes)
 * @param hostId         目标主机 id
 * @param hostIp         目标主机 IP
 * @param sshPort        SSH 端口
 * @param hostAccountId  目标账号 id; 可为 null (账号已删除等边缘情况)
 * @param sshUsername    SSH 登录用户名
 * @param clientIp       发起端 IP
 * @author Yanglf
 */
public record OpenRequest(
        CurrentUser user,
        String hostId,
        String hostIp,
        int sshPort,
        String hostAccountId,
        String sshUsername,
        String clientIp
) {
}
