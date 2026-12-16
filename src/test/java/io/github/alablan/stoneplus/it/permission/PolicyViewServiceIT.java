package io.github.alablan.stoneplus.it.permission;

import io.github.alablan.stoneplus.permission.dto.GLineView;
import io.github.alablan.stoneplus.permission.dto.PolicyLineView;
import io.github.alablan.stoneplus.permission.dto.PolicyViewVO;
import io.github.alablan.stoneplus.permission.entity.SysPolicy;
import io.github.alablan.stoneplus.permission.service.IPermissionSeedService;
import io.github.alablan.stoneplus.permission.service.IPolicyService;
import io.github.alablan.stoneplus.permission.service.IPolicyViewService;
import io.github.alablan.stoneplus.support.IntegrationTestBase;
import io.github.alablan.stoneplus.user.entity.User;
import io.github.alablan.stoneplus.user.entity.UserStatus;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

import java.util.ArrayList;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * PolicyViewService 组装形状测试 (Policy Inspector SPEC §5 — PolicyViewServiceTest):
 * <ul>
 *     <li>draft 二态 (hasDraft 时 p 全量 / 无草稿 p=null, diff=null)</li>
 *     <li>u: 绑定 username 批量回填 + 已删用户 null</li>
 *     <li>objWildcard 三态判定 (GLOBAL / TAIL / NONE) 与 objName 富化</li>
 *     <li>diff 三态键 sub|obj (含 MODIFY = 同键内容异)</li>
 *     <li>p 行 u: sub 前向兼容 (subKind=USER)</li>
 * </ul>
 * v3 种子: PUBLISHED p 行 = 91 (1 ADMIN 通配 + 90 预设直接授权, V32 拓扑 +5, V36 发版 +5, V39 重启 +5); g 继承边 = 7 (岗位→BASE).
 *
 * @author Yanglf
 */
class PolicyViewServiceIT extends IntegrationTestBase {

    private static final String ROLE = "ASSET_OPERATOR";

    @Autowired
    private IPolicyViewService policyViewService;
    @Autowired
    private IPolicyService policyService;
    @Autowired
    private IPermissionSeedService seedService;

    @BeforeEach
    void seed() {
        seedService.seedAll();
    }

    @Test
    void noDraft_honestTwoStateShape() {
        PolicyViewVO view = policyViewService.policyView();

        // PV4 草稿语义诚实: 无草稿 p=null, diff=null; token=EMPTY
        assertThat(view.draft().hasDraft()).isFalse();
        assertThat(view.draft().p()).isNull();
        assertThat(view.draft().diffToken()).isEqualTo("EMPTY");
        assertThat(view.diff()).isNull();

        // published.p 全量 = 种子 91 行; model 段五节齐全
        assertThat(view.published().p()).hasSize(91);
        assertThat(view.model().policyTokens()).containsExactly("sub", "obj", "rule", "eft");
        assertThat(view.model().requestTokens()).containsExactly("sub", "obj", "ctx");
        assertThat(view.model().raw()).contains("[policy_definition]");

        // ADMIN 通配行: GLOBAL 通配 + 角色名 + objName null
        PolicyLineView adminRow = findP(view.published().p(), "r:ADMIN", "*");
        assertThat(adminRow._display().subKind()).isEqualTo(PolicyLineView.SubKind.ROLE);
        assertThat(adminRow._display().subName()).isEqualTo("管理员");
        assertThat(adminRow._display().objWildcard()).isEqualTo(PolicyLineView.Wildcard.GLOBAL);
        assertThat(adminRow._display().objName()).isNull();
        assertThat(adminRow._display().condition()).isNull();

        // 普通目录点: objName 中文富化 + NONE 通配
        PolicyLineView hostEdit = findP(view.published().p(), "r:ASSET_OPERATOR", "host:edit");
        assertThat(hostEdit._display().subName()).isEqualTo("资产操作员");
        assertThat(hostEdit._display().objName()).isEqualTo("主机编辑/删除");
        assertThat(hostEdit._display().objWildcard()).isEqualTo(PolicyLineView.Wildcard.NONE);
        assertThat(hostEdit.rule()).isEqualTo("no_rule");
        assertThat(hostEdit.eft()).isEqualTo("allow");

        // g 行: 7 条角色继承 (岗位→BASE), 名字双向富化
        List<GLineView> inherit = view.g().stream()
                .filter(g -> g.kind() == GLineView.Kind.ROLE_INHERIT).toList();
        assertThat(inherit).hasSize(7);
        GLineView assetInherit = inherit.stream()
                .filter(g -> g.subject().equals("r:ASSET_OPERATOR")).findFirst().orElseThrow();
        assertThat(assetInherit.role()).isEqualTo("r:BASE");
        assertThat(assetInherit._display().subjectName()).isEqualTo("资产操作员");
        assertThat(assetInherit._display().roleName()).isEqualTo("基础权限包");
        assertThat(assetInherit._display().userName()).isNull();
    }

    @Test
    void userBinding_usernameBackfill_andDeletedUserNull() {
        User user = createUser("viewer1", "pass-12345", List.of("OPS_READONLY"), UserStatus.ACTIVE);
        // 已删用户残影: g 行还在 user 行没了
        policyService.insertGIfAbsent(SysPolicy.userSubject("ghost-user-id"), SysPolicy.roleSubject("OPS_READONLY"));

        PolicyViewVO view = policyViewService.policyView();

        // 已有用户: username 回填
        GLineView binding = view.g().stream()
                .filter(g -> g.subject().equals(SysPolicy.userSubject(user.getId())))
                .findFirst().orElseThrow();
        assertThat(binding.kind()).isEqualTo(GLineView.Kind.USER_BINDING);
        assertThat(binding._display().userName()).isEqualTo("viewer1");
        assertThat(binding._display().subjectName()).isEqualTo("viewer1");
        assertThat(binding._display().roleName()).isEqualTo("只读运维");

        // 已删用户: username 查不到 → null (前端标"已删除")
        GLineView ghost = view.g().stream()
                .filter(g -> g.subject().equals("u:ghost-user-id")).findFirst().orElseThrow();
        assertThat(ghost.kind()).isEqualTo(GLineView.Kind.USER_BINDING);
        assertThat(ghost._display().userName()).isNull();
        assertThat(ghost._display().subjectName()).isNull();
    }

    @Test
    void userSubjectPRow_forwardCompatible() {
        User user = createUser("direct1", "pass-12345", List.of(), UserStatus.ACTIVE);
        policyService.insertPIfAbsent(SysPolicy.userSubject(user.getId()), "host:view");

        PolicyViewVO view = policyViewService.policyView();
        PolicyLineView row = findP(view.published().p(), SysPolicy.userSubject(user.getId()), "host:view");

        assertThat(row._display().subKind()).isEqualTo(PolicyLineView.SubKind.USER);
        assertThat(row._display().subName()).isEqualTo("direct1");
        assertThat(row._display().objName()).isEqualTo("主机查询");
    }

    @Test
    void objWildcard_tailJudgement() {
        policyService.insertPIfAbsent(SysPolicy.roleSubject(ROLE), "host:*");

        PolicyLineView row = findP(policyViewService.policyView().published().p(),
                "r:ASSET_OPERATOR", "host:*");
        assertThat(row._display().objWildcard()).isEqualTo(PolicyLineView.Wildcard.TAIL);
        assertThat(row._display().objName()).isNull();
    }

    @Test
    void draft_twoStateAndDiffThreeStates() {
        // 1) 造草稿: ASSET_OPERATOR 去掉 host:edit → REMOVE 一条
        List<String> grants = new ArrayList<>(policyService.getRoleGrants(ROLE).permCodes());
        assertThat(grants.remove("host:edit")).isTrue();
        policyService.updateRoleGrants(ROLE, grants);

        PolicyViewVO view = policyViewService.policyView();
        assertThat(view.draft().hasDraft()).isTrue();
        assertThat(view.draft().p()).hasSize(90); // 91 - host:edit
        assertThat(view.draft().diffToken()).isNotEqualTo("EMPTY");
        assertThat(view.diff().added()).isEmpty();
        assertThat(view.diff().removed()).containsExactly("r:ASSET_OPERATOR|host:edit");
        assertThat(view.diff().modified()).isEmpty();

        // 2) 同键内容异 → MODIFY: 把草稿中 host:view 的 eft 翻成 deny
        //    (注: 草稿克隆集含 r:ADMIN 通配行, 无法走 whole-set saveDraft — ADMIN 行强拒写;
        //     等价于编辑器条件下发 deny, 直接落库构造)
        jdbc.update("UPDATE sys_policy SET eft='deny' "
                + "WHERE publish_status='DRAFT' AND sub_code='r:ASSET_OPERATOR' AND obj_code='host:view'");

        PolicyViewVO view2 = policyViewService.policyView();
        assertThat(view2.diff().modified()).containsExactly("r:ASSET_OPERATOR|host:view");
        assertThat(view2.diff().removed()).containsExactly("r:ASSET_OPERATOR|host:edit");
        assertThat(view2.diff().added()).isEmpty();

        // 3) 草稿行同样被富化
        PolicyLineView draftRow = findP(view2.draft().p(), "r:ASSET_OPERATOR", "host:view");
        assertThat(draftRow.eft()).isEqualTo("deny");
        assertThat(draftRow._display().objName()).isEqualTo("主机查询");
    }

    private PolicyLineView findP(List<PolicyLineView> rows, String sub, String obj) {
        return rows.stream()
                .filter(r -> r.sub().equals(sub) && r.obj().equals(obj))
                .findFirst().orElseThrow();
    }
}
