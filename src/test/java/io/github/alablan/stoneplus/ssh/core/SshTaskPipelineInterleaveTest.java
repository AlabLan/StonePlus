package io.github.alablan.stoneplus.ssh.core;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * {@link SshTaskPipeline#interleaveByHost(List)} 按主机轮转重排的单元测试.
 * <p>
 * 锁定的契约 (供探活等"同主机多业务对象"批处理避开 sshd MaxStartups):
 * <ul>
 *   <li>同主机目标在提交序列里被打散, 不再整组连排</li>
 *   <li>元素不丢不多 — 输入与输出是同一多重集合</li>
 *   <li>组内相对顺序保持 (轮转只改组间, 不改组内)</li>
 *   <li>identity / targetId 原样携带 — 结果归属不受重排影响</li>
 *   <li>分组键是 (ip, port) — 同 IP 不同 user / 不同 targetId 的目标同组</li>
 * </ul>
 * <p>
 * 走纯单测: 方法是 package-private static, 同包直接调用, 无需 Spring / Executor.
 *
 * @author Yanglf
 */
class SshTaskPipelineInterleaveTest {

    private static ResolvedTarget target(String ip, int port, String user, String targetId) {
        return new ResolvedTarget(new HostIdentity(ip, user, port), targetId);
    }

    @Test
    @DisplayName("同主机目标被打散: 3 台主机各 3 个, 提交序列里不再出现同主机连排")
    void interleaveSpreadsSameHostTargets() {
        List<ResolvedTarget> input = List.of(
                target("10.0.0.1", 22, "root", "a1"),
                target("10.0.0.1", 22, "root", "a2"),
                target("10.0.0.1", 22, "root", "a3"),
                target("10.0.0.2", 22, "root", "b1"),
                target("10.0.0.2", 22, "root", "b2"),
                target("10.0.0.2", 22, "root", "b3"),
                target("10.0.0.3", 22, "root", "c1"),
                target("10.0.0.3", 22, "root", "c2"),
                target("10.0.0.3", 22, "root", "c3"));

        List<ResolvedTarget> out = SshTaskPipeline.interleaveByHost(input);

        // 轮转后每波各取一个: a1,b1,c1,a2,b2,c2,a3,b3,c3
        assertThat(out).extracting(t -> t.targetId())
                .containsExactly("a1", "b1", "c1", "a2", "b2", "c2", "a3", "b3", "c3");
        // 任意连续 3 个属于不同主机 (前 3 个依次 a/b/c)
        assertThat(out.get(0).identity().ip()).isEqualTo("10.0.0.1");
        assertThat(out.get(1).identity().ip()).isEqualTo("10.0.0.2");
        assertThat(out.get(2).identity().ip()).isEqualTo("10.0.0.3");
    }

    @Test
    @DisplayName("元素不丢不多: 输出是输入的多重集合, 且组内相对顺序保持")
    void interleavePreservesAllElementsAndIntraGroupOrder() {
        List<ResolvedTarget> input = List.of(
                target("10.0.0.1", 22, "root", "a1"),
                target("10.0.0.2", 22, "root", "b1"),
                target("10.0.0.1", 22, "root", "a2"),
                target("10.0.0.2", 22, "root", "b2"),
                target("10.0.0.1", 22, "root", "a3"));

        List<ResolvedTarget> out = SshTaskPipeline.interleaveByHost(input);

        assertThat(out).hasSize(input.size());
        assertThat(out).containsExactlyInAnyOrderElementsOf(input);
        // 组内相对顺序: a1 < a2 < a3, b1 < b2
        assertThat(out.stream().filter(t -> "10.0.0.1".equals(t.identity().ip()))
                .map(ResolvedTarget::targetId))
                .containsExactly("a1", "a2", "a3");
        assertThat(out.stream().filter(t -> "10.0.0.2".equals(t.identity().ip()))
                .map(ResolvedTarget::targetId))
                .containsExactly("b1", "b2");
    }

    @Test
    @DisplayName("分组键是 (ip, port): 同 IP 不同 user / 不同端口不归为同组, 但同 ip+port 无论 user 都打散")
    void groupKeyIsIpAndPort() {
        // 同 ip+port, 不同 user 与 targetId: 应被轮转打散 (物理主机层面限流)
        List<ResolvedTarget> sameHost = List.of(
                target("10.0.0.1", 22, "root", "a1"),
                target("10.0.0.1", 22, "root", "a2"),
                target("10.0.0.1", 22, "app", "a3"));
        List<ResolvedTarget> spread = SshTaskPipeline.interleaveByHost(sameHost);
        // 只有一组时轮转结果 == 原顺序 (组内相对顺序保持), 但元素完整
        assertThat(spread).containsExactlyElementsOf(sameHost);

        // 不同端口 = 不同组 → 组间轮转
        List<ResolvedTarget> twoPorts = List.of(
                target("10.0.0.1", 22, "root", "p22-1"),
                target("10.0.0.1", 22, "root", "p22-2"),
                target("10.0.0.1", 2222, "root", "p2222-1"));
        List<ResolvedTarget> portSpread = SshTaskPipeline.interleaveByHost(twoPorts);
        assertThat(portSpread).extracting(ResolvedTarget::targetId)
                .containsExactly("p22-1", "p2222-1", "p22-2");
    }

    @Test
    @DisplayName("identity 与 targetId 原样携带: 重排不改变结果归属")
    void interleaveKeepsIdentityAndTargetId() {
        ResolvedTarget t1 = target("10.0.0.1", 22, "root", "a1");
        ResolvedTarget t2 = target("10.0.0.2", 2200, "app", "b1");

        List<ResolvedTarget> out = SshTaskPipeline.interleaveByHost(List.of(t1, t2));

        assertThat(out).containsExactlyInAnyOrder(t1, t2);
        assertThat(out.get(0).identity()).isEqualTo(t1.identity());
        assertThat(out.get(0).targetId()).isEqualTo(t1.targetId());
    }

    @Test
    @DisplayName("空列表与单主机多目标: 空返回空, 单组保持组内顺序")
    void emptyAndSingleGroup() {
        assertThat(SshTaskPipeline.interleaveByHost(List.of())).isEmpty();
        List<ResolvedTarget> oneGroup = List.of(
                target("10.0.0.1", 22, "root", "a1"),
                target("10.0.0.1", 22, "root", "a2"));
        assertThat(SshTaskPipeline.interleaveByHost(oneGroup)).containsExactlyElementsOf(oneGroup);
    }
}
