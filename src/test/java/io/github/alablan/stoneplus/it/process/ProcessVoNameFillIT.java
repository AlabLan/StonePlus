package io.github.alablan.stoneplus.it.process;

import io.github.alablan.stoneplus.host.entity.AccountType;
import io.github.alablan.stoneplus.host.entity.Host;
import io.github.alablan.stoneplus.host.entity.HostAccount;
import io.github.alablan.stoneplus.host.mapper.HostAccountMapper;
import io.github.alablan.stoneplus.host.mapper.HostMapper;
import io.github.alablan.stoneplus.process.entity.ProcessEntryMode;
import io.github.alablan.stoneplus.process.entity.ProcessManaged;
import io.github.alablan.stoneplus.process.mapper.ProcessManagedMapper;
import io.github.alablan.stoneplus.support.IntegrationTestBase;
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
 * 进程 VO username / hostIp 批量补齐端点 IT (2026-11-13 字典截断事故修复).
 * <p>
 * 背景: /options/account 全量字典 CAP=1000 静默截断, 前端 id→名映射 miss 后
 * 把 accountId 渲染成裸 id — 修复 = VO 直带 username/hostIp (Controller 批量
 * 补齐, 防 N+1), 前端展示不再依赖全局字典。
 * <p>
 * 覆盖: page/detail 同口径逐行对号入座 (两主机两账号混排不错位) /
 * fail-soft (账号或主机被删 → 字段 null = JSON 省略, 全局 non_null 序列化)。
 */
class ProcessVoNameFillIT extends IntegrationTestBase {

    @Autowired
    ObjectMapper objectMapper;
    @Autowired
    ProcessManagedMapper processManagedMapper;
    @Autowired
    HostAccountMapper hostAccountMapper;
    @Autowired
    HostMapper hostMapper;

    @Test
    @DisplayName("page/detail: username/hostIp 逐行对号入座 (两主机两账号混排不错位)")
    void pageAndDetail_fillNames() throws Exception {
        Host hostA = createHost("10.77.1.1");
        Host hostB = createHost("10.77.1.2");
        HostAccount accA = createAccount("10.77.1.1", "alice", AccountType.NORMAL);
        HostAccount accB = createAccount("10.77.1.2", "bob", AccountType.NORMAL);
        ProcessManaged a = createProcess(hostA, accA, "vo-fill-a");
        ProcessManaged b = createProcess(hostB, accB, "vo-fill-b");

        JsonNode records = pageRecords();
        JsonNode rowA = byId(records, a.getId());
        JsonNode rowB = byId(records, b.getId());
        assertThat(rowA.get("username").asText()).isEqualTo("alice");
        assertThat(rowA.get("hostIp").asText()).isEqualTo("10.77.1.1");
        assertThat(rowB.get("username").asText()).isEqualTo("bob");
        assertThat(rowB.get("hostIp").asText()).isEqualTo("10.77.1.2");

        // 详情与 page 同口径 (toVOFilled 单查路径)
        mockMvc.perform(get("/process/{id}", a.getId()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(0))
                .andExpect(jsonPath("$.data.username").value("alice"))
                .andExpect(jsonPath("$.data.hostIp").value("10.77.1.1"));
    }

    @Test
    @DisplayName("fail-soft: 账号/主机被删 → username/hostIp 缺省 (non_null 省略), 其余字段照常")
    void missingReferences_nameOmitted() throws Exception {
        Host hostA = createHost("10.77.2.1");
        HostAccount accA = createAccount("10.77.2.1", "ghost", AccountType.NORMAL);
        ProcessManaged orphanAccount = createProcess(hostA, accA, "vo-fill-orphan-acct");
        Host hostB = createHost("10.77.2.2");
        HostAccount accB = createAccount("10.77.2.2", "kept", AccountType.NORMAL);
        ProcessManaged orphanHost = createProcess(hostB, accB, "vo-fill-orphan-host");

        // 直接删库模拟数据异常 (真删语义: 无软删除, host 删除的服务级联不经过此处)
        hostAccountMapper.deleteById(accA.getId());
        hostMapper.deleteById(hostB.getId());

        JsonNode records = pageRecords();
        JsonNode rowAcct = byId(records, orphanAccount.getId());
        assertThat(rowAcct.hasNonNull("username")).isFalse();
        assertThat(rowAcct.get("hostIp").asText()).isEqualTo("10.77.2.1");
        JsonNode rowHost = byId(records, orphanHost.getId());
        assertThat(rowHost.get("username").asText()).isEqualTo("kept");
        assertThat(rowHost.hasNonNull("hostIp")).isFalse();

        mockMvc.perform(get("/process/{id}", orphanAccount.getId()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.username").doesNotExist())
                .andExpect(jsonPath("$.data.hostIp").value("10.77.2.1"));
    }

    // ============== helper ==============

    private ProcessManaged createProcess(Host host, HostAccount account, String name) {
        ProcessManaged pm = new ProcessManaged();
        pm.setHostId(host.getId());
        pm.setAccountId(account.getId());
        pm.setName(name);
        pm.setEntryMode(ProcessEntryMode.RUNNING);
        pm.setDeployPath("/opt/" + name);
        return processManagedService.create(pm);
    }

    private JsonNode pageRecords() throws Exception {
        String body = mockMvc.perform(get("/process/page").param("size", "50"))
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
