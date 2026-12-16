package io.github.alablan.stoneplus.process.service.internal;

import io.github.alablan.stoneplus.common.exception.BusinessException;
import io.github.alablan.stoneplus.common.response.ResultCode;
import io.github.alablan.stoneplus.host.entity.Host;
import io.github.alablan.stoneplus.host.entity.HostAccount;
import io.github.alablan.stoneplus.host.mapper.HostAccountMapper;
import io.github.alablan.stoneplus.host.mapper.HostMapper;
import io.github.alablan.stoneplus.host.service.HostCredentialService;
import io.github.alablan.stoneplus.process.command.ProcessMatchCommandBuilder;
import io.github.alablan.stoneplus.process.dto.PortBinding;
import io.github.alablan.stoneplus.process.entity.LastChangeCode;
import io.github.alablan.stoneplus.process.entity.ProcessBusinessState;
import io.github.alablan.stoneplus.process.entity.ProcessManaged;
import io.github.alablan.stoneplus.ssh.core.HostIdentity;
import io.github.alablan.stoneplus.ssh.core.JschSshConnection;
import io.github.alablan.stoneplus.ssh.core.SshConnection;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

import java.time.Instant;
import java.util.List;

/**
 * 进程探活 — 在<strong>已有 SSH 连接</strong>上执行健康检查 (v2).
 * <p>
 * 探活语义 (SPEC §10.2):
 * <ol>
 *     <li>防御: 非 ACTIVE 或 mainPid 为空 → {@link HealthStatus#SKIPPED}</li>
 *     <li>{@code kill -0 <pid>} 存活探测 + {@code ps -o stat=} 僵尸检查 (stat 首字符 Z 视同死,
 *         2026-09-04 — 僵尸 kill -0 仍返回 0, 不补查会把"已死未收尸"误判为存活)</li>
 *     <li>存活 → 身份比对 (start_time 主判据 + user 辅助):
 *         <ul>
 *             <li>绑定 {@code process_start_time} 非空且与 /proc 读到的不一致 → PID 被复用 / 进程重启 → 视同"死"走特征匹配</li>
 *             <li>绑定 start_time 为空 (v1 confirm-bind 未写) → 降级比 user; 两者都空 → 保守视为健康</li>
 *             <li>一致 → {@link HealthStatus#ALIVE}</li>
 *         </ul>
 *     </li>
 *     <li>死 / 漂移 → 特征匹配:
 *         <ul>
 *             <li>候选=0 → {@link HealthStatus#FAILED} ({@link LastChangeCode#PROCESS_DIED})</li>
 *             <li>候选=1 → {@link HealthStatus#REBIND} ({@link LastChangeCode#BIND_REBIND_DRIFT}, 自动重绑保持 ACTIVE)</li>
 *             <li>候选=N → {@link HealthStatus#DRIFT_MULTI} ({@link LastChangeCode#PROCESS_DRIFT_MULTI}, 转 UNTRACKED 追踪丢失)</li>
 *         </ul>
 *     </li>
 * </ol>
 *
 * <h2>与 ProcessPatternMatcher 的关系</h2>
 * {@code matcher.match()} 每次都新建连接, 不适合探活 (连接浪费). 本类复用调用方传入的
 * {@link SshConnection}: kill -0 + 身份读取 + 特征匹配全走同一连接; 特征匹配直接复用
 * {@link ProcessMatchCommandBuilder#buildMatchCommand} + {@link #parseCandidates}
 * (同包, 包内可见性可访问).
 *
 * <h2>身份比对降级策略</h2>
 * v1 confirm-bind 未写 process_start_time (代码注释"留 v2"), 大量存量记录 start_time 为 null.
 * 探活时必须容忍: start_time 缺失 → user 比对; user 也缺失 → 无法比对, 保守视为健康
 * (不误杀; ALIVE 时由 ResultHandler 顺带补写缺失身份字段).
 *
 * @author Yanglf
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class ProcessHealthChecker {

    /**
     * 远端 {@code kill -0} 探活命令输出文本标记 (与 {@link #isAlive} 内的命令字符串配对).
     * <p>
     * 同时被 {@code ProcessStopOperation} / {@code ProcessRestartOperation} 复用, 集中在此
     * 避免 3 处独立拼写漂移.
     */
    public static final String ALIVE_MARKER = "ALIVE";

    private final HostMapper hostMapper;
    private final HostAccountMapper hostAccountMapper;
    private final HostCredentialService credentialService;
    private final io.github.alablan.stoneplus.config.StonePlusProperties properties;
    /** 判断级匹配核心 (matchCore) — 探活漂移分支与 start 轮询共用同一实现 */
    private final ProcessPatternMatcher patternMatcher;

    /** 探测小命令单条超时 (kill -0 / stat / ps / 匹配命令, 配置 probe-timeout) */
    private long probeTimeoutMs() {
        return properties.getProcess().getProbeTimeout().toMillis();
    }

    /**
     * 探活入口 (手动探活端点用) — 自建连接, 跑完即关.
     * <p>
     * 与 {@link #probe(SshConnection, ProcessManaged)} 的差异: 本方法内部建连接,
     * 异步 op 走 Pipeline 注入连接的版本.
     *
     * @param process 纳管记录
     * @return 探活结果
     * @throws BusinessException host/account 校验或 SSH 失败
     */
    public HealthCheckOutcome probe(ProcessManaged process) {
        Host host = hostMapper.selectById(process.getHostId());
        if (host == null) {
            throw new BusinessException(ResultCode.HOST_NOT_FOUND);
        }
        HostAccount account = hostAccountMapper.selectById(process.getAccountId());
        if (account == null) {
            throw new BusinessException(ResultCode.HOST_ACCOUNT_NOT_FOUND);
        }
        if (!account.getHostId().equals(process.getHostId())) {
            throw new BusinessException(ResultCode.PROCESS_MANAGED_ACCOUNT_NOT_BELONG);
        }
        Integer sshPort = host.getSshPort() != null ? host.getSshPort() : 22;
        HostIdentity identity = new HostIdentity(account.getIp(), account.getUsername(), sshPort);
        String password = credentialService.getDecryptedPassword(account.getIp(), account.getUsername());
        if (password == null) {
            throw new BusinessException(ResultCode.PASSWORD_DECRYPT_FAILED,
                    "无法解密账号密码: " + account.getUsername());
        }
        try (JschSshConnection conn = new JschSshConnection(identity, password)) {
            return probe(conn, process);
        } catch (BusinessException e) {
            throw e;
        } catch (Exception e) {
            log.error("[probe] SSH 异常: identity={}", identity, e);
            throw new BusinessException(ResultCode.HOST_EXEC_FAILED,
                    "探活 SSH 异常: " + e.getMessage());
        }
    }

    /**
     * 探活结果.
     *
     * @param status     健康状态判定
     * @param matchCount 特征匹配候选数 (ALIVE/SKIPPED 时为 0 或 -1, 无意义)
     * @param winner     候选=1 时的胜出候选 (REBIND 时非空)
     * @param meta       /proc 身份元数据 (REBIND 时由调用方另读, 此处可能 null)
     * @param message    人类可读说明 (落 last_change_message)
     */
    public record HealthCheckOutcome(
            HealthStatus status,
            int matchCount,
            ProcessCandidate winner,
            ProcessCandidate.Meta meta,
            String message
    ) {
        /** 无候选场景快捷构造 (matchCount 固定 -1 表示未匹配) */
        public static HealthCheckOutcome of(HealthStatus status, String message) {
            return new HealthCheckOutcome(status, -1, null, null, message);
        }
    }

    /** 探活状态判定 */
    public enum HealthStatus {
        /** 非 ACTIVE / mainPid 为空 → 跳过 (不落库) */
        SKIPPED,
        /** PID 存活且身份一致 → 保持 ACTIVE */
        ALIVE,
        /** PID 死 + 候选=1 → 自动重绑, 保持 ACTIVE */
        REBIND,
        /** PID 死 + 候选=0 → FAILED */
        FAILED,
        /** PID 死 + 候选=N → UNTRACKED (追踪丢失, 漂移检测) */
        DRIFT_MULTI
    }

    /**
     * 探活入口 — 必须传入<strong>已建立</strong>的连接 (异步 task 由 Pipeline 注入,
     * 手动探活端点自建).
     *
     * @param conn     已连接的 SSH 连接 (探活全程复用, 不新建)
     * @param process  纳管记录 (含业务态 / mainPid / matchPatterns / 身份字段)
     * @return 探活结果 (SKIPPED 时调用方不落库)
     * @throws BusinessException 命令执行失败 (marker 缺失) 时抛出, 由调用方决定失败语义
     */
    public HealthCheckOutcome probe(SshConnection conn, ProcessManaged process) {
        // ① 防御: 探活只对 ACTIVE 有意义
        if (process.getBusinessState() != ProcessBusinessState.ACTIVE
                || process.getMainPid() == null || process.getMainPid() <= 0) {
            return HealthCheckOutcome.of(HealthStatus.SKIPPED,
                    "当前状态无需探活（state=" + process.getBusinessState()
                            + ", PID=" + pidText(process.getMainPid()) + "）。");
        }

        int pid = process.getMainPid();

        // ② kill -0 存活探测
        boolean alive = isAlive(conn, pid);
        if (!alive) {
            log.info("[probe] {} PID={} 已死, 走特征匹配", process.getId(), pid);
            return matchBranch(conn, process);
        }

        // ③ 存活 → 身份比对
        IdentitySnapshot snap = readIdentity(conn, pid);
        if (identityMatched(process, snap)) {
            log.debug("[probe] {} PID={} 存活且身份一致", process.getId(), pid);
            // 携带完整身份快照: 供 ResultHandler 全量刷新身份字段 (修复历史 '-' cwd /
            // 缺失 start_time); startTime 是探活身份比对主判据, 补上后后续探活有据可比;
            // listeningPorts 由 readProcMetaOn 顺带采集, 重新包装时必须透传 (否则丢端口)
            ProcessCandidate.Meta full = readProcMetaOn(conn, pid);
            ProcessCandidate.Meta meta = new ProcessCandidate.Meta(
                    snap.user(), full.cwd(), full.startTime(), full.pinnedCmdline(),
                    full.listeningPorts());
            return new HealthCheckOutcome(HealthStatus.ALIVE, -1, null, meta,
                    "探活正常：进程运行中（PID=" + pid + "），身份验证一致。");
        }

        // 身份不符 → PID 被复用 / 进程重启 → 视同"死"走特征匹配 (可能重绑新 PID)
        log.info("[probe] {} PID={} 存活但身份漂移 (startTime/user 不符), 走特征匹配",
                process.getId(), pid);
        return matchBranch(conn, process);
    }

    // ============== 内部: 存活探测 ==============

    /**
     * {@code kill -0 <pid>} — 进程存在且可信号可达即 0.
     * <p>
     * <strong>僵尸进程盲区 (2026-09-04 修复, 生产主机 实证)</strong>: 父进程未
     * {@code wait()} 的僵尸 (stat=Z) 仍占进程表, {@code kill -0} 返回 0 — 但它已 exit,
     * 内存/fd/端口/cmdline/cwd 全部释放, 业务上是"死". 因此 kill -0 判活后追加
     * {@code ps -o stat=} 检查: 首字符 'Z' 视同死 (交给特征匹配裁决). stat 读不到/输出异常
     * → 保守按活处理 (走原身份比对路径, 行为向后兼容).
     * <p>
     * 2026-10-26 改 public: 停止命令链的 JVM 侧等死轮询
     * ({@code ProcessStopSupport}) 复用本判定 — 僵尸检查单份实现, 不再在
     * 远端 shell 里重复一份 (旧 mega chain 的 {@code ! ps | grep ^Z} 守卫已删).
     */
    public boolean isAlive(SshConnection conn, int pid) {
        SshConnection.CommandResult r = conn.exec(
                "kill -0 " + pid + " 2>/dev/null && echo ALIVE || echo DEAD", null, probeTimeoutMs());
        String out = r.stdout() == null ? "" : r.stdout();
        if (!out.contains(ALIVE_MARKER)) {
            return false;
        }
        // 僵尸检查: procps stat 首字符 'Z' 即僵尸 (修饰符如 "Zs" 仍以 Z 开头, 无误判歧义);
        // 空输出 = 命令缺失或进程恰在此刻消失 → 不判僵尸, 交给身份比对降级 (boundStart 非空时
        // 读不到 start 会走漂移分支, 语义自洽)
        String stat = execTrimmed(conn, "ps -o stat= -p " + pid + " 2>/dev/null");
        return stat == null || stat.isEmpty() || !stat.startsWith("Z");
    }

    // ============== 内部: 身份读取 ==============

    /** 进程身份快照 (读 /proc + ps, 单连接两条命令). */
    private record IdentitySnapshot(Instant startTime, String user) {}

    /**
     * 读当前 PID 身份:
     * <ul>
     *     <li>{@link ProcStartTime#buildCommand} (date +%s − ps etimes) → 启动 epoch → startTime (与绑定时同源)</li>
     *     <li>{@code ps -o user= -p <pid>} → user</li>
     * </ul>
     * 任一失败仅置 null (权限 / 竞态), 由比对逻辑降级处理.
     */
    private IdentitySnapshot readIdentity(SshConnection conn, int pid) {
        Long startEpoch = ProcStartTime.parseStartEpoch(
                execTrimmed(conn, ProcStartTime.buildCommand(pid)));
        String userOut = execTrimmed(conn, "ps -o user= -p " + pid + " 2>/dev/null");

        Instant startTime = startEpoch == null ? null : Instant.ofEpochSecond(startEpoch);
        String user = (userOut == null || userOut.isBlank() || "-".equals(userOut.trim()))
                ? null : userOut.trim();
        return new IdentitySnapshot(startTime, user);
    }

    private String execTrimmed(SshConnection conn, String command) {
        try {
            SshConnection.CommandResult r = conn.exec(command, null, probeTimeoutMs());
            if (r.stdout() == null) return null;
            int nl = r.stdout().indexOf('\n');
            return nl >= 0 ? r.stdout().substring(0, nl).trim() : r.stdout().trim();
        } catch (Exception e) {
            log.warn("[probe] 命令失败: cmd={} error={}", command, e.getMessage());
            return null;
        }
    }

    /**
     * 身份比对 (SPEC §3.7 v2 消费):
     * <ul>
     *     <li>绑定 start_time 非空 → 主判据: 与 /proc 读到的不一致 → 漂移</li>
     *     <li>绑定 start_time 为空 (v1 存量) → 降级 user 比对</li>
     *     <li>两者都无法比对 → 保守视为健康 (不误杀)</li>
     * </ul>
     */
    private boolean identityMatched(ProcessManaged process, IdentitySnapshot snap) {
        Instant boundStart = process.getProcessStartTime();
        if (boundStart != null) {
            if (snap.startTime() == null) {
                // 绑定时有记录但当前读不到: 视同漂移 (PID 可能已消失, 交给特征匹配裁决)
                log.warn("[probe] {} 绑定 startTime={} 但当前 /proc 读不到, 视为漂移",
                        process.getId(), boundStart);
                return false;
            }
            // 容差比对: now - etimes 有 ±1s 取整抖动 (ProcStartTime.START_TIME_TOLERANCE_SECONDS)
            return Math.abs(boundStart.getEpochSecond() - snap.startTime().getEpochSecond())
                    <= ProcStartTime.START_TIME_TOLERANCE_SECONDS;
        }
        // 绑定 start_time 缺失 → user 比对 (存量 v1 confirm-bind 记录)
        String boundUser = process.getProcessUser();
        if (boundUser != null && snap.user() != null) {
            return boundUser.equals(snap.user());
        }
        // 都缺失 → 无法比对, 保守健康
        log.debug("[probe] {} 身份字段缺失, 保守视为健康 (startTime={} user={})",
                process.getId(), boundStart, boundUser);
        return true;
    }

    // ============== 内部: 特征匹配分支 ==============

    /**
     * PID 死 / 漂移后的特征匹配分支 — 决定 REBIND / FAILED / DRIFT_MULTI.
     * <p>
     * v2 (2026-09-22): 三组特征 — 排除特征进 {@code grep -v} 链; 配置了工作目录特征时
     * 条件式补读 /proc cwd 并按前缀语义后过滤 (realCwd 读不到 = 不命中, 宁可失明不可误绑).
     * <p>
     * 2026-10-26 收敛双真相源: 判断级核心 (命令构造 → exec → marker 校验 → 解析 →
     * 条件式 cwd 过滤) 委托 {@link ProcessPatternMatcher#matchCore}, 传探活探测预算
     * (probeTimeout) — 与 start 轮询共用唯一实现, "必须同步两处"红线随之消失.
     * 本分支保留探活<strong>信封语义</strong>: 空 includes 降级为 FAILED outcome
     * (轮询场景不靠抛异常打断) + 三分裁决 + winner /proc meta.
     */
    private HealthCheckOutcome matchBranch(SshConnection conn, ProcessManaged process) {
        ProcessPatternSpec spec = ProcessPatternSpec.fromEntity(process);
        if (spec.includes().isEmpty()) {
            log.warn("[probe] {} match_patterns 为空, 无法匹配", process.getId());
            return HealthCheckOutcome.of(HealthStatus.FAILED,
                    "探活发现进程已退出（原 PID " + pidText(process.getMainPid())
                            + "），且未配置特征，无法自动接管，已标记为失败。请在「特征匹配」中配置特征后重新启动。");
        }

        List<ProcessCandidate> candidates = patternMatcher.matchCore(conn, spec, probeTimeoutMs());
        int count = candidates.size();
        log.info("[probe] {} PID 死后特征匹配候选={}", process.getId(), count);

        // 老 PID (绑定时的 main_pid) — message 里带出, 让用户看到"原进程 → 新进程"的接管对比
        String oldPidText = pidText(process.getMainPid());

        return switch (count) {
            case 0 -> HealthCheckOutcome.of(HealthStatus.FAILED,
                    "探活发现进程已退出（原 PID " + oldPidText + "），且未发现可接管的匹配进程，已标记为失败。");
            case 1 -> {
                ProcessCandidate winner = candidates.get(0);
                // 顺带在已有连接上读新 PID 的 /proc 元数据 (与 start 链路 readProcMeta 同源,
                // 失败仅 warn 不阻塞 — SPEC §3.7)
                ProcessCandidate.Meta meta = readProcMetaOn(conn, winner.pid());
                yield new HealthCheckOutcome(HealthStatus.REBIND, 1, winner, meta,
                        "探活发现进程已重启，已自动接管新进程（原 PID " + oldPidText
                                + " → 新 PID " + winner.pid() + "），服务保持运行中。");
            }
            default -> new HealthCheckOutcome(HealthStatus.DRIFT_MULTI, count, null, null,
                    "探活发现进程已重启，但特征匹配到 " + count
                            + " 个进程，无法确定唯一接管目标，已转入追踪丢失。请在「特征匹配」中调整特征后重新绑定。");
        };
    }

    // ============== 内部: /proc 元数据读取 (REBIND 用, 已有连接) ==============

    /**
     * 在已有连接上读 PID 的 /proc 元数据 (cwd / startTime / pinnedCmdline) + 监听端口.
     * <p>
     * 与 {@link ProcessPatternMatcher#readProcMeta} 同源 (该方法是新建连接版本);
     * 探活复用已有连接, 避免多余握手. user 字段由 winner 候选携带, 此处不读.
     * <p>
     * 监听端口三态: 命令失败 → null (未知); 成功但无端口 → 空列表 (无监听, 仅展示不参与判定).
     */
    private ProcessCandidate.Meta readProcMetaOn(SshConnection conn, int pid) {
        String cwd = execTrimmed(conn, "readlink /proc/" + pid + "/cwd 2>/dev/null");
        String cmdline = execTrimmed(conn,
                "cat /proc/" + pid + "/cmdline 2>/dev/null | tr '\\0' ' '");
        Long startEpoch = ProcStartTime.parseStartEpoch(
                execTrimmed(conn, ProcStartTime.buildCommand(pid)));
        Instant startTime = startEpoch == null ? null : Instant.ofEpochSecond(startEpoch);
        List<PortBinding> ports = readListeningPortsOn(conn, pid);
        return new ProcessCandidate.Meta(null, blankToNull(cwd), startTime, blankToNull(cmdline), ports);
    }

    /** 探活读 PID 的 TCP 监听端口 (ss → netstat fallback 链; 与 Matcher 同语义, 仅展示). */
    private List<PortBinding> readListeningPortsOn(SshConnection conn, int pid) {
        try {
            SshConnection.CommandResult r = conn.exec(
                    ProcessMatchCommandBuilder.buildReadListeningPortsCommand(), null, probeTimeoutMs());
            String stdout = r.stdout();
            if (stdout == null || stdout.isBlank()) {
                log.warn("[probe] ss -ltnp 无输出, 尝试 netstat fallback: pid={}", pid);
                return readListeningPortsNetstatFallback(conn, pid);
            }
            // ss 成功但输出无该 pid 行 = 确认无监听 → 空列表 (get(pid) 对缺席 pid 返回 null,
            // 会把「无监听」错成「未知」, 2026-11-10 修复); null 语义只留给 ss+netstat 全失败
            return ProcessMatchCommandBuilder.parseListeningPorts(stdout).getOrDefault(pid, List.of());
        } catch (Exception e) {
            log.warn("[probe] ss -ltnp 异常, 尝试 netstat fallback: pid={} error={}", pid, e.getMessage());
            return readListeningPortsNetstatFallback(conn, pid);
        }
    }

    /**
     * netstat fallback (ss 失败/无输出时降级); 仍无 → null (未知, 前端不显示端口).
     * <p>
     * 返回值: 成功且有端口 → 端口列表; 成功但目标 pid 无端口 → empty list; 失败 → null.
     */
    private List<PortBinding> readListeningPortsNetstatFallback(SshConnection conn, int pid) {
        try {
            SshConnection.CommandResult r = conn.exec(
                    ProcessMatchCommandBuilder.buildReadListeningPortsFallbackCommand(),
                    null, probeTimeoutMs());
            String stdout = r.stdout();
            if (stdout == null || stdout.isBlank()) {
                log.warn("[probe] netstat -ltnp 也无输出 (命令缺失?), 端口留 null: pid={}", pid);
                return null;
            }
            log.info("[probe] ss 不可用, 走 netstat fallback 成功: pid={}", pid);
            return ProcessMatchCommandBuilder.parseListeningPortsFromNetstat(stdout)
                    .getOrDefault(pid, List.of());
        } catch (Exception e) {
            log.warn("[probe] netstat -ltnp 异常, 端口留 null: pid={} error={}", pid, e.getMessage());
            return null;
        }
    }

    private static String blankToNull(String s) {
        return (s == null || s.isBlank() || "-".equals(s)) ? null : s;
    }

    /** PID 显示辅助: null → "-" (未绑定/已清场景, 避免 message 里出现 null 字样) */
    private static String pidText(Integer pid) {
        return pid == null ? "-" : String.valueOf(pid);
    }
}
