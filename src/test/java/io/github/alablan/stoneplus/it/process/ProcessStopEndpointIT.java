package io.github.alablan.stoneplus.it.process;

import io.github.alablan.stoneplus.common.util.JsonUtils;
import io.github.alablan.stoneplus.host.entity.AccountType;
import io.github.alablan.stoneplus.host.entity.Host;
import io.github.alablan.stoneplus.host.entity.HostAccount;
import io.github.alablan.stoneplus.process.entity.ProcessBusinessState;
import io.github.alablan.stoneplus.process.entity.ProcessEntryMode;
import io.github.alablan.stoneplus.process.entity.ProcessManaged;
import io.github.alablan.stoneplus.process.mapper.ProcessManagedMapper;
import io.github.alablan.stoneplus.support.IntegrationTestBase;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * {@link io.github.alablan.stoneplus.process.controller.ProcessManagedController} stop 端点
 * {@code reviveWatchSeconds} 参数校验 IT (2026-09-04 观察选项提案 §2.1 / §4).
 * <ul>
 *     <li>缺省 (不传) → 接受, 行为与历史一致 (后端 null=观察 20s)</li>
 *     <li>0 (不观察) / 1~120 → 接受, 并落进 task configJson (configJson 可审计用户当时的选择)</li>
 *     <li>&lt;0 或 &gt;120 → 业务码 30_085 拒绝</li>
 * </ul>
 * 只测提交链路 (Controller → TaskService.submit → configJson), 不跑 SSH —
 * 观察窗语义由 {@code ProcessStopVerificationTest} (单测) 与
 * {@code ProcessStopSshIT#noObserve_zombieDeadNoCandidate_marksStoppedImmediately} (SSH 端到端) 覆盖.
 *
 * @author Yanglf
 */
class ProcessStopEndpointIT extends IntegrationTestBase {

    private static final List<String> PATTERNS = List.of("java", "-jar");

    @Autowired
    ObjectMapper objectMapper;
    @Autowired
    ProcessManagedMapper processManagedMapper;

    // ============== 拒绝路径: 30_085 ==============

    @Test
    @DisplayName("reviveWatchSeconds=-1 → 业务码 30_085")
    void negativeRejected() throws Exception {
        ProcessManaged entity = activeEntity();

        mockMvc.perform(post("/process/{id}/stop", entity.getId()).param("reviveWatchSeconds", "-1"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(30_085));
    }

    @Test
    @DisplayName("reviveWatchSeconds=121 (超上限) → 业务码 30_085")
    void overMaxRejected() throws Exception {
        ProcessManaged entity = activeEntity();

        mockMvc.perform(post("/process/{id}/stop", entity.getId()).param("reviveWatchSeconds", "121"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(30_085));
    }

    // ============== 接受路径: 落 configJson 可审计 ==============

    @Test
    @DisplayName("reviveWatchSeconds=0 (不观察) → 200 + PENDING task, configJson 携带 reviveWatchSeconds=0")
    void zeroAccepted_persistedInConfigJson() throws Exception {
        ProcessManaged entity = activeEntity();

        String taskId = submitStop(entity.getId(), "0");

        var task = taskMapper.selectById(taskId);
        assertThat(task).isNotNull();
        assertThat(objectMapper.readTree(task.getConfigJson())
                .get("reviveWatchSeconds").asInt()).isZero();
    }

    @Test
    @DisplayName("reviveWatchSeconds=20 (显式观察) → 200 + configJson 携带 reviveWatchSeconds=20")
    void reviveWatchAccepted_persistedInConfigJson() throws Exception {
        ProcessManaged entity = activeEntity();

        String taskId = submitStop(entity.getId(), "20");

        var task = taskMapper.selectById(taskId);
        assertThat(task).isNotNull();
        assertThat(objectMapper.readTree(task.getConfigJson())
                .get("reviveWatchSeconds").asInt()).isEqualTo(20);
    }

    @Test
    @DisplayName("缺省 reviveWatchSeconds (前端老调用方) → 200 + task 提交成功 (向后兼容)")
    void absentAccepted() throws Exception {
        ProcessManaged entity = activeEntity();

        String taskId = submitStop(entity.getId(), null);

        assertThat(taskMapper.selectById(taskId)).isNotNull();
    }

    // ============== helper ==============

    /** 提交停止任务, 返回 taskId; reviveWatchSeconds 传 null = 不带该 query 参数 */
    private String submitStop(String id, String reviveWatchSeconds) throws Exception {
        var request = post("/process/{id}/stop", id);
        if (reviveWatchSeconds != null) {
            request = request.param("reviveWatchSeconds", reviveWatchSeconds);
        }
        String body = mockMvc.perform(request)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(0))
                .andReturn().getResponse().getContentAsString();
        return objectMapper.readTree(body).at("/data/id").asText();
    }

    /** 建纳管并置 ACTIVE (stop 端点状态门禁前置, 校验顺序: 先 30_081 后 30_085) */
    private ProcessManaged activeEntity() {
        Host host = createHost("127.0.0.1");
        HostAccount account = createAccount("127.0.0.1", "testuser", AccountType.ROOT);
        ProcessManaged entity = new ProcessManaged();
        entity.setHostId(host.getId());
        entity.setAccountId(account.getId());
        entity.setName("myapp");
        entity.setEntryMode(ProcessEntryMode.RUNNING);
        entity.setDeployPath("/opt/myapp");
        entity.setMatchPatternsJson(JsonUtils.toJson(PATTERNS));
        ProcessManaged created = processManagedService.create(entity);
        ProcessManaged raw = processManagedService.getById(created.getId());
        raw.setBusinessState(ProcessBusinessState.ACTIVE);
        raw.setMainPid(12345);
        processManagedMapper.updateById(raw);
        return created;
    }
}
