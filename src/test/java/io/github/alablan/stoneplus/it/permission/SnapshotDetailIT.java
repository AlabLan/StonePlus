package io.github.alablan.stoneplus.it.permission;

import io.github.alablan.stoneplus.common.exception.BusinessException;
import io.github.alablan.stoneplus.common.response.ResultCode;
import io.github.alablan.stoneplus.permission.dto.PolicyLineView;
import io.github.alablan.stoneplus.permission.dto.PolicySetDiff;
import io.github.alablan.stoneplus.permission.dto.PublishResultVO;
import io.github.alablan.stoneplus.permission.dto.SnapshotDetailVO;
import io.github.alablan.stoneplus.permission.dto.SnapshotVO;
import io.github.alablan.stoneplus.permission.entity.SysPolicySnapshot;
import io.github.alablan.stoneplus.permission.mapper.SysPolicySnapshotMapper;
import io.github.alablan.stoneplus.permission.service.IPermissionSeedService;
import io.github.alablan.stoneplus.permission.service.IPolicyService;
import io.github.alablan.stoneplus.permission.service.IPolicyViewService;
import io.github.alablan.stoneplus.support.IntegrationTestBase;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

import java.util.ArrayList;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;

/**
 * GET /admin/permission/snapshots/{id} 快照详情测试 (Policy Inspector SPEC §5 — SnapshotDetailTest):
 * <ul>
 *     <li>详情 shape (元信息全量 + 富化 p + g 恒 null 语义占位)</li>
 *     <li>diffVsPublished 三态 (ADD/REMOVE/MODIFY, 键 sub|obj; 内容含 conditionJson 口径)</li>
 *     <li>不存在 → 43_057 (service 与 API 双侧)</li>
 *     <li>老快照 (snapshot_data 行无 conditionJson 字段) 兼容不炸</li>
 * </ul>
 *
 * @author Yanglf
 */
@org.springframework.test.context.TestPropertySource(
        properties = {"stone-plus.auth.filter-enabled=true", "stone-plus.auth.rbac-enabled=true"})
class SnapshotDetailIT extends IntegrationTestBase {

    private static final String ROLE = "ASSET_OPERATOR";

    @Autowired
    private IPolicyViewService policyViewService;
    @Autowired
    private IPolicyService policyService;
    @Autowired
    private IPermissionSeedService seedService;
    @Autowired
    private SysPolicySnapshotMapper snapshotMapper;

    @BeforeEach
    void seed() {
        seedService.seedAll();
    }

    @Test
    void detailShape_andDiffVsPublishedThreeStates() throws Exception {
        // 先登录完成种子 (login 挂钩会重放 seedAll 幂等播种, 会重新补齐被移除的种子 p 行,
        // 故全部发布操作必须发生在最后一次登录之后)
        createAdmin("admin1");
        String token = loginAndGetToken("admin1", "admin-pass-123");

        // 1) 发布一次: 去掉 host:edit (90 行生效), 发布前快照 = 种子集 91 行
        // (种子 p 行轨迹: 73→76 (+option:read) → 81 (V32 拓扑, OPS_READONLY/SERVICE/FULL +5) → 86 (V36 发版, 同三角色 +release) → 91 (V39 重启, 同三角色 +restart))
        List<String> grants = new ArrayList<>(policyService.getRoleGrants(ROLE).permCodes());
        assertThat(grants.remove("host:edit")).isTrue();
        policyService.updateRoleGrants(ROLE, grants);
        PublishResultVO published = policyService.publish();

        // 2) 发布前快照详情: 与元信息对齐; 快照多 host:edit → added
        SnapshotDetailVO detail = policyViewService.snapshotDetail(published.prePublishSnapshotId());
        assertThat(detail.id()).isEqualTo(published.prePublishSnapshotId());
        assertThat(detail.policyCount()).isEqualTo(91);
        assertThat(detail.head()).isFalse();
        assertThat(detail.name()).startsWith("auto-pre-publish-");
        assertThat(detail.checksum()).isNotBlank();
        assertThat(detail.createTime()).isNotNull();
        assertThat(detail.p()).hasSize(91);
        assertThat(detail.g()).isNull(); // PV5 语义占位
        // 富化同源: ADMIN 通配行在
        PolicyLineView adminRow = detail.p().stream()
                .filter(r -> r.sub().equals("r:ADMIN") && r.obj().equals("*")).findFirst().orElseThrow();
        assertThat(adminRow._display().subName()).isEqualTo("管理员");
        assertThat(adminRow._display().objWildcard()).isEqualTo(PolicyLineView.Wildcard.GLOBAL);
        // diff: 快照有 host:edit 而当前生效无 (恢复+发布后即将新增)
        PolicySetDiff diff = detail.diffVsPublished();
        assertThat(diff.added()).containsExactly("r:ASSET_OPERATOR|host:edit");
        assertThat(diff.removed()).isEmpty();
        assertThat(diff.modified()).isEmpty();

        // 3) 新 head 快照 = 当前生效集 → 三态全空
        SnapshotDetailVO head = policyViewService.snapshotDetail(published.snapshotId());
        assertThat(head.head()).isTrue();
        assertThat(head.diffVsPublished().added()).isEmpty();
        assertThat(head.diffVsPublished().removed()).isEmpty();
        assertThat(head.diffVsPublished().modified()).isEmpty();

        // 4) MODIFY: 再造草稿把 host:view eft 翻成 deny 发布 → 老快照 vs 新生效 = host:view 同键内容异
        policyService.updateRoleGrants(ROLE, policyService.getRoleGrants(ROLE).permCodes());
        jdbc.update("UPDATE sys_policy SET eft='deny' "
                + "WHERE publish_status='DRAFT' AND sub_code='r:ASSET_OPERATOR' AND obj_code='host:view'");
        policyService.publish();

        SnapshotDetailVO again = policyViewService.snapshotDetail(published.prePublishSnapshotId());
        assertThat(again.diffVsPublished().added()).containsExactly("r:ASSET_OPERATOR|host:edit");
        assertThat(again.diffVsPublished().modified()).containsExactly("r:ASSET_OPERATOR|host:view");
        assertThat(again.diffVsPublished().removed()).isEmpty();

        // 5) API 形状: g=null / diffVsPublished 键 / _display 嵌套
        mockMvc.perform(get("/admin/permission/snapshots/" + published.prePublishSnapshotId())
                        .header("Authorization", "Bearer " + token))
                .andExpect(jsonPath("$.code").value(0))
                .andExpect(jsonPath("$.data.policyCount").value(91))
                .andExpect(jsonPath("$.data.g").doesNotExist()) // null 即不存在
                .andExpect(jsonPath("$.data.p[0]._display.subKind").exists())
                .andExpect(jsonPath("$.data.diffVsPublished.added[0]").value("r:ASSET_OPERATOR|host:edit"))
                .andExpect(jsonPath("$.data.diffVsPublished.modified[0]").value("r:ASSET_OPERATOR|host:view"));
    }

    @Test
    void notFound_43057_serviceAndApi() throws Exception {
        assertThatThrownBy(() -> policyViewService.snapshotDetail("not-exist-id"))
                .isInstanceOf(BusinessException.class)
                .extracting(e -> ((BusinessException) e).getResultCode())
                .isEqualTo(ResultCode.SNAPSHOT_NOT_FOUND);

        createAdmin("admin1");
        String token = loginAndGetToken("admin1", "admin-pass-123");
        mockMvc.perform(get("/admin/permission/snapshots/not-exist-id")
                        .header("Authorization", "Bearer " + token))
                .andExpect(jsonPath("$.code").value(43_057));
    }

    @Test
    void legacySnapshot_withoutConditionJsonRow_compatible() {
        // 老快照 (D11 双字段制之前): snapshot_data 行无 conditionJson 字段 → condition 富化为 null, 不炸
        SysPolicySnapshot legacy = new SysPolicySnapshot();
        legacy.setName("legacy-snapshot");
        legacy.setDescription("老格式快照 (无 conditionJson 字段)");
        legacy.setPolicyCount(1);
        legacy.setSnapshotData(
                "[{\"subCode\":\"r:BASE\",\"objCode\":\"workbench:view\",\"ruleExpr\":\"no_rule\",\"eft\":\"allow\"}]");
        legacy.setChecksum("legacy-checksum-" + System.nanoTime());
        legacy.setIsHead(0);
        snapshotMapper.insert(legacy);

        SnapshotDetailVO detail = policyViewService.snapshotDetail(legacy.getId());
        assertThat(detail.p()).hasSize(1);
        PolicyLineView row = detail.p().get(0);
        assertThat(row.sub()).isEqualTo("r:BASE");
        assertThat(row._display().condition()).isNull();
        assertThat(row._display().objName()).isEqualTo("工作台统计");
        // diff 同样可算 (老快照 vs 当前生效含 workbench:view → 无差异)
        assertThat(detail.diffVsPublished().modified()).isEmpty();
    }

    @Test
    void listSnapshots_stillAlignedWithDetailMeta() {
        policyService.updateRoleGrants(ROLE, List.of("host:view"));
        policyService.publish();
        List<SnapshotVO> listed = policyService.listSnapshots();
        assertThat(listed).isNotEmpty();
        SnapshotDetailVO detail = policyViewService.snapshotDetail(listed.get(0).id());
        assertThat(detail.name()).isEqualTo(listed.get(0).name());
        assertThat(detail.checksum()).isEqualTo(listed.get(0).checksum());
        assertThat(detail.policyCount()).isEqualTo(listed.get(0).policyCount());
    }
}
