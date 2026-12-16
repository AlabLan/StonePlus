package io.github.alablan.stoneplus.config;

import io.github.alablan.stoneplus.config.StonePlusProperties.Ssh;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.scheduling.concurrent.ThreadPoolTaskExecutor;

import java.util.concurrent.Executor;
import java.util.concurrent.ThreadPoolExecutor;

/**
 * 线程池配置.
 * <p>
 * 包含:
 * <ul>
 *     <li>{@code sshExecutor} - SSH 单台任务 (SshTaskPipeline 内部)</li>
 *     <li>{@code importExecutor} - 账号批量导入</li>
 *     <li>{@code taskWorkerExecutor} - 通用任务调度 (GenericTaskWorker)</li>
 *     <li>{@code distExecutor} / {@code distLauncherExecutor} - 文件分发</li>
 *     <li>{@code releaseExecutor} / {@code releaseLauncherExecutor} / {@code releaseBatchExecutor} - 服务发版 (SPEC_RELEASE_ROLLBACK_V2 §6.2)</li>
 * </ul>
 *
 * @author Yanglf
 */
@Slf4j
@Configuration
@RequiredArgsConstructor
public class ThreadPoolConfig {

    private final StonePlusProperties properties;

    /**
     * SSH 任务线程池.
     * <p>
     * 由 {@code SshTaskPipeline} 消费, 用于并行执行 SSH Operation 中的多台主机.
     * 配置项: {@code stone-plus.ssh.thread-pool.*}.
     * <p>
     * 并发上限由线程池本身控制 (有界队列 + CallerRunsPolicy);
     * {@code SshTaskPipeline} 另起一个 {@code Semaphore} 做 Pipeline 级反压,
     * 防止 sshExecutor 队列满后 CallerRunsPolicy 让上层线程 (taskWorker /
     * Tomcat HTTP) 被拖去同步跑 SSH.
     */
    @Bean("sshExecutor")
    public ThreadPoolTaskExecutor sshExecutor() {
        Ssh.ThreadPool cfg = properties.getSsh().getThreadPool();
        ThreadPoolTaskExecutor executor = new ThreadPoolTaskExecutor();
        executor.setCorePoolSize(cfg.getCoreSize());
        executor.setMaxPoolSize(cfg.getMaxSize());
        executor.setQueueCapacity(cfg.getQueueCapacity());
        executor.setKeepAliveSeconds(cfg.getKeepAliveSeconds());
        executor.setThreadNamePrefix("ssh-");
        executor.setRejectedExecutionHandler(new ThreadPoolExecutor.CallerRunsPolicy());
        executor.setWaitForTasksToCompleteOnShutdown(true);
        executor.setAwaitTerminationSeconds(30);
        executor.initialize();
        log.info("SSH 线程池初始化: core={}, max={}, queue={}",
                cfg.getCoreSize(), cfg.getMaxSize(), cfg.getQueueCapacity());
        return executor;
    }

    /**
     * 结果并行分发线程池 (2026-11-19, 供 {@code parallelResultDispatch} op 写库).
     * <p>
     * <b>绝不复用 sshExecutor</b>: 写库与 SSH 执行画像不同 (短 DB 事务 vs 秒级网络连接),
     * 且 Pipeline 里 SSH future 尚未全部收口时写库已开始, 共享池会互相抢槽位放大反压.
     * <p>
     * 固定线程池 + 大队列: dispatch() 一次性提交单 task 全部 outcome (探活可达 947) 并
     * join 等待, 队列必须容得下; 拒绝策略用 AbortPolicy (正常情况下永不触发, 触发说明
     * 容量配置不足, 显眼失败好过静默串行退化). 配置项: {@code stone-plus.ssh.result-dispatch.*}.
     */
    @Bean("resultDispatchExecutor")
    public ThreadPoolTaskExecutor resultDispatchExecutor() {
        Ssh.ResultDispatch cfg = properties.getSsh().getResultDispatch();
        ThreadPoolTaskExecutor executor = new ThreadPoolTaskExecutor();
        executor.setCorePoolSize(cfg.getCoreSize());
        executor.setMaxPoolSize(cfg.getCoreSize());
        executor.setQueueCapacity(cfg.getQueueCapacity());
        executor.setKeepAliveSeconds(cfg.getKeepAliveSeconds());
        executor.setThreadNamePrefix("result-dispatch-");
        executor.setRejectedExecutionHandler(new ThreadPoolExecutor.AbortPolicy());
        executor.setWaitForTasksToCompleteOnShutdown(true);
        executor.setAwaitTerminationSeconds(30);
        executor.initialize();
        log.info("结果并行分发线程池初始化: threads={}, queue={}",
                cfg.getCoreSize(), cfg.getQueueCapacity());
        return executor;
    }

    /**
     * 账号导入任务线程池.
     * <p>
     * Excel 解析入库 + 逐账号触发 expire_time 同步均在此池执行.
     * 配置保守: 单文件 10000 行最坏情况下不能阻塞 SSH 主线程池.
     */
    @Bean("importExecutor")
    public Executor importExecutor() {
        ThreadPoolTaskExecutor executor = new ThreadPoolTaskExecutor();
        executor.setCorePoolSize(2);
        executor.setMaxPoolSize(4);
        executor.setQueueCapacity(20);
        executor.setKeepAliveSeconds(60);
        executor.setThreadNamePrefix("import-");
        executor.setRejectedExecutionHandler(new ThreadPoolExecutor.CallerRunsPolicy());
        executor.setWaitForTasksToCompleteOnShutdown(true);
        executor.setAwaitTerminationSeconds(60);
        executor.initialize();
        log.info("导入线程池初始化: core=2, max=4, queue=20");
        return executor;
    }

    /**
     * 通用任务 Worker 线程池.
     * <p>
     * 由 {@code GenericTaskWorker} 消费, 调度 task (PENDING → RUNNING → 终态).
     * 与 sshExecutor 隔离: Worker 调度是 CPU 轻量操作, ssh 执行是 IO 密集,
     * 隔离避免 sshExecutor 满时阻塞 Worker poll.
     * <p>
     * 配置项: {@code stone-plus.task.worker.*}.
     */
    @Bean("taskWorkerExecutor")
    public Executor taskWorkerExecutor() {
        StonePlusProperties.Task.Worker cfg = properties.getTask().getWorker();
        ThreadPoolTaskExecutor executor = new ThreadPoolTaskExecutor();
        executor.setCorePoolSize(cfg.getCoreSize());
        executor.setMaxPoolSize(cfg.getMaxSize());
        executor.setQueueCapacity(cfg.getQueueCapacity());
        executor.setKeepAliveSeconds(cfg.getKeepAliveSeconds());
        executor.setThreadNamePrefix("task-worker-");
        executor.setRejectedExecutionHandler(new ThreadPoolExecutor.CallerRunsPolicy());
        executor.setWaitForTasksToCompleteOnShutdown(true);
        executor.setAwaitTerminationSeconds(30);
        executor.initialize();
        log.info("任务 Worker 线程池初始化: core={}, max={}, queue={}",
                cfg.getCoreSize(), cfg.getMaxSize(), cfg.getQueueCapacity());
        return executor;
    }

    /**
     * WebShell 会话建立线程池.
     * <p>
     * 只承担"SSH 建连 + 认证 + 申请 PTY"这类短任务 (单次上限
     * {@code stone-plus.terminal.connect-timeout} = 15s), 让 WebSocket 的
     * {@code afterConnectionEstablished} 异步发起建连、立即返回, 握手线程不被拖住.
     * <p>
     * <b>绝不复用 {@code sshExecutor}</b>: 那个池被 {@code SshTaskPipeline} 的
     * Semaphore 反压占着 (permit 数 = 队列容量), 而终端会话是长生命周期对象 —
     * 一个挂 30 分钟的会话若占住 permit, 批处理任务会被活活饿死.
     * 两类负载的容量模型完全不同, 必须物理隔离.
     * <p>
     * 参数硬编码 (与 {@code importExecutor} 同口径): 建连是短时 IO 任务,
     * 16 并发 + 50 排队远超 {@code max-sessions=50} 的会话创建速率需求.
     * 拒绝策略用默认 AbortPolicy — 建连被拒时上层应给用户明确的"系统繁忙"提示,
     * 而不是像 CallerRunsPolicy 那样把 WS 握手线程拖去同步建连.
     */
    @Bean("shellExecutor")
    public ThreadPoolTaskExecutor shellExecutor() {
        ThreadPoolTaskExecutor executor = new ThreadPoolTaskExecutor();
        executor.setCorePoolSize(4);
        executor.setMaxPoolSize(16);
        executor.setQueueCapacity(50);
        executor.setKeepAliveSeconds(60);
        executor.setThreadNamePrefix("shell-");
        executor.setWaitForTasksToCompleteOnShutdown(true);
        executor.setAwaitTerminationSeconds(30);
        executor.initialize();
        log.info("WebShell 会话建立线程池初始化: core=4, max=16, queue=50");
        return executor;
    }

    /**
     * 文件分发传输线程池 (SPEC_FILE_DISTRIBUTION §1.2).
     * <p>
     * <b>绝不复用 {@code sshExecutor}</b> — 任务画像完全不同: sshExecutor 面向秒级命令,
     * 分发行最长 30min (一个卡死的传输会把 checkSsh 653 台批任务挤到排队); 共享池的
     * 队列深度反压信号也会被分发长任务污染, 其他功能的调度判断失真.
     * <p>
     * <b>节流职责在双信号量 (全局 Semaphore + 每源主机 Semaphore), 不在队列</b>:
     * 队列仅吸收"行任务 release() 许可之后、线程收尾返回之前"的微小提交窗口
     * (零队列此刻会拒绝), 因此<b>不用 CallerRunsPolicy</b> — 行若 CallerRuns 到
     * worker/调度线程 = 该线程同步传 3GB. 正常准入下队列恒空, 走到拒绝 =
     * 编码错误, AbortPolicy 让它炸得显眼.
     * <p>
     * <b>禁止虚拟线程化</b>: MINA SSHD 2.13.2 的全部阻塞等待基于
     * synchronized + Object.wait(), JDK 21 上会钉死载体线程 (SPEC §0.11 源码实证).
     */
    @Bean("distExecutor")
    public ThreadPoolTaskExecutor distExecutor() {
        StonePlusProperties.FileDist cfg = properties.getFileDist();
        ThreadPoolTaskExecutor executor = new ThreadPoolTaskExecutor();
        executor.setCorePoolSize(cfg.getThreadPoolSize());
        executor.setMaxPoolSize(cfg.getThreadPoolSize());
        executor.setQueueCapacity(cfg.getQueueCapacity());
        executor.setKeepAliveSeconds(60);
        executor.setThreadNamePrefix("dist-");
        executor.setWaitForTasksToCompleteOnShutdown(true);
        executor.setAwaitTerminationSeconds(60);
        executor.initialize();
        log.info("文件分发传输线程池初始化: threads={}, queue={}",
                cfg.getThreadPoolSize(), cfg.getQueueCapacity());
        return executor;
    }

    /**
     * 文件分发 launcher 池 — 放"任务协调者"线程 (SPEC_FILE_DISTRIBUTION §1.3).
     * <p>
     * 每个被 worker 认领的任务占一条线程, 专职喂行 (park 在信号量上)、等全部行终态、
     * 汇总写任务终态. 存在理由: @Scheduled 调度线程不能陪一个几小时的任务干等;
     * 也不能占 distExecutor 的传输槽位纯等待 (每多一个任务就少一条传输线程).
     * 线程纯 park + DB 写, {@code launcherPoolSize} 条即覆盖全局并发许可的全部切分方式.
     */
    @Bean("distLauncherExecutor")
    public ThreadPoolTaskExecutor distLauncherExecutor() {
        ThreadPoolTaskExecutor executor = new ThreadPoolTaskExecutor();
        executor.setCorePoolSize(properties.getFileDist().getLauncherPoolSize());
        executor.setMaxPoolSize(properties.getFileDist().getLauncherPoolSize());
        executor.setQueueCapacity(4);
        executor.setKeepAliveSeconds(60);
        executor.setThreadNamePrefix("dist-launcher-");
        executor.setWaitForTasksToCompleteOnShutdown(true);
        executor.setAwaitTerminationSeconds(30);
        executor.initialize();
        log.info("文件分发 launcher 池初始化: threads={}", properties.getFileDist().getLauncherPoolSize());
        return executor;
    }

    /**
     * 服务发版传输线程池 (SPEC_RELEASE_ROLLBACK §6.3, 镜像 {@code distExecutor}).
     * <p>
     * <b>绝不复用 {@code sshExecutor}</b> — 同一理由: 发版行是分钟级负载
     * (传输 + 停止 + 启动 + 验证), 与秒级 SSH 命令共享池会互相挤死,
     * 队列深度反压信号也被污染. 也不与 distExecutor 共享: 两个长任务域
     * 的容量模型独立调参, 互不拖累.
     * <p>
     * <b>节流职责在双信号量 (每主机 Semaphore(hostConcurrency, 默认 2) 同机限流 + 全局
     * Semaphore(threadPoolSize=10)), 不在队列</b>: 队列仅吸收"行任务 release()
     * 许可之后、线程收尾返回之前"的微小提交窗口, 正常准入下队列恒空,
     * 走到拒绝 = 编码错误, AbortPolicy 让它炸得显眼 (禁 CallerRuns).
     * <p>
     * <b>禁止虚拟线程化</b>: MINA SSHD 2.13.2 的全部阻塞等待基于
     * synchronized + Object.wait(), JDK 21 上会钉死载体线程.
     */
    @Bean("releaseExecutor")
    public ThreadPoolTaskExecutor releaseExecutor() {
        StonePlusProperties.Release cfg = properties.getRelease();
        ThreadPoolTaskExecutor executor = new ThreadPoolTaskExecutor();
        executor.setCorePoolSize(cfg.getThreadPoolSize());
        executor.setMaxPoolSize(cfg.getThreadPoolSize());
        executor.setQueueCapacity(cfg.getQueueCapacity());
        executor.setKeepAliveSeconds(60);
        executor.setThreadNamePrefix("release-");
        executor.setWaitForTasksToCompleteOnShutdown(true);
        executor.setAwaitTerminationSeconds(60);
        executor.initialize();
        log.info("服务发版传输线程池初始化: threads={}, queue={}",
                cfg.getThreadPoolSize(), cfg.getQueueCapacity());
        return executor;
    }

    /**
     * 服务发版 launcher 池 — 放"发布单协调者"线程 (镜像 {@code distLauncherExecutor}).
     * <p>
     * 每张被 worker 认领的发布单占一条线程, 专职按批喂行 (park 在信号量上)、
     * 等批/单终态、汇总写发布单状态. 线程纯 park + DB 写,
     * {@code launcherPoolSize} 条即覆盖全局并发许可的全部切分方式.
     */
    @Bean("releaseLauncherExecutor")
    public ThreadPoolTaskExecutor releaseLauncherExecutor() {
        ThreadPoolTaskExecutor executor = new ThreadPoolTaskExecutor();
        executor.setCorePoolSize(properties.getRelease().getLauncherPoolSize());
        executor.setMaxPoolSize(properties.getRelease().getLauncherPoolSize());
        executor.setQueueCapacity(4);
        executor.setKeepAliveSeconds(60);
        executor.setThreadNamePrefix("release-launcher-");
        executor.setWaitForTasksToCompleteOnShutdown(true);
        executor.setAwaitTerminationSeconds(30);
        executor.initialize();
        log.info("服务发版 launcher 池初始化: threads={}", properties.getRelease().getLauncherPoolSize());
        return executor;
    }

    /**
     * 服务发版批次池 — 重启协调者把每个发布单元 (批) 投此池并行推进 (§6.2).
     * <p>
     * <b>必须与 launcher 池分离</b>: 协调者自身占 launcher 池一条线程并 join 等待批终态,
     * 若批任务也投 launcher 池, 6 张单并发时协调者占满 6 条线程 → 批任务排队/拒绝 →
     * allOf.join 永久阻塞 + RejectedExecutionException 兜底误判健康单 (评审 P0 实证).
     * 独立池后协调者 park 在 join, 批任务在批池推进, 互不抢占.
     */
    @Bean("releaseBatchExecutor")
    public ThreadPoolTaskExecutor releaseBatchExecutor() {
        ThreadPoolTaskExecutor executor = new ThreadPoolTaskExecutor();
        int size = properties.getRelease().getLauncherPoolSize();
        executor.setCorePoolSize(size);
        executor.setMaxPoolSize(size);
        // 单元数可能 > 线程数, 队列给足容纳一批的单; 协调者 join 无超时也不怕拒绝
        executor.setQueueCapacity(Math.max(16, size * 4));
        executor.setKeepAliveSeconds(60);
        executor.setThreadNamePrefix("release-batch-");
        executor.setWaitForTasksToCompleteOnShutdown(true);
        executor.setAwaitTerminationSeconds(30);
        executor.initialize();
        log.info("服务发版批次池初始化: threads={}", size);
        return executor;
    }
}
