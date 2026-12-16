package io.github.alablan.stoneplus.it.permission;

import io.github.alablan.stoneplus.common.exception.BusinessException;
import io.github.alablan.stoneplus.common.response.ResultCode;
import io.github.alablan.stoneplus.common.util.JsonUtils;
import io.github.alablan.stoneplus.permission.condition.ConditionFunctionKind;
import io.github.alablan.stoneplus.permission.condition.ConditionNode;
import io.github.alablan.stoneplus.permission.dto.DraftDiffVO;
import io.github.alablan.stoneplus.permission.dto.DraftPolicyLine;
import io.github.alablan.stoneplus.permission.dto.DraftStateVO;
import io.github.alablan.stoneplus.permission.dto.PublishResultVO;
import io.github.alablan.stoneplus.permission.dto.RoleGrantsVO;
import io.github.alablan.stoneplus.permission.dto.SnapshotVO;
import io.github.alablan.stoneplus.permission.entity.SysPolicy;
import io.github.alablan.stoneplus.permission.service.IPermissionSeedService;
import io.github.alablan.stoneplus.permission.service.IPolicyService;
import io.github.alablan.stoneplus.support.IntegrationTestBase;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

import java.util.ArrayList;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * Phase 2 草稿/发布/快照服务测试 (SPEC_PERMISSION_SYSTEM §6):
 * <ul>
 *     <li>saveDraft canonical 唯一性强校验</li>
 *     <li>首次编辑克隆 PUBLISHED→draft 幂等 (不重复拷贝)</li>
 *     <li>发布事务: 空草稿拒绝 / 原子替换 + 双快照 + 草稿清空</li>
 *     <li>快照 checksum 去重 (同内容发布不新增快照行)</li>
 *     <li>恢复=只回草稿区不生效 (D9)</li>
 *     <li>草稿乐观锁 token 冲突 → POLICY_DRAFT_CONFLICT</li>
 * </ul>
 * v3 (2026-11-04): 种子角色集换代 — PUBLISHED p 行 = 91 (1 条 ADMIN 通配 + 90 预设直接授权; V32 拓扑 +5: OPS_READONLY/SERVICE_OPERATOR/FULL_OPERATOR 各 +topology, V36 发版 +5: OPS_READONLY +release:view / SERVICE+FULL 各 +release:view/operate, V39 重启 +5: OPS_READONLY +restart:view / SERVICE+FULL 各 +restart:view/operate),
 * 编辑样例角色用 ASSET_OPERATOR (5 直接授权: host:view/edit/import/export/collect).
 *
 * @author Yanglf
 */
class PolicyServiceIT extends IntegrationTestBase {

    private static final String ROLE = "ASSET_OPERATOR";

    @Autowired
    private IPolicyService policyService;
    @Autowired
    private IPermissionSeedService seedService;

    @BeforeEach
    void seed() {
        seedService.seedAll();
    }

    @Test
    void saveDraft_rejectsDuplicateCanonicalLines() {
        DraftPolicyLine line = new DraftPolicyLine(ROLE, "host:edit", null, null);
        assertThatThrownBy(() -> policyService.saveDraft(List.of(line, line), "EMPTY"))
                .isInstanceOf(BusinessException.class)
                .extracting(e -> ((BusinessException) e).getResultCode())
                .isEqualTo(ResultCode.POLICY_DUPLICATE);
    }

    @Test
    void firstEdit_clonesPublishedOnce_idempotently() {
        // 种子 = 91 条 PUBLISHED p 行 (1 ADMIN 通配 + 90 预设直接授权)
        assertThat(policyService.listPublishedP()).hasSize(91);
        List<String> publishedGrants = policyService.getRoleGrants(ROLE).permCodes();
        assertThat(publishedGrants).hasSize(5);

        List<String> newGrants = withoutHostEdit(publishedGrants);
        // 首次编辑: 克隆 91 行到草稿, 再把 ASSET_OPERATOR 的草稿授权换成 4 项 → 草稿总数 90
        policyService.updateRoleGrants(ROLE, newGrants);
        assertThat(policyService.listDraftP()).hasSize(90);
        // 再次编辑: 不重复克隆, 草稿总数不变 (幂等)
        policyService.updateRoleGrants(ROLE, newGrants);
        assertThat(policyService.listDraftP()).hasSize(90);

        RoleGrantsVO vo = policyService.getRoleGrants(ROLE);
        assertThat(vo.hasDraft()).isTrue();
        assertThat(vo.permCodes()).containsExactlyElementsOf(
                newGrants.stream().sorted().toList());
    }

    @Test
    void publish_withoutDraftRejected_withDraftAtomicallyReplaces() {
        assertThatThrownBy(() -> policyService.publish())
                .isInstanceOf(BusinessException.class)
                .extracting(e -> ((BusinessException) e).getResultCode())
                .isEqualTo(ResultCode.POLICY_NO_DRAFT);

        policyService.updateRoleGrants(ROLE, withoutHostEdit(policyService.getRoleGrants(ROLE).permCodes()));
        PublishResultVO result = policyService.publish();

        // 草稿清空, PUBLISHED 被草稿集原子替换 (91 - 1 = 90)
        assertThat(policyService.listDraftP()).isEmpty();
        assertThat(policyService.listPublishedP()).hasSize(90);
        RoleGrantsVO grants = policyService.getRoleGrants(ROLE);
        assertThat(grants.hasDraft()).isFalse();
        assertThat(grants.permCodes()).doesNotContain("host:edit");

        assertThat(result.publishedCount()).isEqualTo(90);
        assertThat(result.added()).isEmpty();
        assertThat(result.removed()).containsExactly("r:ASSET_OPERATOR|host:edit|no_rule|allow");

        // 双快照: 发布前自动快照 (种子集 91 行) + 新 head 快照 (90 行)
        List<SnapshotVO> snapshots = policyService.listSnapshots();
        assertThat(snapshots).hasSize(2);
        List<String> ids = snapshots.stream().map(SnapshotVO::id).toList();
        assertThat(ids).contains(result.snapshotId(), result.prePublishSnapshotId());
        assertThat(snapshots.stream().filter(SnapshotVO::head).map(SnapshotVO::id).toList())
                .containsExactly(result.snapshotId());
    }

    @Test
    void publish_sameContentTwice_snapshotChecksumDedupes() {
        policyService.updateRoleGrants(ROLE, withoutHostEdit(policyService.getRoleGrants(ROLE).permCodes()));
        PublishResultVO first = policyService.publish();
        assertThat(policyService.listSnapshots()).hasSize(2);

        // 把 head 快照恢复到草稿再原样发布: 内容不变 → 两个 snapshot 调用都命中 checksum 去重
        // v3: 快照含 ADMIN 通配行, 恢复入草稿时被剔除 (发布会重落通配不变量) → 91-1=90... head 为 90 行 → 草稿 89
        DraftStateVO restored = policyService.restoreSnapshot(first.snapshotId());
        assertThat(restored.policyCount()).isEqualTo(89);
        PublishResultVO second = policyService.publish();

        assertThat(first.snapshotId()).isEqualTo(second.snapshotId());
        assertThat(second.prePublishSnapshotId()).isEqualTo(second.snapshotId());
        assertThat(policyService.listSnapshots()).hasSize(2);
        assertThat(second.added()).isEmpty();
        assertThat(second.removed()).isEmpty();
    }

    @Test
    void restoreSnapshot_goesToDraftOnly_notLive() {
        policyService.updateRoleGrants(ROLE, withoutHostEdit(policyService.getRoleGrants(ROLE).permCodes()));
        PublishResultVO published = policyService.publish();
        List<String> publishedCanonical = canonicalSet(policyService.listPublishedP());

        // 恢复"发布前快照"(种子集 91 行, 含 host:edit) 到草稿, PUBLISHED 必须原封不动 (D9)
        // v3: r:ADMIN 通配行恢复时被剔除 → 草稿 91-1=90
        DraftStateVO state = policyService.restoreSnapshot(published.prePublishSnapshotId());
        assertThat(state.policyCount()).isEqualTo(90);
        assertThat(canonicalSet(policyService.listPublishedP())).containsExactlyElementsOf(publishedCanonical);
        assertThat(policyService.getRoleGrants(ROLE).permCodes()).contains("host:edit");
        assertThat(policyService.getRoleGrants(ROLE).hasDraft()).isTrue();

        // diff 能还原 "REMOVE r:ASSET_OPERATOR|host:edit" 即将被撤销的事实
        DraftDiffVO diff = policyService.draftDiff();
        assertThat(diff.hasDraft()).isTrue();
        assertThat(diff.items().stream()
                .filter(i -> i.subCode().equals("r:ASSET_OPERATOR") && i.objCode().equals("host:edit"))
                .map(DraftDiffVO.Item::changeType).toList())
                .containsExactly("ADD");
        assertThatThrownBy(() -> policyService.restoreSnapshot("not-exist-id"))
                .isInstanceOf(BusinessException.class)
                .extracting(e -> ((BusinessException) e).getResultCode())
                .isEqualTo(ResultCode.SNAPSHOT_NOT_FOUND);
    }

    @Test
    void saveDraft_optimisticTokenConflict() {
        DraftPolicyLine lineA = new DraftPolicyLine(ROLE, "host:edit", null, null);
        DraftPolicyLine lineB = new DraftPolicyLine(ROLE, "host:view", null, null);

        // 首次从空草稿保存 (客户端持 "EMPTY" token, 克隆后视为初版基线)
        DraftStateVO first = policyService.saveDraft(List.of(lineA), "EMPTY");
        assertThat(first.draftToken()).isNotEqualTo("EMPTY");
        assertThat(first.policyCount()).isEqualTo(1);

        // 持正确 token 覆盖 → 成功并换新 token
        DraftStateVO second = policyService.saveDraft(List.of(lineA, lineB), first.draftToken());
        assertThat(second.policyCount()).isEqualTo(2);
        assertThat(second.draftToken()).isNotEqualTo(first.draftToken());

        // 并发覆盖场景: 持过期 token → 冲突
        assertThatThrownBy(() -> policyService.saveDraft(List.of(lineB), first.draftToken()))
                .isInstanceOf(BusinessException.class)
                .extracting(e -> ((BusinessException) e).getResultCode())
                .isEqualTo(ResultCode.POLICY_DRAFT_CONFLICT);
        // 草稿已存在时 "EMPTY" token 同样冲突
        assertThatThrownBy(() -> policyService.saveDraft(List.of(lineB), "EMPTY"))
                .isInstanceOf(BusinessException.class)
                .extracting(e -> ((BusinessException) e).getResultCode())
                .isEqualTo(ResultCode.POLICY_DRAFT_CONFLICT);
    }

    @Test
    void discardDraft_clearsDraftAreaOnly() {
        policyService.updateRoleGrants(ROLE, List.of("host:view"));
        assertThat(policyService.listDraftP()).isNotEmpty();
        DraftStateVO state = policyService.discardDraft();
        assertThat(state.policyCount()).isZero();
        assertThat(state.draftToken()).isEqualTo("EMPTY");
        assertThat(policyService.listDraftP()).isEmpty();
        assertThat(policyService.listPublishedP()).hasSize(91);
        DraftDiffVO diff = policyService.draftDiff();
        assertThat(diff.hasDraft()).isFalse();
    }

    @Test
    void conditionJson_originalRoundTrips_verbatimThroughSave() {
        // SPEC D11 双字段制: condition_json 存编辑态原文 + rule_expr 存编译产物, 编辑器可回显
        ConditionNode condition = new ConditionNode.FunctionCall(
                ConditionFunctionKind.IP_MATCH, "env.ip", "10.0.0.0/8", null);
        policyService.saveDraft(List.of(
                new DraftPolicyLine(ROLE, "host:edit", null, condition, null)), "EMPTY");

        // 1) DB 两列: condition_json 逐字等于语法树序列化, rule_expr 为编译产物
        String raw = jdbc.queryForObject(
                "SELECT condition_json FROM sys_policy WHERE publish_status='DRAFT' AND obj_code='host:edit'",
                String.class);
        String expectedRaw = JsonUtils.toJson(condition);
        assertThat(raw).isEqualTo(expectedRaw);
        String rule = jdbc.queryForObject(
                "SELECT rule_expr FROM sys_policy WHERE publish_status='DRAFT' AND obj_code='host:edit'",
                String.class);
        assertThat(rule).isEqualTo("ipMatch(env.ip, '10.0.0.0/8')");

        // 2) 行 DTO (draft/lines 数据源) 读回原文
        DraftPolicyLine readBack = policyService.listDraftLines().stream()
                .filter(l -> l.objCode().equals("host:edit")).findFirst().orElseThrow();
        assertThat(readBack.conditionJson()).isInstanceOf(ConditionNode.FunctionCall.class);
        assertThat(readBack.ruleExpr()).isEqualTo("ipMatch(env.ip, '10.0.0.0/8')");
        assertThat(JsonUtils.toJson(readBack.conditionJson())).isEqualTo(expectedRaw);

        // 3) diff 项同样回带 conditionJson
        assertThat(policyService.draftDiff().items().stream()
                .filter(i -> i.objCode().equals("host:edit") && i.subCode().equals("r:ASSET_OPERATOR"))
                .findFirst().orElseThrow().conditionJson())
                .isInstanceOf(ConditionNode.FunctionCall.class);
    }

    @Test
    void conditionJson_survivesPublish_snapshotRestore_publishAgain() {
        ConditionNode condition = new ConditionNode.FunctionCall(
                ConditionFunctionKind.IP_MATCH, "env.ip", "10.0.0.0/8", null);
        policyService.saveDraft(List.of(
                new DraftPolicyLine(ROLE, "host:edit", null, condition, null),
                new DraftPolicyLine(ROLE, "host:view", null, null, null)), "EMPTY");
        PublishResultVO published = policyService.publish();

        // 发布后生效集回读 (无草稿 → 回退 PUBLISHED 口径): conditionJson 不丢
        DraftPolicyLine publishedLine = policyService.listDraftLines().stream()
                .filter(l -> l.objCode().equals("host:edit")).findFirst().orElseThrow();
        assertThat(publishedLine.conditionJson()).isInstanceOf(ConditionNode.FunctionCall.class);

        // 快照 snapshot_data 行带 conditionJson → 恢复到草稿不丢
        policyService.restoreSnapshot(published.snapshotId());
        DraftPolicyLine restored = policyService.listDraftLines().stream()
                .filter(l -> l.objCode().equals("host:edit")).findFirst().orElseThrow();
        assertThat(restored.conditionJson()).isInstanceOf(ConditionNode.FunctionCall.class);
        assertThat(restored.ruleExpr()).isEqualTo("ipMatch(env.ip, '10.0.0.0/8')");

        // 再发布 (内容相同, checksum 去重) → 生效集 condition_json 仍逐字一致
        policyService.publish();
        String raw = jdbc.queryForObject(
                "SELECT condition_json FROM sys_policy WHERE publish_status='PUBLISHED' AND obj_code='host:edit'",
                String.class);
        assertThat(raw).isEqualTo(JsonUtils.toJson(condition));
    }

    @Test
    void listDraftLines_publishedFallback_thenDraftPreferred() {
        // 无草稿: 回退 PUBLISHED 全集
        assertThat(policyService.listDraftLines()).hasSize(91)
                .allMatch(l -> l.conditionJson() == null && "no_rule".equals(l.ruleExpr()));

        // 有草稿: 草稿口径 (只出草稿行, 不回退混编)
        policyService.saveDraft(List.of(
                new DraftPolicyLine(ROLE, "host:view", null, null, null)), "EMPTY");
        assertThat(policyService.listDraftLines()).hasSize(1)
                .singleElement()
                .satisfies(l -> {
                    assertThat(l.roleCode()).isEqualTo(ROLE);
                    assertThat(l.objCode()).isEqualTo("host:view");
                });
    }

    private List<String> withoutHostEdit(List<String> grants) {
        List<String> copy = new ArrayList<>(grants);
        assertThat(copy.remove("host:edit")).isTrue();
        return copy;
    }

    private List<String> canonicalSet(List<SysPolicy> rows) {
        return rows.stream()
                .map(r -> r.getSubCode() + "|" + r.getObjCode() + "|" + r.getRuleExpr() + "|" + r.getEft())
                .sorted().toList();
    }
}
