package io.github.alablan.stoneplus.it.permission;

import io.github.alablan.stoneplus.common.exception.BusinessException;
import io.github.alablan.stoneplus.common.response.ResultCode;
import io.github.alablan.stoneplus.permission.catalog.PermissionCatalog;
import io.github.alablan.stoneplus.permission.config.CasbinEnforcerHolder;
import io.github.alablan.stoneplus.permission.dto.EffectiveMatchedPolicy;
import io.github.alablan.stoneplus.permission.dto.EffectivePointVO;
import io.github.alablan.stoneplus.permission.dto.EffectiveResponse;
import io.github.alablan.stoneplus.permission.service.IPermissionSeedService;
import io.github.alablan.stoneplus.permission.service.IPolicyEffectiveService;
import io.github.alablan.stoneplus.permission.service.IPolicyService;
import io.github.alablan.stoneplus.support.IntegrationTestBase;
import io.github.alablan.stoneplus.user.entity.User;
import io.github.alablan.stoneplus.user.entity.UserStatus;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

import java.util.ArrayList;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * 权限反查服务 IT (SPEC_PERMISSION_SYSTEM §5 /effective):
 * catalog 全量 × enforce 矩阵 + 命中策略来源角色 + g 链闭包 + DRAFT scope.
 * <p>
 * v3 口径: alice=ASSET_OPERATOR (含 host:edit; g 链 u→r:ASSET_OPERATOR→r:BASE);
 * admin=通配行全绿, 链短 (u→r:ADMIN, 无继承).
 *
 * @author Yanglf
 */
class EffectiveServiceIT extends IntegrationTestBase {

    @Autowired
    private IPolicyEffectiveService effectiveService;
    @Autowired
    private IPolicyService policyService;
    @Autowired
    private IPermissionSeedService seedService;
    @Autowired
    private CasbinEnforcerHolder enforcerHolder;

    private User alice;

    @BeforeEach
    void seed() {
        alice = createUser("eff-alice", "Pass1234", List.of("ASSET_OPERATOR"), UserStatus.ACTIVE);
        seedService.seedAll();
        enforcerHolder.reload(); // PUBLISHED scope 走 holder enforcer, 须与种子对齐
    }

    @Test
    void publishedScope_coversWholeCatalog_withMatchedPolicies() {
        EffectiveResponse resp = effectiveService.effective(alice.getId(), "PUBLISHED");
        assertThat(resp.userId()).isEqualTo(alice.getId());
        assertThat(resp.points()).hasSize(PermissionCatalog.all().size());

        EffectivePointVO hostEdit = pointOf(resp, "host:edit");
        assertThat(hostEdit.allowed()).isTrue();
        assertThat(hostEdit.name()).isNotBlank();
        assertThat(hostEdit.explains()).isNotEmpty();
        // 命中来源: ASSET_OPERATOR 岗位角色直接授予 (无规则)
        assertThat(hostEdit.matchedPolicies()).singleElement().satisfies(m -> {
            assertThat(m.roleCode()).isEqualTo("ASSET_OPERATOR");
            assertThat(m.ruleExpr()).isEqualTo("no_rule");
            assertThat(m.verdict()).isEqualTo("MATCH_ALLOW");
            assertThat(m.ruleOk()).isTrue();
        });

        // admin 专属点对岗位角色无任何命中策略
        EffectivePointVO adminRoleManage = pointOf(resp, "admin:role:manage");
        assertThat(adminRoleManage.allowed()).isFalse();
        assertThat(adminRoleManage.matchedPolicies()).isEmpty();

        // g 链: u:{id} → r:ASSET_OPERATOR → r:BASE
        assertThat(resp.viaChain()).singleElement()
                .isEqualTo("u:" + alice.getId() + " → r:ASSET_OPERATOR → r:BASE");
    }

    @Test
    void adminClosure_allPointsViaWildcard() {
        User admin = createUser("eff-admin", "Pass1234", List.of("ADMIN"), UserStatus.ACTIVE);
        seedService.seedAll();
        enforcerHolder.reload();
        EffectiveResponse resp = effectiveService.effective(admin.getId(), "PUBLISHED");
        assertThat(resp.points()).allMatch(EffectivePointVO::allowed);
        // v3: ADMIN 不参与继承链, 链即直通
        assertThat(resp.viaChain()).singleElement()
                .isEqualTo("u:" + admin.getId() + " → r:ADMIN");
        // admin:role:manage 的命中来源是 r:ADMIN 的通配策略行
        EffectiveMatchedPolicy matched = pointOf(resp, "admin:role:manage")
                .matchedPolicies().stream().filter(m -> m.verdict().equals("MATCH_ALLOW"))
                .findFirst().orElseThrow();
        assertThat(matched.roleCode()).isEqualTo("ADMIN");
    }

    @Test
    void draftScope_reflectsDraftPolicies() {
        assertThatThrownBy(() -> effectiveService.effective(alice.getId(), "DRAFT"))
                .isInstanceOf(BusinessException.class)
                .extracting(e -> ((BusinessException) e).getResultCode())
                .isEqualTo(ResultCode.POLICY_NO_DRAFT);

        List<String> grants = new ArrayList<>(policyService.getRoleGrants("ASSET_OPERATOR").permCodes());
        assertThat(grants.remove("host:edit")).isTrue();
        policyService.updateRoleGrants("ASSET_OPERATOR", grants);

        EffectiveResponse draft = effectiveService.effective(alice.getId(), "DRAFT");
        assertThat(pointOf(draft, "host:edit").allowed()).isFalse();
        assertThat(pointOf(draft, "host:edit").matchedPolicies()).isEmpty();

        EffectiveResponse published = effectiveService.effective(alice.getId(), "PUBLISHED");
        assertThat(pointOf(published, "host:edit").allowed()).isTrue();
    }

    @Test
    void invalidUserOrScope_rejected() {
        assertThatThrownBy(() -> effectiveService.effective("999999999", "PUBLISHED"))
                .isInstanceOf(BusinessException.class)
                .extracting(e -> ((BusinessException) e).getResultCode())
                .isEqualTo(ResultCode.SIMULATE_TARGET_INVALID);
        assertThatThrownBy(() -> effectiveService.effective(alice.getId(), "SIDEWAYS"))
                .isInstanceOf(BusinessException.class)
                .extracting(e -> ((BusinessException) e).getResultCode())
                .isEqualTo(ResultCode.SIMULATE_SCOPE_INVALID);
    }

    private EffectivePointVO pointOf(EffectiveResponse resp, String permCode) {
        return resp.points().stream()
                .filter(p -> p.permCode().equals(permCode))
                .findFirst().orElseThrow();
    }
}
