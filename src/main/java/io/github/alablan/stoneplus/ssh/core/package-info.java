/**
 * SSH 核心框架 — 可独立复用的基础设施层.
 * <p>
 * 本包定义了"对一批主机执行同一动作"的所有抽象:
 * <ul>
 *     <li>{@link io.github.alablan.stoneplus.ssh.core.SshConnection} — Adapter, 屏蔽 JSch / SSHD 差异</li>
 *     <li>{@link io.github.alablan.stoneplus.ssh.core.JschSshConnection} — JSch 实现, 构造时自动建连</li>
 *     <li>{@link io.github.alablan.stoneplus.ssh.core.SshTask} — Command, 单主机原子操作</li>
 *     <li>{@link io.github.alablan.stoneplus.ssh.core.AbstractSshTask} — Task 模板 (计时 + 异常隔离)</li>
 *     <li>{@link io.github.alablan.stoneplus.ssh.core.SshOperation} — Strategy, 一类操作的整体定义</li>
 *     <li>{@link io.github.alablan.stoneplus.ssh.core.SshTaskPipeline} — Template Method, 并行 + 超时编排</li>
 *     <li>{@link io.github.alablan.stoneplus.ssh.core.SshOperationRegistry} — Factory + Registry, 自动发现所有 {@code @Component}</li>
 *     <li>{@link io.github.alablan.stoneplus.ssh.core.CredentialProvider} — Strategy SPI, 凭据来源可插拔</li>
 * </ul>
 *
 * <h2>核心约束</h2>
 * <p>本包 <strong>禁止</strong> 依赖任何业务包 ({@code host.*} / {@code password.*} /
 * {@code system.*} / {@code file.*} / {@code monitor.*} / {@code tunnel.*} / {@code nacos.*}).
 * 业务包通过实现 {@link io.github.alablan.stoneplus.ssh.core.CredentialProvider} 等 SPI
 * 注入框架. 例: {@code HostCredentialProvider} 位于 {@code host.service} 包,
 * 实现 {@link io.github.alablan.stoneplus.ssh.core.CredentialProvider} 接口.
 *
 * @author Yanglf
 */
package io.github.alablan.stoneplus.ssh.core;
