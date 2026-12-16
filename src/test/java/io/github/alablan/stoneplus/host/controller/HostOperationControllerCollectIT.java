package io.github.alablan.stoneplus.host.controller;

import io.github.alablan.stoneplus.host.dto.operation.HostCollectFilterRequest;
import io.github.alablan.stoneplus.host.entity.AccountType;
import io.github.alablan.stoneplus.host.entity.Host;
import io.github.alablan.stoneplus.host.entity.HostAccount;
import io.github.alablan.stoneplus.host.entity.HostStatus;
import io.github.alablan.stoneplus.host.ops.collecthostinfo.HostCollectCommands;
import io.github.alablan.stoneplus.support.CannedCommands;
import io.github.alablan.stoneplus.support.EmbeddedSshdExtension;
import io.github.alablan.stoneplus.support.IntegrationTestBase;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.MediaType;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.web.servlet.MockMvc;

import java.util.HashSet;
import java.util.List;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * {@link HostOperationController} collect-info 端点 MockMvc 测试 (refactor v2 commit 6 复建).
 * <p>
 * <b>URL 三段式</b>:
 * <ul>
 *   <li>{@code POST /host/{id}/collect-info} — 单台 (可选 query ?accountId=X)</li>
 *   <li>{@code POST /host/collect-info/batch} — 批量 (body: HostCollectFilterRequest)</li>
 *   <li>{@code POST /host/collect-info/all} — 全量 (body 可选, hostStatusFilter)</li>
 * </ul>
 * 全部走 {@code IHostOperationService.submitCollect(hostIds, overrideAccountId, filter, MANUAL_COLLECT_HOST_INFO)}.
 * <p>
 * refactor v2: 全量走 {@code hostStatusFilter} body 而非 {@code ?includeVerified} query param.
 *
 * @author Yanglf
 */
@ExtendWith(EmbeddedSshdExtension.class)
@TestPropertySource(properties = {
        "stone-plus.task.worker.scheduler-enabled=true"
})
class HostOperationControllerCollectIT extends IntegrationTestBase {

    @Autowired MockMvc mockMvc;
    @Autowired ObjectMapper objectMapper;

    @BeforeEach
    void resetCanned() {
        // 默认走 in-JVM sshd, 但具体测试覆盖
        EmbeddedSshdExtension.commands(CannedCommands.builder()
                .on(HostCollectCommands.OS_RELEASE, CannedCommands.Output.ok(
                        "PRETTY_NAME=\"Ubuntu 22.04.3 LTS\"\nID=ubuntu\nVERSION_ID=\"22.04\"\n"))
                .on(HostCollectCommands.UNAME_R, CannedCommands.Output.ok("5.15.0-91-generic\n"))
                .on(HostCollectCommands.UNAME_M, CannedCommands.Output.ok("x86_64\n"))
                .on(HostCollectCommands.HOSTNAME, CannedCommands.Output.ok("test-host\n"))
                .on(HostCollectCommands.LSCPU, CannedCommands.Output.ok(
                        "Architecture:        x86_64\nCPU(s):              4\nCore(s) per socket:  4\nSocket(s):           1\n"))
                .on(HostCollectCommands.FREE_M, CannedCommands.Output.ok("Mem:           7913        1234        4567\n"))
                .on(HostCollectCommands.LSBLK, CannedCommands.Output.ok("1073741824\n5368709120\n21474836480\n"))
                .on(HostCollectCommands.SYSTEMD_DETECT_VIRT, CannedCommands.Output.ok("kvm\n"))
                .on(HostCollectCommands.DMIDECODE_MANUFACTURER, CannedCommands.Output.ok("Dell Inc.\n"))
                .on(HostCollectCommands.DMIDECODE_PRODUCT_NAME, CannedCommands.Output.ok("PowerEdge R740\n"))
                .on(HostCollectCommands.MACHINE_ID, CannedCommands.Output.ok("6c2a4e9c8d3a4b5c6d7e8f9a0b1c2d3e\n"))
                .defaultOutput(CannedCommands.Output.commandNotFound())
                .build());
    }

    private Host stubHostWithAccount(String ip, String username) {
        createHostWithSshPort(ip, EmbeddedSshdExtension.port());
        HostAccount acc = createAccount(ip, username, AccountType.ROOT);
        return hostMapper.selectByIp(ip);
    }

    // ============== 单台 ==============

    @Test
    @DisplayName("POST /host/{id}/collect-info → 200 + TaskVO{PENDING, totalCount=1}")
    void collectSingle() throws Exception {
        Host host = stubHostWithAccount("127.0.0.1", "u_c1");

        mockMvc.perform(post("/host/{id}/collect-info", host.getId()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(0))
                .andExpect(jsonPath("$.data.status").value("PENDING"))
                .andExpect(jsonPath("$.data.totalCount").value(1));
    }

    @Test
    @DisplayName("POST /host/{id}/collect-info?accountId=X → 200 + totalCount=1 (单条 override 生效)")
    void collectSingle_withAccountId() throws Exception {
        Host host = stubHostWithAccount("127.0.0.1", "u_c1a");
        HostAccount acc = accountMapper.selectByIpAndUsername("127.0.0.1", "u_c1a");

        mockMvc.perform(post("/host/{id}/collect-info", host.getId())
                        .param("accountId", acc.getId()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(0))
                .andExpect(jsonPath("$.data.totalCount").value(1));
    }

    // ============== 批量 ==============

    @Test
    @DisplayName("POST /host/collect-info/batch body={hostIds:[2]} → 200 + totalCount=2")
    void collectBatch() throws Exception {
        Host h1 = stubHostWithAccount("127.0.0.1", "u_b1");
        createAccount("127.0.0.1", "u_b1ext", AccountType.NORMAL);

        Host h2 = stubHostWithAccount("10.0.0.1", "u_b2");

        HostCollectFilterRequest req = new HostCollectFilterRequest(
                List.of(h1.getId(), h2.getId()), null, null, null);

        mockMvc.perform(post("/host/collect-info/batch")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(req)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(0))
                .andExpect(jsonPath("$.data.totalCount").value(2));
    }

    @Test
    @DisplayName("POST /host/collect-info/batch body={hostIds:[3 含 2 重复]} → 200 + totalCount=2 (静默去重)")
    void collectBatch_dedup() throws Exception {
        Host h1 = stubHostWithAccount("127.0.0.1", "u_d1");
        createAccount("127.0.0.1", "u_d1a", AccountType.NORMAL);
        Host h2 = stubHostWithAccount("10.0.0.2", "u_d2");

        HostCollectFilterRequest req = new HostCollectFilterRequest(
                List.of(h1.getId(), h2.getId(), h1.getId(), h2.getId()),
                null, null, null);

        mockMvc.perform(post("/host/collect-info/batch")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(req)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.totalCount").value(2));
    }

    // ============== 全量 ==============

    @Test
    @DisplayName("POST /host/collect-info/all 无 body → 200 + totalCount>=1 (全集默认 UNVERIFIED+FAILED)")
    void collectAll_noBody() throws Exception {
        stubHostWithAccount("127.0.0.1", "u_all1");

        mockMvc.perform(post("/host/collect-info/all"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(0))
                .andExpect(jsonPath("$.data.totalCount")
                        .value(org.hamcrest.Matchers.greaterThanOrEqualTo(1)));
    }

    @Test
    @DisplayName("POST /host/collect-info/all body={hostStatusFilter:VERIFIED} → 200 (DTO 单值字段; 含已 VERIFIED 主机)")
    void collectAll_withFilterBody() throws Exception {
        // h1 UNVERIFIED, h2 VERIFIED, h3 DISABLED
        Host h1 = stubHostWithAccount("127.0.0.1", "u_f1");
        h1.setStatus(HostStatus.UNVERIFIED);
        hostMapper.updateById(h1);

        Host h2 = stubHostWithAccount("10.0.0.1", "u_f2");
        h2.setStatus(HostStatus.VERIFIED);
        hostMapper.updateById(h2);

        Host h3 = stubHostWithAccount("10.0.0.2", "u_f3");
        h3.setStatus(HostStatus.DISABLED);
        hostMapper.updateById(h3);

        // 2026-08 refactor: DTO hostStatusFilter 由 Set<HostStatus> 改为单值 HostStatus;
        // VERIFIED 单值 → 扩展含 VERIFIED 全集 (UNVERIFIED+FAILED+VERIFIED, 排除 DISABLED).
        HostCollectFilterRequest req = new HostCollectFilterRequest(null, null, null, HostStatus.VERIFIED);

        mockMvc.perform(post("/host/collect-info/all")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(req)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(0))
                .andExpect(jsonPath("$.data.totalCount").value(2));
    }

    // 静音未使用警告
    @SuppressWarnings("unused")
    private void touchHashSet() {
        new HashSet<String>();
    }
}
