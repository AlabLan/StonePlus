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
import io.github.alablan.stoneplus.ssh.core.HostIdentity;
import io.github.alablan.stoneplus.ssh.core.JschSshConnection;
import io.github.alablan.stoneplus.ssh.core.SshConnection;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * 进程特征匹配 — 跑 ps+grep 链式过滤 + 解析 stdout.
 * <p>
 * 用于:
 * <ul>
 *     <li>实时测试 ({@code POST /process/{id}/test-patterns}) — UI 调特征时实时跑</li>
 *     <li>confirm-bind 服务端再匹 ({@code POST /process/{id}/confirm-bind}) — 候选=1 才绑 PID</li>
 * </ul>
 *
 * <h2>SSH 调用原则</h2>
 * <ul>
 *     <li>每次新建 {@link JschSshConnection}, 用完即关 (无连接池, 与 {@code ssh.core} 硬约束对齐)</li>
 *     <li>5s 超时 (小命令, {@code SPEC §6.3})</li>
 *     <li>不走 Pipeline / SshOperation — 不需要目标解析 / 命令日志 / 反压 (同步 HTTP 已在等)</li>
 * </ul>
 *
 * @author Yanglf
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class ProcessPatternMatcher {

    private final io.github.alablan.stoneplus.config.StonePlusProperties properties;

    private final HostMapper hostMapper;
    private final HostAccountMapper hostAccountMapper;
    private final HostCredentialService credentialService;

    /** 特征匹配命令单条超时 (配置 stone-plus.process.match-timeout, 历史默认 5s → 现 8s) */
    private long matchTimeoutMs() {
        return properties.getProcess().getMatchTimeout().toMillis();
    }

    /** 探测/元数据小命令单条超时 (kill -0 / ps / /proc 读, 配置 probe-timeout) */
    private long probeTimeoutMs() {
        return properties.getProcess().getProbeTimeout().toMillis();
    }

    /**
     * 跑特征匹配 (v2: 三组特征).
     * <p>
     * 完整流程:
     * <ol>
     *     <li>查 host (取 sshPort) + account (取 hostId 校验归属)</li>
     *     <li>解密密码 (AES-128-CBC, 与 SSH 框架同源)</li>
     *     <li>建 JschSshConnection (5s 超时)</li>
     *     <li>exec {@code ps | grep '...' | grep -v '...' ; echo DONE_MARKER} (包含链 + 排除链)</li>
     *     <li>解析 stdout: 跳过 DONE_MARKER 行, 按 ps 7 切列策略解析; 配置了工作目录特征时
     *     批量读 /proc cwd 并按前缀目录语义后过滤</li>
     *     <li>批量 enrich realCwd + 监听端口 (UI/confirm-bind 展示用)</li>
     *     <li>close 连接 (try-with-resources)</li>
     * </ol>
     *
     * @param hostId   主机 ID
     * @param accountId SSH 执行账号 ID
     * @param spec     三组特征 (includes 必填; excludes/cwdPattern 可空 — 统一由
     *                 {@link ProcessPatternSpec#fromEntity} 组装, 调用点不得自行拼装)
     * @return 候选列表 (空列表 = 无匹配)
     * @throws BusinessException 业务异常 (HOST_NOT_FOUND / HOST_ACCOUNT_NOT_FOUND /
     *                           HOST_ACCOUNT_NOT_BELONG / PATTERNS_EMPTY — includes 为空 /
     *                           SSH 执行失败)
     */
    public List<ProcessCandidate> match(String hostId, String accountId, ProcessPatternSpec spec) {
        requireIncludes(spec);

        Host host = hostMapper.selectById(hostId);
        if (host == null) {
            throw new BusinessException(ResultCode.HOST_NOT_FOUND);
        }
        HostAccount account = hostAccountMapper.selectById(accountId);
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

        log.debug("[match] ssh={} 跑命令: {}", identity,
                ProcessMatchCommandBuilder.buildMatchCommand(spec.includes(), spec.excludes()));

        try (JschSshConnection conn = new JschSshConnection(identity, password)) {
            // 自建连接版本: 复用连接执行匹配, 批量 enrich realCwd + 监听端口 (UI/confirm-bind 展示用)
            List<ProcessCandidate> candidates = match(conn, spec);
            candidates = enrichCwd(conn, candidates, matchTimeoutMs());
            // cwd 过滤放在 enrich 之后: enrichCwd 已填 realCwd, 直接按前缀语义过滤
            if (spec.hasCwdPattern()) {
                candidates = filterByCwdPattern(candidates, spec.cwdPattern());
            }
            return enrichListeningPorts(conn, candidates);
        } catch (BusinessException e) {
            throw e;
        } catch (Exception e) {
            log.error("[match] SSH 异常: identity={}", identity, e);
            throw new BusinessException(ResultCode.HOST_EXEC_FAILED,
                    "特征匹配 SSH 异常: " + e.getMessage());
        }
    }

    /**
     * 特征匹配 — 复用<strong>已有连接</strong> (start 预匹配/轮询, 探活漂移匹配同款语义).
     * <p>
     * 与 {@link #match(String, String, ProcessPatternSpec)} 的差异:
     * <ul>
     *     <li>不新建连接 (调用方已建立, 如 Pipeline 注入 / 同步端点自建)</li>
     *     <li>不校验 host/account (连接已建立即证明身份有效)</li>
     *     <li>不做无条件的 enrichCwd (轮询高频, 省一次批量读 /proc) — <strong>例外</strong>:
     *     配置了工作目录特征时条件式补读一次 (定稿决策 2026-09-22: cwdPattern 为 null 零开销
     *     维持现状, 非 null 才多一次小命令)</li>
     * </ul>
     * <p>
     * 超时口径: 本方法每条命令独立超时 (匹配 + 可选 cwd 读), 不与调用方的
     * EXEC_START 等单命令超时叠加; 总时长由调用方的轮询窗口 / 任务级超时兜底。
     *
     * @param conn 已连接的 SSH 连接
     * @param spec 三组特征 (includes 必填)
     * @return 候选列表 (空列表 = 无匹配)
     * @throws BusinessException includes 为空 / 命令执行失败 (marker 缺失)
     */
    public List<ProcessCandidate> match(SshConnection conn, ProcessPatternSpec spec) {
        return matchCore(conn, spec, matchTimeoutMs());
    }

    /**
     * 判断级匹配核心 (2026-10-26 收敛双真相源) — 命令构造 → exec → marker 校验 →
     * 解析 → 条件式 cwd 过滤, <strong>5 步唯一实现</strong>.
     * <p>
     * 消费方:
     * <ul>
     *     <li>{@link #match(SshConnection, ProcessPatternSpec)} (start 预匹配/轮询, matchTimeout)</li>
     *     <li>{@code ProcessHealthChecker.matchBranch} (探活漂移分支, 传 probeTimeout)</li>
     * </ul>
     * 信封语义 (空 includes 降级 / 返回形态 / winner meta / 展示级 enrich) 留在各调用方 —
     * 核心<em>不含</em>这些, 这是它与完整 match() 的边界.
     *
     * @param timeoutMs 单条命令超时 (匹配路径传 matchTimeout, 探活路径传 probeTimeout)
     * @throws BusinessException includes 为空 / 命令执行失败 (marker 缺失)
     */
    public List<ProcessCandidate> matchCore(SshConnection conn, ProcessPatternSpec spec, long timeoutMs) {
        requireIncludes(spec);
        String command = ProcessMatchCommandBuilder.buildMatchCommand(spec.includes(), spec.excludes());
        SshConnection.CommandResult r = conn.exec(command, null, timeoutMs);
        // 候选=0 时整条 ps | grep 管道 exit != 0, 但 stdout 仍含 DONE_MARKER (我们主动 echo);
        // 候选>=1 时 exit=0, stdout 也有 marker.
        // 只有"stdout 不含 marker"才算真失败 (命令未执行, 如 sshd 拒, 命令不存在, 超时无输出)
        if (r.stdout() == null || !r.stdout().contains(ProcessMatchCommandBuilder.DONE_MARKER)) {
            throw new BusinessException(ResultCode.HOST_EXEC_FAILED,
                    "特征匹配命令执行失败: exit=" + r.exitCode() + " stderr=" + r.stderr());
        }
        List<ProcessCandidate> candidates = parseCandidates(r.stdout());
        // 条件式 cwd 过滤: 仅在工作目录特征已配置时补读 /proc (否则零开销)
        if (spec.hasCwdPattern()) {
            candidates = applyCwdPattern(conn, candidates, spec.cwdPattern(), timeoutMs);
        }
        return candidates;
    }

    /** includes 为空统一拒绝 (纯排除/纯目录定义不出唯一进程, 防线不能松) */
    private static void requireIncludes(ProcessPatternSpec spec) {
        if (spec == null || spec.includes() == null || spec.includes().isEmpty()) {
            throw new BusinessException(ResultCode.PROCESS_MANAGED_PATTERNS_EMPTY,
                    "包含特征数组不能为空");
        }
    }

    /**
     * 批量补 realCwd 并按工作目录特征过滤 — 探活分支 ({@code ProcessHealthChecker.matchBranch})
     * 与轮询路径共用的唯一入口.
     *
     * @param timeoutMs 单条命令超时 (探活分支与匹配路径超时预算不同)
     */
    static List<ProcessCandidate> applyCwdPattern(
            SshConnection conn, List<ProcessCandidate> candidates, String cwdPattern, long timeoutMs) {
        return filterByCwdPattern(enrichCwd(conn, candidates, timeoutMs), cwdPattern);
    }

    /**
     * 工作目录特征后过滤 — 前缀目录语义, 权威值 realCwd (readlink /proc/&lt;pid&gt;/cwd).
     * <p>
     * realCwd 读不到 (无权限 / 进程属其他用户 / 读取失败) → <strong>不命中</strong>:
     * 宁可失明不可误绑 (定稿决策 2026-09-22 — 读不到说明大概率不是所选用户的进程).
     */
    static List<ProcessCandidate> filterByCwdPattern(
            List<ProcessCandidate> candidates, String cwdPattern) {
        return candidates.stream()
                .filter(c -> ProcessPatternSpec.matchesCwd(c.realCwd(), cwdPattern))
                .toList();
    }

    /**
     * 批量读取候选 PID 的真实 cwd, 填入 {@code realCwd} (ps 原值 {@code cwd} 保持不变).
     * <p>
     * 读失败 (权限 / /proc 不存在 / 超时) → realCwd 留 null, 不抛异常 (探活身份比对有 start_time 主判据).
     *
     * @param timeoutMs 单条命令超时 (探活分支与匹配路径超时预算不同)
     */
    static List<ProcessCandidate> enrichCwd(
            SshConnection conn, List<ProcessCandidate> candidates, long timeoutMs) {
        if (candidates.isEmpty()) return candidates;
        List<Integer> pids = candidates.stream().map(ProcessCandidate::pid).toList();
        try {
            SshConnection.CommandResult r = conn.exec(
                    ProcessMatchCommandBuilder.buildReadCwdCommand(pids), null, timeoutMs);
            Map<Integer, String> cwdMap = parseCwdBatch(r.stdout());
            return candidates.stream().map(c -> {
                String real = cwdMap.get(c.pid());
                if (real == null || real.isBlank() || "-".equals(real)) return c;
                return new ProcessCandidate(c.pid(), c.ppid(), c.user(), c.cwd(), real,
                        c.startTime(), c.etime(), c.cmdline(), c.listeningPorts());
            }).toList();
        } catch (Exception e) {
            log.warn("[match] 批量读 /proc/<pid>/cwd 失败, realCwd 留空: {}", e.getMessage());
            return candidates;
        }
    }

    /**
     * 批量读取候选 PID 的 TCP 监听端口, 填入 {@code listeningPorts}.
     * <p>
     * 采集链: {@code ss -ltnp} → fallback {@code netstat -ltnp}; 任一成功即用对应解析器,
     * 两者都无输出才端口留 null (未知, 不冒充"无监听"). 与 realCwd 同模式 — <strong>仅展示,
     * 不参与特征匹配 / 身份判定</strong>.
     * <p>
     * 语义:
     * <ul>
     *     <li>stdout 为空 (命令缺失 / 无权限 / 命令异常) → 端口留 null</li>
     *     <li>命令成功但某 pid 无端口 → 空列表 (确实无可见监听; 已知边界: 非特权账号看不到
     *     其他用户进程的监听, 也会表现为空)</li>
     * </ul>
     */
    private List<ProcessCandidate> enrichListeningPorts(SshConnection conn, List<ProcessCandidate> candidates) {
        if (candidates.isEmpty()) return candidates;
        Map<Integer, List<PortBinding>> portsMap =
                readListeningPortsWithFallback(conn, null, "[match]", matchTimeoutMs());
        if (portsMap == null) return candidates;  // 全部失败, 端口保持 null
        // 扫描成功 (portsMap != null) 但无该 pid 行 = 确认无监听 → 空列表 (旧实现 portsMap.get(pid)
        // 对缺席 pid 返回 null, 「无监听」恒错成「未知」, 2026-11-10 修复); null 留给全失败分支
        return candidates.stream().map(c -> new ProcessCandidate(c.pid(), c.ppid(), c.user(),
                c.cwd(), c.realCwd(), c.startTime(), c.etime(), c.cmdline(),
                portsMap.getOrDefault(c.pid(), List.of()))).toList();
    }

    /**
     * 监听端口采集 ss → netstat fallback 链 — 一次连接复用, 任一成功即用.
     *
     * @param conn       已建立连接
     * @param pid        仅日志用 (供探活路径打印); null 表示批量场景
     * @param prefix     日志前缀 (e.g. {@code "[match]"} / {@code "[probe]"}), 区分调用点
     * @param timeoutMs  单条命令超时 (ms), 调用方按场景传 (探活 5s / 匹配 8s)
     * @return pid → 端口列表; ss / netstat 均无输出或异常 → null (调用方保留原 listeningPorts=null)
     */
    private Map<Integer, List<PortBinding>> readListeningPortsWithFallback(
            SshConnection conn, Integer pid, String prefix, long timeoutMs) {
        // 1. 首选 ss
        try {
            SshConnection.CommandResult r = conn.exec(
                    ProcessMatchCommandBuilder.buildReadListeningPortsCommand(), null, timeoutMs);
            String stdout = r.stdout();
            if (stdout != null && !stdout.isBlank()) {
                return ProcessMatchCommandBuilder.parseListeningPorts(stdout);
            }
        } catch (Exception e) {
            log.warn("{} ss -ltnp 异常, 尝试 netstat fallback: {}", prefix, e.getMessage());
        }
        // 2. fallback netstat
        try {
            SshConnection.CommandResult r = conn.exec(
                    ProcessMatchCommandBuilder.buildReadListeningPortsFallbackCommand(),
                    null, timeoutMs);
            String stdout = r.stdout();
            if (stdout != null && !stdout.isBlank()) {
                log.info("{} ss 不可用, 走 netstat fallback 成功", prefix);
                return ProcessMatchCommandBuilder.parseListeningPortsFromNetstat(stdout);
            }
        } catch (Exception e) {
            log.warn("{} netstat -ltnp 异常, 端口留 null: {}", prefix, e.getMessage());
        }
        // 3. 都失败
        log.warn("{} ss / netstat 均无输出 (命令缺失?), 端口留 null: pid={}",
                prefix, pid == null ? "-" : pid);
        return null;
    }

    /** 解析 {@code PID\tCWD} 每行 → pid -> cwd (CWD 含空格安全) */
    static Map<Integer, String> parseCwdBatch(String stdout) {
        Map<Integer, String> map = new HashMap<>();
        if (stdout == null) return map;
        for (String line : stdout.split("\n")) {
            String[] t = line.split("\t", 2);
            if (t.length != 2) continue;
            Integer pid = parseIntOrNull(t[0].trim());
            String cwd = t[1].trim();
            if (pid != null && !cwd.isEmpty()) {
                map.put(pid, cwd);
            }
        }
        return map;
    }

    /**
     * 解析 ps stdout → 候选列表.
     * <p>
     * 真实 GNU ps (procps) 的 {@code -o} 输出是<strong>空格填充对齐</strong>, 不是 tab
     * (v1 勘误 3: 早期按 {@code \t} 切分, 真实机器全量解析 0 行 — 用 {@code cat -A} 实测确认
     * 无 {@code ^I}). 解析策略:
     * <ul>
     *     <li>按任意空白切 token (兼容 tab 与空格)</li>
     *     <li>固定前缀: token[0]=PID, token[1]=PPID, token[2]=USER, token[3]=CWD (第一段;
     *     CWD 含空格时 procps 本身就会列错位, v1 降级取第一段)</li>
     *     <li>从右往左找 ETIME (格式 {@code [[DD-]hh:]mm:ss}, 纯数字冒号) — 从右往左避免
     *     与 START 的 {@code HH:MM} (今天启动) 或 lstart 里的 {@code 16:11:56} 混淆</li>
     *     <li>ETIME 之前的 token 是 START — v1 用 {@code lstart} (完整时间, 5 段,
     *     如 {@code Thu Mar 27 16:11:56 2025}, 消除跨年份歧义)</li>
     *     <li>ETIME 之后的 token 全部拼接为 CMDLINE (唯一自由文本列, 保留空格)</li>
     * </ul>
     */
    static List<ProcessCandidate> parseCandidates(String stdout) {
        List<ProcessCandidate> out = new ArrayList<>();
        if (stdout == null || stdout.isEmpty()) return out;

        for (String raw : stdout.split("\n")) {
            String line = raw.trim();
            if (line.isEmpty()) continue;
            if (line.contains(ProcessMatchCommandBuilder.DONE_MARKER)) continue;

            String[] t = line.split("\\s+");
            if (t.length < 4) continue;  // 至少 PID/PPID/USER/CWD

            Integer pid = parseIntOrNull(t[0]);
            if (pid == null) continue;  // PID 不合法, 跳过该行

            Integer ppid = parseIntOrNull(t[1]);
            // ETIME 从右往左定位 ([[DD-]hh:]mm:ss), 避免误抓 START 的 HH:MM
            int etimeIdx = -1;
            for (int i = t.length - 1; i >= 3; i--) {
                if (isEtimeFormat(t[i])) {
                    etimeIdx = i;
                    break;
                }
            }

            // ps 原始值保留 ('-'/'?' 也展示, 让用户看到 ps 实际输出; 仅空白转 null)
            String cwd = (t[3] == null || t[3].isBlank()) ? null : t[3];
            String startTime;
            String etime;
            String cmdline;
            if (etimeIdx < 0) {
                // 找不到 ETIME (异常输出): 降级, 仅保留前缀 + 剩余全当 cmdline
                startTime = null;
                etime = null;
                cmdline = t.length > 4 ? join(t, 4) : null;
            } else {
                // START = t[4..etimeIdx-1] (1-2 段); 区间为空 → null
                startTime = etimeIdx > 4 ? join(t, 4, etimeIdx - 1) : null;
                etime = t[etimeIdx];
                cmdline = etimeIdx + 1 < t.length ? join(t, etimeIdx + 1) : null;
            }

            // 过滤 shell 包装进程 (v1 勘误 6 兜底) — 防止旧版启动命令/手动 ssh 启动残留的
            // bash -c wrapper 污染候选 (候选 +1 → 无法 confirm-bind)
            if (isShellWrapper(cmdline)) continue;

            // 过滤僵尸条目 (2026-09-04): procps 对 stat=Z 的 cmd 列固定显示 "[comm] <defunct>".
            // 僵尸 kill -0 仍可达 → 探活判死后走本匹配, 若不剔除, 泛特征 (如 "java" / 部署用户名,
            // grep 作用于整行含 USER 列) 会命中尸体行 → 候选=1 → REBIND 误绑死 PID
            if (isDefunct(cmdline)) continue;

            out.add(new ProcessCandidate(pid, ppid, t[2], cwd, null, startTime, etime, cmdline));
        }
        return out;
    }

    /**
     * 判定是否为平台启动命令的 shell 包装进程 (SSH exec 通道下 sshd 以
     * {@code bash -c '<整条启动命令>'} 执行时产生的中间 bash 进程).
     * <p>
     * 指纹: cmdline 以 {@code bash -c } / {@code sh -c } 开头且含 {@code setsid }.
     * 平台启动命令 (路径 1/2) 都含 {@code && setsid}; 业务进程不会同时满足两个条件:
     * <ul>
     *     <li>bash 脚本业务进程 cmdline = {@code bash /tmp/sp_x.sh} / {@code bash start.sh} — 不以 {@code -c} 开头</li>
     *     <li>{@code bash -c 'java -jar x.jar'} 形态的业务进程 cmdline = {@code bash -c java ...} — 不含 {@code setsid}</li>
     * </ul>
     * <p>
     * v1 勘误 6 后平台启动命令已改为子 shell 双 fork, wrapper 不再残留; 此过滤作为
     * 兜底兼容旧命令启动的进程与用户手动 ssh 启动的同形态进程.
     */
    static boolean isShellWrapper(String cmdline) {
        if (cmdline == null) return false;
        return (cmdline.startsWith("bash -c ") || cmdline.startsWith("sh -c "))
                && cmdline.contains("setsid ");
    }

    /**
     * 判定是否为僵尸进程条目 — procps 对 stat=Z (已 exit 但父进程未 {@code wait()}) 的
     * cmd 列固定显示 {@code [comm] <defunct>}, {@code <defunct>} 标记几十年不变.
     * <p>
     * 用 {@code contains} 而非严格前后缀: 误伤方向不对称 — 多剔一个含 defunct 字面量的
     * 假候选代价极小 (UI 少一行), 漏剔一个僵尸的代价是探活 REBIND 误绑死 PID (事故级),
     * 与 {@code RedactionChain} / {@code OptionPasswordRedactor} 同一取舍哲学.
     * <p>
     * 已知边界: 业务进程 cmdline 恰含 {@code <defunct>} 字面量会被永久排除出候选 (可接受).
     */
    static boolean isDefunct(String cmdline) {
        return cmdline != null && cmdline.contains("<defunct>");
    }

    /** ETIME 格式: [[DD-]hh:]mm:ss (纯数字冒号), e.g. {@code 01:23} / {@code 841-06:16:34} */
    private static boolean isEtimeFormat(String s) {
        if (s == null || s.isEmpty()) return false;
        return s.matches("\\d{1,2}:\\d{2}(:\\d{2})?|\\d+-\\d{1,2}:\\d{2}(:\\d{2})?");
    }

    /** 拼接 token[from..] (含 from), 空格分隔 */
    private static String join(String[] t, int from) {
        return join(t, from, t.length - 1);
    }

    /** 拼接 token[from..to] (闭区间), 空格分隔 */
    private static String join(String[] t, int from, int to) {
        StringBuilder sb = new StringBuilder();
        for (int i = from; i <= to && i < t.length; i++) {
            if (sb.length() > 0) sb.append(' ');
            sb.append(t[i]);
        }
        return sb.toString();
    }

    private static Integer parseIntOrNull(String s) {
        if (s == null || s.isBlank() || "-".equals(s)) return null;
        try {
            return Integer.parseInt(s.trim());
        } catch (NumberFormatException e) {
            return null;
        }
    }

    private static String blankToNull(String s) {
        return (s == null || s.isBlank() || "-".equals(s) || "?".equals(s)) ? null : s;
    }

    // ============== readProcMeta (start 链路用) ==============

    /**
     * 读 PID 的进程身份元数据 (用于 start 候选=1 时写入 process_user / process_cwd /
     * process_start_time / pinned_cmdline).
     * <p>
     * 命令 (单一 SSH 连接跑 3 条命令, 共享连接减少握手):
     * <ul>
     *     <li>{@code readlink /proc/<pid>/cwd} → cwd</li>
     *     <li>{@code cat /proc/<pid>/cmdline | tr '\0' ' '} → pinnedCmdline</li>
     *     <li>{@link ProcStartTime#buildCommand} (date +%s − ps etimes) → 启动 epoch → Instant (startTime)</li>
     * </ul>
     * user 在 {@code match()} 候选里已经有, 这里不再单独跑 (避免重复 SSH 调用).
     * <p>
     * 任一命令失败 (权限不足 / /proc 不存在 / 命令超时) → 字段留 null + warn log,
     * 不抛异常 (SPEC §3.7 "v1 只记录不消费, 失败不阻塞主流程").
     *
     * @return 元数据 (所有字段都可能为 null)
     */
    public ProcessCandidate.Meta readProcMeta(String hostId, String accountId, Integer pid) {
        if (pid == null || pid <= 0) {
            throw new IllegalArgumentException("pid 必须为正整数");
        }

        Host host = hostMapper.selectById(hostId);
        if (host == null) throw new BusinessException(ResultCode.HOST_NOT_FOUND);
        HostAccount account = hostAccountMapper.selectById(accountId);
        if (account == null) throw new BusinessException(ResultCode.HOST_ACCOUNT_NOT_FOUND);
        if (!account.getHostId().equals(hostId)) {
            throw new BusinessException(ResultCode.PROCESS_MANAGED_ACCOUNT_NOT_BELONG);
        }

        Integer sshPort = host.getSshPort() != null ? host.getSshPort() : 22;
        HostIdentity identity = new HostIdentity(account.getIp(), account.getUsername(), sshPort);
        String password = credentialService.getDecryptedPassword(account.getIp(), account.getUsername());
        if (password == null) {
            throw new BusinessException(ResultCode.PASSWORD_DECRYPT_FAILED);
        }

        try (JschSshConnection conn = new JschSshConnection(identity, password)) {
            return readProcMeta(conn, pid);
        } catch (BusinessException e) {
            throw e;
        } catch (Exception e) {
            log.error("[readProcMeta] SSH 异常: identity={} pid={}", identity, pid, e);
            throw new BusinessException(ResultCode.HOST_EXEC_FAILED,
                    "读 /proc 失败: " + e.getMessage());
        }
    }

    /**
     * 读 PID 的进程身份元数据 — 复用<strong>已有连接</strong> (start 候选=1 时在同一连接上读,
     * 避免额外握手; 与 {@link ProcessHealthChecker#probe(SshConnection, ProcessManaged)} 同款语义).
     * <p>
     * 命令 (同一连接跑 4 条命令):
     * <ul>
     *     <li>{@code readlink /proc/<pid>/cwd} → cwd</li>
     *     <li>{@code cat /proc/<pid>/cmdline | tr '\0' ' '} → pinnedCmdline</li>
     *     <li>{@link ProcStartTime#buildCommand} (date +%s − ps etimes) → 启动 epoch → Instant (startTime)</li>
     *     <li>{@link ProcessMatchCommandBuilder#buildReadListeningPortsCommand} (ss -ltnp) → listeningPorts</li>
     * </ul>
     * user 在候选里已有, 此处不读. 任一命令失败 (权限不足 / /proc 不存在 / 命令超时) →
     * 字段留 null + warn log, 不抛异常 (SPEC §3.7).
     *
     * @return 元数据 (所有字段都可能为 null)
     */
    public ProcessCandidate.Meta readProcMeta(SshConnection conn, Integer pid) {
        if (pid == null || pid <= 0) {
            throw new IllegalArgumentException("pid 必须为正整数");
        }
        String cwd = safeExec(conn, "readlink /proc/" + pid + "/cwd 2>/dev/null");
        String cmdline = safeExec(conn, "cat /proc/" + pid + "/cmdline 2>/dev/null | tr '\\0' ' '");
        Long startEpoch = ProcStartTime.parseStartEpoch(safeExec(conn, ProcStartTime.buildCommand(pid)));
        Instant startTime = startEpoch == null ? null : Instant.ofEpochSecond(startEpoch);
        List<PortBinding> ports = readListeningPorts(conn, pid);

        return new ProcessCandidate.Meta(null, blankToNull(cwd), startTime, blankToNull(cmdline), ports);
    }

    /**
     * 读 PID 的 TCP 监听端口 (ss -ltnp 全量 → 按 pid 过滤).
     * <p>
     * 三态语义: stdout 为空 (ss 缺失 / 命令异常) → 返回 null (未知);
     * 命令成功但该 pid 无端口 → 空列表 (无监听; 已知边界: 非特权账号看不到其他用户进程).
     */
    private List<PortBinding> readListeningPorts(SshConnection conn, Integer pid) {
        try {
            SshConnection.CommandResult r = conn.exec(
                    ProcessMatchCommandBuilder.buildReadListeningPortsCommand(), null, probeTimeoutMs());
            String stdout = r.stdout();
            if (stdout == null || stdout.isBlank()) {
                log.warn("[readProcMeta] ss -ltnp 无输出 (命令缺失?), 端口留 null: pid={}", pid);
                return null;
            }
            // 同探活链: ss 成功但输出无该 pid 行 = 确认无监听 → 空列表 (2026-11-10 修复)
            return ProcessMatchCommandBuilder.parseListeningPorts(stdout).getOrDefault(pid, List.of());
        } catch (Exception e) {
            log.warn("[readProcMeta] 读监听端口失败, 端口留 null: pid={} error={}", pid, e.getMessage());
            return null;
        }
    }

    /**
     * 单条命令执行 + 失败仅 warn (字段留 null), 不抛异常.
     */
    private String safeExec(SshConnection conn, String command) {
        try {
            SshConnection.CommandResult r = conn.exec(command, null, probeTimeoutMs());
            String stdout = r.stdout();
            if (stdout == null) return null;
            // 取首行 (cmdline 可能多行? 不, /proc/<pid>/cmdline 是单行, tr \0 ' ' 后保留)
            int newline = stdout.indexOf('\n');
            return newline >= 0 ? stdout.substring(0, newline).trim() : stdout.trim();
        } catch (Exception e) {
            log.warn("[readProcMeta] 命令失败: cmd={} error={}", command, e.getMessage());
            return null;
        }
    }
}