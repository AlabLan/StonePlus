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
 * 回滚全链路 IT (机械回放语义, 2026-11-27 重写):
 * 正向 SUCCESS → POST rollback (全部行 = 账本机械回放) → 回滚单自动执行 →
 * 源单 rolled_back_by 回填 (I5) → 假远端状态断言 = 磁盘精确回到发版前。
 * <p>
 * 机械回放核心契约 (与包内文件命名无关):
 * <ul>
 *     <li>多文件任意命名包: manifest 逐条 cp 回原名 + after_snapshot 中
 *     非恢复名的新文件 rm 删除 — 无 TRANSFER/无重传/无新备份</li>
 *     <li>首发纯新增行 (无备份账): 回滚 = 纯删除 after_snapshot</li>
 *     <li>备份缺失: 行 FAILED 点名 + 向导重发提示 (不静默降级)</li>
 *     <li>回滚单不能再回滚 (账本方向是回滚前, 再逆放会反向) → 30_164</li>
 * </ul>
 * 外加 30_168 (全部行不可回滚) 与 30_164 (非终态 / 已被回滚)。
 *
 * @author Yanglf
 */
@TestPropertySource(properties = {
        "stone-plus.release.store-path=target/test-release-artifacts",
        "stone-plus.auth.filter-enabled=true", "stone-plus.auth.rbac-enabled=true",
        "stone-plus.process.stop-grace-sec=0", "stone-plus.process.stop-observe-seconds=0",
        "stone-plus.process.match-poll-interval=10ms", "stone-plus.process.match-window=500ms",
        "stone-plus.process.exec-start-timeout=500ms", "stone-plus.process.probe-timeout=200ms"})
class ReleaseRollbackApiIT extends IntegrationTestBase {

    private static final byte[] OLD_CONTENT = "old-version-content".getBytes(StandardCharsets.UTF_8);
    private static final byte[] NEW_CONTENT = "new-version-content-2026".getBytes(StandardCharsets.UTF_8);
    private static final byte[] OLD_LIB = "old-lib-2.17".getBytes(StandardCharsets.UTF_8);
    private static final byte[] NEW_LIB = "new-lib-2.19".getBytes(StandardCharsets.UTF_8);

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
    @Autowired private ObjectMapper mapper;

    private String token;
    private ReleaseMockRemote remote;

    @BeforeEach
    void setUp() throws Exception {
        createUser("rel-rb-op", "Pass1234", List.of("SERVICE_OPERATOR"), UserStatus.ACTIVE);
        token = loginAndGetToken("rel-rb-op", "Pass1234");
        remote = new ReleaseMockRemote(transportFactory, sshConnector);
        remote.reset();
    }

    @AfterEach
    void tearDown() {
        Mockito.reset(transportFactory, sshConnector);
    }

    // ---- 造数 helper ----

    private record Instance(String processId, String serviceId, String deployPath) {
    }

    /** 造纳管实例 (不建服务 — 服务由测试统一创建并绑定, 保证多实例同服务集) */
    private String createProcess(String ip, String deployPath) {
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
                        "rel-rb-svc-" + IdWorker.getIdStr(),
                        io.github.alablan.stoneplus.topology.entity.TopoServiceCategory.APP, null, null)).id();
        topologyService.bind(new io.github.alablan.stoneplus.topology.dto.TopoBindRequest(
                processIds, serviceId, null));
        return serviceId;
    }

    /**
     * v2 三步包上传: 建包 → 逐文件追加 (保留原始文件名 — 与版本号无关) → finalize。
     * 文件内容按主 jar / 依赖 jar 两类区分, 供磁盘状态断言。
     */
    private String uploadArtifact(String serviceId, String version, String... fileNames) throws Exception {
        String body = mockMvc.perform(MockMvcRequestBuilders.post("/release/artifacts")
                        .param("serviceId", serviceId).param("version", version)
                        .header("Authorization", "Bearer " + token))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
        String packageId = mapper.readTree(body).at("/data/id").asText();
        for (String fileName : fileNames) {
            byte[] content = fileName.startsWith("order-") ? ("1.9.0".equals(version) ? OLD_CONTENT : NEW_CONTENT)
                    : ("1.9.0".equals(version) ? OLD_LIB : NEW_LIB);
            mockMvc.perform(MockMvcRequestBuilders.multipart("/release/artifacts/" + packageId + "/files")
                            .file(new MockMultipartFile("file", fileName,
                                    "application/octet-stream", content))
                            .header("Authorization", "Bearer " + token))
                    .andExpect(status().isOk());
        }
        mockMvc.perform(MockMvcRequestBuilders.post("/release/artifacts/" + packageId + "/finalize")
                        .header("Authorization", "Bearer " + token))
                .andExpect(status().isOk());
        return packageId;
    }

    /** 多文件源单 (scope=ALL, v2 包模型 + 逐文件计划 — 任意命名包) */
    private String createMultiFileSourceTask(Instance a, Instance b, String artifactId) throws Exception {
        Map<String, Object> req = new HashMap<>();
        req.put("serviceId", a.serviceId());
        req.put("artifactId", artifactId);
        req.put("name", "IT 回滚源单");
        req.put("scope", Map.of("type", "ALL"));
        req.put("placementDefault", Map.of(
                "targetDir", "lib",
                "files", List.of(
                        Map.of("artifactFile", "order-fat.jar", "patterns", List.of("order-*.jar")),
                        Map.of("artifactFile", "log4j-core-2.19.0.jar", "patterns", List.of("log4j-*.jar")))));
        String body = mockMvc.perform(MockMvcRequestBuilders.post("/release/tasks")
                        .header("Authorization", "Bearer " + token)
                        .contentType("application/json").content(mapper.writeValueAsString(req)))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
        assertThat(mapper.readTree(body).at("/code").asInt()).isZero();
        return mapper.readTree(body).at("/data/id").asText();
    }

    /** 纯新增源单: 包内单个新文件 (盘上无旧文件, 零命中新增) */
    private String createNewFileSourceTask(Instance inst, String artifactId) throws Exception {
        Map<String, Object> req = new HashMap<>();
        req.put("serviceId", inst.serviceId());
        req.put("artifactId", artifactId);
        req.put("name", "IT 纯新增源单");
        req.put("scope", Map.of("type", "ALL"));
        req.put("placementDefault", Map.of(
                "targetDir", "lib",
                "files", List.of(Map.of("artifactFile", "brand-new.jar"))));
        String body = mockMvc.perform(MockMvcRequestBuilders.post("/release/tasks")
                        .header("Authorization", "Bearer " + token)
                        .contentType("application/json").content(mapper.writeValueAsString(req)))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
        assertThat(mapper.readTree(body).at("/code").asInt()).isZero();
        return mapper.readTree(body).at("/data/id").asText();
    }

    /**
     * v2 手动驱动: 分发后行在 DISTRIBUTING 协调者线程里跑 (launcher 池异步) —
     * 轮询等单到 DISTRIBUTED 再 restart, 然后等终态 (test profile 无 Worker).
     */
    private void driveRestart(String id) throws Exception {
        for (int i = 0; i < 500 && taskMapper.selectById(id).getStatus() == ReleaseTaskStatus.DISTRIBUTING; i++) {
            Thread.sleep(20);
        }
        assertThat(taskMapper.selectById(id).getStatus())
                .as("行: %s", itemMapper.selectByReleaseId(id))
                .isEqualTo(ReleaseTaskStatus.DISTRIBUTED);
        executeService.restart(id);
        for (int i = 0; i < 500 && !taskMapper.selectById(id).getStatus().isTerminal(); i++) {
            Thread.sleep(20);
        }
    }

    // ---- 用例 1: 多文件任意命名包回滚全链路 (机械回放核心场景) ----

    @Test
    void 多文件任意命名包_机械回放_磁盘精确回到发版前() throws Exception {
        String pidA = createProcess("10.9.5.1", "/app/rb-a");
        String pidB = createProcess("10.9.5.2", "/app/rb-b");
        String sharedServiceId = createServiceBound(List.of(pidA, pidB));
        Instance a = new Instance(pidA, sharedServiceId, "/app/rb-a");
        Instance b = new Instance(pidB, sharedServiceId, "/app/rb-b");
        // 发版前: 旧版本文件名与版本号解耦 (order-fat.jar / log4j-core-2.17.0.jar)
        remote.putFile("/app/rb-a/lib", "order-fat.jar", OLD_CONTENT);
        remote.putFile("/app/rb-a/lib", "log4j-core-2.17.0.jar", OLD_LIB);
        remote.putFile("/app/rb-b/lib", "order-fat.jar", OLD_CONTENT);
        remote.putFile("/app/rb-b/lib", "log4j-core-2.17.0.jar", OLD_LIB);
        // 无账本 (首发) — from 未登记, 全部行走机械回放
        String artifactId = uploadArtifact(sharedServiceId, "2.0.0",
                "order-fat.jar", "log4j-core-2.19.0.jar");

        // 正向发版 SUCCESS (两实例单批, order-fat 同名覆盖 + log4j 版本改名)
        String sourceId = createMultiFileSourceTask(a, b, artifactId);
        executeService.distribute(sourceId); driveRestart(sourceId);
        ReleaseTask source = taskMapper.selectById(sourceId);
        assertThat(source.getStatus())
                .as("行: %s", itemMapper.selectByReleaseId(sourceId))
                .isEqualTo(ReleaseTaskStatus.SUCCESS);
        List<ReleaseItem> sourceRows = itemMapper.selectByReleaseId(sourceId);
        assertThat(sourceRows).allSatisfy(r -> assertThat(r.getStatus()).isEqualTo(ReleaseItemStatus.SUCCESS));
        ReleaseItem rowA = sourceRows.stream().filter(r -> r.getProcessId().equals(a.processId())).findFirst().orElseThrow();
        ReleaseItem rowB = sourceRows.stream().filter(r -> r.getProcessId().equals(b.processId())).findFirst().orElseThrow();
        assertThat(rowB.getFromVersion()).isNull();   // 首发 = 未登记
        assertThat(rowB.getBackupManifestJson()).isNotBlank();   // 备份账成立
        assertThat(rowB.getAfterSnapshotJson()).isNotBlank();    // 落位账成立
        // 正向后远端: order-fat 覆盖 (同名) + log4j 新名落位 + 旧 log4j 删除
        assertThat(remote.file("/app/rb-a/lib", "order-fat.jar")).isEqualTo(NEW_CONTENT);
        assertThat(remote.file("/app/rb-a/lib", "log4j-core-2.19.0.jar")).isEqualTo(NEW_LIB);
        assertThat(remote.file("/app/rb-a/lib", "log4j-core-2.17.0.jar")).isNull();

        // 详情回滚上下文: allowed + 机械回放计数 (两档, 不再有三档)
        String detail = mockMvc.perform(MockMvcRequestBuilders.get("/release/tasks/" + sourceId)
                        .header("Authorization", "Bearer " + token))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
        assertThat(mapper.readTree(detail).at("/data/rollback/allowed").asBoolean()).isTrue();
        assertThat(mapper.readTree(detail).at("/data/rollback/rollbackCount").asInt()).isEqualTo(2);
        assertThat(mapper.readTree(detail).at("/data/rollback/excludedCount").asInt()).isZero();

        // 生成回滚单 (创建即自动驱动 distribute→restart)
        String rollbackResp = mockMvc.perform(MockMvcRequestBuilders
                        .post("/release/tasks/" + sourceId + "/rollback")
                        .header("Authorization", "Bearer " + token))
                .andExpect(jsonPath("$.code").value(0)).andReturn().getResponse().getContentAsString();
        var rb = mapper.readTree(rollbackResp).at("/data");
        String rollbackId = rb.at("/rollbackTaskId").asText();
        assertThat(rb.at("/candidates").size()).isEqualTo(2);
        assertThat(rb.at("/excluded").size()).isZero();
        // 全部行 = RESTORE_MANIFEST (机械回放) — 不再有 ARTIFACT 档
        assertThat(rb.at("/candidates/0/method").asText()).isEqualTo("RESTORE_MANIFEST");
        assertThat(rb.at("/candidates/1/method").asText()).isEqualTo("RESTORE_MANIFEST");

        // 回滚行形态: 三账列原样抄入 (manifest/backup_root/after_snapshot)
        List<ReleaseItem> rbRows = itemMapper.selectByReleaseId(rollbackId);
        ReleaseItem rbRowA = rbRows.stream().filter(r -> r.getProcessId().equals(a.processId())).findFirst().orElseThrow();
        ReleaseItem rbRowB = rbRows.stream().filter(r -> r.getProcessId().equals(b.processId())).findFirst().orElseThrow();
        assertThat(rbRowA.getPlacementJson()).contains("\"restore\"");
        assertThat(rbRowA.getBackupManifestJson()).isEqualTo(rowA.getBackupManifestJson());
        assertThat(rbRowA.getBackupRoot()).isEqualTo(rowA.getBackupRoot());
        assertThat(rbRowA.getAfterSnapshotJson()).isEqualTo(rowA.getAfterSnapshotJson());

        // 等源单 rolled_back_by 回填作为完成信号
        for (int i = 0; i < 1000 && taskMapper.selectById(sourceId).getRolledBackBy() == null; i++) {
            Thread.sleep(20);
        }
        assertThat(taskMapper.selectById(rollbackId).getStatus())
                .as("回滚行: %s", itemMapper.selectByReleaseId(rollbackId))
                .isEqualTo(ReleaseTaskStatus.SUCCESS);
        assertThat(taskMapper.selectById(sourceId).getRolledBackBy()).isEqualTo(rollbackId);

        // 假远端状态断言 (机械回放核心): 磁盘精确回到发版前 —
        // order-fat.jar = cp 备份回原名; log4j 2.19 = rm 删除; log4j 2.17 = cp 备份回原名
        assertThat(remote.file("/app/rb-a/lib", "order-fat.jar")).isEqualTo(OLD_CONTENT);
        assertThat(remote.file("/app/rb-a/lib", "log4j-core-2.17.0.jar")).isEqualTo(OLD_LIB);
        assertThat(remote.file("/app/rb-a/lib", "log4j-core-2.19.0.jar")).isNull();
        assertThat(remote.file("/app/rb-b/lib", "order-fat.jar")).isEqualTo(OLD_CONTENT);
        assertThat(remote.file("/app/rb-b/lib", "log4j-core-2.17.0.jar")).isEqualTo(OLD_LIB);
        assertThat(remote.file("/app/rb-b/lib", "log4j-core-2.19.0.jar")).isNull();

        // 回滚后账本: 回滚行 SUCCESS (to_version 未登记 — from 原本就是 null)
        assertThat(itemMapper.selectById(rbRowA.getId()).getStatus()).isEqualTo(ReleaseItemStatus.SUCCESS);
        assertThat(itemMapper.selectById(rbRowA.getId()).getToVersion()).isNull();

        // 回滚单不能再回滚 (机械回放红线: 账本方向是回滚前) → 30_164
        mockMvc.perform(MockMvcRequestBuilders.post("/release/tasks/" + rollbackId + "/rollback")
                        .header("Authorization", "Bearer " + token))
                .andExpect(jsonPath("$.code").value(30_164));
        // 源单重复回滚 → 30_164 (已被回滚)
        mockMvc.perform(MockMvcRequestBuilders.post("/release/tasks/" + sourceId + "/rollback")
                        .header("Authorization", "Bearer " + token))
                .andExpect(jsonPath("$.code").value(30_164));
    }

    // ---- 用例 2: 首发纯新增行 — 回滚 = 纯删除 after_snapshot 新文件 ----

    @Test
    void 首发纯新增行_回滚纯删除新文件() throws Exception {
        String pid = createProcess("10.9.5.4", "/app/rb-d");
        Instance inst = new Instance(pid, createServiceBound(List.of(pid)), "/app/rb-d");
        // 目录预置 (P5: 目录不存在 = unresolved, 与纯新增「目录存在零命中」不同)
        remote.putFile("/app/rb-d/lib", ".keep", new byte[0]);
        // 无账本且无备份 (零命中新增) — after_snapshot 是唯一账
        String artifactId = uploadArtifact(inst.serviceId(), "2.0.0", "brand-new.jar");
        String sourceId = createNewFileSourceTask(inst, artifactId);
        executeService.distribute(sourceId); driveRestart(sourceId);
        assertThat(taskMapper.selectById(sourceId).getStatus())
                .as("行: %s", itemMapper.selectByReleaseId(sourceId))
                .isEqualTo(ReleaseTaskStatus.SUCCESS);
        assertThat(remote.file("/app/rb-d/lib", "brand-new.jar")).isEqualTo(NEW_LIB);

        String rollbackResp = mockMvc.perform(MockMvcRequestBuilders
                        .post("/release/tasks/" + sourceId + "/rollback")
                        .header("Authorization", "Bearer " + token))
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString();
        assertThat(mapper.readTree(rollbackResp).at("/code").asInt())
                .as(rollbackResp).isZero();
        var rb = mapper.readTree(rollbackResp).at("/data");
        String rollbackId = rb.at("/rollbackTaskId").asText();

        for (int i = 0; i < 1000 && !taskMapper.selectById(rollbackId).getStatus().isTerminal(); i++) {
            Thread.sleep(20);
        }
        assertThat(taskMapper.selectById(rollbackId).getStatus())
                .as("回滚行: %s", itemMapper.selectByReleaseId(rollbackId))
                .isEqualTo(ReleaseTaskStatus.SUCCESS);
        // 纯删除: 新文件消失
        assertThat(remote.file("/app/rb-d/lib", "brand-new.jar")).isNull();
        assertThat(taskMapper.selectById(sourceId).getRolledBackBy()).isEqualTo(rollbackId);
    }

    // ---- 用例 3: 备份缺失 — 行 FAILED 点名 + 向导重发提示 (不静默降级) ----

    @Test
    void 备份缺失_回滚行FAILED点名向导重发() throws Exception {
        String pid = createProcess("10.9.5.5", "/app/rb-e");
        Instance inst = new Instance(pid, createServiceBound(List.of(pid)), "/app/rb-e");
        remote.putFile("/app/rb-e/lib", "order-fat.jar", OLD_CONTENT);
        String artifactId = uploadArtifact(inst.serviceId(), "2.0.0", "order-fat.jar");
        String sourceId = createMultiFileSourceTask(inst, inst, artifactId);
        executeService.distribute(sourceId); driveRestart(sourceId);
        assertThat(taskMapper.selectById(sourceId).getStatus())
                .as("行: %s", itemMapper.selectByReleaseId(sourceId))
                .isEqualTo(ReleaseTaskStatus.SUCCESS);

        // 人工清走备份文件 (模拟备份被清理)
        ReleaseItem row = itemMapper.selectByReleaseId(sourceId).get(0);
        assertThat(row.getBackupManifestJson()).isNotBlank();
        List<io.github.alablan.stoneplus.release.support.ReleaseSnapshots.FileEntry> manifest =
                io.github.alablan.stoneplus.release.support.ReleaseSnapshots.parse(row.getBackupManifestJson());
        assertThat(manifest).isNotNull();
        String bakPath = manifest.get(0).bakPath();
        remoteDirs_remove(bakPath);

        String rollbackResp = mockMvc.perform(MockMvcRequestBuilders
                        .post("/release/tasks/" + sourceId + "/rollback")
                        .header("Authorization", "Bearer " + token))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
        String rollbackId = mapper.readTree(rollbackResp).at("/data/rollbackTaskId").asText();
        for (int i = 0; i < 1000 && !taskMapper.selectById(rollbackId).getStatus().isTerminal(); i++) {
            Thread.sleep(20);
        }
        assertThat(taskMapper.selectById(rollbackId).getStatus())
                .as("回滚行: %s", itemMapper.selectByReleaseId(rollbackId))
                .isEqualTo(ReleaseTaskStatus.FAILED);
        ReleaseItem rbRow = itemMapper.selectByReleaseId(rollbackId).get(0);
        assertThat(rbRow.getStatus()).isEqualTo(ReleaseItemStatus.FAILED);
        assertThat(rbRow.getFailStage()).isEqualTo(ReleaseItemStage.REPLACE);
        assertThat(rbRow.getErrorMessage()).contains("备份文件已不在盘上");
        assertThat(rbRow.getErrorMessage()).contains("发布向导");
        // 目标文件未被回滚破坏 (失败先于 cp)
        assertThat(remote.file("/app/rb-e/lib", "order-fat.jar")).isEqualTo(NEW_CONTENT);
        // 源单未回填 rolled_back_by (回滚未成功)
        assertThat(taskMapper.selectById(sourceId).getRolledBackBy()).isNull();
    }

    /** 从假远端删指定绝对路径文件 (模拟人工清理备份) */
    private void remoteDirs_remove(String path) {
        java.util.concurrent.ConcurrentMap<String, byte[]> dir =
                remote.remoteDirs.get(io.github.alablan.stoneplus.release.support.ReleasePaths.parentOf(path));
        if (dir != null) {
            dir.remove(io.github.alablan.stoneplus.release.support.ReleasePaths.nameOf(path));
        }
    }

    // ---- 用例 4: 30_168 全部不可回滚 + 30_164 状态白名单 ----

    @Test
    void 回滚拒绝_全部行不可回滚30_168_与状态30_164() throws Exception {
        // 白名单外: 在途 (DISTRIBUTING) 源单 → 30_164
        String pidC = createProcess("10.9.5.3", "/app/rb-c");
        Instance inst = new Instance(pidC, createServiceBound(List.of(pidC)), "/app/rb-c");
        remote.putFile("/app/rb-c/lib", "order-fat.jar", OLD_CONTENT);
        String artifactId = uploadArtifact(inst.serviceId(), "2.4.0", "order-fat.jar");
        String pendingId = seedTask(inst.serviceId(), artifactId, ReleaseTaskStatus.DISTRIBUTING);
        mockMvc.perform(MockMvcRequestBuilders.post("/release/tasks/" + pendingId + "/rollback")
                        .header("Authorization", "Bearer " + token))
                .andExpect(jsonPath("$.code").value(30_164));

        // 全部行不可回滚 (FAILED@TRANSFER 文件未动 + 无账本) → 30_168
        String noRollbackId = seedTask(inst.serviceId(), artifactId, ReleaseTaskStatus.FAILED);
        ReleaseItem row = new ReleaseItem();
        row.setId(IdWorker.getIdStr());
        row.setReleaseId(noRollbackId);
        row.setBatchId(IdWorker.getIdStr());
        row.setRowNum(1);
        row.setProcessId(inst.processId());
        row.setHostId(IdWorker.getIdStr());
        row.setAccountId(IdWorker.getIdStr());
        row.setIp("10.9.5.3");
        row.setUsername("appuser");
        row.setDeployPath("/app/rb-c");
        row.setServiceId(inst.serviceId());
        row.setPlacementJson("{\"targetDir\":\"lib\",\"files\":[]}");
        row.setToArtifactId(artifactId);
        row.setToVersion("2.4.0");
        row.setStatus(ReleaseItemStatus.FAILED);
        row.setFailStage(ReleaseItemStage.TRANSFER);   // 文件未触碰 (I6 红线语义)
        row.setCreateTime(Instant.now());
        itemMapper.insert(row);
        // 详情回滚上下文: allowed=false + 原因
        String detail = mockMvc.perform(MockMvcRequestBuilders.get("/release/tasks/" + noRollbackId)
                        .header("Authorization", "Bearer " + token))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
        assertThat(mapper.readTree(detail).at("/data/rollback/allowed").asBoolean()).isFalse();
        assertThat(mapper.readTree(detail).at("/data/rollback/excludedCount").asInt()).isEqualTo(1);
        mockMvc.perform(MockMvcRequestBuilders.post("/release/tasks/" + noRollbackId + "/rollback")
                        .header("Authorization", "Bearer " + token))
                .andExpect(jsonPath("$.code").value(30_168));

        // DRAFT 不可回滚 → 30_164
        String draftId = seedTask(inst.serviceId(), artifactId, ReleaseTaskStatus.DRAFT);
        mockMvc.perform(MockMvcRequestBuilders.post("/release/tasks/" + draftId + "/rollback")
                        .header("Authorization", "Bearer " + token))
                .andExpect(jsonPath("$.code").value(30_164));

        // FAILED@BACKUP 行也不可回滚 (备份只写备份根, 目标文件未动) → 全行 30_168
        String backupFailId = seedTask(inst.serviceId(), artifactId, ReleaseTaskStatus.FAILED);
        ReleaseItem backupRow = new ReleaseItem();
        backupRow.setId(IdWorker.getIdStr());
        backupRow.setReleaseId(backupFailId);
        backupRow.setBatchId(IdWorker.getIdStr());
        backupRow.setRowNum(1);
        backupRow.setProcessId(inst.processId());
        backupRow.setHostId(IdWorker.getIdStr());
        backupRow.setAccountId(IdWorker.getIdStr());
        backupRow.setIp("10.9.5.3");
        backupRow.setUsername("appuser");
        backupRow.setDeployPath("/app/rb-c");
        backupRow.setServiceId(inst.serviceId());
        backupRow.setPlacementJson("{\"targetDir\":\"lib\",\"files\":[]}");
        backupRow.setToArtifactId(artifactId);
        backupRow.setToVersion("2.4.0");
        backupRow.setStatus(ReleaseItemStatus.FAILED);
        backupRow.setFailStage(ReleaseItemStage.BACKUP);
        backupRow.setCreateTime(Instant.now());
        itemMapper.insert(backupRow);
        mockMvc.perform(MockMvcRequestBuilders.post("/release/tasks/" + backupFailId + "/rollback")
                        .header("Authorization", "Bearer " + token))
                .andExpect(jsonPath("$.code").value(30_168));
    }

    private String seedTask(String serviceId, String artifactId, ReleaseTaskStatus status) {
        ReleaseTask task = new ReleaseTask();
        task.setId(IdWorker.getIdStr());
        task.setServiceId(serviceId);
        task.setArtifactId(artifactId);
        task.setKind(ReleaseTaskKind.DEPLOY);
        task.setScopeType(ReleaseScopeType.ALL);
        task.setStatus(status); task.setRollingIntervalSeconds(0);
        task.setVerifyProbeCount(1);
        task.setBatchCount(1);
        task.setTotalCount(0);
        task.setSuccessCount(0);
        task.setFailedCount(0);
        task.setSkippedCount(0);
        task.setCancelledCount(0);
        taskMapper.insert(task);
        return task.getId();
    }
}
