package io.github.alablan.stoneplus.it.permission;

import io.github.alablan.stoneplus.common.exception.BusinessException;
import io.github.alablan.stoneplus.common.response.ResultCode;
import io.github.alablan.stoneplus.permission.config.CasbinEnforcerHolder;
import io.github.alablan.stoneplus.permission.dto.SimulateRequest;
import io.github.alablan.stoneplus.permission.dto.SimulateResponse;
import io.github.alablan.stoneplus.permission.service.IPermissionSeedService;
import io.github.alablan.stoneplus.permission.service.IPolicyService;
import io.github.alablan.stoneplus.permission.service.IPolicySimulationService;
import io.github.alablan.stoneplus.support.IntegrationTestBase;
import io.github.alablan.stoneplus.user.entity.User;
import io.github.alablan.stoneplus.user.entity.UserStatus;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * 正向仿真服务测试 (SPEC_PERMISSION_SYSTEM §7):
 * USER / ROLE 两种对象 × DRAFT / PUBLISHED 两种口径 × explains × ctxOverride passthrough.
 *
 * @author Yanglf
 */
class SimulateServiceIT extends IntegrationTestBase {

    @Autowired
    private IPolicySimulationService simulationService;
    @Autowired
    private IPolicyService policyService;
    @Autowired
    private IPermissionSeedService seedService;
    @Autowired
    private CasbinEnforcerHolder enforcerHolder;

    private User alice;

    @BeforeEach
    void seed() {
        alice = createUser("sim-alice", "Pass1234", List.of("ASSET_OPERATOR"), UserStatus.ACTIVE);
        seedService.seedAll();
        enforcerHolder.reload();
    }

    @Test
    void publishedScope_userTarget_allowsAndDeniesWithExplains() {
        SimulateResponse allowed = simulate("USER", alice.getId(), "host:edit", "PUBLISHED", null);
        assertThat(allowed.subject()).isEqualTo("u:" + alice.getId());
        assertThat(allowed.allowed()).isTrue();
        assertThat(allowed.explains()).isNotEmpty();

        SimulateResponse denied = simulate("USER", alice.getId(), "admin:role:manage", "PUBLISHED", null);
        assertThat(denied.allowed()).isFalse();
    }

    @Test
    void publishedScope_roleTarget_followsInheritanceChain() {
        SimulateResponse power = simulate("ROLE", "SENSITIVE_DATA", "account:export", "PUBLISHED", null);
        assertThat(power.subject()).isEqualTo("r:SENSITIVE_DATA");
        assertThat(power.allowed()).isTrue();

        // v3: ADMIN 通配行 → host:view 直接放行
        SimulateResponse admin = simulate("ROLE", "ADMIN", "host:view", "PUBLISHED", null);
        assertThat(admin.allowed()).isTrue();

        SimulateResponse guest = simulate("ROLE", "BASE", "host:view", "PUBLISHED", null);
        assertThat(guest.allowed()).isFalse();
    }

    @Test
    void draftScope_withoutDraftRejected_withDraftReflectsDraftPolicies() {
        assertThatThrownBy(() -> simulate("USER", alice.getId(), "host:edit", "DRAFT", null))
                .isInstanceOf(BusinessException.class)
                .extracting(e -> ((BusinessException) e).getResultCode())
                .isEqualTo(ResultCode.POLICY_NO_DRAFT);

        // 草稿区移除 USER 的 host:edit (不发布): DRAFT 口径拒, PUBLISHED 口径仍放行
        List<String> grants = new ArrayList<>(policyService.getRoleGrants("ASSET_OPERATOR").permCodes());
        assertThat(grants.remove("host:edit")).isTrue();
        policyService.updateRoleGrants("ASSET_OPERATOR", grants);

        SimulateResponse draftDenied = simulate("USER", alice.getId(), "host:edit", "DRAFT", null);
        assertThat(draftDenied.allowed()).isFalse();
        SimulateResponse publishedAllowed = simulate("USER", alice.getId(), "host:edit", "PUBLISHED", null);
        assertThat(publishedAllowed.allowed()).isTrue();

        // v3: ADMIN 通配行随草稿克隆, DRAFT 口径仍放行
        SimulateResponse draftInherited = simulate("ROLE", "ADMIN", "host:view", "DRAFT", null);
        assertThat(draftInherited.allowed()).isTrue();
    }

    @Test
    void ctxOverride_isPassedThroughAsCtxSnapshot() {
        SimulateResponse resp = simulate("USER", alice.getId(), "host:edit", "PUBLISHED",
                Map.of("ip", "127.0.0.1", "hour", 9));
        assertThat(resp.ctxSnapshot()).containsEntry("ip", "127.0.0.1").containsEntry("hour", 9);
        assertThat(resp.allowed()).isTrue();
    }

    @Test
    void invalidTargets_areRejectedWithSpecificResultCodes() {
        assertThatThrownBy(() -> simulate("USER", alice.getId(), "nope:not-exists", "PUBLISHED", null))
                .isInstanceOf(BusinessException.class)
                .extracting(e -> ((BusinessException) e).getResultCode())
                .isEqualTo(ResultCode.POLICY_PERM_CODE_INVALID);
        assertThatThrownBy(() -> simulate("USER", "999999999", "host:edit", "PUBLISHED", null))
                .isInstanceOf(BusinessException.class)
                .extracting(e -> ((BusinessException) e).getResultCode())
                .isEqualTo(ResultCode.SIMULATE_TARGET_INVALID);
        assertThatThrownBy(() -> simulate("ROLE", "NOPE", "host:edit", "PUBLISHED", null))
                .isInstanceOf(BusinessException.class)
                .extracting(e -> ((BusinessException) e).getResultCode())
                .isEqualTo(ResultCode.SIMULATE_TARGET_INVALID);
        assertThatThrownBy(() -> simulate("TEAM", "USER", "host:edit", "PUBLISHED", null))
                .isInstanceOf(BusinessException.class)
                .extracting(e -> ((BusinessException) e).getResultCode())
                .isEqualTo(ResultCode.SIMULATE_TARGET_INVALID);
    }

    private SimulateResponse simulate(String targetType, String targetId, String permCode,
                                      String scope, Map<String, Object> ctxOverride) {
        return simulationService.simulate(new SimulateRequest(targetType, targetId, permCode, scope, ctxOverride));
    }
}
