package io.github.alablan.stoneplus.process.service.internal;

import io.github.alablan.stoneplus.common.exception.BusinessException;
import io.github.alablan.stoneplus.file.transport.RemoteFileTransport;
import io.github.alablan.stoneplus.file.transport.RemoteFileTransportFactory;
import io.github.alablan.stoneplus.host.entity.Host;
import io.github.alablan.stoneplus.host.entity.HostAccount;
import io.github.alablan.stoneplus.host.entity.HostStatus;
import io.github.alablan.stoneplus.host.mapper.HostAccountMapper;
import io.github.alablan.stoneplus.host.mapper.HostMapper;
import io.github.alablan.stoneplus.process.dto.DeployPathCheckResult;
import io.github.alablan.stoneplus.ssh.core.HostIdentity;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.apache.sshd.sftp.common.SftpConstants;
import org.apache.sshd.sftp.common.SftpException;
import org.springframework.stereotype.Component;

/**
 * 部署目录探测器 (2026-09-10, 表单辅助能力) — 复用文件管理的建连 + SFTP stat.
 * <p>
 * <strong>纯辅助, 不拦截保存</strong>: create/update 保存链路不调用本类, 检测由用户
 * 在表单点「检测目录」按钮触发, 结果只是提示信息. 设计取舍 (用户拍板):
 * <ul>
 *     <li>主机连不上 → UNREACHABLE (纳管草稿的本意是"先录后用", 机器暂时离线不能挡录入);</li>
 *     <li>目录存在但账号无权 → NO_ACCESS ("存在"是客观事实, 权限问题只提示);</li>
 *     <li>确认不存在 → NOT_FOUND (唯一真正"查有实据"的负面结果).</li>
 * </ul>
 * <p>
 * 复用说明: {@link RemoteFileTransportFactory#open} 现查凭据建连 (每次新建连接用完即关,
 * 与 testPatterns 每次自建连接同模式, CRUD 低频可接受); stat 对目录/软链 (跟随) 均有效.
 * 顺带补绝对路径校验 — 文件管理服务入口对相对路径"拒绝进入", 提前到检测时提示.
 *
 * @author Yanglf
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class DeployPathProbe {

    private final RemoteFileTransportFactory factory;
    private final HostMapper hostMapper;
    private final HostAccountMapper accountMapper;

    /**
     * 检测部署目录 — 五态结果 + 用户可读文案, 任何情况都不抛异常 (结果即提示).
     */
    public DeployPathCheckResult check(String hostId, String accountId, String deployPath) {
        String path = deployPath == null ? "" : deployPath.trim();
        if (!path.startsWith("/")) {
            return new DeployPathCheckResult(DeployPathCheckResult.Status.INVALID,
                    "部署路径必须是绝对路径（以 / 开头），否则文件管理的服务入口将无法打开该目录");
        }

        // 归属校验 (对齐 FileScopeResolver 语义: host 存在 + 非 DISABLED + 账号归属本机)
        Host host = hostMapper.selectById(hostId);
        if (host == null || host.getStatus() == HostStatus.DISABLED) {
            return new DeployPathCheckResult(DeployPathCheckResult.Status.INVALID,
                    "主机不存在或已禁用，无法检测");
        }
        HostAccount account = accountMapper.selectById(accountId);
        if (account == null || !hostId.equals(account.getHostId())) {
            return new DeployPathCheckResult(DeployPathCheckResult.Status.INVALID,
                    "账号不存在或不属于该主机，无法检测");
        }

        HostIdentity identity = new HostIdentity(host.getIp(), account.getUsername(), host.getSshPort());
        try (RemoteFileTransport transport = factory.open(identity)) {
            transport.stat(path);
            return new DeployPathCheckResult(DeployPathCheckResult.Status.EXISTS,
                    "部署目录存在，当前账号 " + account.getUsername() + " 可访问");
        } catch (SftpException e) {
            if (e.getStatus() == SftpConstants.SSH_FX_NO_SUCH_FILE) {
                return new DeployPathCheckResult(DeployPathCheckResult.Status.NOT_FOUND,
                        "远端主机上不存在该目录，请检查拼写（注意大小写与尾部路径）");
            }
            if (e.getStatus() == SftpConstants.SSH_FX_PERMISSION_DENIED) {
                return new DeployPathCheckResult(DeployPathCheckResult.Status.NO_ACCESS,
                        "目录存在，但当前账号 " + account.getUsername()
                                + " 无权访问（不影响保存，但文件管理的服务入口可能无法打开该目录）");
            }
            log.info("[deployPathProbe] 检测异常: host={} path={} status={}", host.getIp(), path, e.getStatus());
            return new DeployPathCheckResult(DeployPathCheckResult.Status.UNREACHABLE,
                    "未能校验（远端返回 SFTP 错误 " + e.getStatus() + "），不影响保存");
        } catch (BusinessException e) {
            // factory.open 的连接/认证失败三要素文案直接透出
            return new DeployPathCheckResult(DeployPathCheckResult.Status.UNREACHABLE,
                    "未能校验（" + e.getMessage() + "），不影响保存");
        } catch (Exception e) {
            log.info("[deployPathProbe] 检测异常: host={} path={} error={}", host.getIp(), path, e.toString());
            return new DeployPathCheckResult(DeployPathCheckResult.Status.UNREACHABLE,
                    "未能校验（远端连接异常），不影响保存");
        }
    }
}
