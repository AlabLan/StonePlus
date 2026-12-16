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
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

import java.util.HashMap;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * 通用服务批量操作端点 IT (2026-10-27) — 只测提交链路
 * (Controller 状态门 → TaskService.submit → task 落库), 不跑 SSH
 * (批量 op 的执行语义由 ProcessBindBatchOperationTest 等单测 +
 * 既有 Support 级测试覆盖; mock SshConnection 禁连真机).
 * <p>
 * 覆盖: 模式 A (一个 task 装 N item, totalCount=N) / 保序去重 /
 * 提交侧状态门 (skipped 明细) / 全部不合格 → 400 快速失败 /
 * reviveWatchSeconds 越界 30_085 / 单批上限 (上限校验在存在性检查之前,
 * 直接灌 101 个假 id 无需造实体) / configJson 可审计 /
 * task.timeout_sec 派生 (batch-timeout-seconds) / page businessStates 多值筛选.
 */
class ProcessBatchEndpointIT extends IntegrationTestBase {

    @Autowired
    ObjectMapper objectMapper;
    @Autowired
    ProcessManagedMapper processManagedMapper;

    private static final List<String> PATTERNS = List.of("java", "-jar");

    // ============== start/batch: 模式 A + 状态门 + 去重 ==============

    @Test
    @DisplayName("start/batch: 3 条候选 (含重复 1 条) → 1 task / totalCount=2 / accepted 保序去重")
    void startBatch_modeA() throws Exception {
        ProcessManaged a = entity("app-a", ProcessBusinessState.STOPPED);
        ProcessManaged b = entity("app-b", ProcessBusinessState.DRAFT);

        JsonNode data = submit("/process/start/batch", List.of(a.getId(), a.getId(), b.getId()), null);

        // accepted 保序去重
        assertThat(jsonPathValues(data, "accepted")).containsExactly(a.getId(), b.getId());
        assertThat(data.get("skipped").size()).isZero();
        // 一个 task 装 N 个 item
        assertThat(data.at("/task/totalCount").asInt()).isEqualTo(2);
        var task = taskMapper.selectById(data.at("/task/id").asText());
        assertThat(task).isNotNull();
        assertThat(task.getOpName()).isEqualTo("processStartBatch");
        assertThat(task.getTimeoutSec()).isEqualTo(900);  // batch-timeout-seconds 派生
        // configJson 可审计: processIds 列表 + debug
        JsonNode config = objectMapper.readTree(task.getConfigJson());
        assertThat(idList(config.get("processIds"))).containsExactly(a.getId(), b.getId());
        assertThat(config.get("debug").asBoolean()).isFalse();
    }

    @Test
    @DisplayName("start/batch: ACTIVE 不可启动 + 无特征草稿 → skipped 明细, 合法条目照常提交")
    void startBatch_skippedDetails() throws Exception {
        ProcessManaged active = entity("app-active", ProcessBusinessState.ACTIVE);
        ProcessManaged noPatterns = entityNoPatterns("app-draft-empty", ProcessBusinessState.DRAFT);
        ProcessManaged ok = entity("app-ok", ProcessBusinessState.FAILED);

        JsonNode data = submit("/process/start/batch",
                List.of(active.getId(), noPatterns.getId(), ok.getId()), null);

        assertThat(jsonPathValues(data, "accepted")).containsExactly(ok.getId());
        List<JsonNode> skips = streamOf(data.get("skipped"));
        assertThat(skips).hasSize(2);
        assertThat(skips.get(0).get("processId").asText()).isEqualTo(active.getId());
        assertThat(skips.get(0).get("reason").asText()).contains("ACTIVE");
        assertThat(skips.get(1).get("processId").asText()).isEqualTo(noPatterns.getId());
        assertThat(skips.get(1).get("reason").asText()).contains("特征");
        // 不存在 entity 的名字也能带出
        assertThat(skips.get(0).get("name").asText()).isEqualTo("app-active");
    }

    @Test
    @DisplayName("start/batch: 全部不合格 → 400 快速失败 (code=10_001, message 含明细)")
    void startBatch_allSkipped_rejected() throws Exception {
        ProcessManaged active = entity("app-active2", ProcessBusinessState.ACTIVE);

        mockMvc.perform(post("/process/start/batch")
                        .contentType("application/json")
                        .content(body(List.of(active.getId()), null)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(10_001))
                .andExpect(jsonPath("$.message").value(org.hamcrest.Matchers.containsString("全部被跳过")));
    }

    // ============== stop/batch: 观察窗校验 + 仅 ACTIVE ==============

    @Test
    @DisplayName("stop/batch: reviveWatchSeconds=-1 → 30_085 (口径与单条 stop 一致)")
    void stopBatch_reviveWatchInvalid() throws Exception {
        ProcessManaged active = entity("app-stop", ProcessBusinessState.ACTIVE);

        Map<String, Object> extra = new HashMap<>();
        extra.put("reviveWatchSeconds", -1);
        mockMvc.perform(post("/process/stop/batch")
                        .contentType("application/json")
                        .content(body(List.of(active.getId()), extra)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(30_085));
    }

    @Test
    @DisplayName("stop/batch: 仅 ACTIVE 可停 → 非 ACTIVE skipped; force/reviveWatchSeconds 落 configJson")
    void stopBatch_gateAndConfig() throws Exception {
        ProcessManaged active = entity("app-stop2", ProcessBusinessState.ACTIVE);
        ProcessManaged stopped = entity("app-stopped", ProcessBusinessState.STOPPED);

        Map<String, Object> extra = new HashMap<>();
        extra.put("force", true);
        extra.put("reviveWatchSeconds", 0);
        JsonNode data = submit("/process/stop/batch",
                List.of(active.getId(), stopped.getId()), extra);

        assertThat(jsonPathValues(data, "accepted")).containsExactly(active.getId());
        assertThat(streamOf(data.get("skipped"))).hasSize(1);
        var task = taskMapper.selectById(data.at("/task/id").asText());
        JsonNode config = objectMapper.readTree(task.getConfigJson());
        assertThat(config.get("force").asBoolean()).isTrue();
        assertThat(config.get("reviveWatchSeconds").asInt()).isZero();
        assertThat(idList(config.get("processIds"))).containsExactly(active.getId());
        assertThat(task.getTimeoutSec()).isEqualTo(900);
    }

    // ============== restart/batch: 候选矩阵 ==============

    @Test
    @DisplayName("restart/batch: DRAFT/UNTRACKED 拒绝 (无唯一进程可重启), READY/STOPPED 可")
    void restartBatch_gate() throws Exception {
        ProcessManaged draft = entity("app-draft", ProcessBusinessState.DRAFT);
        ProcessManaged untracked = entity("app-untracked", ProcessBusinessState.UNTRACKED);
        ProcessManaged ready = entity("app-ready", ProcessBusinessState.READY);

        JsonNode data = submit("/process/restart/batch",
                List.of(draft.getId(), untracked.getId(), ready.getId()), null);

        assertThat(jsonPathValues(data, "accepted")).containsExactly(ready.getId());
        assertThat(streamOf(data.get("skipped"))).hasSize(2);
    }

    // ============== bind/batch: FAILED 排除 ==============

    @Test
    @DisplayName("bind/batch: 仅 DRAFT/READY/UNTRACKED 可绑定 (FAILED 排除 — 防掩盖真实故障)")
    void bindBatch_gate() throws Exception {
        ProcessManaged failed = entity("app-failed", ProcessBusinessState.FAILED);
        ProcessManaged ready = entity("app-ready2", ProcessBusinessState.READY);

        JsonNode data = submit("/process/bind/batch", List.of(failed.getId(), ready.getId()), null);

        assertThat(jsonPathValues(data, "accepted")).containsExactly(ready.getId());
        assertThat(streamOf(data.get("skipped"))).hasSize(1);
        var task = taskMapper.selectById(data.at("/task/id").asText());
        assertThat(task.getOpName()).isEqualTo("processBindBatch");
    }

    // ============== 单批上限 (类级 batch-max-items=2) ==============

    @Test
    @DisplayName("超过单批上限 → 400 快速失败 (message 含上限; 上限校验在存在性检查前, 用假 id)")
    void overMaxRejected() throws Exception {
        // 101 个不存在的 id — Controller 去重 + 上限检查先于 DB 加载, 直接 400
        List<String> ids = new java.util.ArrayList<>(101);
        for (int i = 0; i < 101; i++) {
            ids.add("nonexistent-" + i);
        }

        mockMvc.perform(post("/process/start/batch")
                        .contentType("application/json")
                        .content(body(ids, null)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(10_001))
                .andExpect(jsonPath("$.message").value(org.hamcrest.Matchers.containsString("单批最多 100 条")));
    }

    @Test
    @DisplayName("processIds 为空 → 400 (校验 @NotEmpty)")
    void emptyIdsRejected() throws Exception {
        mockMvc.perform(post("/process/start/batch")
                        .contentType("application/json")
                        .content("{\"processIds\":[]}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(10_001));
    }

    // ============== page businessStates 多值筛选 ==============

    @Test
    @DisplayName("page?businessStates=STOPPED,DRAFT → IN 查询命中两个状态")
    void pageBusinessStates() throws Exception {
        entity("pg-a", ProcessBusinessState.STOPPED);
        entity("pg-b", ProcessBusinessState.DRAFT);
        entity("pg-c", ProcessBusinessState.ACTIVE);

        mockMvc.perform(get("/process/page").param("businessStates", "STOPPED,DRAFT"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(0))
                .andExpect(result -> {
                    JsonNode node = objectMapper.readTree(
                            result.getResponse().getContentAsString());
                    int total = node.at("/data/total").intValue();
                    assertThat(total).isGreaterThanOrEqualTo(2);
                });
    }

    // ============== helper ==============

    /** 提交批量请求, 断言 200 + code=0, 返回 data 节点 */
    private JsonNode submit(String url, List<String> ids, Map<String, Object> extra)
            throws Exception {
        String body = mockMvc.perform(post(url)
                        .contentType("application/json")
                        .content(body(ids, extra)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(0))
                .andReturn().getResponse().getContentAsString();
        return objectMapper.readTree(body).at("/data");
    }

    private static String body(List<String> ids, Map<String, Object> extra) {
        Map<String, Object> m = new HashMap<>();
        m.put("processIds", ids);
        if (extra != null) m.putAll(extra);
        return JsonUtils.toJson(m);
    }

    private static List<String> jsonPathValues(JsonNode data, String field) {
        return idList(data.get(field));
    }

    private static List<String> idList(JsonNode arr) {
        return streamOf(arr).stream().map(JsonNode::asText).toList();
    }

    private static List<JsonNode> streamOf(JsonNode arr) {
        List<JsonNode> out = new java.util.ArrayList<>();
        arr.forEach(out::add);
        return out;
    }

    /** 建纳管并置指定业务态 (含特征 — start/bind 候选前置) */
    private ProcessManaged entity(String name, ProcessBusinessState state) {
        ProcessManaged pm = base(name, state);
        pm.setMatchPatternsJson(JsonUtils.toJson(PATTERNS));
        return saveWithState(pm, state);
    }

    /** 建无特征草稿 (手工 create 允许空特征, v2.3) — start/bind 提交侧特征门用 */
    private ProcessManaged entityNoPatterns(String name, ProcessBusinessState state) {
        return saveWithState(base(name, state), state);
    }

    /** 每个测试方法只建一次 host/account (同方法多条纳管共用; JUnit 每方法新实例自动复位) */
    private Host ctxHost;
    private HostAccount ctxAccount;

    private void ensureCtx() {
        if (ctxHost == null) {
            ctxHost = createHost("127.0.0.1");
            ctxAccount = createAccount("127.0.0.1", "testuser", AccountType.ROOT);
        }
    }

    private ProcessManaged base(String name, ProcessBusinessState state) {
        ensureCtx();
        ProcessManaged pm = new ProcessManaged();
        pm.setHostId(ctxHost.getId());
        pm.setAccountId(ctxAccount.getId());
        pm.setName(name);
        pm.setEntryMode(ProcessEntryMode.RUNNING);
        pm.setDeployPath("/opt/" + name);
        return pm;
    }

    private ProcessManaged saveWithState(ProcessManaged pm, ProcessBusinessState state) {
        ProcessManaged created = processManagedService.create(pm);
        ProcessManaged raw = processManagedService.getById(created.getId());
        raw.setBusinessState(state);
        processManagedMapper.updateById(raw);
        return created;
    }
}
