/**
 * 交互式 Shell 会话层 — 与 {@code ssh.core} 平级的流语义基础设施.
 * <p>
 * 本包定义"单台主机上一个长期存活的交互式终端"的所有抽象:
 * <ul>
 *     <li>{@link io.github.alablan.stoneplus.ssh.shell.ShellSession} — Adapter 接口, 双向字节流语义</li>
 *     <li>{@link io.github.alablan.stoneplus.ssh.shell.MinaShellSession} — Apache MINA SSHD 实现</li>
 *     <li>{@link io.github.alablan.stoneplus.ssh.shell.ShellSessionFactory} — Factory, 持有全局单例 SshClient</li>
 *     <li>{@link io.github.alablan.stoneplus.ssh.shell.OutputSink} — Observer, 出站数据回调</li>
 *     <li>{@link io.github.alablan.stoneplus.ssh.shell.SessionClosedListener} — Observer, 生命周期回调</li>
 *     <li>{@link io.github.alablan.stoneplus.ssh.shell.ShellState} — 会话状态机 (CAS 驱动)</li>
 *     <li>{@link io.github.alablan.stoneplus.ssh.shell.CloseReason} — 结束原因, 直接落审计表</li>
 * </ul>
 *
 * <h2>与 ssh.core 的关系</h2>
 * <p>两者<b>平级且互不依赖</b>, 语义正交:
 * <ul>
 *     <li>{@code ssh.core} — <b>请求-响应</b>语义, 一次 {@code exec()} 拿回完整结果, 面向批处理</li>
 *     <li>{@code ssh.shell} — <b>双向字节流</b>语义, 没有"执行结束"概念, 面向交互式终端</li>
 * </ul>
 * <p>仅共用 {@code HostIdentity} / {@code SshException} / {@code CredentialProvider}
 * 这几个与语义无关的基础设施.
 *
 * <h2>核心约束</h2>
 * <p>与 {@code ssh.core} 一致: 本包 <strong>禁止</strong> 依赖任何业务包
 * ({@code host.*} / {@code user.*} / {@code terminal.*} 等).
 * 授权判定、会话审计等需要访问业务数据的能力, 一律由上层通过
 * {@link io.github.alablan.stoneplus.ssh.shell.OutputSink} 与
 * {@link io.github.alablan.stoneplus.ssh.shell.SessionClosedListener} 回调注入,
 * 本包对审计的存在<b>完全无感知</b>.
 *
 * @author Yanglf
 */
package io.github.alablan.stoneplus.ssh.shell;
