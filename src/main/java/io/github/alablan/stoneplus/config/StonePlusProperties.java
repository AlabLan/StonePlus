package io.github.alablan.stoneplus.config;

import lombok.Data;
import org.springframework.boot.context.properties.ConfigurationProperties;

import java.time.Duration;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.List;

/**
 * StonePlus 业务配置.
 * <p>
 * 绑定 application.yml 中 {@code stone-plus} 节点.
 * <p>
 * DEMO 阶段保留 SSH 线程池 + 加密密钥 + 通用任务系统; Alarm/OSS/Lock 相关配置已移除.
 *
 * @author Yanglf
 */
@Data
@ConfigurationProperties(prefix = "stone-plus")
public class StonePlusProperties {

    private Ssh ssh = new Ssh();
    private Crypto crypto = new Crypto();
    private Task task = new Task();
    /** 用户系统 / RBAC 配置 (SPEC §8.3 种子 admin) */
    private Auth auth = new Auth();
    /** WebShell 交互式终端配置 (由 ssh.shell / terminal 包消费) */
    private Terminal terminal = new Terminal();
    /** 远端文件管理配置 (由 file/ 包消费, SPEC_FILE_MANAGEMENT §3.4/§4.8) */
    private File file = new File();
    /** 文件分发配置 (由 distribution/ 包消费, SPEC_FILE_DISTRIBUTION §1.2/§4/§6) */
    private FileDist fileDist = new FileDist();
    /** 通用进程纳管启停参数 (由 process/ 包消费) */
    private Process process = new Process();
    /** 服务发版配置 (由 release/ 包消费, SPEC_RELEASE_ROLLBACK §6/§9) */
    private Release release = new Release();

    @Data
    public static class Ssh {
        private ThreadPool threadPool = new ThreadPool();

        /**
         * 结果并行分发线程池 (由 ThreadPoolConfig.resultDispatchExecutor 消费).
         * <p>
         * 供开启 {@code parallelResultDispatch} 的 op 并行写库 — 与 sshExecutor 隔离,
         * 避免写库任务占用 SSH 执行槽位. 并行度受生产 DB max-active 约束, 默认 32
         * (留余量给同库其他业务, prod max-active=100).
         */
        private ResultDispatch resultDispatch = new ResultDispatch();

        /**
         * SSH 建连超时 (由 JschSshConnection 消费, 启动期写一次).
         * <p>
         * 一个值双重职责: TCP connect 超时 + 连接后 socket 读超时 (JSch setTimeout 语义).
         * 同时是账号类 op 派生 timeout_sec 的连接预算参数.
         */
        private Duration connectTimeout = Duration.ofSeconds(15);

        /**
         * 卡死线程取证开关 (由 {@code StuckThreadDiagnostics} 消费, 启动期写一次).
         * <p>
         * 开: 任一 target 撑满死线仍未返回时, 打印该线程的完整 Java 栈
         * ({@code [StuckDiag]} 前缀). 这是区分"JSch 写路径阻塞 / DB 连接池耗尽"
         * 两种根因的唯一手段 —— 二者在任务表里都表现为 {@code error_message='等待结果超时'},
         * 光看 DB 无法分辨.
         * <p>
         * 关: 登记/取证全部空操作. 生产上嫌日志吵可随时降级, 不影响任何业务行为
         * (纯旁路观测, 不参与超时判定).
         */
        private boolean stuckDumpEnabled = true;

        /** SSH 任务线程池配置 (由 ThreadPoolConfig.sshExecutor 消费) */
        @Data
        public static class ThreadPool {
            private int coreSize = 20;
            private int maxSize = 200;
            /** 队列容量, 适配单 task 最多 500 host: 1 task 提交后留 ~500 排队空间给并发 task */
            private int queueCapacity = 1000;
            private int keepAliveSeconds = 60;
        }

        /**
         * 结果并行分发线程池配置.
         * <p>
         * 固定线程池 (core=max), 队列容量必须 ≥ 单 task 最大 outcome 数 (探活全量纳管可达 947),
         * 因为 dispatch() 在汇总前一次性提交全部 outcome 并 join 等待 — 队列装不下会触发
         * 拒绝策略; 这里用无界倾向的 LinkedBlockingQueue 语义 (Spring queueCapacity 设大值),
         * 绝不用 CallerRunsPolicy (那会让 taskWorker 线程同步跑写库, 退化成串行).
         */
        @Data
        public static class ResultDispatch {
            /** 并行写库线程数 — 受生产 DB max-active=100 约束, 默认 32 留余量 */
            private int coreSize = 32;
            /** 队列容量 — 需容纳单 task 全部 outcome (947 纳管 + 余量) */
            private int queueCapacity = 2000;
            private int keepAliveSeconds = 60;
        }
    }

    /**
     * WebShell 交互式终端配置.
     * <p>
     * 与 {@code ssh} 节点刻意分开: 批处理是一次性 exec (秒级、可排队),
     * 终端是长会话 (分钟到小时级、独占一条 SSH 连接), 两者的容量与超时模型完全不同,
     * 塞在同一个节点下会导致调参时互相干扰 (例如调大批处理队列会连带放大终端连接数).
     */
    @Data
    public static class Terminal {
        /**
         * 功能硬开关 — 关闭后所有 WebShell bean 不注册, /ws/terminal 路径 404.
         * <p>
         * 安全默认 <b>关闭</b> (防止 demo 部署被误用, 也防运维忘了关):
         * application.yml 显式 {@code enabled: true} 或启动时用
         * {@code STONE_PLUS_TERMINAL_ENABLED=true} / {@code --stone-plus.terminal.enabled=true} 覆盖.
         * <p>
         * 注意: 改配置必须重启 — Spring 启动期决定 bean 是否注册, 运行期改无效.
         */
        private boolean enabled = false;

        /** PTY 初始参数 */
        private Pty pty = new Pty();

        /** 会话数量与时长限制 */
        private Limits limits = new Limits();

        /** 建立 SSH 连接 + 认证的超时时间 */
        private Duration connectTimeout = Duration.ofSeconds(15);

        /**
         * 出站背压 — 单次 WebSocket 发送的最大阻塞时长.
         * 命中后由 {@code ConcurrentWebSocketSessionDecorator} 抛
         * {@code SessionLimitExceededException}, Handler 按 BACKPRESSURE 收尾.
         */
        private int sendTimeLimitMs = 10_000;

        /**
         * 出站背压 — 发送缓冲上限 (字节). {@code cat} 大文件时 xterm 渲染速度
         * 跟不上 SSH 输出速度, 超过此值即判定"浏览器已跟不上", 与上面的超时
         * 二选一先到先触发.
         */
        private int sendBufferSizeLimit = 1024 * 1024;

        /**
         * WS 握手 Origin 白名单 (元素必须是完整的 {@code scheme://host:port},
         * hostname 大小写不敏感).
         * <p>
         * <b>空列表 = 同源校验</b>: 生产同源部署 (前端打进 jar 的 static)
         * 可保持为空 — 守卫会放行与请求 Host 同源的 Origin, 拒绝 null Origin
         * (curl/wscat) 与跨源. <b>仅当经反向代理 / CDN / 独立前端域部署时</b>
         * Tomcat 看到的 Host 是内网地址, 同源比对会误拒, 必须显式配置前端域名.
         * dev 用 {@code application-dev.yml} 配 {@code http://localhost:5173}
         * (见 TerminalWebSocketConfig 类注释).
         */
        private List<String> allowedOrigins = new ArrayList<>();

        /** PTY 参数 */
        @Data
        public static class Pty {
            /** TERM 环境变量 — 直接决定 vim / top 是否可用, 必须是远端 terminfo 支持的名称 */
            private String term = "xterm-256color";
            private int columns = 120;
            private int lines = 32;
        }

        /** 会话限制 */
        @Data
        public static class Limits {
            /** 全局并发会话上限 — 每个会话独占一条 SSH 连接 */
            private int maxSessions = 50;
            /** 单用户并发会话上限 — 防止单账号吃光全局配额 */
            private int maxSessionsPerUser = 3;
            /** 空闲超时 — 用户直接关掉浏览器 tab 时, 服务端也要能收回来 */
            private Duration idleTimeout = Duration.ofMinutes(30);
            /** 最大存活时长 — 防止"开着一个会话挂一整天"长期占住连接 */
            private Duration maxLifetime = Duration.ofHours(4);
            /**
             * 单条命令记录上限 (字节), 与 {@code CommandRecord} 的 4KB 截断口径保持一致.
             * {@code terminal_session_command.command} 列为 TEXT (64KB), 默认值 4096
             * 可独立调整; 超过 65535 时由 Java 端截断预算钳制 (见 V12).
             */
            private int maxCommandBytes = 4096;
        }
    }

    @Data
    public static class Crypto {
        /**
         * 主机密码 AES-128-CBC 密钥 (16 字节 hex).
         * <p>
         * <b>一旦参与加密过存量数据就不可变更</b> —— 换 key 等于把库里所有
         * {@code host_account.password} 密文作废 (IV 也取 key, 双重错位).
         * 详见 {@link io.github.alablan.stoneplus.common.util.CryptoUtils} 类注释.
         * <p>
         * 生产由 {@code STONE_PLUS_AES_KEY} 注入; dev/test 缺省回落到 application.yml 内置值 ——
         * 两者是<b>不同的 key</b>, 来回切会让已加密数据批量失效, 不要用 {@code openssl rand -hex 16} 生成.
         */
        private String aesKey;
        private String rsaPublicKey;
        private String rsaPrivateKey;
    }

    /**
     * 远端文件管理配置.
     * <p>
     * 限制值全部有 Java 默认值, application.yml 显式列出仅作为运维调参入口.
     * 注意 {@code maxUploadBytes} 是后端业务校验; Spring multipart 上限
     * ({@code spring.servlet.multipart.max-file-size}) 必须单独配置且 ≥ 本值,
     * 否则 3GB 请求会在进入 Controller 前被 413 拦截 (Spring Boot 默认 1MB).
     */
    @Data
    public static class File {
        /** 在线编辑内容上限 (字节) — 超限拒绝编辑, 提示下载后本地编辑 */
        private long maxEditBytes = 1024L * 1024;
        /** 在线预览内容上限 (字节) — 超限截断展示 (truncated=true) */
        private long maxPreviewBytes = 5L * 1024 * 1024;
        /**
         * 大日志末尾快照窗口 (字节) — GET /files/tail 每次读取的尾部大小 (256KB).
         * <p>
         * 256KB ≈ 两三千行日志, 足够看清上下文且首屏毫秒级 (PROPOSAL_FILE_TAIL §8 决策点 2).
         * 一期窗口大小只由本配置决定, 不提供请求参数 (前端没有驱动它的 UI).
         * <p>
         * service 层有 8MB 硬顶 ({@code FileTailService.MAX_TAIL_WINDOW_BYTES}) —
         * 误配超大值会被钳到 8MB, 防 {@code (int)} 转型溢出成负数.
         */
        private long tailBytes = 256L * 1024;
        /** 上传单文件上限 (字节), 默认 3 GiB — 超限返回 FILE_TOO_LARGE */
        private long maxUploadBytes = 3L * 1024 * 1024 * 1024;
        /** 单次列目录条目上限 — 超出返回 truncated=true, 不做全量遍历 */
        private int listEntryLimit = 2000;
        /** 删除递归遍历条目上限 — 预览与执行共用; 执行时命中直接拒绝 (引导走终端) */
        private int deleteMaxItems = 5000;
        /**
         * 复制 / 移动的源目录条目数上限 — 源是目录时先做一次带截断的计数, 超限直接拒绝并引导走终端.
         * <p>
         * 为什么必须有这一关: 复制 / 移动是同步端点 (用户等结果), 几万文件的目录会让远端
         * {@code cp} 跑好几分钟, 期间没有任何进度可报 —— 用户的浏览器先超时, 以为失败后再点一次,
         * 就变成两个 {@code cp} 同时写同一棵目录树. 计数命令到上限即停 (毫秒级), 比"先跑起来再说"便宜得多.
         */
        private int copyMoveMaxEntries = 2000;
        /**
         * 复制 / 移动命令的执行超时 — 远比 {@link #probeTimeout} 宽松 (那条服务的是 md5 / 类型探测).
         * <p>
         * 条目数阈值已把超大目录挡在门外, 这里给足余量只为避免"远端还在正常搬运、通道先被判定超时".
         */
        private Duration copyMoveTimeout = Duration.ofMinutes(10);
        /** 删除递归遍历时间上限 — 与条目上限任一命中即停 */
        private Duration deleteScanTimeLimit = Duration.ofSeconds(10);
        /** 删除预览清单返回的最大条目数 (展示层截断, 总数仍如实返回) */
        private int deletePreviewItems = 200;
        /** 下载票据 TTL — 60 秒 + 单次使用, URL 被分享出去也无法二次下载 */
        private Duration downloadTicketTtl = Duration.ofSeconds(60);
        /** 文件探测等远端命令的超时 */
        private Duration probeTimeout = Duration.ofSeconds(10);
        /**
         * sudo 高权限通道的命令超时 (V13.5) — 比 {@link #probeTimeout} 宽松.
         * <p>
         * 高权限读写走 exec 通道 (SFTP 无法提权), 一次请求可能要跑
         * {@code sudo cat} / {@code find -printf} / {@code md5sum} 等几条命令,
         * 内容是 5MB 级预览上限时单条 {@code cat} 就可能到秒级 —— 用探测超时会把
         * 正常的大文件预览判成失败. 与 {@link #copyMoveTimeout} 分开: 后者的场景是
         * "远端搬运目录树", 量级完全不同.
         */
        private Duration elevatedTimeout = Duration.ofSeconds(30);
        /**
         * 高权限列目录的输出字节上限 (V13.5).
         * <p>
         * 走 exec 通道时整个目录列表是一次性进内存的 stdout, 必须有个天花板;
         * 命令侧用 {@code | head -c} 截断 (每条约 100-200 字节, 默认 1MB 足够覆盖
         * {@link #listEntryLimit} 那么多条目). 命中上限只影响"总数是否精确",
         * 语义与既有的 truncated / estimatedTotal 一致.
         */
        private long elevatedListMaxBytes = 1024L * 1024;
        /** SSH 建连 + 认证超时 (与 terminal.connectTimeout 同口径, 独立可调) */
        private Duration connectTimeout = Duration.ofSeconds(15);
        /** SFTP 文件名解码字符集 (远端为 GBK locale 时需调整, v1 仅提供配置口子) */
        private String remoteEncoding = "UTF-8";
    }

    /** 通用异步任务系统配置 */
    @Data
    public static class Task {
        private Worker worker = new Worker();
        /** 用户自定义定时任务 (Quartz 调度) */
        private Schedule schedule = new Schedule();

        @Data
        public static class Worker {
            private int coreSize = 5;
            private int maxSize = 20;
            private int queueCapacity = 100;
            private int keepAliveSeconds = 60;
            /** Worker 拉取 PENDING 的间隔 (毫秒) */
            private int pollIntervalMs = 1000;
            /** 每次 poll 最多拉多少 PENDING */
            private int pollBatchSize = 10;
            /** sshExecutor 队列深度占比阈值, 超过则本轮 poll 暂停 (反压).
             *  配合 queue=1000, 触发绝对值=500, 对齐单 task 满载容量 */
            private double sshQueueThreshold = 0.9;
            /**
             * 是否启用 {@code @Scheduled} 自动 poll. 设为 {@code false} 时,
             * Worker 不会按 poll-interval-ms 周期自动拉取 PENDING task —
             * 需要测试或业务代码显式调用 {@code worker.poll()}.
             * <p>
             * 主要用于反压/调度时序敏感测试: 避免 Spring TestContext 缓存下多个
             * context 的 Worker 在同 JVM 并行 poll 互相干扰.
             */
            private boolean schedulerEnabled = true;
        }

        /**
         * 用户自定义定时任务 (Quartz) 配置.
         * <p>
         * 与 {@link Worker#schedulerEnabled} 同理: {@code enabled=false} 时启动只清
         * Quartz group 不注册, 测试 profile 默认关闭, 避免 Spring TestContext 缓存下
         * 多个 context 的 ApplicationRunner 互相干扰.
         */
        @Data
        public static class Schedule {
            /** 总开关: 启动时是否按业务表全量重建注册到 Quartz */
            private boolean enabled = true;
            /** Quartz job/trigger group (业务表为唯一真相源, 启动全量重建) */
            private String jobGroup = "stone-plus-schedule";
            /** 调度创建时 cron 时区默认值 */
            private String defaultTimezone = "Asia/Shanghai";
            /** 上一轮 task 仍 PENDING/RUNNING 时本轮跳过 (防 cron 间隔小于执行时长堆积) */
            private boolean skipIfRunning = true;
        }

    }

    /** 用户系统 / RBAC (SPEC §8.3: 启动时种子唯一 admin) */
    @Data
    public static class Auth {
        /** 种子 admin 配置 — username / email / phone 走 env var 兜底 */
        private SeedAdmin seedAdmin = new SeedAdmin();

        @Data
        public static class SeedAdmin {
            private String username = "admin";
            private String email = "admin@stone-plus.local";
            private String phone = "13800000000";
        }
    }

    /**
     * 文件分发配置 (SPEC_FILE_DISTRIBUTION §1.2 / §4 / §6).
     * <p>
     * 并发模型: distExecutor 固定线程池 (节流职责在双信号量, 队列只是时序缓冲) +
     * 全局 Semaphore(线程池大小) 跨任务共享 + 每源主机独立 Semaphore (任务内).
     */
    @Data
    public static class FileDist {
        /** 测试开关: 关闭后 FileDistWorker 不注册定时 poll (防测试 context 抢任务, 对齐 task.worker.scheduler-enabled) */
        private boolean schedulerEnabled = true;
        /** distExecutor 固定线程数 = 全局并发上限 (跨任务共享) */
        private int threadPoolSize = 20;
        /** distExecutor 有界队列 — 仅吸收 release 后线程收尾的时序窗口, 不是节流器 */
        private int queueCapacity = 20;
        /** launcher 池线程数 = 同时执行的任务数上限 (每个任务占一条协调线程) */
        private int launcherPoolSize = 4;
        /** 单任务行数上限 (超出整个文件拒绝, 提示拆任务) */
        private int maxRows = 100;
        /** 单文件大小上限 (字节), 默认 20 GiB — 预检期 stat/du 拦截 */
        private long maxFileBytes = 20L * 1024 * 1024 * 1024;
        /** 每任务内单源主机并发上限 (远端源; 保护源主机 + 防单热源独占全局池) */
        private int sourceHostConcurrency = 8;
        /** 平台本机目录模式并发 tar 管道上限 (防 20 路并行 tar 的本地 CPU/IO 尖峰) */
        private int localPackConcurrency = 4;
        /**
         * 行级超时基本值 (floor) — 实际生效 = max(本值, 动态预算),
         * 动态预算 = {@link #rowOverheadBase} + 源大小 / {@link #minTransferSpeed}.
         * 小文件行行为与固定 30min 时代完全一致.
         */
        private Duration rowTimeout = Duration.ofMinutes(30);
        /**
         * 非传输阶段基底 (md5×2 读盘 / 解包 / pre-post shell) — 动态行超时的加数,
         * 500KB/s 速度假设只为传输计价, 这些阶段必须单独留底.
         */
        private Duration rowOverheadBase = Duration.ofMinutes(15);
        /** 动态行超时的最低传输速度假设 (字节/秒) — 实际速度低于它的行会在 deadline 处超时 */
        private long minTransferSpeed = 500L * 1024;
        /**
         * 打包超时基本值 (floor) — 实际生效 = max(本值, du 估算 / {@link #packMinSpeed}).
         * tar 不压缩纯盘速顺序写.
         */
        private Duration packTimeout = Duration.ofMinutes(10);
        /** 目录打包速度假设 (字节/秒) — 动态打包超时 = max(packTimeout, du估算/该值) */
        private long packMinSpeed = 20L * 1024 * 1024;
        /**
         * 任务级超时基本值 (floor) — 实际生效 = max(本值, Σ各行实际生效预算 / 有效并行度 × 1.5).
         * 行在信号量排队不消耗行级超时但消耗任务级 deadline, 故任务 cap 必须按
         * "总工作量 ÷ 有效并行度" 的形状算, 不能拍固定值.
         */
        private Duration taskTimeout = Duration.ofHours(4);
        /** 大文件 md5sum 读盘速度假设 (字节/秒) — md5 超时 = max(probeTimeout, size/该值) */
        private long md5ReadSpeed = 50L * 1024 * 1024;
        /**
         * 单任务总字节上限 (Σ 各行源大小, 预检收尾拦截), 默认 1 TiB; ≤0 关闭.
         * 100 行 × 20GB = 2TB — 没有这条护栏, 一份 Excel 能把全局 20 条 lane 占死数天.
         */
        private long maxTaskTotalBytes = 1L << 40;
        /** TRANSFER 进度回写最小间隔 (双阈值之一) */
        private Duration progressInterval = Duration.ofSeconds(2);
        /** TRANSFER 进度回写最小字节增量 (双阈值之二; 慢链路 2s 心跳, 快链路自适应) */
        private long progressMinBytes = 8L * 1024 * 1024;
        /** worker poll 间隔 (毫秒) */
        private long workerPollIntervalMs = 1000;
        /**
         * 备份文件名时间戳时区 (默认北京时间) — 备份名 {@code <名>.stoneplus-dist-bak.<yyyyMMddHHmmssSSS>}
         * 的格式化时区, yml 传 IANA 时区串 (如 Asia/Shanghai / UTC), 非法值绑定失败启动即炸 (fail fast).
         */
        private ZoneId backupTimestampZone = ZoneId.of("Asia/Shanghai");
    }

    /**
     * 通用进程纳管启停参数.
     * <p>
     * 收口 2026-10-26: 此前散落在 5 个文件的 6 个 5s/20s/30s 硬编码常量
     * (ProcessStartSupport / ProcessStopOperation / ProcessRestartOperation /
     * ProcessPatternMatcher / ProcessHealthChecker) 统一收进本节点.
     * 默认值与历史行为基本一致 (两处偏离: execStartTimeout 5s → 8s, 慢 profile 机器
     * "命令执行超时→误判启动失败" 的缓解; stopGraceSec 语义从
     * "等死轮数"改为"等死墙钟预算" (默认维持 30s, 中途曾调 25 又回调) — 慢探测不放大总时长, 见其字段注释).
     * <p>
     * 测试注入: op 的 Task 构造器保留 windowMs/pollMs 注入口, 配置只做默认来源.
     */
    @Data
    public static class Process {
        /**
         * exec_start 启动命令单条超时 (父 bash 设计为立即返回).
         * 超时通常意味着 profile 加载慢或机器高负载 — 超时后仍会进入
         * 特征匹配观察轮询 (启动语义 v4: 命令已执行 → 观察定生死),
         * 本值只影响"等多久才进入纯观察".
         */
        private Duration execStartTimeout = Duration.ofSeconds(8);

        /** 特征匹配命令单条超时 (ps + grep 链; 大进程表/高负载主机放大) */
        private Duration matchTimeout = Duration.ofSeconds(8);

        /** 探测小命令单条超时 (kill -0 / ps stat / /proc 读 — 毫秒级命令, 5s 是 hang 上限) */
        private Duration probeTimeout = Duration.ofSeconds(5);

        /** 启动后特征匹配轮询总窗口 (慢启动程序的核心参数; v4.1 默认 20s → 30s, 慢启动少误判) */
        private Duration matchWindow = Duration.ofSeconds(30);

        /** 启动确认窗/停止观察窗轮询间隔 (v4.1 默认 2s → 1s, 绑定/告警更快; 探测命令量翻倍) */
        private Duration matchPollInterval = Duration.ofSeconds(1);

        /**
         * 优雅停止等死总预算 (墙钟秒, v4.1) — TERM 后 JVM 侧每 wait-poll-ms
         * 轮询 isAlive, 预算到点未死升级 KILL. 是<strong>墙钟预算</strong>而非轮数:
         * 单轮探测自身最坏 2×probe-timeout, 次数上限挡不住"慢探测×多轮"的成本累积
         * (v4 轮数语义在病态主机可膨胀到 330s+, 顶穿任务级全局超时).
         * 0 = 不等死 (TERM 后立即升级, 等价强制). 亦是自定义脚本超时的基数
         * (scriptTimeout = 本值×1000+15s).
         */
        private int stopGraceSec = 30;

        /**
         * KILL 后等死预算 (墙钟秒, 2026-11-27 v5, 默认 5) — 任何路径发出 SIGKILL
         * (force 直杀 / 优雅到点升级 / exec_stop 脚本后升级 / 异常兜底) 后,
         * 每 wait-poll-ms 轮询 isAlive 直到死透才进死后拉起观察.
         * <p>
         * 动机: SIGKILL 的内核退出清理对大进程 (大 RSS/多线程/海量 fd) 是秒级
         * 非原子, 立即 probe 会撞上退出路径假判 ALIVE → 一票终局 STOP_TIMEOUT
         * 假失败 (restart 单轮模式还会中止 start).
         * 预算内死透 → 正常进观察; 耗尽仍活 → ALIVE 真失败 (不重发 KILL,
         * D 状态重发无意义). 0 = 禁用等死 (保持 v4 行为: 发完 KILL 立即观察).
         * 快死程序首轮探测 (~0.5s) 即出循环, 不付固定等待.
         */
        private int killWaitSec = 5;

        /**
         * 等死轮询间隔 (ms, 2026-11-27 v5) — TERM 优雅等死与 KILL 等死共用.
         * 默认 500ms (v4 硬编码 1000ms 收窄): isAlive 感知延迟 ≈ sleep +
         * 一次 SSH 往返, 缩 sleep 对快死程序的等待确认近乎减半.
         */
        private Duration waitPollMs = Duration.ofMillis(500);

        /**
         * processStop 的死后拉起观察窗缺省值 (秒, 历史默认 20) — 前端停止确认框
         * 未传 reviveWatchSeconds 时的兜底; 0=单轮裁决, 1-120 自定义
         * (Controller 校验 0-120). 语义: 停止确认死透后, 盯特征匹配候选 —
         * 守护拉起 (systemd/supervisor)/手工重启都会被抓到, 不只是守护.
         * 与 restart-revive-watch-seconds 分开: stop 愿为"确认拉起不复活"
         * 付窗口, restart 的死确认由 start 预匹配兜底, 默认不付.
         * (2026-11-27 由 stop-observe-seconds 改名; yml 旧 key 同步更新)
         */
        private int stopReviveWatchSeconds = 20;

        /**
         * 重启停止阶段死后拉起观察窗 (秒). 0 = 单轮裁决 (默认): 首轮 probe 必跑,
         * 给出死确认 + 立即拉起检测; 完整观察由 start 阶段预匹配兜底, 不付双份等待.
         * 怀疑守护拉起的场景可调大 (如 20, 对齐 processStop 缺省).
         * (2026-11-27 由 restart-observe-seconds 改名; yml 旧 key 同步更新)
         */
        private int restartReviveWatchSeconds = 0;

        /**
         * 批量操作单批上限 (processStartBatch / processStopBatch /
         * processRestartBatch / processBindBatch 共用, 2026-10-27).
         * <p>
         * 批量 = 一个 task 装 N 个 item, 每 item 一条独立 SSH 连接 —
         * sshExecutor core=100 / queue=1000 + Worker 反压阈值 0.9 的容量下,
         * 100 是不顶穿单批瞬时并发的保守上限; Controller 提交侧硬校验,
         * 超限整单 400 (前端"添加筛选结果"截断到 100).
         */
        private int batchMaxItems = 100;

        /**
         * 批量任务级超时 (秒) — 批量提交走 {@code submitManual(..., timeoutSec)}
         * 派生 task.timeout_sec, 不裸奔 OperationContext 默认 5 分钟
         * (一批 100 条 stop 优雅路径最坏 30s 等死 + 20s 观察 ≈ 单条 50s,
         * 并发 100 时墙钟远超 5 分钟; 900s = 15 分钟为最坏组合留余量).
         */
        private int batchTimeoutSeconds = 900;

        /**
         * 探活连续健康压缩写入 (2026-11-10, 默认开) — 定时探活 (5min) × 大批量纳管下,
         * process_op_item 的 command_log (ALIVE 轮含全机 ss -ltnp 输出, 可达 4KB 截断上限)
         * 与 result_data (meta 全量身份+端口快照, 0.5~2KB/行) 逐轮重复落库是表体积主因.
         * <p>
         * 开启后: processHealthCheck op 且本轮 ALIVE 且业务态仍 ACTIVE (≈上轮也健康) 的
         * item, command_log 写单条 "[compact]" 合成占位记录 (保留真实命令条数与总耗时),
         * result_data 剥 meta/winner 只留 status/message/matchCount + compact=true.
         * REBIND / FAILED / SKIPPED / SSH 失败轮与 start/stop/restart op 一律不受影响
         * (全量写入) — 压缩只发生在"连续健康区间"的中间段, 异常两端日志完整;
         * 业务态刷新 (applyHealthCheckAlive) 在 item 落库之前已完成, 剥 meta 无逻辑影响.
         * <p>
         * 消费方: ProcessOpItemWriter (4 个 process op 共用 writer, 判定按 opName 收口).
         */
        private boolean healthcheckCompactLog = true;
    }

    /**
     * 服务发版配置 (SPEC_RELEASE_ROLLBACK_V2 §11, 由 release/ 包消费).
     * <p>
     * 并发模型镜像 file-dist: releaseExecutor 固定线程池 (节流职责在双信号量:
     * 先每主机 Semaphore(hostConcurrency) 同机限流 → 再全局 Semaphore(threadPoolSize),
     * 队列只是时序缓冲) + releaseLauncherExecutor 放"发布单协调者/批"线程.
     * v2 无 Worker (分发/重启两段都人工触发, 回滚单自动驱动直调).
     * <p>
     * 停止/启动窗口不在此配置 — 一律取 {@code stone-plus.process.*} 既有值.
     */
    @Data
    public static class Release {
        /**
         * releaseExecutor 固定线程数 = 全局并发上限 (跨发布单共享) — 同时决定全局许可数.
         * 2026-11-26: 5 → 10 (60 目标场景扩吞吐; 行执行器只在阶段边界短事务写库,
         * prod Druid max-active=100 有余量; MINA 阻塞钉死载体, 不能虚拟线程化).
         */
        private int threadPoolSize = 10;
        /** releaseExecutor 有界队列 — 仅吸收行任务 release() 许可后线程收尾的时序窗口, 不是节流器 */
        private int queueCapacity = 10;
        /**
         * 每台主机同时执行的行数上限 (ReleaseRunContext.hostPermit 的 Semaphore 许可数).
         * <p>
         * 原为硬编码 1 (同机完全串行, 防重启风暴). 2026-11-26 提成配置, 默认 2 — 同一台
         * 主机上彼此独立的服务可两行并行, 缩短"同机多服务"发布单的墙钟; 保留同机限流
         * 避免 sshd MaxStartups 与 stop/start 复活检测互相干扰.
         * <p>
         * ⚠️ 放宽前确认同机多个服务的端口/配置无依赖、启动顺序无关 — 否则会撞
         * STOP_VERIFY_FAILED / START_PRE_MATCH_READY 红线判定. 上限建议 ≤2.
         */
        private int hostConcurrency = 2;
        /**
         * launcher 池线程数 = 同时推进的发布单数 + 发布单元批数上限
         * (v2 单元间并发: 每批占一条线程协调批内滚动; 默认 2→6, §11).
         */
        private int launcherPoolSize = 6;
        /** 单张发布单实例上限 (对齐拓扑 bind 上限 200, 超限 30_165/30_166) */
        private int maxItems = 200;
        /** 制品包落盘根 (相对工作目录) */
        private String storePath = "data/release-artifacts";
        /** 每服务保留最近 N 版 (回滚生命线; <=0 关闭清理提示) */
        private int keepVersions = 10;
        /**
         * 行级超时基本值 (floor) — 实际生效 = max(本值, 动态预算), 动态预算 = 分段和:
         * hash + 传输 + 停止 + 启动 + 验证 (SPEC §6.4 ReleaseTimeBudget).
         */
        private Duration rowTimeout = Duration.ofMinutes(30);
        /** 动态行超时的最低传输速度假设 (字节/秒) — 对齐 file-dist */
        private long minTransferSpeed = 500L * 1024;
        /** sha256 速度下限假设 (字节/秒, 保守档) — hashBudget = max(probeTimeout, size/该值) */
        private long hashReadSpeed = 100L * 1024 * 1024;
        /**
         * 发布单级超时基本值 (floor) — 实际生效 = max(本值, Σ行预算/lanes × 1.5 + 批数×滚动间隔);
         * 行在信号量排队不消耗行级超时但消耗任务级 deadline, 对齐 file-dist TASK_SAFETY_FACTOR.
         */
        private Duration taskTimeout = Duration.ofHours(6);
        /** VERIFY 步骤连续 probe 次数 (创建发布单的缺省值, 随单冻结进 release_task.verify_probe_count) */
        private int verifyProbeCount = 1;
        /** find 兜底探测深度 (deploy_path 子树层数, 落位目录候选全未命中时的"旧版在哪新版就发哪") */
        private int probeDepth = 3;
        /**
         * 备份/远端标记文件名时间戳时区 (默认北京时间) — yml 传 IANA 时区串
         * (如 Asia/Shanghai / UTC), 非法值绑定失败启动即炸 (fail fast, file-dist 同款).
         * 自动版本号日期段同源 (finalize 时区).
         */
        private ZoneId backupTimestampZone = ZoneId.of("Asia/Shanghai");
    }
}
