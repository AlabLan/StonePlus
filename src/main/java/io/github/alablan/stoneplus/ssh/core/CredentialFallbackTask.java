package io.github.alablan.stoneplus.ssh.core;

import java.util.List;

/**
 * 凭据降级能力 (opt-in) — 实现者声明"主身份凭据类失败后, 可用哪些备用身份重试"。
 * <p>
 * 背景: {@code JschSshConnection} 构造即连接, 主身份认证失败时异常发生在 task 执行体之前,
 * task 无机会运行; 而同主机其他账号可能可用 (密码刚被改 / 账号类型标错等配置性失败).
 * 实现本接口的 task, {@link SshTaskPipeline#runSingle} 会在主尝试失败后
 * (网络/超时类失败除外) 逐个以备用身份建连并调 {@link #executeAs}, 首个成功即停;
 * 全部失败则聚合每次尝试原因后判失败.
 * <p>
 * opt-in 契约: 未实现本接口的 task 行为与扩展前逐字等价 (fast-path 保证);
 * {@link #fallbackIdentities()} 返回空列表同样等价单尝试.
 * <p>
 * 设计约束: 本接口只依赖 ssh/core 类型, 不依赖业务包 —
 * 候选链的 {@code AccountType} 等业务类型由各 op 的 Task 内部持有并映射
 * (链由各 op 的 Resolver 在 resolve 阶段填进 config, Task 构造时取出).
 * <p>
 * 安全约定: 备用身份只传 {@code username} 等标识, <b>不含密码</b> —
 * 明文密码在 Pipeline 尝试时经 {@link CredentialProvider} 现取现用, 用后即弃,
 * 不写入 config / outcome / 日志.
 *
 * @author Yanglf
 */
public interface CredentialFallbackTask extends SshTask {

    /**
     * 有序备用登录身份 (不含主身份 {@link #identity()}).
     * <p>
     * 由 Operation.createTask 从 config 的候选链构建; 密码不在其中.
     * 空列表 = 无降级, Pipeline 等价单尝试.
     */
    List<HostIdentity> fallbackIdentities();

    /**
     * 以备用身份执行.
     * <p>
     * {@code connection} 为以 {@code loginAs} 建立的连接 (Pipeline 建连 + Logging 包装),
     * {@code loginPassword} 为该身份的明文密码 ({@code sudo -S} 喂密码用), 用后不存.
     * <p>
     * 返回的 {@link TaskResult} 必须满足:
     * <ul>
     *   <li>{@code identity} = 本 task 的业务 identity ({@link #identity()}), <b>不是</b> loginAs —
     *       ResultHandler / ItemWriter 的反查逻辑零感知</li>
     *   <li>{@code targetId} 透传不变</li>
     * </ul>
     */
    TaskResult executeAs(SshConnection connection, HostIdentity loginAs, String loginPassword);
}
