package io.github.alablan.stoneplus.systemd.service.internal;

import io.github.alablan.stoneplus.common.exception.BusinessException;
import io.github.alablan.stoneplus.common.response.ResultCode;
import io.github.alablan.stoneplus.systemd.dto.SystemdUnitEntry;
import io.github.alablan.stoneplus.host.entity.Host;
import io.github.alablan.stoneplus.host.entity.HostAccount;
import io.github.alablan.stoneplus.host.mapper.HostAccountMapper;
import io.github.alablan.stoneplus.host.mapper.HostMapper;
import io.github.alablan.stoneplus.host.service.HostCredentialService;
import io.github.alablan.stoneplus.ssh.core.HostIdentity;
import io.github.alablan.stoneplus.ssh.core.JschSshConnection;
import io.github.alablan.stoneplus.ssh.core.SshConnection;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * systemd unit 状态探测器.
 * <p>
 * 执行 {@code systemctl show -p ...} 并解析为 {@link SystemdUnitSnapshot}.
 * 探测永远无 sudo (show 无需特权, NORMAL 账号可执行).
 * <p>
 * 两种入口 (双入口形态对齐 {@code ProcessHealthChecker.probe}):
 * <ul>
 *     <li>{@link #probe(SshConnection, String)} — 复用已建立连接 (异步 op 内)</li>
 *     <li>{@link #probe(String, String, String)} — 自建连接跑完即关 (同步端点 / 纳管校验用)</li>
 * </ul>
 *
 * <h2>失败语义</h2>
 * exec 抛异常 / exit != 0 (e.g. 非 systemd 主机 systemctl 不存在 → 127) →
 * 抛 {@link SystemdProbeException}, 由调用方决定降级策略
 * (核心原则: 探测失败不改业务态, 等下次同步自愈).
 * <p>
 * 务必区分两类"没拿到想要的结果":
 * <ul>
 *     <li><strong>探测失败</strong> ({@link SystemdProbeException}) — 平台拿不到信息, 当前状态不可信</li>
 *     <li><strong>探测成功但 unit 不存在</strong> (LoadState=not-found) — 信息是可信的,
 *         答案就是 UNTRACKED. 不要当失败, 交给
 *         {@link SystemdCommands#mapState} 映射后落库</li>
 * </ul>
 *
 * @author Yanglf
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class SystemdProber {

    private final HostMapper hostMapper;
    private final HostAccountMapper accountMapper;
    private final HostCredentialService credentialService;

    /**
     * 自建连接探测 (同步入口) — 手动探活端点 / 纳管时校验 unit 存在性用, 跑完即关.
     * <p>
     * 与 {@link #probe(SshConnection, String)} 的差异: 本方法内部建连接,
     * 异步 op 走 Pipeline 注入连接的版本.
     *
     * @param hostId    主机 ID
     * @param accountId SSH 账号 ID (须归属该主机)
     * @param unitName  unit 名
     * @throws BusinessException      host/account 校验失败 / 密码解密失败 / SSH 连接异常
     * @throws SystemdProbeException  连接建起来了但 systemctl 执行失败 (非 systemd 主机等)
     */
    public SystemdUnitSnapshot probe(String hostId, String accountId, String unitName) {
        ConnectionSpec spec = resolveConnection(hostId, accountId);
        try (JschSshConnection conn = spec.open()) {
            return probe(conn, unitName);
        } catch (SystemdProbeException e) {
            // 连接已建但 systemctl 失败 (非 systemd 主机 / systemctl 报错) — 原样上抛由调用方降级
            throw e;
        } catch (BusinessException e) {
            throw e;
        } catch (Exception e) {
            log.error("[systemd probe] SSH 异常: identity={} unit={}", spec.identity(), unitName, e);
            throw new BusinessException(ResultCode.HOST_EXEC_FAILED,
                    "探活 SSH 异常: " + e.getMessage());
        }
    }

    /**
     * 同步列举远端主机上的全部 service unit — 纳管创建页"选 unit"的候选来源.
     * <p>
     * 跑两条命令并合并 (纳管页是低频操作, 两条本地 DBus 查询开销可接受):
     * <ol>
     *     <li>{@code list-units --all} — 拿运行状态 (active/sub/description),
     *         但<strong>漏掉</strong>已安装却从未加载的 unit</li>
     *     <li>{@code list-unit-files} — 补上那些未加载的 unit (如刚装的 disabled 服务),
     *         并给已有条目补 {@code unitFileState}</li>
     * </ol>
     * 结果按 unit 名排序, 便于前端稳定渲染.
     *
     * @param hostId    主机 ID
     * @param accountId SSH 账号 ID (须归属该主机)
     * @throws BusinessException     host/account 校验失败 / 密码解密失败 / SSH 连接异常
     * @throws SystemdProbeException 连接建起来了但 systemctl 执行失败 (非 systemd 主机等)
     */
    public List<SystemdUnitEntry> discoverUnits(String hostId, String accountId) {
        ConnectionSpec spec = resolveConnection(hostId, accountId);
        try (JschSshConnection conn = spec.open()) {
            Map<String, SystemdUnitEntry> units = SystemdCommands.parseListUnits(
                    execOrThrow(conn, SystemdCommands.buildListUnitsCommand()));
            Map<String, String> fileStates = SystemdCommands.parseListUnitFiles(
                    execOrThrow(conn, SystemdCommands.buildListUnitFilesCommand()));
            return mergeUnitSources(units, fileStates);
        } catch (SystemdProbeException e) {
            throw e;
        } catch (BusinessException e) {
            throw e;
        } catch (Exception e) {
            log.error("[systemd discover] SSH 异常: identity={}", spec.identity(), e);
            throw new BusinessException(ResultCode.HOST_EXEC_FAILED,
                    "枚举 unit SSH 异常: " + e.getMessage());
        }
    }

    /**
     * 合并两个来源: list-units 的条目补 unitFileState, list-unit-files 独有的条目
     * 以"未加载"形态补入 (active/sub/description 为 null — 见 {@link SystemdUnitEntry}).
     */
    private static List<SystemdUnitEntry> mergeUnitSources(Map<String, SystemdUnitEntry> units,
                                                           Map<String, String> fileStates) {
        Map<String, SystemdUnitEntry> merged = new LinkedHashMap<>(units);
        for (Map.Entry<String, String> e : fileStates.entrySet()) {
            String unit = e.getKey();
            String fileState = e.getValue();
            SystemdUnitEntry existing = merged.get(unit);
            if (existing == null) {
                // 只在 unit-files 里出现: 已安装但从未被 systemd 加载
                merged.put(unit, new SystemdUnitEntry(unit, null, null, null, fileState, null));
            } else {
                merged.put(unit, new SystemdUnitEntry(unit, existing.loadState(),
                        existing.activeState(), existing.subState(), fileState, existing.description()));
            }
        }
        return merged.values().stream()
                .sorted(Comparator.comparing(SystemdUnitEntry::unitName))
                .toList();
    }

    /** 执行枚举命令; exit != 0 → SystemdProbeException (非 systemd 主机 exit 127 等) */
    private static String execOrThrow(SshConnection conn, String cmd) {
        SshConnection.CommandResult r;
        try {
            r = conn.exec(cmd, SystemdCommands.LIST_UNITS_TIMEOUT_MS);
        } catch (Exception e) {
            throw new SystemdProbeException("systemctl list 执行异常: " + e.getMessage(), e);
        }
        if (!r.isSuccess()) {
            throw new SystemdProbeException("systemctl list 失败: exit=" + r.exitCode()
                    + " stderr=" + r.stderr());
        }
        return r.stdout();
    }

    /**
     * 解析 host + account 为连接要素 (建连接前的统一校验入口).
     *
     * @throws BusinessException host 不存在 / account 不存在 / account 不归属该 host / 密码解密失败
     */
    private ConnectionSpec resolveConnection(String hostId, String accountId) {
        Host host = hostMapper.selectById(hostId);
        if (host == null) {
            throw new BusinessException(ResultCode.HOST_NOT_FOUND);
        }
        HostAccount account = accountMapper.selectById(accountId);
        if (account == null) {
            throw new BusinessException(ResultCode.HOST_ACCOUNT_NOT_FOUND);
        }
        if (!account.getHostId().equals(hostId)) {
            throw new BusinessException(ResultCode.PROCESS_MANAGED_ACCOUNT_NOT_BELONG);
        }
        Integer sshPort = host.getSshPort() != null ? host.getSshPort() : 22;
        HostIdentity identity = new HostIdentity(account.getIp(), account.getUsername(), sshPort);
        String password = credentialService.getDecryptedPassword(account.getIp(), account.getUsername());
        if (password == null) {
            throw new BusinessException(ResultCode.PASSWORD_DECRYPT_FAILED,
                    "无法解密账号密码: " + account.getUsername());
        }
        return new ConnectionSpec(identity, password);
    }

    /** 连接要素 (身份 + 已解密密码) — 折叠 probe / discoverUnits 的公共前置校验. */
    private record ConnectionSpec(HostIdentity identity, String password) {
        JschSshConnection open() {
            return new JschSshConnection(identity, password);
        }
    }

    /**
     * 复用连接探测单个 unit.
     *
     * @throws SystemdProbeException exec 异常或 exit != 0
     */
    public SystemdUnitSnapshot probe(SshConnection connection, String unitName) {
        String cmd = SystemdCommands.buildShowCommand(unitName);
        SshConnection.CommandResult r;
        try {
            r = connection.exec(cmd, SystemdCommands.SHOW_TIMEOUT_MS);
        } catch (Exception e) {
            throw new SystemdProbeException("systemctl show exec 异常: " + e.getMessage(), e);
        }
        if (!r.isSuccess()) {
            // not-found 仍 exit 0; exit != 0 → 非 systemd 主机 (127) / systemctl 报错等
            throw new SystemdProbeException("systemctl show 失败: exit=" + r.exitCode()
                    + " stderr=" + r.stderr());
        }
        return SystemdCommands.parseShowOutput(r.stdout());
    }

    /**
     * 探测失败 (SSH/命令层, 非业务态问题).
     */
    public static class SystemdProbeException extends RuntimeException {
        public SystemdProbeException(String message) {
            super(message);
        }

        public SystemdProbeException(String message, Throwable cause) {
            super(message, cause);
        }
    }
}
