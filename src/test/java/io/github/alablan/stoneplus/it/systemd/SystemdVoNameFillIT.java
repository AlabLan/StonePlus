package io.github.alablan.stoneplus.it.systemd;

import io.github.alablan.stoneplus.host.entity.AccountType;
import io.github.alablan.stoneplus.host.entity.Host;
import io.github.alablan.stoneplus.host.entity.HostAccount;
import io.github.alablan.stoneplus.host.mapper.HostAccountMapper;
import io.github.alablan.stoneplus.host.mapper.HostMapper;
import io.github.alablan.stoneplus.support.IntegrationTestBase;
import io.github.alablan.stoneplus.systemd.entity.SystemdService;
import io.github.alablan.stoneplus.systemd.service.ISystemdService;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

import java.util.ArrayList;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * systemd VO username / hostIp 批量补齐端点 IT (2026-11-13 字典截断事故修复).
 * <p>
 * 与 {@code ProcessVoNameFillIT} 同构: page/detail 同口径对号入座 +
 * fail-soft (账号/主机被删 → 字段省略, 全局 non_null 序列化)。
 * systemd 清单页的 host 字典此前用 ENABLED scope (FAILED 主机不在字典),
 * 裸 hostId 兜底是存量泄漏 — VO 直带 hostIp 后一并治愈。
 */
class SystemdVoNameFillIT extends IntegrationTestBase {

    @Autowired
    ObjectMapper objectMapper;
    @Autowired
    ISystemdService systemdService;
    @Autowired
    HostAccountMapper hostAccountMapper;
    @Autowired
    HostMapper hostMapper;

    @Test
    @DisplayName("page/detail: username/hostIp 逐行对号入座 (两主机两账号混排不错位)")
    void pageAndDetail_fillNames() throws Exception {
        Host hostA = createHost("10.78.1.1");
        Host hostB = createHost("10.78.1.2");
        HostAccount accA = createAccount("10.78.1.1", "carol", AccountType.NORMAL);
        HostAccount accB = createAccount("10.78.1.2", "dave", AccountType.NORMAL);
        SystemdService a = systemdService.create(entity(hostA, accA, "a-nginx.service"), null);
        SystemdService b = systemdService.create(entity(hostB, accB, "b-nginx.service"), null);

        JsonNode records = pageRecords();
        JsonNode rowA = byId(records, a.getId());
        JsonNode rowB = byId(records, b.getId());
        assertThat(rowA.get("username").asText()).isEqualTo("carol");
        assertThat(rowA.get("hostIp").asText()).isEqualTo("10.78.1.1");
        assertThat(rowB.get("username").asText()).isEqualTo("dave");
        assertThat(rowB.get("hostIp").asText()).isEqualTo("10.78.1.2");

        mockMvc.perform(get("/systemd/{id}", a.getId()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(0))
                .andExpect(jsonPath("$.data.username").value("carol"))
                .andExpect(jsonPath("$.data.hostIp").value("10.78.1.1"));
    }

    @Test
    @DisplayName("fail-soft: 账号/主机被删 → username/hostIp 缺省 (non_null 省略), 其余字段照常")
    void missingReferences_nameOmitted() throws Exception {
        Host hostA = createHost("10.78.2.1");
        HostAccount accA = createAccount("10.78.2.1", "ghost", AccountType.NORMAL);
        SystemdService orphanAccount = systemdService.create(entity(hostA, accA, "ghost.service"), null);
        Host hostB = createHost("10.78.2.2");
        HostAccount accB = createAccount("10.78.2.2", "kept", AccountType.NORMAL);
        SystemdService orphanHost = systemdService.create(entity(hostB, accB, "kept.service"), null);

        hostAccountMapper.deleteById(accA.getId());
        hostMapper.deleteById(hostB.getId());

        JsonNode records = pageRecords();
        JsonNode rowAcct = byId(records, orphanAccount.getId());
        assertThat(rowAcct.hasNonNull("username")).isFalse();
        assertThat(rowAcct.get("hostIp").asText()).isEqualTo("10.78.2.1");
        JsonNode rowHost = byId(records, orphanHost.getId());
        assertThat(rowHost.get("username").asText()).isEqualTo("kept");
        assertThat(rowHost.hasNonNull("hostIp")).isFalse();

        mockMvc.perform(get("/systemd/{id}", orphanAccount.getId()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.username").doesNotExist())
                .andExpect(jsonPath("$.data.hostIp").value("10.78.2.1"));
    }

    // ============== helper ==============

    private static SystemdService entity(Host host, HostAccount account, String unitName) {
        SystemdService entity = new SystemdService();
        entity.setHostId(host.getId());
        entity.setAccountId(account.getId());
        entity.setUnitName(unitName);
        return entity;
    }

    private JsonNode pageRecords() throws Exception {
        String body = mockMvc.perform(get("/systemd/page").param("size", "50"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(0))
                .andReturn().getResponse().getContentAsString();
        return objectMapper.readTree(body).at("/data/records");
    }

    private static JsonNode byId(JsonNode records, String id) {
        List<JsonNode> rows = new ArrayList<>();
        records.forEach(rows::add);
        return rows.stream()
                .filter(r -> id.equals(r.at("/id").asText()))
                .findFirst()
                .orElseThrow(() -> new AssertionError("record not found: " + id));
    }
}
