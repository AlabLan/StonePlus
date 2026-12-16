package io.github.alablan.stoneplus.distribution.worker;

import io.github.alablan.stoneplus.config.StonePlusProperties;
import io.github.alablan.stoneplus.distribution.entity.FileDistTask;
import io.github.alablan.stoneplus.distribution.mapper.FileDistTaskMapper;
import io.github.alablan.stoneplus.distribution.service.FileDistExecuteService;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.scheduling.concurrent.ThreadPoolTaskExecutor;
import org.springframework.stereotype.Component;

import java.util.List;
import java.util.concurrent.Executor;

/**
 * 文件分发 mini worker (SPEC_FILE_DISTRIBUTION §1.3) — poll PENDING → CAS claim →
 * 派发 harness 到 launcher 线程.
 * <p>
 * 与 GenericTaskWorker 同款形态但<b>独立实现</b> (§0.10 四个不碰): 反压信号是
 * 自家全局信号量剩余许可 (不碰共享 BackpressureDecider); 派发目标是自家
 * launcher 池 (调度线程秒进秒出, 不陪任务干等).
 * <p>
 * PENDING 的三重作用: ① 执行意图持久化 (submit 落库即返回, 重启后意图不丢);
 * ② CAS claim 锚点 (防双跑); ③ 任务级排队缓冲 (全局许可忙时新任务停在 PENDING).
 * 正常生命周期中 PENDING 仅存在 &lt; 1s — 它是调度交接区状态而非用户可见业务状态.
 *
 * @author Yanglf
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class FileDistWorker {

    private final FileDistTaskMapper taskMapper;
    private final FileDistExecuteService executeService;
    private final StonePlusProperties properties;

    /**
     * Spring 注入 ThreadPoolTaskExecutor (extends ExecutorConfigurationSupport,
     * 不 extends ThreadPoolExecutor) — 只做派发, 不看队列深度 (反压信号是信号量).
     * <p>
     * 字段名必须与 bean 名一致 (distLauncherExecutor): @RequiredArgsConstructor 不复制
     * 字段上的 @Qualifier 到构造参数, Executor 类型有 7 个候选 bean, 靠参数名与
     * bean 名匹配兜底 (GenericTaskWorker 同一机制).
     */
    @Qualifier("distLauncherExecutor")
    private final Executor distLauncherExecutor;

    /**
     * 定时 poll — 受 {@code stone-plus.file-dist.scheduler-enabled} 开关控制
     * (测试 profile 关闭, 防多 context 抢任务, 对齐 task.worker.scheduler-enabled).
     */
    @Scheduled(fixedDelayString = "${stone-plus.file-dist.worker-poll-interval-ms:1000}")
    void scheduledPoll() {
        if (!properties.getFileDist().isSchedulerEnabled()) {
            return;
        }
        poll();
    }

    /** 公开 poll (测试/运维可显式调用控制时序). */
    public void poll() {
        // 反压: 全局许可耗尽 (20 路全占) → 本轮跳过 poll, 任务安静停在 PENDING
        if (!executeService.hasCapacity()) {
            return;
        }
        List<FileDistTask> tasks = taskMapper.findPending(1);
        for (FileDistTask task : tasks) {
            distLauncherExecutor.execute(() -> executeService.run(task.getId()));
        }
    }
}
