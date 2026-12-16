package io.github.alablan.stoneplus.host.ops.collecthostinfo;

import io.github.alablan.stoneplus.host.dto.operation.CollectionInfo;
import io.github.alablan.stoneplus.host.entity.Host;
import io.github.alablan.stoneplus.host.entity.HostAccount;
import io.github.alablan.stoneplus.host.entity.HostStatus;
import io.github.alablan.stoneplus.host.ops.FallbackChains.FallbackExecutor;
import io.github.alablan.stoneplus.host.service.IHostAccountService;
import io.github.alablan.stoneplus.ssh.core.AbstractSshTask;
import io.github.alablan.stoneplus.ssh.core.CredentialFallbackTask;
import io.github.alablan.stoneplus.ssh.core.FailureCategory;
import io.github.alablan.stoneplus.ssh.core.HostIdentity;
import io.github.alablan.stoneplus.ssh.core.OperationSummary;
import io.github.alablan.stoneplus.ssh.core.ResultHandler;
import io.github.alablan.stoneplus.ssh.core.SshConnection;
import io.github.alablan.stoneplus.ssh.core.SshOperation;
import io.github.alablan.stoneplus.ssh.core.SshTask;
import io.github.alablan.stoneplus.ssh.core.TargetResolver;
import io.github.alablan.stoneplus.ssh.core.TaskItemWriter;
import io.github.alablan.stoneplus.ssh.core.TaskResult;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * 主机资产信息采集 Operation.
 * <p>
 * 对每台目标主机:
 * <ol>
 *     <li>从该 host 纳管的账号里选一个 (override 或按 privilege 降序)</li>
 *     <li>SSH 执行 11 条命令 (8 基础 + 3 DMI sysfs 读取)</li>
 *     <li>解析输出填到 host 实体</li>
 *     <li>根据 {@link Host#isInfoComplete()} 切状态 (VERIFIED / FAILED)</li>
 * </ol>
 * <p>
 * <strong>命令分级 (影响 VERIFIED 判定)</strong>:
 * <ul>
 *     <li>Tier 1 (8 项): 基础资产字段, 命令失败 → VERIFIED 判定 false</li>
 *     <li>Tier 2 (3 项 DMI 身份识别): 厂商/机型/序列号, 通过 sysfs
 *         ({@code /sys/.../dmi/id/...}) 读取 — Linux kernel 默认 world-readable,
 *         无需 sudo, 无需任何外部工具. VM 环境 (如腾讯云 / 阿里云) 几乎不装 dmidecode
 *         二进制, sysfs 是唯一稳定来源. 极少数 hardened 系统会限制 sysfs DMI 节点访问,
 *         失败<strong>不影响</strong> VERIFIED 判定, 仅写入 last_collect_error 供运维参考.</li>
 * </ul>
 * <p>
 * 单主机失败不影响其他主机: 框架 Pipeline + AbstractSshTask 已经做了异常隔离;
 * 本类只负责每台主机的状态写回和原因记录.
 *
 * @author Yanglf
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class CollectHostInfoOperation implements SshOperation<CollectHostInfoConfig, OperationSummary> {

    /**
     * Tier 2 命令的 outputs/errors key 集合 — 失败不阻断 VERIFIED 判定, 仅写入 last_collect_error.
     * <p>
     * 设计动机: 厂商 / 机型 / 序列号 (DMI 身份识别) 即使通过 sysfs 读取无需 sudo, 仍然
     * 是"软信息" — 极少数 hardened 系统会限制 {@code /sys/.../dmi/id/...} 访问,
     * distroless 等极简镜像可能不挂 sysfs. 强制要求这些字段会让部分目标机器永远
     * 停留在 FAILED, 失去 VERIFIED 状态的实际意义.
     */
    private static final Set<String> TIER2_KEYS = Set.of("manufacturer", "product", "serial");

    private final IHostAccountService accountService;
    /** 目标解析由 {@link HostCollectionTargetResolver} 负责, Operation 仅声明 SPI. */
    private final HostCollectionTargetResolver hostCollectionTargetResolver;
    /**
     * 结果写库由 {@link CollectHostInfoResultHandler} 负责, Operation 与 Task 只做
     * SSH 执行 + 输出解析 + {@link CollectionInfo} 构造. Handler 持有 hostService
     * 用于 markVerified / markFailed.
     */
    private final CollectHostInfoResultHandler collectHostInfoResultHandler;
    /** 主机采集类 item 写入器 */
    private final HostCollectItemWriter hostCollectItemWriter;

    @Override
    public String name() {
        return "collectHostInfo";
    }

    @Override
    public String description() {
        return "SSH 采集主机资产信息 (OS/CPU/内存/磁盘/虚拟化/厂商机型SN), 写回 host 实体并切换状态";
    }

    /**
     * 单目标预算 90s (凭据降级后): 单尝试 14 命令 (10s 超时上限) + 最多 3 次备用建连.
     * 供提交侧派生 timeout_sec (collectHostInfo 走任务系统提交时用).
     */
    @Override
    public long perItemBudgetMillis() {
        return 90_000;
    }

    @Override
    public Class<CollectHostInfoConfig> configType() {
        return CollectHostInfoConfig.class;
    }

    @Override
    public Class<OperationSummary> summaryType() {
        return OperationSummary.class;
    }

    @Override
    public TargetResolver<CollectHostInfoConfig> targetResolver() {
        return hostCollectionTargetResolver;
    }

    @Override
    public ResultHandler<CollectHostInfoConfig> resultHandler() {
        return collectHostInfoResultHandler;
    }

    @Override
    public TaskItemWriter<CollectHostInfoConfig> itemWriter() {
        return hostCollectItemWriter;
    }

    @Override
    public SshTask createTask(HostIdentity identity, CollectHostInfoConfig config) {
        List<FallbackExecutor> fallbacks = null;
        if (config != null && config.getFallbacksByIdentityKey() != null) {
            fallbacks = config.getFallbacksByIdentityKey().get(identity.toString());
        }
        return new CollectHostInfoTask(identity, accountService, fallbacks);
    }

    // ============== Task ==============

    /**
     * 采集任务 - 单台主机一个实例.
     * <p>
     * 职责单一: SSH 执行 14 条命令, 解析输出构造 {@link CollectionInfo}, 返回
     * success/fail TaskResult (data 中携带 CollectionInfo). 写库由
     * {@link CollectHostInfoResultHandler} 完成, Pipeline 在 outcome 完成后调度.
     * <p>
     * <b>凭据降级 (2026-09-11)</b>: 实现 {@link CredentialFallbackTask} — 采集命令全部
     * 免 sudo, 同主机任何能登录的账号 (含 NORMAL) 都是有效备用. 降级成功时
     * {@code CollectionInfo.lastCollectedByAccountId} 与 targetId 填<b>实际使用</b>的账号 ID.
     * <p>
     * 由 Pipeline 并行调度; 单条命令失败不阻塞其他命令, 整体失败由 Handler 写
     * {@code status=FAILED + last_collect_error}.
     */
    static class CollectHostInfoTask extends AbstractSshTask implements CredentialFallbackTask {

        /** data map key, ResultHandler 据此取 CollectionInfo */
        static final String DATA_KEY_COLLECTION = "collectionInfo";

        /**
         * data map key (仅 success 且 tier2 缺失时存在). ResultHandler 据此构造
         * lastCollectError note 传入 {@code markVerified}.
         */
        static final String DATA_KEY_TIER2_NOTE = "tier2Note";

        /** 单条命令超时 10s, sysfs 读取毫秒级, 留 10s 兜底 */
        private static final long CMD_TIMEOUT_MS = 10_000;

        private final HostIdentity identity;
        /** 仅用于回填 {@code lastCollectedByAccountId}; 不写库, 不查 host. */
        private final IHostAccountService accountService;
        /** 同主机候选链 (无密码); null/empty = 无降级 */
        private final List<FallbackExecutor> fallbacks;

        CollectHostInfoTask(HostIdentity identity, IHostAccountService accountService) {
            this(identity, accountService, null);
        }

        CollectHostInfoTask(HostIdentity identity, IHostAccountService accountService,
                            List<FallbackExecutor> fallbacks) {
            this.identity = identity;
            this.accountService = accountService;
            this.fallbacks = fallbacks;
        }

        @Override
        public HostIdentity identity() {
            return identity;
        }

        @Override
        public List<HostIdentity> fallbackIdentities() {
            if (fallbacks == null || fallbacks.isEmpty()) {
                return List.of();
            }
            // 同主机候选: ip/port 复用主身份, 仅换 user
            List<HostIdentity> ids = new ArrayList<>(fallbacks.size());
            for (FallbackExecutor fe : fallbacks) {
                ids.add(new HostIdentity(identity.ip(), fe.username(), identity.port()));
            }
            return ids;
        }

        @Override
        public TaskResult executeAs(SshConnection connection, HostIdentity loginAs, String loginPassword) {
            // 采集命令不使用密码 (免 sudo); loginPassword 仅由 Pipeline 传参签名所需, 用后即弃
            FallbackExecutor fe = findFallback(loginAs.user());
            String usedAccountId = fe != null ? fe.accountId() : null;
            if (usedAccountId == null) {
                // 链内未带 accountId (或不在链内): 退回按登录身份反查
                usedAccountId = lookupAccountId(loginAs);
            }
            return runCollection(connection, usedAccountId);
        }

        /** 按用户名在候选链中查找 (链元素唯一按 username) */
        private FallbackExecutor findFallback(String username) {
            if (fallbacks == null) return null;
            for (FallbackExecutor fe : fallbacks) {
                if (fe.username().equals(username)) return fe;
            }
            return null;
        }

        /** 按登录身份反查账号 ID (防御性回退, 正常路径链内自带 accountId) */
        private String lookupAccountId(HostIdentity loginAs) {
            try {
                HostAccount usedAccount = accountService.getByIpAndUsername(loginAs.ip(), loginAs.user());
                return usedAccount != null ? usedAccount.getId() : null;
            } catch (Exception e) {
                log.warn("[collectHostInfo] 找不到账号 id 回填: ip={} user={}", loginAs.ip(), loginAs.user());
                return null;
            }
        }

        @Override
        protected TaskResult doExecute(SshConnection connection) {
            // 主尝试: 实际使用账号 = identity 自身
            return runCollection(connection, lookupAccountId(identity));
        }

        /**
         * 采集公共路径 (主尝试与降级尝试共用): 执行 14 条命令 → 解析 → CollectionInfo.
         * {@code usedAccountId} = 本次实际登录的账号 ID, 填入
         * {@code CollectionInfo.lastCollectedByAccountId} 与 targetId.
         */
        private TaskResult runCollection(SshConnection connection, String usedAccountId) {
            // 1. 执行 11 条命令, 收集原始输出与失败信息
            Map<String, String> outputs = new LinkedHashMap<>();
            Map<String, String> errors = new LinkedHashMap<>();
            runCmd(connection, HostCollectCommands.OS_RELEASE,              "os_release",   outputs, errors);
            runCmd(connection, HostCollectCommands.UNAME_R,                 "uname_r",      outputs, errors);
            runCmd(connection, HostCollectCommands.UNAME_M,                 "uname_m",      outputs, errors);
            // hostname: 先用标准 hostname 命令, 缺二进制 (distroless/极简镜像) 时退到内核 procfs.
            // procfs 在任何运行中的 Linux 必挂载, 覆盖面最广; 走 sh -c, || 可移植.
            runCmd(connection, HostCollectCommands.HOSTNAME,               "hostname",     outputs, errors);
            // 加 LC_ALL=C 锁定英文 locale, 避免中文/其他 locale 主机输出 "型号名称:" / "内存:"
            // 导致 startsWith("Model name:") / "Mem:" 全 miss.
            runCmd(connection, HostCollectCommands.LSCPU,                  "lscpu",        outputs, errors);
            runCmd(connection, HostCollectCommands.FREE_M,                 "free",         outputs, errors);
            runCmd(connection, HostCollectCommands.LSBLK,                 "lsblk",        outputs, errors);
            // systemd-detect-virt 退出码语义特殊, 走专用执行器 (见 runVirtCmd)
            runVirtCmd(connection, outputs, errors);
            // Tier 2: 身份识别 3 字段, 失败不阻断 VERIFIED (sysfs + /etc/machine-id, 无 sudo 依赖)
            runCmd(connection, HostCollectCommands.DMIDECODE_MANUFACTURER, "manufacturer", outputs, errors);
            runCmd(connection, HostCollectCommands.DMIDECODE_PRODUCT_NAME, "product",      outputs, errors);
            runCmd(connection, HostCollectCommands.MACHINE_ID,            "serial",       outputs, errors);

            // 2. 解析 → 构造 CollectionInfo (本地 Host 实体作为中间载体, 不写库)
            Host draft = new Host();
            parseAndFill(draft, outputs);

            CollectionInfo info = new CollectionInfo(
                    draft.getHostname(),
                    draft.getOsDistribution(),
                    draft.getOsVersion(),
                    draft.getKernelVersion(),
                    draft.getArch(),
                    draft.getCpuModel(),
                    draft.getCpuPhysicalCores(),
                    draft.getCpuLogicalCores(),
                    draft.getMemoryTotalMb(),
                    draft.getDiskTotalGb(),
                    draft.getHypervisorType(),
                    draft.getManufacturer(),
                    draft.getProductName(),
                    draft.getSerialNumber(),
                    Instant.now(),
                    usedAccountId
            );

            // 3. 状态判定 (Tier 1 错误阻断 VERIFIED, Tier 2 DMI sysfs 不可读不阻断)
            Map<String, Object> data = new LinkedHashMap<>();
            data.put(DATA_KEY_COLLECTION, info);
            data.put("failedCommands", errors.keySet());

            String tier1Summary = summarizeErrorsExcluding(errors, TIER2_KEYS);
            if (info.isComplete() && tier1Summary == null) {
                // Tier 2 缺失不阻断 VERIFIED, 但仍写 lastCollectError (前缀注明 tier2 + 不阻断)
                // 供运维一眼看出"这台 VERIFIED 但厂商/机型/SN 没采到".
                String tier2Summary = summarizeErrorsOnly(errors, TIER2_KEYS);
                if (tier2Summary != null) {
                    data.put(DATA_KEY_TIER2_NOTE,
                            "(tier2 字段缺失, 不影响 VERIFIED 判定) " + tier2Summary);
                }
                // targetId = 实际使用账号 ID: 供 HostCollectItemWriter 回填
                // host_collect_item.used_account_id
                return TaskResult.success(identity, data, usedAccountId);
            }

            String failureReason = tier1Summary != null
                    ? tier1Summary
                    : "INCOMPLETE: 基础资产字段未全部采到, 字段缺失: " + missingFields(draft);
            return TaskResult.fail(identity, failureReason, data, FailureCategory.UNKNOWN, usedAccountId);
        }

        private void runCmd(SshConnection conn, String cmd, String key,
                            Map<String, String> outputs, Map<String, String> errors) {
            try {
                SshConnection.CommandResult r = conn.exec(cmd, CMD_TIMEOUT_MS);
                if (r.isSuccess()) {
                    String out = r.stdout() == null ? "" : r.stdout().trim();
                    if (!out.isEmpty()) outputs.put(key, out);
                } else {
                    errors.put(key, "exit=" + r.exitCode() + " stderr=" + truncate(r.stderr()));
                }
            } catch (Exception e) {
                errors.put(key, "EXCEPTION: " + e.getMessage());
            }
        }

        /**
         * {@code systemd-detect-virt} 专用执行器.
         * <p>
         * 该命令退出码语义与普通命令不同 (man 手册约定):
         * <ul>
         *   <li><b>exit 0</b> = 检测到虚拟化, stdout=虚拟化类型名 (kvm / vmware / docker / ...)</li>
         *   <li><b>exit 1</b> = <b>未检测到虚拟化 (物理机)</b>, stdout 为 "none" 或空, stderr 空 —
         *       这是正常结果, 不是命令失败</li>
         *   <li>exit 127 = 命令不存在 (极简镜像未装 systemd), 其他非 0 = 真实错误</li>
         * </ul>
         * <p>
         * 修复动机: 物理机纳管场景 (如浪潮 CS5250H) 中 {@code systemd-detect-virt} 返回
         * exit 1 + "none", 若按普通命令处理会被记入 errors, 且 virt 属 Tier 1 命令,
         * 直接阻断 VERIFIED 判定 → 采集误判失败 → host 状态 FAILED → 无法被
         * "启用主机" 列表选中, 服务纳管时选不到机器.
         * <p>
         * 归一化: exit 1 且 stderr 为空 → 视为物理机, 写入 {@code outputs["virt"]="none"},
         * 保证 hypervisorType 有值且不误判失败. 其他非 0 退出仍按失败处理.
         */
        private void runVirtCmd(SshConnection conn,
                                Map<String, String> outputs, Map<String, String> errors) {
            try {
                SshConnection.CommandResult r = conn.exec(HostCollectCommands.SYSTEMD_DETECT_VIRT, CMD_TIMEOUT_MS);
                String out = r.stdout() == null ? "" : r.stdout().trim();
                if (r.isSuccess()) {
                    if (!out.isEmpty()) outputs.put("virt", out);
                } else if (r.exitCode() == 1 && (r.stderr() == null || r.stderr().isBlank())) {
                    // 物理机: exit 1 + 空 stderr; stdout 可能是 "none" 或空, 统一归一为 "none"
                    outputs.put("virt", out.isEmpty() ? "none" : out);
                } else {
                    errors.put("virt", "exit=" + r.exitCode() + " stderr=" + truncate(r.stderr()));
                }
            } catch (Exception e) {
                errors.put("virt", "EXCEPTION: " + e.getMessage());
            }
        }

        /** 把命令输出填到 host 实体; 解析失败留字段 null */
        private void parseAndFill(Host host, Map<String, String> outputs) {
            // hostname (取第一行, 截断到列长 100)
            host.setHostname(truncateOrNull(outputs.get("hostname"), 100));
            // os_release: ID=, VERSION_ID=
            String osRelease = outputs.get("os_release");
            if (osRelease != null) {
                host.setOsDistribution(extractQuoted(osRelease, "ID"));
                host.setOsVersion(extractQuoted(osRelease, "VERSION_ID"));
            }
            // uname
            host.setKernelVersion(truncateOrNull(outputs.get("uname_r"), 64));
            host.setArch(truncateOrNull(outputs.get("uname_m"), 16));

            // lscpu: Model name, CPU(s), Core(s) per socket, Socket(s)
            String lscpu = outputs.get("lscpu");
            if (lscpu != null) {
                // cpuModel: Model name -> BIOS Model name -> Vendor ID
                //   x86 全系有 Model name; 部分固件用 BIOS Model name; Apple 芯片只有 Vendor ID (=Apple).
                String model = firstNonBlank(
                        extractLineValue(lscpu, "Model name"),
                        extractLineValue(lscpu, "BIOS Model name"),
                        extractLineValue(lscpu, "Vendor ID"));
                host.setCpuModel(truncateOrNull(model, 128));

                // 逻辑核: CPU(s) — 全平台通用
                Integer logical = parseInt(extractLineValue(lscpu, "CPU(s)"));
                if (logical != null) host.setCpuLogicalCores(logical);

                // 物理核: 多级 fallback (见 derivePhysicalCores)
                Integer physical = derivePhysicalCores(lscpu, logical);
                if (physical != null) host.setCpuPhysicalCores(physical);
            }

            // free -m: 第二列 of Mem: 行
            String free = outputs.get("free");
            if (free != null) {
                Long memMb = parseMemTotalMb(free);
                if (memMb != null) host.setMemoryTotalMb(memMb);
            }

            // lsblk -dbn -o SIZE: 每行一个字节数, sum
            String lsblk = outputs.get("lsblk");
            if (lsblk != null) {
                Long diskGb = parseDiskTotalGb(lsblk);
                if (diskGb != null) host.setDiskTotalGb(diskGb);
            }

            // systemd-detect-virt: 第一行
            String virt = outputs.get("virt");
            if (virt != null) {
                String v = virt.lines().findFirst().orElse("").trim();
                if (!v.isEmpty()) host.setHypervisorType(truncateOrNull(v, 16));
            }

            // DMI 3 项 (sysfs 厂商/机型 + /etc/machine-id 序列号, 可能为 null)
            host.setManufacturer(truncateOrNull(outputs.get("manufacturer"), 64));
            host.setProductName(truncateOrNull(outputs.get("product"), 64));
            host.setSerialNumber(truncateOrNull(outputs.get("serial"), 64));
        }

        // ============== 解析小工具 ==============

        private static String extractQuoted(String content, String key) {
            // 找 KEY="..." 或 KEY=...
            for (String line : content.split("\n")) {
                String trimmed = line.trim();
                if (trimmed.startsWith(key + "=")) {
                    String v = trimmed.substring(key.length() + 1);
                    if (v.startsWith("\"") && v.endsWith("\"") && v.length() >= 2) {
                        v = v.substring(1, v.length() - 1);
                    }
                    if (!v.isEmpty()) return v;
                }
            }
            return null;
        }

        private static String extractLineValue(String content, String keyPrefix) {
            for (String line : content.split("\n")) {
                String trimmed = line.trim();
                if (trimmed.startsWith(keyPrefix + ":")) {
                    String v = trimmed.substring(keyPrefix.length() + 1).trim();
                    if (!v.isEmpty()) return v;
                }
            }
            return null;
        }

        private static Integer parseInt(String s) {
            if (s == null) return null;
            try {
                return Integer.parseInt(s.trim());
            } catch (NumberFormatException e) {
                return null;
            }
        }

        /**
         * 物理核推导, 按可靠度降序 fallback, 覆盖 x86 / ARM 服务器 / Apple 芯片 / 无拓扑虚拟化:
         * <ol>
         *   <li>{@code Core(s) per socket} × {@code Socket(s)} — x86 全系 + ARM 服务器 (鲲鹏/Ampere)</li>
         *   <li>{@code Core(s) per cluster} × {@code Cluster(s)} — Apple 芯片 (无 socket 概念)</li>
         *   <li>{@code CPU(s)} ÷ {@code Thread(s) per core} — 有超线程但缺拓扑字段</li>
         *   <li>{@code CPU(s)} — 兜底, 假设 1 线程/核</li>
         * </ol>
         * 注: {@code Socket(s): -} 这种横杠值 parseInt 返回 null, 天然触发下一级 fallback.
         *
         * @param lscpu   lscpu 原始输出
         * @param logical 已解析的逻辑核数 (CPU(s)), 可能为 null
         * @return 物理核数; 全部 fallback 都失败时返回 null
         */
        private static Integer derivePhysicalCores(String lscpu, Integer logical) {
            Integer coresPerSocket = parseInt(extractLineValue(lscpu, "Core(s) per socket"));
            Integer sockets = parseInt(extractLineValue(lscpu, "Socket(s)"));
            if (coresPerSocket != null && sockets != null) {
                return coresPerSocket * sockets;
            }
            Integer coresPerCluster = parseInt(extractLineValue(lscpu, "Core(s) per cluster"));
            Integer clusters = parseInt(extractLineValue(lscpu, "Cluster(s)"));
            if (coresPerCluster != null && clusters != null) {
                return coresPerCluster * clusters;
            }
            Integer threadsPerCore = parseInt(extractLineValue(lscpu, "Thread(s) per core"));
            if (logical != null && threadsPerCore != null && threadsPerCore > 0) {
                return logical / threadsPerCore;
            }
            return logical;
        }

        /** 返回第一个非空非空白的值; 全空返回 null. */
        private static String firstNonBlank(String... vals) {
            for (String v : vals) {
                if (v != null && !v.isBlank()) return v;
            }
            return null;
        }

        private static Long parseMemTotalMb(String freeOutput) {
            // 找 "Mem:" 行, 取第 2 列
            for (String line : freeOutput.split("\n")) {
                if (line.trim().startsWith("Mem:")) {
                    String[] cols = line.trim().split("\\s+");
                    if (cols.length >= 2) return parseLong(cols[1]);
                }
            }
            return null;
        }

        private static Long parseDiskTotalGb(String lsblkOutput) {
            // 每行一个字节数
            long total = 0;
            boolean any = false;
            for (String line : lsblkOutput.split("\n")) {
                String s = line.trim();
                if (s.isEmpty()) continue;
                Long b = parseLong(s);
                if (b != null) {
                    total += b;
                    any = true;
                }
            }
            if (!any) return null;
            return total / 1024L / 1024L / 1024L;
        }

        private static Long parseLong(String s) {
            if (s == null) return null;
            try {
                return Long.parseLong(s.trim());
            } catch (NumberFormatException e) {
                return null;
            }
        }

        private static String truncate(String s) {
            if (s == null) return "";
            return s.length() > 200 ? s.substring(0, 200) + "..." : s;
        }

        private static String truncateOrNull(String s, int max) {
            if (s == null) return null;
            String trimmed = s.lines().findFirst().orElse(s).trim();
            if (trimmed.isEmpty()) return null;
            return trimmed.length() > max ? trimmed.substring(0, max) : trimmed;
        }

        /** 汇总 errors: 返回 null 表示无失败 */
        private static String summarizeErrors(Map<String, String> errors) {
            return summarizeErrorsExcluding(errors, java.util.Collections.emptySet());
        }

        /** 汇总 errors, 但排除指定 key (用于排除 Tier 2 不阻断判定的命令). */
        private static String summarizeErrorsExcluding(Map<String, String> errors, Set<String> excludedKeys) {
            if (errors.isEmpty()) return null;
            return doSummarize(errors, e -> !excludedKeys.contains(e.getKey()));
        }

        /** 汇总 errors, 只保留指定 key (用于只显示 Tier 2 缺失). */
        private static String summarizeErrorsOnly(Map<String, String> errors, Set<String> includedKeys) {
            if (errors.isEmpty()) return null;
            return doSummarize(errors, e -> includedKeys.contains(e.getKey()));
        }

        private static String doSummarize(Map<String, String> errors,
                                          java.util.function.Predicate<Map.Entry<String, String>> filter) {
            // 只取前 3 条关键命令 (避免字符串过长)
            StringBuilder sb = new StringBuilder();
            int n = 0;
            int total = 0;
            for (Map.Entry<String, String> e : errors.entrySet()) {
                if (!filter.test(e)) continue;
                total++;
                if (n++ > 0) sb.append("; ");
                sb.append(e.getKey()).append('=').append(truncate(e.getValue()));
                if (n >= 3) {
                    sb.append("; (+").append(errors.size() - 3).append(" more)");
                    break;
                }
            }
            return total == 0 ? null : sb.toString();
        }

        private static String missingFields(Host host) {
            List<String> missing = new ArrayList<>();
            if (host.getHostname() == null) missing.add("hostname");
            if (host.getOsDistribution() == null) missing.add("osDistribution");
            if (host.getOsVersion() == null) missing.add("osVersion");
            if (host.getKernelVersion() == null) missing.add("kernelVersion");
            if (host.getArch() == null) missing.add("arch");
            if (host.getCpuModel() == null) missing.add("cpuModel");
            if (host.getCpuPhysicalCores() == null) missing.add("cpuPhysicalCores");
            if (host.getCpuLogicalCores() == null) missing.add("cpuLogicalCores");
            if (host.getMemoryTotalMb() == null) missing.add("memoryTotalMb");
            if (host.getDiskTotalGb() == null) missing.add("diskTotalGb");
            if (host.getHypervisorType() == null) missing.add("hypervisorType");
            return String.join(",", missing);
        }
    }
}