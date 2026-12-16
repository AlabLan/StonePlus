package io.github.alablan.stoneplus.file.service;

import io.github.alablan.stoneplus.common.exception.BusinessException;
import io.github.alablan.stoneplus.common.response.ResultCode;
import io.github.alablan.stoneplus.file.dto.FileScope;
import io.github.alablan.stoneplus.file.dto.ScopeKind;
import io.github.alablan.stoneplus.common.util.ShellQuote;
import io.github.alablan.stoneplus.file.transport.RemoteFileTransport;
import io.github.alablan.stoneplus.file.transport.RemoteFileTransportFactory;
import io.github.alablan.stoneplus.host.entity.Host;
import io.github.alablan.stoneplus.host.entity.HostAccount;
import io.github.alablan.stoneplus.host.entity.HostStatus;
import io.github.alablan.stoneplus.host.mapper.HostAccountMapper;
import io.github.alablan.stoneplus.host.mapper.HostMapper;
import io.github.alablan.stoneplus.process.entity.ProcessManaged;
import io.github.alablan.stoneplus.process.mapper.ProcessManagedMapper;
import io.github.alablan.stoneplus.ssh.core.HostIdentity;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

import java.time.Duration;

/**
 * 入口 → root + allowEscape (SPEC_FILE_MANAGEMENT §2).
 * <p>
 * 两个入口是一个概念的两个配置: 主机入口 root=账号 home 且可越界; 服务入口
 * root=process_managed.deploy_path 且锁死. 解析失败策略两者不同:
 * <ul>
 *     <li>HOST: home 解析失败 → 降级 getent → 再降级 "/" + homeUnresolved 标记</li>
 *     <li>PROCESS_DEPLOY: 部署路径为空/相对 → <b>拒绝进入</b> (不降级 — 纳管配置不完整
 *         静默降级为 "/" 等于给服务入口开了越界大门, 绝不允许)</li>
 * </ul>
 *
 * @author Yanglf
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class FileScopeResolver {

    private final HostMapper hostMapper;
    private final HostAccountMapper accountMapper;
    private final ProcessManagedMapper processManagedMapper;
    private final RemoteFileTransportFactory transportFactory;
    private final io.github.alablan.stoneplus.config.StonePlusProperties properties;

    /** 探测命令超时 (getent 降级用) */
    private Duration probeTimeout() {
        return properties.getFile().getProbeTimeout();
    }

    /**
     * 解析入口作用域 — 顺带做 host 存在 / 非 DISABLED / 账号归属校验 (与 TerminalAccessService 同口径).
     *
     * @param hostId    主机 id
     * @param accountId SSH 账号 id
     * @param scope     HOST | PROCESS_DEPLOY
     * @param scopeId   服务入口时的 processManagedId
     */
    public FileScope resolve(String hostId, String accountId, String scope, String scopeId) {
        ScopeKind kind = parseKind(scope);
        Host host = hostMapper.selectById(hostId);
        if (host == null) {
            throw new BusinessException(ResultCode.HOST_NOT_FOUND);
        }
        if (host.getStatus() == HostStatus.DISABLED) {
            throw new BusinessException(ResultCode.FILE_OPERATION_FAILED, "主机已禁用, 不可进行文件操作");
        }
        HostAccount account = accountMapper.selectById(accountId);
        if (account == null) {
            throw new BusinessException(ResultCode.HOST_ACCOUNT_NOT_FOUND);
        }
        if (!hostId.equals(account.getHostId())) {
            throw new BusinessException(ResultCode.FILE_OPERATION_FAILED, "账号不属于指定主机");
        }
        HostIdentity identity = new HostIdentity(host.getIp(), account.getUsername(), host.getSshPort());

        return switch (kind) {
            case HOST -> resolveHostScope(hostId, accountId, identity, account.getAccountType());
            case PROCESS_DEPLOY -> resolveProcessScope(hostId, accountId, scopeId, identity, account.getAccountType());
        };
    }

    /** 主机入口: root = 登录默认目录 (canonicalPath(".")), 三级降级 */
    private FileScope resolveHostScope(String hostId, String accountId, HostIdentity identity,
                                       io.github.alablan.stoneplus.host.entity.AccountType accountType) {
        String root = null;
        try (RemoteFileTransport transport = transportFactory.open(identity)) {
            root = safeHome(transport, identity.user());
        } catch (BusinessException e) {
            // 连接/认证失败是真实故障 — 不降级, 直接暴露给用户
            throw e;
        } catch (Exception e) {
            log.warn("[file] 主机入口根目录解析异常: {}", e.toString());
        }
        boolean homeUnresolved = false;
        if (root == null || root.isBlank() || !root.startsWith("/")) {
            root = "/";
            homeUnresolved = true;
        }
        return new FileScope(hostId, accountId, normalizeRoot(root), true, ScopeKind.HOST, homeUnresolved,
                identity, accountType);
    }

    /** 登录默认目录 → getent 降级 (同一连接内, SPEC §2.3) */
    private String safeHome(RemoteFileTransport transport, String username) {
        try {
            String home = transport.canonicalPath(".");
            if (home != null && home.startsWith("/")) {
                return home;
            }
        } catch (Exception e) {
            log.debug("[file] canonicalPath(\".\") 解析 home 失败: {}", e.toString());
        }
        try {
            // MINA SftpClient 没有 pwd(), canonicalPath(".") 是等效写法; 某些受限 shell 下
            // 仍可能失败 — getent passwd 是第二级降级 (SPEC §1.3.3 注)
            var r = transport.exec("getent passwd " + ShellQuote.quote(username) + " | cut -d: -f6", probeTimeout());
            if (r.exitOk()) {
                String home = r.stdout().trim();
                if (home.startsWith("/")) {
                    return home;
                }
            }
        } catch (Exception e) {
            log.debug("[file] getent 解析 home 失败: {}", e.toString());
        }
        return null;
    }

    /** 服务入口: root = process_managed.deploy_path, 锁死 */
    private FileScope resolveProcessScope(String hostId, String accountId, String scopeId, HostIdentity identity,
                                         io.github.alablan.stoneplus.host.entity.AccountType accountType) {
        if (scopeId == null || scopeId.isBlank()) {
            throw new BusinessException(ResultCode.FILE_PATH_INVALID, "服务入口必须提供 scopeId (通用服务纳管 id)");
        }
        ProcessManaged process = processManagedMapper.selectById(scopeId);
        if (process == null) {
            throw new BusinessException(ResultCode.FILE_OPERATION_FAILED, "通用服务纳管不存在或已被删除");
        }
        if (!hostId.equals(process.getHostId())) {
            throw new BusinessException(ResultCode.FILE_OPERATION_FAILED, "通用服务不属于指定主机");
        }
        String deployPath = process.getDeployPath();
        if (deployPath == null || deployPath.isBlank() || !deployPath.startsWith("/")) {
            // 拒绝进入, 不降级 — 部署路径为空说明纳管配置不完整 (SPEC §2.1)
            throw new BusinessException(ResultCode.FILE_SCOPE_UNRESOLVED,
                    "通用服务的部署路径为空或非法, 无法进入文件管理");
        }
        return new FileScope(hostId, accountId, normalizeRoot(deployPath), false, ScopeKind.PROCESS_DEPLOY,
                false, identity, accountType);
    }

    private ScopeKind parseKind(String scope) {
        try {
            return ScopeKind.valueOf(scope);
        } catch (Exception e) {
            throw new BusinessException(ResultCode.FILE_PATH_INVALID, "scope 必须是 HOST 或 PROCESS_DEPLOY");
        }
    }

    /** root 统一无尾部斜杠 (根 "/" 除外) */
    private String normalizeRoot(String root) {
        if (root.length() > 1 && root.endsWith("/")) {
            return root.substring(0, root.length() - 1);
        }
        return root;
    }
}
