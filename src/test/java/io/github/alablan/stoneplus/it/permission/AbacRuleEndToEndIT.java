package io.github.alablan.stoneplus.it.permission;

import io.github.alablan.stoneplus.permission.condition.ConditionFunctionKind;
import io.github.alablan.stoneplus.permission.condition.ConditionNode;
import io.github.alablan.stoneplus.permission.config.CasbinEnforcerHolder;
import io.github.alablan.stoneplus.permission.ctx.ContextAssembler;
import io.github.alablan.stoneplus.permission.dto.DraftPolicyLine;
import io.github.alablan.stoneplus.permission.dto.SimulateRequest;
import io.github.alablan.stoneplus.permission.dto.SimulateResponse;
import io.github.alablan.stoneplus.permission.entity.SysPolicy;
import io.github.alablan.stoneplus.permission.service.IPermissionSeedService;
import io.github.alablan.stoneplus.permission.service.IPolicyService;
import io.github.alablan.stoneplus.permission.service.IPolicySimulationService;
import io.github.alablan.stoneplus.support.IntegrationTestBase;
import io.github.alablan.stoneplus.user.entity.User;

import io.github.alablan.stoneplus.user.entity.UserStatus;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * ABAC 带规则策略端到端 IT (SPEC_PERMISSION_SYSTEM §Phase 3):
 * <ul>
 *     <li>condition_json 经编解码链路落库为编译后的 Aviator 表达式</li>
 *     <li>IP 白名单策略: 网段内放行 / 网段外拒绝 / 空 ctx fail-closed</li>
 *     <li>no_rule 策略不受 ctx 影响</li>
 *     <li>仿真 ctxOverride 改变判定结果</li>
 * </ul>
 *
 * @author Yanglf
 */
class AbacRuleEndToEndIT extends IntegrationTestBase {

    private static final String IN_NET_IP = "10.20.1.5";
    private static final String OUT_NET_IP = "192.168.1.5";

    @Autowired
    private IPolicyService policyService;
    @Autowired
    private IPolicySimulationService simulationService;
    @Autowired
    private IPermissionSeedService seedService;
    @Autowired
    private CasbinEnforcerHolder enforcerHolder;
    @Autowired
    private ContextAssembler contextAssembler;

    private User alice;

    @BeforeEach
    void seedAndPublishWhitelist() {
        alice = createUser("abac-alice", "Pass1234", List.of("ASSET_OPERATOR"), UserStatus.ACTIVE);
        seedService.seedAll();
        enforcerHolder.reload();

        // 草稿: USER 的 host:edit 挂 IP 白名单条件 (condition_json 输入), host:view 无条件 (对照组)
        ConditionNode ipWhitelist = new ConditionNode.FunctionCall(
                ConditionFunctionKind.IP_MATCH, "env.ip", "10.0.0.0/8", null);
        policyService.saveDraft(List.of(
                new DraftPolicyLine("ASSET_OPERATOR", "host:edit", null, ipWhitelist, null),
                new DraftPolicyLine("ASSET_OPERATOR", "host:view", null, null, null)), "EMPTY");
        policyService.publish(); // afterCommit 自动 reload
    }

    @Test
    void conditionJson_isCompiledAndPersistedAsAviator() {
        SysPolicy row = policyService.listPublishedP().stream()
                .filter(p -> "host:edit".equals(p.getObjCode())).findFirst().orElseThrow();
        assertThat(row.getRuleExpr()).isEqualTo("ipMatch(env.ip, '10.0.0.0/8')");
    }

    @Test
    void ipWhitelist_inNetAllowed_outNetDenied_emptyCtxFailClosed() {
        Map<String, Object> inNetCtx = contextAssembler.assemble(alice, null, Map.of("env.ip", IN_NET_IP));
        assertThat(enforcerHolder.enforce(alice.getId(), "host:edit", inNetCtx))
                .as("网段内放行").isTrue();

        Map<String, Object> outNetCtx = contextAssembler.assemble(alice, null, Map.of("env.ip", OUT_NET_IP));
        assertThat(enforcerHolder.enforce(alice.getId(), "host:edit", outNetCtx))
                .as("网段外拒绝").isFalse();

        assertThat(enforcerHolder.enforce(alice.getId(), "host:edit"))
                .as("空 ctx (生产链路现行为): 条件策略 fail-closed").isFalse();
        assertThat(enforcerHolder.enforce(alice.getId(), "host:view"))
                .as("no_rule 策略不受空 ctx 影响").isTrue();
    }

    @Test
    void simulate_ctxOverrideChangesOutcome() {
        // 无覆盖 (IT 无 HTTP 请求上下文): 条件策略拒绝
        SimulateResponse noOverride = simulate(null);
        assertThat(noOverride.allowed()).isFalse();
        assertThat(noOverride.ctxSnapshot()).containsKey("env");

        // 网段内覆盖 → 放行 (ctxOverride 真实参与 evalRule), 且有命中解释
        SimulateResponse inNet = simulate(Map.of("env.ip", IN_NET_IP));
        assertThat(inNet.allowed()).isTrue();
        assertThat(inNet.explains()).isNotEmpty();

        // 网段外覆盖 → 仍拒绝
        SimulateResponse outNet = simulate(Map.of("env.ip", OUT_NET_IP));
        assertThat(outNet.allowed()).isFalse();
        // 嵌套 Map 覆盖同样生效
        SimulateResponse inNetNested = simulate(Map.of("env", Map.of("ip", IN_NET_IP)));
        assertThat(inNetNested.allowed()).isTrue();
    }

    @Test
    void draftScope_evaluatesWithDraftRules_beforePublish() {
        // 再开一轮草稿: 把网段改窄 (10.20.0.0/16), 未发布时 DRAFT/PUBLISHED 口径分开
        ConditionNode narrower = new ConditionNode.FunctionCall(
                ConditionFunctionKind.IP_MATCH, "env.ip", "10.20.0.0/16", null);
        // 发布后草稿区已清空 → 新一轮 "EMPTY" 首存
        policyService.saveDraft(List.of(
                new DraftPolicyLine("ASSET_OPERATOR", "host:edit", null, narrower, null),
                new DraftPolicyLine("ASSET_OPERATOR", "host:view", null, null, null)), "EMPTY");

        // 10.0.0.9 ∈ 10.0.0.0/8 但 ∉ 10.20.0.0/16 → 旧策略放行, 草稿收紧后拒绝
        Map<String, Object> edgeIp = Map.of("env.ip", "10.0.0.9");
        assertThat(simulateDraft(edgeIp).allowed()).isFalse();
        assertThat(simulate(edgeIp).allowed()).isTrue();
    }

    private SimulateResponse simulate(Map<String, Object> ctxOverride) {
        return simulationService.simulate(new SimulateRequest(
                "USER", alice.getId(), "host:edit", "PUBLISHED", ctxOverride));
    }

    private SimulateResponse simulateDraft(Map<String, Object> ctxOverride) {
        return simulationService.simulate(new SimulateRequest(
                "USER", alice.getId(), "host:edit", "DRAFT", ctxOverride));
    }
}
