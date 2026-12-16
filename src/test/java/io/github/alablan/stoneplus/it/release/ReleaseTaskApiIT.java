package io.github.alablan.stoneplus.it.release;

import io.github.alablan.stoneplus.file.transport.RemoteFileTransportFactory;
import io.github.alablan.stoneplus.host.entity.AccountType;
import io.github.alablan.stoneplus.process.entity.ProcessBusinessState;
import io.github.alablan.stoneplus.process.entity.ProcessEntryMode;
import io.github.alablan.stoneplus.process.entity.ProcessManaged;
import io.github.alablan.stoneplus.process.mapper.ProcessManagedMapper;
import io.github.alablan.stoneplus.release.entity.ReleaseBatch;
import io.github.alablan.stoneplus.release.entity.ReleaseItem;
import io.github.alablan.stoneplus.release.entity.ReleaseTask;
import io.github.alablan.stoneplus.release.enums.ReleaseBatchStatus;
import io.github.alablan.stoneplus.release.enums.ReleaseItemStage;
import io.github.alablan.stoneplus.release.enums.ReleaseItemStatus;
import io.github.alablan.stoneplus.release.enums.ReleaseScopeType;
import io.github.alablan.stoneplus.release.enums.ReleaseTaskKind;
import io.github.alablan.stoneplus.release.enums.ReleaseTaskStatus;
import io.github.alablan.stoneplus.release.mapper.ReleaseBatchMapper;
import io.github.alablan.stoneplus.release.mapper.ReleaseItemMapper;
import io.github.alablan.stoneplus.release.mapper.ReleaseTaskMapper;
import io.github.alablan.stoneplus.release.service.ReleaseExecuteService;
import io.github.alablan.stoneplus.release.worker.ReleaseStartupCleaner;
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
import org.springframework.mock.web.MockMultipartFile;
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
 * 发布单生命周期 API IT (SPEC_RELEASE_ROLLBACK_V2 §5.1/§8) — v2 两阶段:
 * 创建冻结 (包模型逐文件) → distribute → DISTRIBUTED → restart → 批循环 → 终态
 * → 台账反查 → 删除, 外加终解析漂移 30_167 / 在途互斥 30_163 (创建+分发双时点) /
 * 滚动档位校验 / 崩溃恢复两段复位 / RBAC. SSH/transport 全 mock (禁连真机),
 * 两段协调者手动驱动 (无 Worker, 人工节奏与生产一致).
 *
 * @author Yanglf
 */
@TestPropertySource(properties = {
        "stone-plus.release.store-path=target/test-release-artifacts",
        "stone-plus.auth.filter-enabled=true", "stone-plus.auth.rbac-enabled=true",
        "stone-plus.process.stop-grace-sec=0", "stone-plus.process.stop-observe-seconds=0",
        "stone-plus.process.match-poll-interval=10ms", "stone-plus.process.match-window=500ms",
        "stone-plus.process.exec-start-timeout=500ms", "stone-plus.process.probe-timeout=200ms"})
class ReleaseTaskApiIT extends IntegrationTestBase {

    private static final byte[] OLD_CONTENT = "old-version-content".getBytes(StandardCharsets.UTF_8);
    private static final byte[] NEW_CONTENT = "new-version-content-2026".getBytes(StandardCharsets.UTF_8);

    @TestConfiguration
    static class MockTransportConfig {
        @Bean
        @Primary
        RemoteFileTransportFactory mockTransportFactory() {
            return Mockito.mock(RemoteFileTransportFactory.class);
        }

        @Bean
        @Primary
        io.github.alablan.stoneplus.release.service.ReleaseSshConnector mockSshConnector() {
            return Mockito.mock(io.github.alablan.stoneplus.release.service.ReleaseSshConnector.class);
        }
    }

    @Autowired private RemoteFileTransportFactory transportFactory;
    @Autowired private io.github.alablan.stoneplus.release.service.ReleaseSshConnector sshConnector;
    @Autowired private ReleaseTaskMapper taskMapper;
    @Autowired private ReleaseBatchMapper batchMapper;
    @Autowired private ReleaseItemMapper itemMapper;
    @Autowired private ProcessManagedMapper processManagedMapper;
    @Autowired private ITopologyService topologyService;
    @Autowired private ReleaseExecuteService executeService;
    @Autowired private ReleaseStartupCleaner startupCleaner;
    @Autowired private ObjectMapper mapper;

    private String token;
    private ReleaseMockRemote remote;

    @BeforeEach
    void setUp() throws Exception {
        createUser("rel-task-op", "Pass1234", List.of("SERVICE_OPERATOR"), UserStatus.ACTIVE);
        token = loginAndGetToken("rel-task-op", "Pass1234");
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
                        "rel-task-svc-" + IdWorker.getIdStr(),
                        io.github.alablan.stoneplus.topology.entity.TopoServiceCategory.APP, null, null)).id();
        if (!processIds.isEmpty()) {
            topologyService.bind(new io.github.alablan.stoneplus.topology.dto.TopoBindRequest(
                    processIds, serviceId, null));
        }
        return serviceId;
    }

    /** 上传单文件包 (建包 → 追加 → finalize) */
    private String uploadArtifact(String serviceId, String version) throws Exception {
        String body = mockMvc.perform(MockMvcRequestBuilders.post("/release/artifacts")
                        .param("serviceId", serviceId).param("version", version)
                        .header("Authorization", "Bearer " + token))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
        String packageId = mapper.readTree(body).at("/data/id").asText();
        mockMvc.perform(MockMvcRequestBuilders.multipart("/release/artifacts/" + packageId + "/files")
                        .file(new MockMultipartFile("file", "app-" + version + ".jar",
                                "application/octet-stream", NEW_CONTENT))
                        .header("Authorization", "Bearer " + token))
                .andExpect(status().isOk());
        mockMvc.perform(MockMvcRequestBuilders.post("/release/artifacts/" + packageId + "/finalize")
                        .header("Authorization", "Bearer " + token))
                .andExpect(status().isOk());
        return packageId;
    }

    private Map<String, Object> createRequest(String serviceId, String artifactId) {
        Map<String, Object> req = new HashMap<>();
        req.put("serviceId", serviceId);
        req.put("artifactId", artifactId);
        req.put("name", "IT 发布单");
        req.put("scope", Map.of("type", "ALL"));
        // v2 逐文件计划: pattern 显式下发 (app-*.jar 命中旧版本 → 备份链成立)
        req.put("placementDefault", Map.of(
                "targetDir", "lib",
                "files", List.of(Map.of(
                        "artifactFile", "app-2.0.0.jar",
                        "patterns", List.of("app-*.jar")))));
        req.put("rollingIntervalSeconds", 0);
        return req;
    }

    private String postCreate(Map<String, Object> req) throws Exception {
        return mockMvc.perform(MockMvcRequestBuilders.post("/release/tasks")
                        .header("Authorization", "Bearer " + token)
                        .contentType("application/json")
                        .content(mapper.writeValueAsString(req)))
                .andReturn().getResponse().getContentAsString();
    }

    // ---- 用例 1: 全链路 (两阶段) ----

    @Test
    void 全链路_创建冻结_分发DISTRIBUTED_重启SUCCESS_台账反查_删除() throws Exception {
        String pid = createInstance("10.9.4.1", "/app/rel-a");
        String serviceId = createServiceBound(List.of(pid));
        remote.putFile("/app/rel-a/lib", "app-1.9.0.jar", OLD_CONTENT);
        String artifactId = uploadArtifact(serviceId, "2.0.0");

        // 创建冻结 (发布单元自动分批: 无集群 → 单批「未分组」AUTO)
        String body = postCreate(createRequest(serviceId, artifactId));
        assertThat(mapper.readTree(body).at("/code").asInt()).as(body).isZero();
        var task = mapper.readTree(body).at("/data");
        String taskId = task.at("/id").asText();
        assertThat(task.at("/status").asText()).isEqualTo("DRAFT");
        assertThat(task.at("/kind").asText()).isEqualTo("DEPLOY");
        assertThat(task.at("/currentPhase").asText()).isEqualTo("DISTRIBUTION");
        assertThat(task.at("/batchCount").asInt()).isEqualTo(1);
        assertThat(task.at("/totalCount").asInt()).isEqualTo(1);
        assertThat(task.at("/artifactVersion").asText()).isEqualTo("2.0.0");
        assertThat(task.at("/rollingIntervalSeconds").asInt()).isZero();
        // 总进度带分段计数 (V2 VO): 创建时两段均为 0
        assertThat(task.at("/distributionDoneCount").asInt()).isZero();
        assertThat(task.at("/restartDoneCount").asInt()).isZero();

        // 详情: 批次 = 未分组
        String detail = mockMvc.perform(MockMvcRequestBuilders.get("/release/tasks/" + taskId)
                        .header("Authorization", "Bearer " + token))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
        var d = mapper.readTree(detail).at("/data");
        assertThat(d.at("/batches").size()).isEqualTo(1);
        assertThat(d.at("/batches/0/itemCount").asInt()).isEqualTo(1);
        assertThat(d.at("/rollback/allowed").asBoolean()).isFalse();

        // 行快照: from/to 链
        String items = mockMvc.perform(MockMvcRequestBuilders.get("/release/tasks/" + taskId + "/items")
                        .header("Authorization", "Bearer " + token))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
        var row = mapper.readTree(items).at("/data/records/0");
        assertThat(row.at("/status").asText()).isEqualTo("PENDING");
        assertThat(row.at("/toVersion").asText()).isEqualTo("2.0.0");
        assertThat(row.has("fromVersion")).isFalse();   // 无账本 = 未登记
        String itemId = row.at("/id").asText();

        // ---- 第一段: 分发 (CAS DRAFT→DISTRIBUTING→DISTRIBUTED, 服务不中断) ----
        mockMvc.perform(MockMvcRequestBuilders.post("/release/tasks/" + taskId + "/distribute")
                        .header("Authorization", "Bearer " + token))
                .andExpect(jsonPath("$.code").value(0));
        for (int i = 0; i < 150
                && taskMapper.selectById(taskId).getStatus() == ReleaseTaskStatus.DISTRIBUTING; i++) {
            Thread.sleep(20);
        }
        ReleaseTask distributed = taskMapper.selectById(taskId);
        assertThat(distributed.getStatus())
                .as("行: %s", itemMapper.selectByReleaseId(taskId))
                .isEqualTo(ReleaseTaskStatus.DISTRIBUTED);
        assertThat(distributed.getCurrentPhase()).hasToString("DISTRIBUTION");
        // 分段计数: 分发完成 1/1, 重启尚未开始 0/1
        String distributedDetail = mockMvc.perform(MockMvcRequestBuilders.get("/release/tasks/" + taskId)
                        .header("Authorization", "Bearer " + token))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
        var dd = mapper.readTree(distributedDetail).at("/data/task");
        assertThat(dd.at("/distributionDoneCount").asInt()).isEqualTo(1);
        assertThat(dd.at("/restartDoneCount").asInt()).isZero();
        // 远端: 只落了 tmp, 目标文件未动 (分发红线)
        assertThat(remote.tmpCount("/app/rel-a/lib")).isGreaterThan(0);
        assertThat(remote.file("/app/rel-a/lib", "app-2.0.0.jar")).isNull();

        // DISTRIBUTED 单不可删除 (远端已有暂存)
        mockMvc.perform(MockMvcRequestBuilders.delete("/release/tasks/" + taskId)
                        .header("Authorization", "Bearer " + token))
                .andExpect(jsonPath("$.code").value(30_164));

        // ---- 第二段: 重启 (CAS DISTRIBUTED→RESTARTING→SUCCESS) ----
        mockMvc.perform(MockMvcRequestBuilders.post("/release/tasks/" + taskId + "/restart")
                        .header("Authorization", "Bearer " + token))
                .andExpect(jsonPath("$.code").value(0));
        for (int i = 0; i < 300 && !taskMapper.selectById(taskId).getStatus().isTerminal(); i++) {
            Thread.sleep(20);
        }
        ReleaseTask done = taskMapper.selectById(taskId);
        assertThat(done.getStatus()).as(() -> {
            ReleaseItem r = itemMapper.selectByReleaseId(taskId).get(0);
            return r.getStatus() + " stage=" + r.getFailStage() + " cat=" + r.getErrorCategory()
                    + " msg=" + r.getErrorMessage() + " log=" + r.getCommandLog();
        }).isEqualTo(ReleaseTaskStatus.SUCCESS);
        assertThat(done.getSuccessCount()).isEqualTo(1);
        // 分段计数: 两段均 1/1
        String doneDetail = mockMvc.perform(MockMvcRequestBuilders.get("/release/tasks/" + taskId)
                        .header("Authorization", "Bearer " + token))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
        var doneTask = mapper.readTree(doneDetail).at("/data/task");
        assertThat(doneTask.at("/distributionDoneCount").asInt()).isEqualTo(1);
        assertThat(doneTask.at("/restartDoneCount").asInt()).isEqualTo(1);

        // 行终态: SUCCESS + 阶段全景 7 阶段全落
        String rowDetail = mockMvc.perform(
                        MockMvcRequestBuilders.get("/release/tasks/" + taskId + "/items/" + itemId)
                                .header("Authorization", "Bearer " + token))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
        var rd = mapper.readTree(rowDetail).at("/data/item");
        assertThat(rd.at("/status").asText())
                .as("行: %s", itemMapper.selectById(itemId))
                .isEqualTo("SUCCESS");
        assertThat(rd.at("/stageStatesJson").asText())
                .contains("RESOLVE").contains("TRANSFER").contains("STOP")
                .contains("BACKUP").contains("REPLACE").contains("START").contains("VERIFY");
        var detail2 = mapper.readTree(rowDetail).at("/data");
        assertThat(detail2.at("/backupManifestJson").asText()).contains("app-1.9.0.jar");
        assertThat(detail2.at("/backupRoot").asText()).contains(".stoneplus-rel-bak");
        // 远端实况: 新版本就位, tmp 已清, 旧文件被替换
        assertThat(remote.file("/app/rel-a/lib", "app-2.0.0.jar")).isEqualTo(NEW_CONTENT);
        assertThat(remote.file("/app/rel-a/lib", "app-1.9.0.jar")).isNull();
        assertThat(remote.tmpCount("/app/rel-a/lib")).isZero();

        // 台账反查 (I4 派生)
        mockMvc.perform(MockMvcRequestBuilders.get("/release/current-versions")
                        .param("processIds", pid).header("Authorization", "Bearer " + token))
                .andExpect(jsonPath("$.code").value(0))
                .andExpect(jsonPath("$.data." + pid + ".version").value("2.0.0"))
                .andExpect(jsonPath("$.data." + pid + ".source").value("UPLOADED"))
                .andExpect(jsonPath("$.data." + pid + ".artifactId").value(artifactId));

        // 终态可删 (行/批/单级联真删)
        mockMvc.perform(MockMvcRequestBuilders.delete("/release/tasks/" + taskId)
                        .header("Authorization", "Bearer " + token))
                .andExpect(jsonPath("$.code").value(0));
        assertThat(taskMapper.selectById(taskId)).isNull();
        assertThat(batchMapper.selectByReleaseId(taskId)).isEmpty();
        assertThat(itemMapper.selectByReleaseId(taskId)).isEmpty();
        mockMvc.perform(MockMvcRequestBuilders.get("/release/tasks/" + taskId)
                        .header("Authorization", "Bearer " + token))
                .andExpect(jsonPath("$.code").value(30_164));
    }

    // ---- 用例 2: 终解析漂移 30_167 (未确认多命中) ----

    @Test
    void 终解析_未确认多命中_30_167() throws Exception {
        String pid = createInstance("10.9.4.2", "/app/rel-b");
        String serviceId = createServiceBound(List.of(pid));
        String artifactId = uploadArtifact(serviceId, "2.1.0");

        // D3: 落位目录必须存在 — 控制组 (零命中 = 新增, 目录存在但无旧版) 造空目录
        remote.putFile("/app/rel-b/lib", "other.jar", OLD_CONTENT);

        // 控制组: 目录存在但无旧版 (零命中 = 新增) → 冻结成功
        String ok = postCreate(createRequest(serviceId, artifactId));
        assertThat(mapper.readTree(ok).at("/code").asInt()).isZero();

        // 多命中: pattern app-*.jar 下发后外部塞入两个旧版 (命中 2 个, 未确认) → 30_167
        remote.putFile("/app/rel-b/lib", "app-2.0.0.jar", OLD_CONTENT);
        remote.putFile("/app/rel-b/lib", "app-1.9.0.jar", OLD_CONTENT);
        Map<String, Object> multiReq = createRequest(serviceId, artifactId);
        multiReq.put("placementDefault", Map.of(
                "targetDir", "lib",
                "files", List.of(Map.of(
                        "artifactFile", "app-2.1.0.jar",
                        "patterns", List.of("app-*.jar")))));
        String multi = postCreate(multiReq);
        assertThat(mapper.readTree(multi).at("/code").asInt()).isEqualTo(30_167);
        assertThat(mapper.readTree(multi).at("/message").asText()).contains("多命中");
    }

    // ---- 用例 3: I3 互斥 30_163 (创建 + 分发双时点) ----

    @Test
    void 在途互斥_创建与分发双时点_30_163() throws Exception {
        String pid = createInstance("10.9.4.3", "/app/rel-c");
        String serviceId = createServiceBound(List.of(pid));
        remote.putFile("/app/rel-c/lib", "app-1.9.0.jar", OLD_CONTENT);
        String artifactId = uploadArtifact(serviceId, "2.2.0");

        // 创建时点: 同服务集在途单 (DISTRIBUTING) 存在 → 30_163 提示单号
        String activeId = insertActiveTask(serviceId, artifactId, ReleaseTaskStatus.DISTRIBUTING);
        String busy = postCreate(createRequest(serviceId, artifactId));
        assertThat(mapper.readTree(busy).at("/code").asInt()).isEqualTo(30_163);
        assertThat(mapper.readTree(busy).at("/message").asText()).contains(activeId);
        taskMapper.deleteById(activeId);

        // 分发时点: DRAFT 创建成功后再插入在途单 → distribute 拒绝
        String ok = postCreate(createRequest(serviceId, artifactId));
        String draftId = mapper.readTree(ok).at("/data/id").asText();
        assertThat(mapper.readTree(ok).at("/code").asInt()).isZero();
        String active2 = insertActiveTask(serviceId, artifactId, ReleaseTaskStatus.RESTARTING);
        mockMvc.perform(MockMvcRequestBuilders.post("/release/tasks/" + draftId + "/distribute")
                        .header("Authorization", "Bearer " + token))
                .andExpect(jsonPath("$.code").value(30_163));
        // DRAFT 仍可删除
        mockMvc.perform(MockMvcRequestBuilders.delete("/release/tasks/" + draftId)
                        .header("Authorization", "Bearer " + token))
                .andExpect(jsonPath("$.code").value(0));
        taskMapper.deleteById(active2);
    }

    private String insertActiveTask(String serviceId, String artifactId, ReleaseTaskStatus status) {
        ReleaseTask task = new ReleaseTask();
        task.setId(IdWorker.getIdStr());
        task.setServiceId(serviceId);
        task.setArtifactId(artifactId);
        task.setKind(ReleaseTaskKind.DEPLOY);
        task.setScopeType(ReleaseScopeType.ALL);
        task.setVerifyProbeCount(1);
        task.setRollingIntervalSeconds(0);
        task.setBatchCount(1);
        task.setStatus(status);
        task.setResolveStatus("RESOLVED");
        task.setTotalCount(0);
        task.setSuccessCount(0);
        task.setFailedCount(0);
        task.setSkippedCount(0);
        task.setCancelledCount(0);
        taskMapper.insert(task);
        return task.getId();
    }

    // ---- 用例 4: I13 滚动档位校验 ----

    @Test
    void 滚动档位校验_非法值拒绝_合法值随单冻结() throws Exception {
        String p1 = createInstance("10.9.4.4", "/app/rel-d1");
        String p2 = createInstance("10.9.4.5", "/app/rel-d2");
        String serviceId = createServiceBound(List.of(p1, p2));
        String artifactId = uploadArtifact(serviceId, "2.3.0");

        // D3: 落位目录必须存在 (零命中新增的合法前提) — 造出 lib 目录
        remote.putFile("/app/rel-d1/lib", "holder.jar", OLD_CONTENT);
        remote.putFile("/app/rel-d2/lib", "holder.jar", OLD_CONTENT);

        // 非法档位 → VALIDATION_ERROR (10_001)
        Map<String, Object> bad = createRequest(serviceId, artifactId);
        bad.put("rollingIntervalSeconds", 25);
        assertThat(mapper.readTree(postCreate(bad)).at("/code").asInt()).isEqualTo(10_001);

        // 合法档位 30 → 冻结成功
        Map<String, Object> ok = createRequest(serviceId, artifactId);
        ok.put("rollingIntervalSeconds", 30);
        String body = postCreate(ok);
        assertThat(mapper.readTree(body).at("/code").asInt()).as(body).isZero();
        assertThat(mapper.readTree(body).at("/data/rollingIntervalSeconds").asInt()).isEqualTo(30);
    }

    // ---- 用例 5: 崩溃恢复 (v2 两段复位) ----

    @Test
    void 崩溃恢复_两段复位_分发回DRAFT_重启回DISTRIBUTED() {
        // 分发段单 + RUNNING 行 → 单回 DRAFT / 行回 PENDING
        ReleaseTask t1 = insertCrashTask(ReleaseTaskStatus.DISTRIBUTING);
        ReleaseItem r1 = insertCrashItem(t1.getId(), ReleaseItemStatus.RUNNING);
        startupCleaner.run(null);
        assertThat(taskMapper.selectById(t1.getId()).getStatus()).isEqualTo(ReleaseTaskStatus.DRAFT);
        assertThat(itemMapper.selectById(r1.getId()).getStatus()).isEqualTo(ReleaseItemStatus.PENDING);

        // 重启段单 + DISTRIBUTED 行 → 单回 DISTRIBUTED / 行回 PENDING
        ReleaseTask t2 = insertCrashTask(ReleaseTaskStatus.RESTARTING);
        ReleaseItem r2 = insertCrashItem(t2.getId(), ReleaseItemStatus.DISTRIBUTED);
        startupCleaner.run(null);
        assertThat(taskMapper.selectById(t2.getId()).getStatus()).isEqualTo(ReleaseTaskStatus.DISTRIBUTED);
        assertThat(itemMapper.selectById(r2.getId()).getStatus()).isEqualTo(ReleaseItemStatus.PENDING);
    }

    private ReleaseTask insertCrashTask(ReleaseTaskStatus status) {
        ReleaseTask task = new ReleaseTask();
        task.setId(IdWorker.getIdStr());
        task.setServiceId("svc-clean");
        task.setArtifactId(IdWorker.getIdStr());
        task.setKind(ReleaseTaskKind.DEPLOY);
        task.setScopeType(ReleaseScopeType.ALL);
        task.setStatus(status);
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

    private ReleaseItem insertCrashItem(String releaseId, ReleaseItemStatus status) {
        ReleaseItem item = new ReleaseItem();
        item.setId(IdWorker.getIdStr());
        item.setReleaseId(releaseId);
        item.setBatchId(IdWorker.getIdStr());
        item.setRowNum(1);
        item.setProcessId(IdWorker.getIdStr());
        item.setHostId(IdWorker.getIdStr());
        item.setAccountId(IdWorker.getIdStr());
        item.setIp("10.9.9.1");
        item.setUsername("appuser");
        item.setDeployPath("/app/clean");
        item.setServiceId("svc-clean");
        item.setPlacementJson("{\"files\":[]}");
        item.setToArtifactId(IdWorker.getIdStr());
        item.setToVersion("1.0.0");
        item.setStatus(status);
        item.setStage(ReleaseItemStage.TRANSFER);
        item.setCreateTime(Instant.now());
        itemMapper.insert(item);
        return item;
    }

    // ---- 用例 6: RBAC ----

    @Test
    void 权限_GUEST与FILE_OPERATOR写端点_10_003() throws Exception {
        createUser("rel-task-guest", "Pass1234", List.of("GUEST"), UserStatus.ACTIVE);
        String guest = loginAndGetToken("rel-task-guest", "Pass1234");
        mockMvc.perform(MockMvcRequestBuilders.post("/release/tasks")
                        .header("Authorization", "Bearer " + guest)
                        .contentType("application/json").content(mapper.writeValueAsString(Map.of(
                                "serviceId", "x", "artifactId", "x",
                                "scope", Map.of("type", "ALL")))))
                .andExpect(jsonPath("$.code").value(10_003));
        mockMvc.perform(MockMvcRequestBuilders.post("/release/tasks/x/distribute")
                        .header("Authorization", "Bearer " + guest))
                .andExpect(jsonPath("$.code").value(10_003));
        mockMvc.perform(MockMvcRequestBuilders.post("/release/tasks/x/restart")
                        .header("Authorization", "Bearer " + guest))
                .andExpect(jsonPath("$.code").value(10_003));
        mockMvc.perform(MockMvcRequestBuilders.delete("/release/tasks/x")
                        .header("Authorization", "Bearer " + guest))
                .andExpect(jsonPath("$.code").value(10_003));

        // 读端点对 release:view 缺失同样拒 (GUEST 无任何业务权限点)
        mockMvc.perform(MockMvcRequestBuilders.get("/release/tasks/page")
                        .header("Authorization", "Bearer " + guest))
                .andExpect(jsonPath("$.code").value(10_003));

        createUser("rel-task-file-op", "Pass1234", List.of("FILE_OPERATOR"), UserStatus.ACTIVE);
        String fileOp = loginAndGetToken("rel-task-file-op", "Pass1234");
        mockMvc.perform(MockMvcRequestBuilders.post("/release/tasks/x/distribute")
                        .header("Authorization", "Bearer " + fileOp))
                .andExpect(jsonPath("$.code").value(10_003));
        mockMvc.perform(MockMvcRequestBuilders.post("/release/tasks/x/rollback")
                        .header("Authorization", "Bearer " + fileOp))
                .andExpect(jsonPath("$.code").value(10_003));
    }

    // ---- 用例 7: 崩溃恢复补分发 (§5.2 v2) — 重启段崩在 REPLACE 消费 tmp 后,
    // StartupCleaner 复位 → 重按「开始重启」先补分发 (tmp 重建) 再重启 (2026-11-25 简化:
    // 无 PAUSED/retryFailed, 崩溃恢复是补分发的唯一入口) ----

    @Test
    void 崩溃恢复_补分发重建tmp_重按重启SUCCESS() throws Exception {
        String pid = createInstance("10.9.4.7", "/app/rel-g");
        String serviceId = createServiceBound(List.of(pid));
        remote.putFile("/app/rel-g/lib", "app-1.9.0.jar", OLD_CONTENT);
        String artifactId = uploadArtifact(serviceId, "2.0.0");
        String body = postCreate(createRequest(serviceId, artifactId));
        assertThat(mapper.readTree(body).at("/code").asInt()).as(body).isZero();
        String taskId = mapper.readTree(body).at("/data/id").asText();

        // 分发 → DISTRIBUTED
        mockMvc.perform(MockMvcRequestBuilders.post("/release/tasks/" + taskId + "/distribute")
                        .header("Authorization", "Bearer " + token))
                .andExpect(jsonPath("$.code").value(0));
        for (int i = 0; i < 500
                && taskMapper.selectById(taskId).getStatus() == ReleaseTaskStatus.DISTRIBUTING; i++) {
            Thread.sleep(20);
        }
        assertThat(taskMapper.selectById(taskId).getStatus()).isEqualTo(ReleaseTaskStatus.DISTRIBUTED);

        // 首次重启: 启动命令已执行但假进程未起跑 → 行 FAILED@START, 单直接落终态
        // (无暂停语义); REPLACE 已把 tmp 消费掉 — 崩溃恢复补分发要解决的前置状态
        remote.suppressNextStart.set(true);
        mockMvc.perform(MockMvcRequestBuilders.post("/release/tasks/" + taskId + "/restart")
                        .header("Authorization", "Bearer " + token))
                .andExpect(jsonPath("$.code").value(0));
        for (int i = 0; i < 500 && !taskMapper.selectById(taskId).getStatus().isTerminal(); i++) {
            Thread.sleep(20);
        }
        // 单行单批全失败 → FAILED (PARTIAL 需有成功行)
        assertThat(taskMapper.selectById(taskId).getStatus()).isEqualTo(ReleaseTaskStatus.FAILED);
        ReleaseItem row = itemMapper.selectByReleaseId(taskId).get(0);
        assertThat(row.getStatus()).isEqualTo(ReleaseItemStatus.FAILED);
        assertThat(row.getFailStage()).isEqualTo(ReleaseItemStage.START);
        // tmp 已被 mv 消费; 新文件已落位; 旧文件备份记账
        assertThat(remote.tmpCount("/app/rel-g/lib")).isZero();
        assertThat(remote.file("/app/rel-g/lib", "app-2.0.0.jar")).isEqualTo(NEW_CONTENT);
        assertThat(row.getBackupManifestJson()).contains("app-1.9.0.jar");

        // 模拟崩溃现场 (崩溃点: REPLACE 消费 tmp 后、行终态落库前) — 行 RUNNING / 批 RUNNING / 单 RESTARTING
        row.setStatus(ReleaseItemStatus.RUNNING);
        itemMapper.updateById(row);
        ReleaseBatch batch = batchMapper.selectByReleaseId(taskId).get(0);
        batch.setStatus(ReleaseBatchStatus.RUNNING);
        batchMapper.updateById(batch);
        ReleaseTask crashed = taskMapper.selectById(taskId);
        crashed.setStatus(ReleaseTaskStatus.RESTARTING);
        taskMapper.updateById(crashed);

        // StartupCleaner 等价复位 (顺序红线 行→批→单): RUNNING 行回 PENDING (stage 清空),
        // RUNNING 批回 PENDING, RESTARTING 单回 DISTRIBUTED 等人工重按
        itemMapper.resetRunningRows();
        batchMapper.resetRunningBatches();
        taskMapper.resetRestartingTasks();
        assertThat(taskMapper.selectById(taskId).getStatus()).isEqualTo(ReleaseTaskStatus.DISTRIBUTED);
        assertThat(itemMapper.selectByReleaseId(taskId).get(0).getStatus()).isEqualTo(ReleaseItemStatus.PENDING);

        // 重按「开始重启」: 协调者对 PENDING 行补分发 (tmp 缺失 → 重传重建) 再进批循环 → SUCCESS
        remote.suppressNextStart.set(false);
        mockMvc.perform(MockMvcRequestBuilders.post("/release/tasks/" + taskId + "/restart")
                        .header("Authorization", "Bearer " + token))
                .andExpect(jsonPath("$.code").value(0));
        for (int i = 0; i < 500 && !taskMapper.selectById(taskId).getStatus().isTerminal(); i++) {
            Thread.sleep(20);
        }
        assertThat(taskMapper.selectById(taskId).getStatus()).as(() -> {
            ReleaseItem r = itemMapper.selectByReleaseId(taskId).get(0);
            return r.getStatus() + " stage=" + r.getFailStage() + " cat=" + r.getErrorCategory()
                    + " msg=" + r.getErrorMessage();
        }).isEqualTo(ReleaseTaskStatus.SUCCESS);
        ReleaseItem recovered = itemMapper.selectByReleaseId(taskId).get(0);
        assertThat(recovered.getStatus()).isEqualTo(ReleaseItemStatus.SUCCESS);
        // 阶段全景: 补分发 (RESOLVE/TRANSFER 重跑) + 重启段 5 阶段全部落库
        assertThat(recovered.getStageStatesJson())
                .contains("RESOLVE").contains("TRANSFER").contains("STOP")
                .contains("BACKUP").contains("REPLACE").contains("START").contains("VERIFY");
        // 执行后 tmp 清空; 旧备份条目未被重跑 RESOLVE 挤出 (伴随修复: BACKUP manifest 合并保留)
        assertThat(remote.tmpCount("/app/rel-g/lib")).isZero();
        assertThat(recovered.getBackupManifestJson()).contains("app-1.9.0.jar");
    }

    // ---- 用例 8: 按失败行重建 (终态处置自动化) — 冻结 placement_json 逐行搬运成
    // InstanceConfirm, scope=失败行 CUSTOM 子集, 走完整 create 链路 (2026-11-25) ----

    @Test
    void 按失败行重建_冻结搬运_新单全链路SUCCESS() throws Exception {
        String pid = createInstance("10.9.4.8", "/app/rel-h");
        String serviceId = createServiceBound(List.of(pid));
        remote.putFile("/app/rel-h/lib", "app-1.9.0.jar", OLD_CONTENT);
        String artifactId = uploadArtifact(serviceId, "2.0.0");
        String body = postCreate(createRequest(serviceId, artifactId));
        assertThat(mapper.readTree(body).at("/code").asInt()).as(body).isZero();
        String sourceId = mapper.readTree(body).at("/data/id").asText();

        // 源单驱动到 FAILED@START (同用例 7 前半: 启动失败但文件已落位)
        mockMvc.perform(MockMvcRequestBuilders.post("/release/tasks/" + sourceId + "/distribute")
                        .header("Authorization", "Bearer " + token))
                .andExpect(jsonPath("$.code").value(0));
        for (int i = 0; i < 500
                && taskMapper.selectById(sourceId).getStatus() == ReleaseTaskStatus.DISTRIBUTING; i++) {
            Thread.sleep(20);
        }
        remote.suppressNextStart.set(true);
        mockMvc.perform(MockMvcRequestBuilders.post("/release/tasks/" + sourceId + "/restart")
                        .header("Authorization", "Bearer " + token))
                .andExpect(jsonPath("$.code").value(0));
        for (int i = 0; i < 500 && !taskMapper.selectById(sourceId).getStatus().isTerminal(); i++) {
            Thread.sleep(20);
        }
        assertThat(taskMapper.selectById(sourceId).getStatus()).isEqualTo(ReleaseTaskStatus.FAILED);

        // 一键重建 → 新 DRAFT 单
        String rec = mockMvc.perform(
                        MockMvcRequestBuilders.post("/release/tasks/" + sourceId + "/recreate-failed")
                                .header("Authorization", "Bearer " + token))
                .andExpect(jsonPath("$.code").value(0)).andReturn().getResponse().getContentAsString();
        var task = mapper.readTree(rec).at("/data");
        String newId = task.at("/id").asText();
        assertThat(newId).isNotEqualTo(sourceId);
        assertThat(task.at("/status").asText()).isEqualTo("DRAFT");
        assertThat(task.at("/kind").asText()).isEqualTo("DEPLOY");
        assertThat(task.at("/scopeType").asText()).isEqualTo("CUSTOM");
        assertThat(task.at("/name").asText()).isEqualTo("IT 发布单 · 失败重建");
        assertThat(task.at("/totalCount").asInt()).isEqualTo(1);
        assertThat(task.at("/rollingIntervalSeconds").asInt()).isZero();

        // 新行 = 失败行同进程, 冻结落位逐文件搬运 (artifactFile + patterns 进 placementJson)
        ReleaseItem newRow = itemMapper.selectByReleaseId(newId).get(0);
        assertThat(newRow.getProcessId()).isEqualTo(pid);
        assertThat(newRow.getPlacementJson()).contains("app-2.0.0.jar").contains("app-*.jar");
        assertThat(newRow.getStatus()).isEqualTo(ReleaseItemStatus.PENDING);

        // 新单走通全链路 → SUCCESS (搬运的 confirm 可执行的最强证明)
        mockMvc.perform(MockMvcRequestBuilders.post("/release/tasks/" + newId + "/distribute")
                        .header("Authorization", "Bearer " + token))
                .andExpect(jsonPath("$.code").value(0));
        for (int i = 0; i < 500
                && taskMapper.selectById(newId).getStatus() == ReleaseTaskStatus.DISTRIBUTING; i++) {
            Thread.sleep(20);
        }
        assertThat(taskMapper.selectById(newId).getStatus()).isEqualTo(ReleaseTaskStatus.DISTRIBUTED);
        mockMvc.perform(MockMvcRequestBuilders.post("/release/tasks/" + newId + "/restart")
                        .header("Authorization", "Bearer " + token))
                .andExpect(jsonPath("$.code").value(0));
        for (int i = 0; i < 500 && !taskMapper.selectById(newId).getStatus().isTerminal(); i++) {
            Thread.sleep(20);
        }
        assertThat(taskMapper.selectById(newId).getStatus()).as(() -> {
            ReleaseItem r = itemMapper.selectByReleaseId(newId).get(0);
            return r.getStatus() + " stage=" + r.getFailStage() + " cat=" + r.getErrorCategory()
                    + " msg=" + r.getErrorMessage();
        }).isEqualTo(ReleaseTaskStatus.SUCCESS);
        assertThat(itemMapper.selectByReleaseId(newId).get(0).getStatus()).isEqualTo(ReleaseItemStatus.SUCCESS);
    }

    @Test
    void 按失败行重建_守卫_非终态_回滚单源_无失败行_30_164() throws Exception {
        // 非终态源单 → 30_164
        ReleaseTask active = insertCrashTask(ReleaseTaskStatus.DISTRIBUTING);
        String r1 = mockMvc.perform(
                        MockMvcRequestBuilders.post("/release/tasks/" + active.getId() + "/recreate-failed")
                                .header("Authorization", "Bearer " + token))
                .andExpect(jsonPath("$.code").value(30_164)).andReturn().getResponse().getContentAsString();
        assertThat(mapper.readTree(r1).at("/message").asText()).contains("仅终态");

        // 回滚单源 (即使终态) → 30_164
        ReleaseTask rb = insertCrashTask(ReleaseTaskStatus.FAILED);
        ReleaseTask rbUpdate = taskMapper.selectById(rb.getId());
        rbUpdate.setKind(ReleaseTaskKind.ROLLBACK);
        taskMapper.updateById(rbUpdate);
        String r2 = mockMvc.perform(
                        MockMvcRequestBuilders.post("/release/tasks/" + rb.getId() + "/recreate-failed")
                                .header("Authorization", "Bearer " + token))
                .andExpect(jsonPath("$.code").value(30_164)).andReturn().getResponse().getContentAsString();
        assertThat(mapper.readTree(r2).at("/message").asText()).contains("回滚单不支持");

        // 终态 DEPLOY 但无失败行 → 30_164
        ReleaseTask ok = insertCrashTask(ReleaseTaskStatus.SUCCESS);
        insertCrashItem(ok.getId(), ReleaseItemStatus.SUCCESS);
        String r3 = mockMvc.perform(
                        MockMvcRequestBuilders.post("/release/tasks/" + ok.getId() + "/recreate-failed")
                                .header("Authorization", "Bearer " + token))
                .andExpect(jsonPath("$.code").value(30_164)).andReturn().getResponse().getContentAsString();
        assertThat(mapper.readTree(r3).at("/message").asText()).contains("没有失败行");
    }

}
