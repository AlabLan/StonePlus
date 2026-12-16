package io.github.alablan.stoneplus.unit;

import io.github.alablan.stoneplus.config.StonePlusProperties;
import io.github.alablan.stoneplus.host.ops.checkssh.CheckSshConfig;
import io.github.alablan.stoneplus.host.ops.collecthostinfo.CollectHostInfoConfig;
import io.github.alablan.stoneplus.ssh.core.CredentialProvider;
import io.github.alablan.stoneplus.ssh.core.OperationContext;
import io.github.alablan.stoneplus.ssh.core.OperationSummary;
import io.github.alablan.stoneplus.ssh.core.SshOperation;
import io.github.alablan.stoneplus.ssh.core.SshOperationConfig;
import io.github.alablan.stoneplus.ssh.core.SshTaskPipeline;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.scheduling.concurrent.ThreadPoolTaskExecutor;

import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * {@link SshTaskPipeline#execute} config type 早校验单元测试.
 * <p>
 * 对应 SPEC §7.4 "新增测试" 要求:
 * <ul>
 *   <li>传 {@code CheckSshConfig} 给声明 {@code CollectHostInfoConfig} 的 op → 抛 {@link IllegalArgumentException}</li>
 *   <li>传 {@code null} config → 抛 {@link IllegalArgumentException} (因为 {@code Class.isInstance(null)} 返回 {@code false})</li>
 * </ul>
 * <p>
 * 走纯 mock-based 单测而非 Spring Context IT, 理由:
 * <ul>
 *   <li>早校验在 execute 入口, 不依赖 SSH 执行链路 (不用 sshd / in-JVM)</li>
 *   <li>毫秒级, 适合大量回归时跑</li>
 *   <li>覆盖类型不匹配 + null 两条早失败路径, 避免仅靠 IT 间接验证</li>
 * </ul>
 * <p>
 * <b>测试技巧</b>: Java 泛型在编译期就拒绝"op.configType 与 config 静态类型不兼容"的调用
 * (e.g. {@code SshOperation<CollectHostInfoConfig, ...>} 直接传 {@code CheckSshConfig}),
 * 走不到运行时 {@code isInstance} 检查. 为触发运行时早校验, 需要把 op 静态类型擦到
 * {@code SshOperation<SshOperationConfig, OperationSummary>} 基类 — 编译通过, 运行时由
 * {@code op.configType()} 返回具体 {@code CollectHostInfoConfig.class} 与 {@code CheckSshConfig}
 * 实例不匹配, 触发 {@link IllegalArgumentException}. 这正是测试要锁定的契约.
 *
 * @author Yanglf
 */
class SshTaskPipelineConfigTypeMismatchTest {

    @SuppressWarnings("unchecked")
    private static SshOperation<SshOperationConfig, OperationSummary> mockCollectHostInfoOpErased() {
        SshOperation<CollectHostInfoConfig, OperationSummary> typed = mock(SshOperation.class);
        // 关键: op.name() 返回具体 op 名, op.configType() 返回具体 Config class
        // 模拟 "SshOperation 实际是 CollectHostInfoOperation" 的运行时场景
        when(typed.name()).thenReturn("collectHostInfo");
        when(typed.configType()).thenReturn(CollectHostInfoConfig.class);
        // 擦除泛型到基类, 让编译期接受 "传任何 SshOperationConfig 子类"
        return (SshOperation<SshOperationConfig, OperationSummary>) (SshOperation<?, ?>) typed;
    }

    private static SshTaskPipeline newPipeline() {
        CredentialProvider cred = mock(CredentialProvider.class);
        ThreadPoolTaskExecutor executor = mock(ThreadPoolTaskExecutor.class);
        // Semaphore 构造器调 getQueueCapacity; mock 一个合理值避免 0 permit
        when(executor.getQueueCapacity()).thenReturn(500);
        // 2026-09-11: 构造器新增第 3 参 StonePlusProperties (读 ssh.connect-timeout 写
        // JschSshConnection 静态默认). 用真实对象而非 mock — mock 的 getSsh() 返 null
        // 会在构造器 NPE; 真实对象自带默认值 (connectTimeout=15s, threadPool 默认).
        return new SshTaskPipeline(cred, executor, new StonePlusProperties());
    }

    @Test
    @DisplayName("config 类型不匹配: CheckSshConfig 给 collectHostInfo op → IllegalArgumentException")
    void mismatchConfigThrowsIllegalArgumentException() {
        SshTaskPipeline pipeline = newPipeline();
        SshOperation<SshOperationConfig, OperationSummary> op = mockCollectHostInfoOpErased();
        CheckSshConfig wrong = new CheckSshConfig();

        assertThatThrownBy(() -> pipeline.execute(op, wrong, OperationContext.system()))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("config type mismatch")
                .hasMessageContaining("collectHostInfo")
                .hasMessageContaining(CollectHostInfoConfig.class.getName())
                .hasMessageContaining(CheckSshConfig.class.getName());
    }

    @Test
    @DisplayName("config 为 null: Class.isInstance(null) 返 false → IllegalArgumentException")
    void nullConfigThrowsIllegalArgumentException() {
        SshTaskPipeline pipeline = newPipeline();
        SshOperation<SshOperationConfig, OperationSummary> op = mockCollectHostInfoOpErased();

        assertThatThrownBy(() -> pipeline.execute(op, null, OperationContext.system()))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("config type mismatch");
    }
}
