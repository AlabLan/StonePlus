package io.github.alablan.stoneplus.it.permission;

import io.github.alablan.stoneplus.permission.service.IPermissionSeedService;
import io.github.alablan.stoneplus.permission.service.IPolicyService;
import io.github.alablan.stoneplus.support.IntegrationTestBase;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

import java.util.ArrayList;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;

/**
 * 发布备注 (Policy Inspector PV8/PV9) 测试 — SPEC §5 PublishRemarkIT:
 * <ul>
 *     <li>带 remark 发布 → head 快照 description=remark + PUBLISH 审计 detail 含 remark;
 *         name = "发布 {operator} +{增} −{删}" (语义化命名)</li>
 *     <li>无 body 发布完全兼容 (description 回落自动文案, 审计 remark=null)</li>
 *     <li>零内容变化发布 → 快照行数不增 (checksum 去重) 但审计留痕 remark</li>
 * </ul>
 *
 * @author Yanglf
 */
@org.springframework.test.context.TestPropertySource(
        properties = {"stone-plus.auth.filter-enabled=true", "stone-plus.auth.rbac-enabled=true"})
class PublishRemarkIT extends IntegrationTestBase {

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
    void publishWithRemark_landsOnHeadSnapshotAndAudit() throws Exception {
        createAdmin("admin1");
        String token = loginAndGetToken("admin1", "admin-pass-123");

        List<String> grants = new ArrayList<>(policyService.getRoleGrants(ROLE).permCodes());
        assertThat(grants.remove("host:edit")).isTrue();
        policyService.updateRoleGrants(ROLE, grants);

        mockMvc.perform(post("/admin/permission/publish")
                        .header("Authorization", "Bearer " + token)
                        .contentType("application/json")
                        .content("{\"remark\":\"下线 host:edit 试点\"}"))
                .andExpect(jsonPath("$.code").value(0));

        // head 快照: description=remark; PV9 命名 发布 {operator} +{增} −{删}; kind/operator 入库
        var head = jdbc.queryForMap(
                "SELECT name, description, kind, operator, is_head FROM sys_policy_snapshot WHERE is_head=1");
        assertThat(head.get("description")).isEqualTo("下线 host:edit 试点");
        assertThat(head.get("name")).isEqualTo("发布 admin1 +0 −1");
        assertThat(head.get("kind")).isEqualTo("PUBLISH_HEAD");
        assertThat(head.get("operator")).isEqualTo("admin1");

        // 发布前备份: kind=AUTO_PRE_PUBLISH + operator
        var pre = jdbc.queryForMap(
                "SELECT kind, operator FROM sys_policy_snapshot WHERE name LIKE 'auto-pre-publish-%'");
        assertThat(pre.get("kind")).isEqualTo("AUTO_PRE_PUBLISH");
        assertThat(pre.get("operator")).isEqualTo("admin1");

        // PV8: PUBLISH 审计 detail 无条件含 remark
        String detail = jdbc.queryForObject(
                "SELECT detail_json FROM sys_policy_change_log WHERE change_type='PUBLISH' "
                        + "ORDER BY create_time DESC LIMIT 1", String.class);
        assertThat(detail).contains("\"remark\":\"下线 host:edit 试点\"");
    }

    @Test
    void publishWithoutBody_fullyCompatible() throws Exception {
        createAdmin("admin1");
        String token = loginAndGetToken("admin1", "admin-pass-123");
        policyService.updateRoleGrants(ROLE, List.of("host:view"));

        // 无 body 调用 (既有前端/脚本零改)
        mockMvc.perform(post("/admin/permission/publish")
                        .header("Authorization", "Bearer " + token))
                .andExpect(jsonPath("$.code").value(0));

        var head = jdbc.queryForMap("SELECT name, description FROM sys_policy_snapshot WHERE is_head=1");
        assertThat(head.get("description")).isEqualTo("发布快照 (当前生效集)");
        // 无 body 时 remark=null 也落审计 (detail 键恒在, 前端按 key 消费即可)
        String detail = jdbc.queryForObject(
                "SELECT detail_json FROM sys_policy_change_log WHERE change_type='PUBLISH' "
                        + "ORDER BY create_time DESC LIMIT 1", String.class);
        assertThat(detail).contains("\"remark\":null");
    }

    @Test
    void zeroChangePublish_noNewSnapshotRow_butRemarkAudited() {
        // 首次发布建立两个快照 (operator="system" — 无登录上下文服务直调)
        List<String> grants = new ArrayList<>(policyService.getRoleGrants(ROLE).permCodes());
        assertThat(grants.remove("host:edit")).isTrue();
        policyService.updateRoleGrants(ROLE, grants);
        policyService.publish("首次发布");
        Integer rowsAfterFirst = jdbc.queryForObject(
                "SELECT COUNT(*) FROM sys_policy_snapshot", Integer.class);
        assertThat(rowsAfterFirst).isEqualTo(2);

        // 零内容变化再发布: pre-publish 与 head 都命中 checksum 去重
        policyService.updateRoleGrants(ROLE, policyService.getRoleGrants(ROLE).permCodes());
        policyService.publish("未变化的备注");

        Integer rowsAfterSecond = jdbc.queryForObject(
                "SELECT COUNT(*) FROM sys_policy_snapshot", Integer.class);
        assertThat(rowsAfterSecond).isEqualTo(rowsAfterFirst);

        // PV8 根治点: 快照行被去重吞掉, 但备注仍在审计留痕 (两次 PUBLISH 审计各记其 remark)
        List<String> details = jdbc.queryForList(
                "SELECT detail_json FROM sys_policy_change_log WHERE change_type='PUBLISH' "
                        + "ORDER BY create_time", String.class);
        assertThat(details).hasSize(2);
        assertThat(details.get(0)).contains("\"remark\":\"首次发布\"");
        assertThat(details.get(1)).contains("\"remark\":\"未变化的备注\"");
        // 第二次发布 added/removed 为空 (零变化签名, 前端据此提示"内容未变化")
        assertThat(details.get(1)).contains("\"added\":[]").contains("\"removed\":[]");
    }
}
