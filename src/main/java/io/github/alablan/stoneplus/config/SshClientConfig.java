package io.github.alablan.stoneplus.config;

import lombok.extern.slf4j.Slf4j;
import org.apache.sshd.client.SshClient;
import org.apache.sshd.client.keyverifier.AcceptAllServerKeyVerifier;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/**
 * 进程级共享 {@link SshClient} 单例 (Apache MINA SSHD) — 文件管理 / WebShell 终端共用.
 * <p>
 * <b>为什么必须是单例</b>: {@code SshClient} 内部持有 NIO 连接器与线程池, 属于进程级重量资源.
 * 若每个会话 new 一个并在结束时 {@code stop()}, 不仅建连成本陡增, 更严重的是
 * <b>关闭一个实例会连带影响该实例上的其他会话</b>. 正确用法是: 全局一个 SshClient,
 * 每个会话只从它派生 {@code ClientSession}, 会话关闭时只关 session 不碰 client.
 * <p>
 * 生命周期由 Spring 管理 ({@code destroyMethod = "stop"}), 容器关闭时统一释放线程池.
 *
 * <h2>为什么从 ShellSshClientConfig 迁出 (SPEC_FILE_MANAGEMENT §1.4)</h2>
 * <p>
 * 原 bean 定义挂在 {@code stone-plus.terminal.enabled} 开关下 (安全默认关), 文件管理若复用它
 * 会形成"终端功能关着 → 文件管理不可用"的荒谬耦合. {@code SshClient} 是资源而非功能:
 * <b>功能开关应加在消费方</b> (WS 端点 / 文件 Controller 的 {@code @RequiresPermission} 与各业务开关),
 * 不是资源本身. 因此本配置<b>默认启用</b>, 仅保留运维应急关闭的口子
 * ({@code stone-plus.ssh.enabled=false} 时依赖它的组件会因缺 bean 启动失败 — 这是有意的显式失败).
 *
 * <h2>主机密钥校验</h2>
 * <p>
 * 当前使用 {@link AcceptAllServerKeyVerifier} — 与既有 {@code JschSshConnection} 的
 * {@code StrictHostKeyChecking=no} 行为对齐, DEMO 阶段可接受.
 * <p>
 * <b>上生产前应替换</b>为 {@code KnownHostsServerKeyVerifier} 或主机指纹白名单,
 * 否则存在中间人攻击风险: 攻击者只要能劫持到目标 IP, 就能用伪造的主机密钥
 * 截获本次会话的全部输入与输出 (其中可能包含 sudo 密码).
 *
 * @author Yanglf
 */
@Slf4j
@Configuration
// 独立于 terminal 开关: 终端关了文件管理还能用, SshClient 是公共基础设施.
// 默认 true; 显式 false 时 ShellSessionFactory / RemoteFileTransportFactory 会因缺 bean 启动失败.
@ConditionalOnProperty(name = "stone-plus.ssh.enabled", havingValue = "true", matchIfMissing = true)
public class SshClientConfig {

    /**
     * @return 已启动的 SSH 客户端单例; 关闭动作由 Spring 在容器销毁时调用 {@code stop()}
     */
    @Bean(destroyMethod = "stop")
    public SshClient sshClient() {
        SshClient client = SshClient.setUpDefaultClient();
        client.setServerKeyVerifier(AcceptAllServerKeyVerifier.INSTANCE);
        client.start();
        log.info("[ssh] SshClient 单例已启动 (Apache MINA SSHD), 主机密钥校验=AcceptAll (DEMO)");
        return client;
    }
}
