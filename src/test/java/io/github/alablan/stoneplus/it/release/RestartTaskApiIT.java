package io.github.alablan.stoneplus.it.release;

import io.github.alablan.stoneplus.file.transport.RemoteFileTransportFactory;
import io.github.alablan.stoneplus.host.entity.AccountType;
import io.github.alablan.stoneplus.process.entity.ProcessBusinessState;
import io.github.alablan.stoneplus.process.entity.ProcessEntryMode;
import io.github.alablan.stoneplus.process.entity.ProcessManaged;
import io.github.alablan.stoneplus.process.mapper.ProcessManagedMapper;
import io.github.alablan.stoneplus.release.entity.ReleaseTask;
import io.github.alablan.stoneplus.release.enums.ReleaseScopeType;
import io.github.alablan.stoneplus.release.enums.ReleaseTaskKind;
import io.github.alablan.stoneplus.release.enums.ReleaseTaskStatus;
import io.github.alablan.stoneplus.release.mapper.ReleaseTaskMapper;
import io.github.alablan.stoneplus.release.service.ReleaseSshConnector;
import io.github.alablan.stoneplus.restart.entity.RestartItem;
import io.github.alablan.stoneplus.restart.entity.RestartTask;
import io.github.alablan.stoneplus.restart.enums.RestartItemStage;
import io.github.alablan.stoneplus.restart.enums.RestartItemStatus;
import io.github.alablan.stoneplus.restart.enums.RestartTaskStatus;
import io.github.alablan.stoneplus.restart.mapper.RestartBatchMapper;
import io.github.alablan.stoneplus.restart.mapper.RestartItemMapper;
import io.github.alablan.stoneplus.restart.mapper.RestartTaskMapper;
import io.github.alablan.stoneplus.restart.service.RestartExecuteService;
import io.github.alablan.stoneplus.restart.worker.RestartStartupCleaner;
import io.github.alablan.stoneplus.support.IntegrationTestBase;
import io.github.alablan.stoneplus.topology.service.ITopologyService;
import io.github.alablan.stoneplus.user.entity.UserStatus;
import com.baomidou.mybatisplus.core.toolkit.IdWorker;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.Mockito;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Primary;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders;

import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * 重启单生命周期 API IT (SPEC_RESTART §5/§6) — 创建冻结 → start → 批循环 → 终态,
 * 外加 I3-R 双向互斥 (30_181, 与发布单互斥) / 滚动档位校验 / 崩溃恢复复位 /
 * 终态可删 / RBAC. SSH/transport 全 mock (禁连真机 — 仓库硬规则), 协调者手动驱动节奏
 * 与生产一致. 复用发版域 {@link ReleaseMockRemote} (同包; 重启只走 ssh 侧).
 *
 * @author Yanglf
 */
@TestPropertySource(properties = {
        "stone-plus.auth.filter-enabled=true", "stone-plus.auth.rbac-enabled=true",
        "stone-plus.process.stop-grace-sec=0", "stone-plus.process.stop-observe-seconds=0",
        "stone-plus.process.match-poll-interval=10ms", "stone-plus.process.match-window=500ms",
        "stone-plus.process.exec-start-timeout=500ms", "stone-plus.process.probe-timeout=200ms"})
class RestartTaskApiIT extends IntegrationTestBase {

    private static final byte[] ANY_CONTENT = "whatever".getBytes(StandardCharsets.UTF_8);

    @TestConfiguration
    static class MockTransportConfig {
        @Bean
        @Primary
        RemoteFileTransportFactory mockTransportFactory() {
            return Mockito.mock(RemoteFileTransportFactory.class);
        }

        @Bean
        @Primary
        ReleaseSshConnector mockSshConnector() {
            return Mockito.mock(ReleaseSshConnector.class);
        }
    }

    @Autowired private RemoteFileTransportFactory transportFactory;
    @Autowired private ReleaseSshConnector sshConnector;
    @Autowired private RestartTaskMapper taskMapper;
    @Autowired private RestartBatchMapper batchMapper;
    @Autowired private RestartItemMapper itemMapper;
    @Autowired private ReleaseTaskMapper releaseTaskMapper;
    @Autowired private ProcessManagedMapper processManagedMapper;
    @Autowired private ITopologyService topologyService;
    @Autowired private RestartExecuteService executeService;
    @Autowired private RestartStartupCleaner startupCleaner;
    @Autowired private ObjectMapper mapper;

    private String token;
    private ReleaseMockRemote remote;

    @BeforeEach
    void setUp() throws Exception {
        createUser("restart-op", "Pass1234", List.of("SERVICE_OPERATOR"), UserStatus.ACTIVE);
        token = loginAndGetToken("restart-op", "Pass1234");
        remote = new ReleaseMockRemote(transportFactory, sshConnector);
        remote.reset();
    }

    @AfterEach
    void tearDown() {
        Mockito.reset(transportFactory, sshConnector);
    }

    // ---- 造数 helper ----

    private String createInstance(String ip, String deployPath) {
        var host = createHost(ip);
        var account = createAccount(ip, "appuser", AccountType.NORMAL);
        ProcessManaged p = new ProcessManaged();
        p.setHostId(host.getId());
        p.setAccountId(account.getId());
        p.setName("order-app-" + ip.replace('.', '-'));
        p.setEntryMode(ProcessEntryMode.RUNNING);
        p.setDeployPath(deployPath);
        p.setBusinessState(ProcessBusinessState.ACTIVE);
        p.setMainPid(1234);
        p.setExecStart("java -jar app.jar");
        p.setMatchPatternsJson("[\"app.jar\"]");
        processManagedMapper.insert(p);
        return p.getId();
    }

    private String createServiceBound(List<String> processIds) {
        String serviceId = topologyService.createService(
                new io.github.alablan.stoneplus.topology.dto.TopoServiceCreateRequest(
                        "restart-svc-" + IdWorker.getIdStr(),
                        io.github.alablan.stoneplus.topology.entity.TopoServiceCategory.APP, null, null)).id();
        if (!processIds.isEmpty()) {
            topologyService.bind(new io.github.alablan.stoneplus.topology.dto.TopoBindRequest(
                    processIds, serviceId, null));
        }
        return serviceId;
    }

    private Map<String, Object> createRequest(String serviceId) {
        Map<String, Object> req = new HashMap<>();
        req.put("serviceId", serviceId);
        req.put("name", "IT 重启单");
        req.put("scope", Map.of("type", "ALL"));
        req.put("rollingIntervalSeconds", 0);
        return req;
    }

    private String postCreate(Map<String, Object> req) throws Exception {
        return mockMvc.perform(MockMvcRequestBuilders.post("/restart/tasks")
                        .header("Authorization", "Bearer " + token)
                        .contentType("application/json")
                        .content(mapper.writeValueAsString(req)))
                .andReturn().getResponse().getContentAsString();
    }

    private void awaitTerminal(String taskId) throws InterruptedException {
        for (int i = 0; i < 500 && !taskMapper.selectById(taskId).getStatus().isTerminal(); i++) {
            Thread.sleep(20);
        }
    }

    // ---- 用例 1: 全链路 (创建 → start → SUCCESS → 删除) ----

    @Test
    void 全链路_创建冻结_开始重启SUCCESS_行三阶段全景_终态可删() throws Exception {
        String pid = createInstance("10.10.4.1", "/app/rs-a");
        String serviceId = createServiceBound(List.of(pid));
        // 重启不动文件 — 预置远端文件, 终态断言原样 (红线: 无备份/无落位)
        remote.putFile("/app/rs-a/lib", "app-1.9.0.jar", ANY_CONTENT);

        // 创建冻结 (单批「未分组」)
        String body = postCreate(createRequest(serviceId));
        assertThat(mapper.readTree(body).at("/code").asInt()).as(body).isZero();
        var task = mapper.readTree(body).at("/data");
        String taskId = task.at("/id").asText();
        assertThat(task.at("/status").asText()).isEqualTo("DRAFT");
        assertThat(task.at("/batchCount").asInt()).isEqualTo(1);
        assertThat(task.at("/totalCount").asInt()).isEqualTo(1);
        assertThat(task.at("/verifyProbeCount").asInt()).isEqualTo(1);

        // 行快照: PENDING + 无版本链字段
        String items = mockMvc.perform(MockMvcRequestBuilders.get("/restart/tasks/" + taskId + "/items")
                        .header("Authorization", "Bearer " + token))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
        var row = mapper.readTree(items).at("/data/records/0");
        assertThat(row.at("/status").asText()).isEqualTo("PENDING");
        assertThat(row.has("fromVersion")).isFalse();
        assertThat(row.has("toVersion")).isFalse();
        String itemId = row.at("/id").asText();

        // ---- 开始重启 (CAS DRAFT→RUNNING→批循环→SUCCESS) ----
        mockMvc.perform(MockMvcRequestBuilders.post("/restart/tasks/" + taskId + "/start")
                        .header("Authorization", "Bearer " + token))
                .andExpect(jsonPath("$.code").value(0));
        awaitTerminal(taskId);
        RestartTask done = taskMapper.selectById(taskId);
        assertThat(done.getStatus()).as(() -> {
            RestartItem r = itemMapper.selectByRestartId(taskId).get(0);
            return r.getStatus() + " stage=" + r.getFailStage() + " cat=" + r.getErrorCategory()
                    + " msg=" + r.getErrorMessage();
        }).isEqualTo(RestartTaskStatus.SUCCESS);
        assertThat(done.getSuccessCount()).isEqualTo(1);
        assertThat(done.getStartedAt()).isNotNull();
        assertThat(done.getDurationMs()).isNotNull();

        // 行终态: SUCCESS + 三阶段全景 + 命令日志; 无 fail_stage
        String rowDetail = mockMvc.perform(
                        MockMvcRequestBuilders.get("/restart/tasks/" + taskId + "/items/" + itemId)
                                .header("Authorization", "Bearer " + token))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
        var rd = mapper.readTree(rowDetail).at("/data/item");
        assertThat(rd.at("/status").asText()).isEqualTo("SUCCESS");
        assertThat(rd.at("/stageStatesJson").asText())
                .contains("STOP").contains("START").contains("VERIFY");
        assertThat(rd.has("failStage")).isFalse();
        assertThat(mapper.readTree(rowDetail).at("/data/commandLog").asText())
                .contains("STOP").contains("VERIFY");
        // 进程实况: 重启后假远端走完 stop→start → 自动绑定 ACTIVE
        assertThat(processManagedMapper.selectById(pid).getBusinessState())
                .isEqualTo(ProcessBusinessState.ACTIVE);

        // 红线: 重启未动远端文件 (目标文件原样, 无平台 tmp/备份)
        assertThat(remote.file("/app/rs-a/lib", "app-1.9.0.jar")).isEqualTo(ANY_CONTENT);
        assertThat(remote.tmpCount("/app/rs-a/lib")).isZero();

        // 终态可删 (行/批/单级联真删)
        mockMvc.perform(MockMvcRequestBuilders.delete("/restart/tasks/" + taskId)
                        .header("Authorization", "Bearer " + token))
                .andExpect(jsonPath("$.code").value(0));
        assertThat(taskMapper.selectById(taskId)).isNull();
        assertThat(batchMapper.selectByRestartId(taskId)).isEmpty();
        assertThat(itemMapper.selectByRestartId(taskId)).isEmpty();
    }

    // ---- 用例 2: I3-R 双向互斥 30_181 (创建 + 启动双时点) ----

    @Test
    void 双向互斥_与发布单和重启单_创建与启动双时点_30_181() throws Exception {
        String pid = createInstance("10.10.4.2", "/app/rs-b");
        String serviceId = createServiceBound(List.of(pid));

        // 创建时点: 同服务集在途发布单 (RESTARTING) 存在 → 30_181 提示单号
        String activeReleaseId = insertActiveReleaseTask(serviceId, ReleaseTaskStatus.RESTARTING);
        String busy = postCreate(createRequest(serviceId));
        assertThat(mapper.readTree(busy).at("/code").asInt()).isEqualTo(30_181);
        assertThat(mapper.readTree(busy).at("/message").asText()).contains(activeReleaseId);
        releaseTaskMapper.deleteById(activeReleaseId);

        // 创建成功后插入在途重启单 → start 拒绝 (启动时点互斥)
        String ok = postCreate(createRequest(serviceId));
        assertThat(mapper.readTree(ok).at("/code").asInt()).isZero();
        String draftId = mapper.readTree(ok).at("/data/id").asText();
        String activeRestartId = insertActiveRestartTask(serviceId);
        mockMvc.perform(MockMvcRequestBuilders.post("/restart/tasks/" + draftId + "/start")
                        .header("Authorization", "Bearer " + token))
                .andExpect(jsonPath("$.code").value(30_181));
        // DRAFT 仍可删
        mockMvc.perform(MockMvcRequestBuilders.delete("/restart/tasks/" + draftId)
                        .header("Authorization", "Bearer " + token))
                .andExpect(jsonPath("$.code").value(0));
        taskMapper.deleteById(activeRestartId);
    }

    private String insertActiveReleaseTask(String serviceId, ReleaseTaskStatus status) {
        ReleaseTask task = new ReleaseTask();
        task.setId(IdWorker.getIdStr());
        task.setServiceId(serviceId);
        task.setArtifactId(IdWorker.getIdStr());
        task.setKind(ReleaseTaskKind.DEPLOY);
        task.setScopeType(ReleaseScopeType.ALL);
        task.setStatus(status);
        task.setBatchCount(1);
        task.setVerifyProbeCount(1);
        task.setRollingIntervalSeconds(0);
        task.setResolveStatus("RESOLVED");
        task.setTotalCount(0);
        task.setSuccessCount(0);
        task.setFailedCount(0);
        task.setSkippedCount(0);
        task.setCancelledCount(0);
        releaseTaskMapper.insert(task);
        return task.getId();
    }

    private String insertActiveRestartTask(String serviceId) {
        RestartTask task = new RestartTask();
        task.setId(IdWorker.getIdStr());
        task.setServiceId(serviceId);
        task.setScopeType(ReleaseScopeType.ALL);
        task.setStatus(RestartTaskStatus.RUNNING);
        task.setBatchCount(1);
        task.setVerifyProbeCount(1);
        task.setRollingIntervalSeconds(0);
        task.setTotalCount(0);
        task.setSuccessCount(0);
        task.setFailedCount(0);
        task.setSkippedCount(0);
        task.setCancelledCount(0);
        taskMapper.insert(task);
        return task.getId();
    }

    // ---- 用例 3: 滚动档位校验 + 非法观察窗 ----

    @Test
    void 校验_非法滚动档位与观察窗_10_001() throws Exception {
        String pid = createInstance("10.10.4.3", "/app/rs-c");
        String serviceId = createServiceBound(List.of(pid));

        Map<String, Object> badRolling = createRequest(serviceId);
        badRolling.put("rollingIntervalSeconds", 25);
        assertThat(mapper.readTree(postCreate(badRolling)).at("/code").asInt()).isEqualTo(10_001);

        Map<String, Object> badObserve = createRequest(serviceId);
        badObserve.put("stopObserveSeconds", 300);
        assertThat(mapper.readTree(postCreate(badObserve)).at("/code").asInt()).isEqualTo(10_001);
    }

    // ---- 用例 4: 启动失败 → FAILED@START 终态 → 重按续跑 SUCCESS (状态门自愈) ----

    @Test
    void 启动失败_FAILED终态_重按开始重启_SUCCESS() throws Exception {
        String pid = createInstance("10.10.4.4", "/app/rs-d");
        String serviceId = createServiceBound(List.of(pid));
        String body = postCreate(createRequest(serviceId));
        assertThat(mapper.readTree(body).at("/code").asInt()).as(body).isZero();
        String taskId = mapper.readTree(body).at("/data/id").asText();

        // 首次重启: 启动命令已执行但假进程未起跑 → 行 FAILED@START, 单直接落终态
        remote.suppressNextStart.set(true);
        mockMvc.perform(MockMvcRequestBuilders.post("/restart/tasks/" + taskId + "/start")
                        .header("Authorization", "Bearer " + token))
                .andExpect(jsonPath("$.code").value(0));
        awaitTerminal(taskId);
        assertThat(taskMapper.selectById(taskId).getStatus()).isEqualTo(RestartTaskStatus.FAILED);
        RestartItem row = itemMapper.selectByRestartId(taskId).get(0);
        assertThat(row.getStatus()).isEqualTo(RestartItemStatus.FAILED);
        assertThat(row.getFailStage()).isEqualTo(RestartItemStage.START);
        assertThat(row.getErrorCategory()).hasToString("START_FAILED");

        // FAILED 单在途互斥已解除 (终态) — 重按「开始重启」被 30_180 拦 (仅 DRAFT 可开始)
        mockMvc.perform(MockMvcRequestBuilders.post("/restart/tasks/" + taskId + "/start")
                        .header("Authorization", "Bearer " + token))
                .andExpect(jsonPath("$.code").value(30_180));

        // 重按路径走崩溃恢复形态: 复位 FAILED 行回 PENDING (StartupCleaner 的行级语义)
        // + 批回 PENDING + 单回 DRAFT — 实际崩溃现场等价 (RUNNING 行/RUNNING 批/RUNNING 单)
        // 协调者只喂 PENDING 批, 批不复位则重按必然跳批空跑 (本用例首版踩坑)
        row.setStatus(RestartItemStatus.PENDING);
        row.setStage(null);
        row.setFailStage(null);
        row.setErrorCategory(null);
        row.setErrorMessage(null);
        row.setStageStatesJson(null);
        itemMapper.updateById(row);
        var batch = batchMapper.selectByRestartId(taskId).get(0);
        batch.setStatus(io.github.alablan.stoneplus.restart.enums.RestartBatchStatus.PENDING);
        batchMapper.updateById(batch);
        RestartTask t = taskMapper.selectById(taskId);
        t.setStatus(RestartTaskStatus.DRAFT);
        taskMapper.updateById(t);

        // 再按: 行状态门自愈 (process 已是 STOPPED/FAILED 态 → START 步直接进入) → SUCCESS
        remote.suppressNextStart.set(false);
        mockMvc.perform(MockMvcRequestBuilders.post("/restart/tasks/" + taskId + "/start")
                        .header("Authorization", "Bearer " + token))
                .andExpect(jsonPath("$.code").value(0));
        awaitTerminal(taskId);
        assertThat(taskMapper.selectById(taskId).getStatus()).as(() -> {
            RestartItem r = itemMapper.selectByRestartId(taskId).get(0);
            return r.getStatus() + " stage=" + r.getFailStage() + " cat=" + r.getErrorCategory()
                    + " msg=" + r.getErrorMessage();
        }).isEqualTo(RestartTaskStatus.SUCCESS);
        assertThat(itemMapper.selectByRestartId(taskId).get(0).getStatus()).isEqualTo(RestartItemStatus.SUCCESS);
    }

    // ---- 用例 5: 崩溃恢复 (行→批→单三段复位) ----

    @Test
    void 崩溃恢复_三段复位_行批单回待执行() {
        RestartTask t = insertCrashTask();
        RestartItem r = insertCrashItem(t.getId(), RestartItemStatus.RUNNING);
        startupCleaner.run(null);
        assertThat(taskMapper.selectById(t.getId()).getStatus()).isEqualTo(RestartTaskStatus.DRAFT);
        assertThat(itemMapper.selectById(r.getId()).getStatus()).isEqualTo(RestartItemStatus.PENDING);
        assertThat(itemMapper.selectById(r.getId()).getStage()).isNull();
    }

    private RestartTask insertCrashTask() {
        RestartTask task = new RestartTask();
        task.setId(IdWorker.getIdStr());
        task.setServiceId("svc-restart-clean");
        task.setScopeType(ReleaseScopeType.ALL);
        task.setStatus(RestartTaskStatus.RUNNING);
        task.setBatchCount(1);
        task.setVerifyProbeCount(1);
        task.setRollingIntervalSeconds(0);
        task.setTotalCount(0);
        task.setSuccessCount(0);
        task.setFailedCount(0);
        task.setSkippedCount(0);
        task.setCancelledCount(0);
        taskMapper.insert(task);
        return task;
    }

    private RestartItem insertCrashItem(String restartId, RestartItemStatus status) {
        RestartItem item = new RestartItem();
        item.setId(IdWorker.getIdStr());
        item.setRestartId(restartId);
        item.setBatchId(IdWorker.getIdStr());
        item.setRowNum(1);
        item.setProcessId(IdWorker.getIdStr());
        item.setHostId(IdWorker.getIdStr());
        item.setAccountId(IdWorker.getIdStr());
        item.setIp("10.10.9.1");
        item.setUsername("appuser");
        item.setDeployPath("/app/clean");
        item.setServiceId("svc-restart-clean");
        item.setStatus(status);
        item.setStage(RestartItemStage.STOP);
        item.setCreateTime(Instant.now());
        itemMapper.insert(item);
        return item;
    }

    // ---- 用例 6: RBAC (GUEST 全拒 / 无 restart:view 拒 / FILE_OPERATOR 写拒) ----

    @Test
    void 权限_GUEST与非授权角色_10_003() throws Exception {
        createUser("restart-guest", "Pass1234", List.of("GUEST"), UserStatus.ACTIVE);
        String guest = loginAndGetToken("restart-guest", "Pass1234");
        mockMvc.perform(MockMvcRequestBuilders.post("/restart/tasks")
                        .header("Authorization", "Bearer " + guest)
                        .contentType("application/json").content(mapper.writeValueAsString(Map.of(
                                "serviceId", "x", "scope", Map.of("type", "ALL")))))
                .andExpect(jsonPath("$.code").value(10_003));
        mockMvc.perform(MockMvcRequestBuilders.post("/restart/tasks/x/start")
                        .header("Authorization", "Bearer " + guest))
                .andExpect(jsonPath("$.code").value(10_003));
        mockMvc.perform(MockMvcRequestBuilders.get("/restart/tasks/page")
                        .header("Authorization", "Bearer " + guest))
                .andExpect(jsonPath("$.code").value(10_003));

        // FILE_OPERATOR 无 restart:view/operate → 读端点同拒
        createUser("restart-file-op", "Pass1234", List.of("FILE_OPERATOR"), UserStatus.ACTIVE);
        String fileOp = loginAndGetToken("restart-file-op", "Pass1234");
        mockMvc.perform(MockMvcRequestBuilders.get("/restart/tasks/page")
                        .header("Authorization", "Bearer " + fileOp))
                .andExpect(jsonPath("$.code").value(10_003));
        mockMvc.perform(MockMvcRequestBuilders.post("/restart/tasks/x/cancel")
                        .header("Authorization", "Bearer " + fileOp))
                .andExpect(jsonPath("$.code").value(10_003));

        // OPS_READONLY 只有 restart:view → 读通、写拒
        createUser("restart-readonly", "Pass1234", List.of("OPS_READONLY"), UserStatus.ACTIVE);
        String ro = loginAndGetToken("restart-readonly", "Pass1234");
        mockMvc.perform(MockMvcRequestBuilders.get("/restart/tasks/page")
                        .header("Authorization", "Bearer " + ro))
                .andExpect(jsonPath("$.code").value(0));
        mockMvc.perform(MockMvcRequestBuilders.post("/restart/tasks/x/start")
                        .header("Authorization", "Bearer " + ro))
                .andExpect(jsonPath("$.code").value(10_003));
    }

    // ---- 用例 7: 取消状态门 (DRAFT 不可取消 30_180) ----

    @Test
    void 取消_DRAFT单拒绝_30_180() throws Exception {
        String pid = createInstance("10.10.4.5", "/app/rs-e");
        String serviceId = createServiceBound(List.of(pid));
        String body = postCreate(createRequest(serviceId));
        assertThat(mapper.readTree(body).at("/code").asInt()).as(body).isZero();
        String taskId = mapper.readTree(body).at("/data/id").asText();
        mockMvc.perform(MockMvcRequestBuilders.post("/restart/tasks/" + taskId + "/cancel")
                        .header("Authorization", "Bearer " + token))
                .andExpect(jsonPath("$.code").value(30_180));
    }
}
