package io.github.alablan.stoneplus.terminal;

import io.github.alablan.stoneplus.auth.CurrentUser;
import io.github.alablan.stoneplus.common.exception.BusinessException;
import io.github.alablan.stoneplus.host.entity.Host;
import io.github.alablan.stoneplus.host.entity.HostAccount;
import io.github.alablan.stoneplus.host.mapper.HostAccountMapper;
import io.github.alablan.stoneplus.host.mapper.HostMapper;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Service;

/**
 * 终端开通前的访问校验 — 把 (hostId, accountId) 解析成 SSH 可用的连接目标.
 * <p>
 * 职责: 存在性校验 + 归属校验 (账号必须属于该主机) + 状态校验 (禁用主机拒开).
 * <b>不做</b>并发配额 (Manager 的职责) 与审计落库 (Listener 的职责).
 *
 * @author Yanglf
 */
@Slf4j
@Service
@RequiredArgsConstructor
// 跟随功能开关: 仅被 TerminalWebSocketHandler (同条件) 引用
@ConditionalOnProperty(name = "stone-plus.terminal.enabled", havingValue = "true", matchIfMissing = false)
public class TerminalAccessService {

    private final HostMapper hostMapper;
    private final HostAccountMapper hostAccountMapper;

    /**
     * @param hostId    目标主机 id
     * @param accountId 目标账号 id (前端从主机详情的账号列表选择)
     * @param user      发起者 (来自握手拦截器)
     * @param clientIp  发起端 IP
     * @return 组装好的开通请求 (审计快照字段齐备)
     * @throws BusinessException 主机/账号不存在、归属不符、主机已禁用
     */
    public OpenRequest resolve(String hostId, String accountId, CurrentUser user, String clientIp) {
        Host host = hostMapper.selectById(hostId);
        if (host == null) {
            throw new BusinessException("主机不存在");
        }
        String status = String.valueOf(host.getStatus());
        if ("DISABLED".equals(status)) {
            // 提示语不细化到 FAILED/UNVERIFIED, 避免泄露主机健康状态细节
            throw new BusinessException("主机已禁用, 无法打开终端");
        }

        HostAccount account = hostAccountMapper.selectById(accountId);
        if (account == null || !hostId.equals(account.getHostId())) {
            // 归属校验不能省: 防止拿 A 主机的 hostId 配 B 主机的 accountId 越权开 shell
            throw new BusinessException("账号不存在或不属于该主机");
        }

        return new OpenRequest(
                user,
                hostId,
                host.getIp(),
                host.getSshPort(),
                accountId,
                account.getUsername(),
                clientIp
        );
    }
}
