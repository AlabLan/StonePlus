package io.github.alablan.stoneplus.it.permission;

import io.github.alablan.stoneplus.common.exception.BusinessException;
import io.github.alablan.stoneplus.common.response.ResultCode;
import io.github.alablan.stoneplus.permission.config.CasbinEnforcerHolder;
import io.github.alablan.stoneplus.permission.service.IPermissionSeedService;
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
 * 发布→生效行为 IT (SPEC_PERMISSION_SYSTEM §6):
 * 草稿编辑不影响在线判定; publish 事务提交后 (afterCommit reload) 才改变 enforce 结果.
 *
 * @author Yanglf
 */
class PublishEnforceBehaviorIT extends IntegrationTestBase {

    @Autowired
    private IPolicyService policyService;
    @Autowired
    private IPermissionSeedService seedService;
    @Autowired
    private CasbinEnforcerHolder enforcerHolder;

    private User alice;

    @BeforeEach
    void seed() {
        alice = createUser("pub-alice", "Pass1234", List.of("ASSET_OPERATOR"), UserStatus.ACTIVE);
        seedService.seedAll();
        enforcerHolder.reload();
    }

    @Test
    void draftEditDoesNotChangeEnforcement_publishDoes() {
        assertThat(enforcerHolder.enforce(alice.getId(), "host:edit")).isTrue();

        // 草稿区移除 USER 的 host:edit — 在线判定不受影响 (草稿≠生效)
        List<String> grants = new ArrayList<>(policyService.getRoleGrants("ASSET_OPERATOR").permCodes());
        assertThat(grants.remove("host:edit")).isTrue();
        policyService.updateRoleGrants("ASSET_OPERATOR", grants);
        assertThat(enforcerHolder.enforce(alice.getId(), "host:edit"))
                .as("草稿未发布时 enforce 仍按旧生效集")
                .isTrue();

        // publish 提交后 afterCommit reload → enforce 行为翻转
        policyService.publish();
        assertThat(enforcerHolder.enforce(alice.getId(), "host:edit"))
                .as("发布后 enforcer 重载, host:edit 被拒")
                .isFalse();
        // 其余授权不受影响
        assertThat(enforcerHolder.enforce(alice.getId(), "host:view")).isTrue();
    }

    @Test
    void restoredSnapshotMustBePublishedToTakeEffect() {
        List<String> grants = new ArrayList<>(policyService.getRoleGrants("ASSET_OPERATOR").permCodes());
        grants.remove("host:edit");
        policyService.updateRoleGrants("ASSET_OPERATOR", grants);
        String preSnapshotId = policyService.publish().prePublishSnapshotId();
        assertThat(enforcerHolder.enforce(alice.getId(), "host:edit")).isFalse();

        // 恢复快照只回草稿区 (D9): 未发布前 enforce 不变
        policyService.restoreSnapshot(preSnapshotId);
        assertThat(enforcerHolder.enforce(alice.getId(), "host:edit")).isFalse();

        policyService.publish();
        assertThat(enforcerHolder.enforce(alice.getId(), "host:edit"))
                .as("恢复的快照发布后才重新生效")
                .isTrue();
    }

    @Test
    void discardDraftLeavesEnforcementUntouched_andBlocksPublish() {
        List<String> grants = new ArrayList<>(policyService.getRoleGrants("ASSET_OPERATOR").permCodes());
        grants.remove("host:edit");
        policyService.updateRoleGrants("ASSET_OPERATOR", grants);
        policyService.discardDraft();

        assertThat(enforcerHolder.enforce(alice.getId(), "host:edit")).isTrue();
        assertThatThrownBy(() -> policyService.publish())
                .isInstanceOf(BusinessException.class)
                .extracting(e -> ((BusinessException) e).getResultCode())
                .isEqualTo(ResultCode.POLICY_NO_DRAFT);
    }
}
