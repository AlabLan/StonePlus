package io.github.alablan.stoneplus.it.release;

import io.github.alablan.stoneplus.release.entity.ReleaseArtifact;
import io.github.alablan.stoneplus.release.entity.ReleaseItem;
import io.github.alablan.stoneplus.release.entity.ReleaseTask;
import io.github.alablan.stoneplus.release.enums.ReleaseArtifactSource;
import io.github.alablan.stoneplus.release.enums.ReleaseArtifactStatus;
import io.github.alablan.stoneplus.release.enums.ReleaseItemStatus;
import io.github.alablan.stoneplus.release.enums.ReleaseScopeType;
import io.github.alablan.stoneplus.release.enums.ReleaseTaskKind;
import io.github.alablan.stoneplus.release.enums.ReleaseTaskStatus;
import io.github.alablan.stoneplus.release.mapper.ReleaseArtifactMapper;
import io.github.alablan.stoneplus.release.mapper.ReleaseItemMapper;
import io.github.alablan.stoneplus.release.mapper.ReleaseTaskMapper;
import io.github.alablan.stoneplus.support.IntegrationTestBase;
import io.github.alablan.stoneplus.topology.entity.TopoDomain;
import io.github.alablan.stoneplus.topology.entity.TopoService;
import io.github.alablan.stoneplus.topology.mapper.TopoDomainMapper;
import io.github.alablan.stoneplus.topology.mapper.TopoServiceMapper;
import io.github.alablan.stoneplus.user.entity.UserStatus;
import com.baomidou.mybatisplus.core.toolkit.IdWorker;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * 制品包 API 集成测试 (SPEC_RELEASE_ROLLBACK_V2 §3/§11: 建包 → 追加文件 →
 * finalize; 版本号自动生成; 撞号; 删除拦截; 影子复用; FILE_OPERATOR 403).
 * test DB stone_plus_test, 零 SSH.
 *
 * @author Yanglf
 */
@TestPropertySource(properties = {
        "stone-plus.release.store-path=target/test-release-artifacts",
        "stone-plus.auth.filter-enabled=true", "stone-plus.auth.rbac-enabled=true"})
class ReleaseArtifactApiIT extends IntegrationTestBase {

    @Autowired private ReleaseArtifactMapper artifactMapper;
    @Autowired private ReleaseTaskMapper taskMapper;
    @Autowired private ReleaseItemMapper itemMapper;
    @Autowired private TopoServiceMapper topoServiceMapper;
    @Autowired private TopoDomainMapper topoDomainMapper;
    @Autowired private ObjectMapper mapper;

    private String token;

    private void loginAsServiceOperator() throws Exception {
        createUser("rel-art-op", "Pass1234", List.of("SERVICE_OPERATOR"), UserStatus.ACTIVE);
        token = loginAndGetToken("rel-art-op", "Pass1234");
    }

    private String createService(String name) throws Exception {
        return mapperReadId(mvcPostJson("/topo/services",
                java.util.Map.of("name", name, "category", "APP")));
    }

    private String mvcPostJson(String url, Object body) throws Exception {
        return mockMvc.perform(MockMvcRequestBuilders
                        .post(url).header("Authorization", "Bearer " + token)
                        .contentType("application/json")
                        .content(mapper.writeValueAsString(body)))
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString();
    }

    private String mapperReadId(String body) throws Exception {
        return mapper.readTree(body).at("/data/id").asText();
    }

    private String createPackage(String serviceId, String version) throws Exception {
        var req = MockMvcRequestBuilders.post("/release/artifacts")
                .param("serviceId", serviceId);
        if (version != null) {
            req.param("version", version);
        }
        String body = mockMvc.perform(req.header("Authorization", "Bearer " + token))
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString();
        return mapper.readTree(body).at("/data/id").asText();
    }

    private void addFile(String packageId, String fileName, byte[] content) throws Exception {
        mockMvc.perform(MockMvcRequestBuilders.multipart("/release/artifacts/" + packageId + "/files")
                        .file(new MockMultipartFile("file", fileName, "application/octet-stream", content))
                        .header("Authorization", "Bearer " + token))
                .andExpect(status().isOk());
    }

    private String finalizePackage(String packageId) throws Exception {
        return mockMvc.perform(MockMvcRequestBuilders.post("/release/artifacts/" + packageId + "/finalize")
                        .header("Authorization", "Bearer " + token))
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString();
    }

    /** 完整链路便捷: 建包 + 单文件 + finalize (version 可空) */
    private String upload(String serviceId, String version, byte[] content, String fileName) throws Exception {
        String packageId = createPackage(serviceId, version);
        addFile(packageId, fileName, content);
        return mapper.readTree(finalizePackage(packageId)).at("/data/id").asText();
    }

    // ---- 用例 ----

    @Test
    void 包生命周期_建包追加定稿_落盘与清单() throws Exception {
        loginAsServiceOperator();
        String serviceId = createService("rel-svc-life");

        byte[] content = "stone-plus artifact jar content".getBytes(StandardCharsets.UTF_8);
        byte[] content2 = "second jar".getBytes(StandardCharsets.UTF_8);
        String packageId = createPackage(serviceId, "2.18.0");

        // DRAFT 态: 追加两个文件 (fileCount 累加)
        addFile(packageId, "log4j-core-2.18.0.jar", content);
        addFile(packageId, "commons-lang-3.12.jar", content2);
        ReleaseArtifact draft = artifactMapper.selectById(packageId);
        assertThat(draft.getStatus()).isEqualTo(ReleaseArtifactStatus.DRAFT);
        assertThat(draft.getFileCount()).isEqualTo(2);
        assertThat(draft.getStorePath()).contains(serviceId).contains(packageId);
        assertThat(Files.readAllBytes(Path.of(draft.getStorePath(), "log4j-core-2.18.0.jar")))
                .isEqualTo(content);
        assertThat(draft.getManifestJson()).contains("PACKAGE").contains("log4j-core-2.18.0.jar");

        // 同名冲突 30_176
        mockMvc.perform(MockMvcRequestBuilders.multipart("/release/artifacts/" + packageId + "/files")
                        .file(new MockMultipartFile("file", "log4j-core-2.18.0.jar",
                                "application/octet-stream", "dup".getBytes(StandardCharsets.UTF_8)))
                        .header("Authorization", "Bearer " + token))
                .andExpect(jsonPath("$.code").value(30_176));

        // finalize → FINALIZED + totalSize 汇总
        String body = finalizePackage(packageId);
        assertThat(mapper.readTree(body).at("/data/status").asText()).isEqualTo("FINALIZED");
        assertThat(mapper.readTree(body).at("/data/fileCount").asInt()).isEqualTo(2);
        assertThat(mapper.readTree(body).at("/data/totalSize").asLong())
                .isEqualTo(content.length + content2.length);

        // FINALIZED 后不可追加 (30_171)
        mockMvc.perform(MockMvcRequestBuilders.multipart("/release/artifacts/" + packageId + "/files")
                        .file(new MockMultipartFile("file", "x.jar",
                                "application/octet-stream", "x".getBytes(StandardCharsets.UTF_8)))
                        .header("Authorization", "Bearer " + token))
                .andExpect(jsonPath("$.code").value(30_174));

        // 分页: keyword 命中版本号
        mockMvc.perform(get("/release/artifacts/page").param("serviceId", serviceId)
                        .param("keyword", "2.18").header("Authorization", "Bearer " + token))
                .andExpect(jsonPath("$.data.total").value(1))
                .andExpect(jsonPath("$.data.records[0].artifactVersion").value("2.18.0"))
                .andExpect(jsonPath("$.data.records[0].sourceLabel").value("正式"));

        // 删除: 库行消失 + 落盘目录删除
        mockMvc.perform(delete("/release/artifacts/" + packageId).header("Authorization", "Bearer " + token))
                .andExpect(jsonPath("$.code").value(0));
        assertThat(artifactMapper.selectById(packageId)).isNull();
        assertThat(Files.exists(Path.of(draft.getStorePath()))).isFalse();

        // 删不存在的 → 30_160
        mockMvc.perform(delete("/release/artifacts/" + IdWorker.getIdStr())
                        .header("Authorization", "Bearer " + token))
                .andExpect(jsonPath("$.code").value(30_160));
    }

    @Test
    void 版本号留空_finalize自动生成日期与聚合指纹() throws Exception {
        loginAsServiceOperator();
        String serviceId = createService("rel-svc-autov");
        byte[] content = "auto-version".getBytes(StandardCharsets.UTF_8);
        String packageId = createPackage(serviceId, null);
        assertThat(artifactMapper.selectById(packageId).getArtifactVersion()).isNull();   // DRAFT 可空

        addFile(packageId, "app.jar", content);
        String body = finalizePackage(packageId);
        String version = mapper.readTree(body).at("/data/artifactVersion").asText();
        // 形状 {yyyyMMdd-HHmmss}-{8位}: 日期时间 + 聚合指纹前 8
        assertThat(version).matches("\\d{8}-\\d{6}-[0-9a-f]{8}");
        // 第二个同内容包 → 自动生成不同版本号 (时间戳不同或撞号 -2)
        String packageId2 = createPackage(serviceId, null);
        addFile(packageId2, "app.jar", content);
        String body2 = finalizePackage(packageId2);
        String version2 = mapper.readTree(body2).at("/data/artifactVersion").asText();
        assertThat(version2).isNotEqualTo(version);
    }

    @Test
    void finalize_空包拒绝30_175_撞号拒绝30_161() throws Exception {
        loginAsServiceOperator();
        String serviceId = createService("rel-svc-dup");
        // 空包 finalize → 30_175
        String empty = createPackage(serviceId, "0.9.0");
        mockMvc.perform(MockMvcRequestBuilders.post("/release/artifacts/" + empty + "/finalize")
                        .header("Authorization", "Bearer " + token))
                .andExpect(jsonPath("$.code").value(30_175));
        // 撞号 (正式包) → 建包即 30_161
        upload(serviceId, "1.0.0", "a".getBytes(StandardCharsets.UTF_8), "app-1.0.0.jar");
        mockMvc.perform(MockMvcRequestBuilders.post("/release/artifacts")
                        .param("serviceId", serviceId).param("version", "1.0.0")
                        .header("Authorization", "Bearer " + token))
                .andExpect(jsonPath("$.code").value(30_161));
    }

    @Test
    void unknownServiceId_rejected() throws Exception {
        loginAsServiceOperator();
        mockMvc.perform(MockMvcRequestBuilders.post("/release/artifacts")
                        .param("serviceId", IdWorker.getIdStr())
                        .header("Authorization", "Bearer " + token))
                .andExpect(jsonPath("$.code").value(30_151));
    }

    @Test
    void 影子复用_i8_同版本同id转DRAFT() throws Exception {
        loginAsServiceOperator();
        String serviceId = createService("rel-svc-shadow");
        // 存量影子 (MANUAL 登记同版本号): 无文件
        ReleaseArtifact shadow = new ReleaseArtifact();
        shadow.setId(IdWorker.getIdStr());
        shadow.setServiceId(serviceId);
        shadow.setArtifactVersion("2.17.1");
        shadow.setFileCount(0);
        shadow.setStatus(ReleaseArtifactStatus.FINALIZED);
        shadow.setSource(ReleaseArtifactSource.MANUAL);
        artifactMapper.insert(shadow);

        // 建包填同版本 → 复用影子行 (I8: 引用该制品的 from/to 版本链保持稳定)
        String packageId = createPackage(serviceId, "2.17.1");
        assertThat(packageId).isEqualTo(shadow.getId());
        assertThat(artifactMapper.countByServiceId(serviceId)).isEqualTo(1);   // 不新开行
        byte[] content = "promoted".getBytes(StandardCharsets.UTF_8);
        addFile(packageId, "log4j-core-2.17.1.jar", content);
        finalizePackage(packageId);
        ReleaseArtifact done = artifactMapper.selectById(packageId);
        assertThat(done.getSource()).isEqualTo(ReleaseArtifactSource.UPLOADED);
        assertThat(done.getStatus()).isEqualTo(ReleaseArtifactStatus.FINALIZED);
        assertThat(done.getFileCount()).isEqualTo(1);
        assertThat(artifactMapper.countByServiceId(serviceId)).isEqualTo(1);

        // 再建同版本包 (已 FINALIZED 非影子) → 建包即 30_161
        mockMvc.perform(MockMvcRequestBuilders.post("/release/artifacts")
                        .param("serviceId", serviceId).param("version", "2.17.1")
                        .header("Authorization", "Bearer " + token))
                .andExpect(jsonPath("$.code").value(30_161));
    }

    @Test
    void 删除拦截_在途单引用与当前版本() throws Exception {
        loginAsServiceOperator();
        String serviceId = createService("rel-svc-guard");
        String artifactId = upload(serviceId, "3.0.0", "guarded".getBytes(StandardCharsets.UTF_8), "app-3.0.0.jar");

        // 拦截 1: 被在途单引用 (DISTRIBUTED)
        ReleaseTask activeTask = new ReleaseTask();
        activeTask.setId(IdWorker.getIdStr());
        activeTask.setServiceId(serviceId);
        activeTask.setArtifactId(artifactId);
        activeTask.setKind(ReleaseTaskKind.DEPLOY);
        activeTask.setScopeType(ReleaseScopeType.ALL);
        activeTask.setStatus(ReleaseTaskStatus.DISTRIBUTED);
        activeTask.setRollingIntervalSeconds(0);
        taskMapper.insert(activeTask);
        mockMvc.perform(delete("/release/artifacts/" + artifactId).header("Authorization", "Bearer " + token))
                .andExpect(jsonPath("$.code").value(30_162));
        taskMapper.deleteById(activeTask.getId());

        // 拦截 2: 仍是某实例当前版本 (I4 派生: SUCCESS 行 to_artifact_id)
        ReleaseItem ledger = new ReleaseItem();
        ledger.setId(IdWorker.getIdStr());
        ledger.setReleaseId(IdWorker.getIdStr());
        ledger.setBatchId(IdWorker.getIdStr());
        ledger.setRowNum(1);
        ledger.setProcessId(IdWorker.getIdStr());
        ledger.setHostId(IdWorker.getIdStr());
        ledger.setAccountId(IdWorker.getIdStr());
        ledger.setIp("10.9.9.9");
        ledger.setUsername("appuser");
        ledger.setDeployPath("/app/guarded");
        ledger.setServiceId(serviceId);
        ledger.setPlacementJson("{\"files\":[]}");
        ledger.setToArtifactId(artifactId);
        ledger.setToVersion("3.0.0");
        ledger.setStatus(ReleaseItemStatus.SUCCESS);
        itemMapper.insert(ledger);
        mockMvc.perform(delete("/release/artifacts/" + artifactId).header("Authorization", "Bearer " + token))
                .andExpect(jsonPath("$.code").value(30_162));

        // 终态单引用不拦 (历史账本语义)
        ledger.setStatus(ReleaseItemStatus.FAILED);
        itemMapper.updateById(ledger);
        activeTask.setStatus(ReleaseTaskStatus.SUCCESS);
        taskMapper.updateById(activeTask);
        mockMvc.perform(delete("/release/artifacts/" + artifactId).header("Authorization", "Bearer " + token))
                .andExpect(jsonPath("$.code").value(0));
    }

    @Test
    void 影子删除_无文件过检查直接删() throws Exception {
        loginAsServiceOperator();
        String serviceId = createService("rel-svc-shadow-del");
        ReleaseArtifact shadow = new ReleaseArtifact();
        shadow.setId(IdWorker.getIdStr());
        shadow.setServiceId(serviceId);
        shadow.setArtifactVersion("0.9.0");
        shadow.setFileCount(0);
        shadow.setStatus(ReleaseArtifactStatus.FINALIZED);
        shadow.setSource(ReleaseArtifactSource.DISCOVERED);
        artifactMapper.insert(shadow);
        mockMvc.perform(delete("/release/artifacts/" + shadow.getId())
                        .header("Authorization", "Bearer " + token))
                .andExpect(jsonPath("$.code").value(0));
        assertThat(artifactMapper.selectById(shadow.getId())).isNull();
    }

    @Test
    void fileOperator_forbidden() throws Exception {
        createUser("rel-art-file-op", "Pass1234", List.of("FILE_OPERATOR"), UserStatus.ACTIVE);
        String fileOpToken = loginAndGetToken("rel-art-file-op", "Pass1234");
        // FILE_OPERATOR 无 release:view/operate → 权限切面拒 (code 10_003)
        mockMvc.perform(MockMvcRequestBuilders.post("/release/artifacts")
                        .param("serviceId", IdWorker.getIdStr())
                        .header("Authorization", "Bearer " + fileOpToken))
                .andExpect(jsonPath("$.code").value(10_003));
        mockMvc.perform(get("/release/artifacts/page").header("Authorization", "Bearer " + fileOpToken))
                .andExpect(jsonPath("$.code").value(10_003));
    }

    // ---- 2026-11-24 增强: 域切片 / status 服务端过滤 / 详情 ----

    @Test
    void 分页_域切片与status服务端过滤() throws Exception {
        loginAsServiceOperator();
        // 域 A + 域内服务集 svcA / 域外未归属服务集 svcB
        TopoDomain domain = new TopoDomain();
        domain.setId(IdWorker.getIdStr());
        domain.setName("rel-dom-page");
        topoDomainMapper.insert(domain);
        TopoService svcA = serviceInDomain("rel-svc-dom-a", domain.getId());
        TopoService svcB = serviceInDomain("rel-svc-dom-b", null);

        String idA = upload(svcA.getId(), "1.0.0", "a".getBytes(StandardCharsets.UTF_8), "app-1.0.0.jar");
        upload(svcB.getId(), "2.0.0", "b".getBytes(StandardCharsets.UTF_8), "app-2.0.0.jar");

        // 域切片: 只出域 A 服务集的包 (NONE 反向也验)
        mockMvc.perform(get("/release/artifacts/page").param("domainId", domain.getId())
                        .header("Authorization", "Bearer " + token))
                .andExpect(jsonPath("$.data.total").value(1))
                .andExpect(jsonPath("$.data.records[0].id").value(idA))
                .andExpect(jsonPath("$.data.records[0].serviceName").value("rel-svc-dom-a"))
                .andExpect(jsonPath("$.data.records[0].domainName").value("rel-dom-page"));
        mockMvc.perform(get("/release/artifacts/page").param("domainId", "NONE")
                        .header("Authorization", "Bearer " + token))
                .andExpect(jsonPath("$.data.total").value(1))
                .andExpect(jsonPath("$.data.records[0].serviceName").value("rel-svc-dom-b"))
                .andExpect(jsonPath("$.data.records[0].domainName").doesNotExist());
        // 未归属域 id 当普通域查 → 空页
        mockMvc.perform(get("/release/artifacts/page").param("domainId", "rel-no-such-domain")
                        .header("Authorization", "Bearer " + token))
                .andExpect(jsonPath("$.data.total").value(0));

        // status 服务端过滤: FINALIZED 全命中; DRAFT 全不中 (B 侧建一个 DRAFT 验区分)
        String draftId = createPackage(svcB.getId(), null);
        mockMvc.perform(get("/release/artifacts/page").param("status", "FINALIZED")
                        .header("Authorization", "Bearer " + token))
                .andExpect(jsonPath("$.data.total").value(2));
        mockMvc.perform(get("/release/artifacts/page").param("status", "DRAFT")
                        .header("Authorization", "Bearer " + token))
                .andExpect(jsonPath("$.data.total").value(1))
                .andExpect(jsonPath("$.data.records[0].id").value(draftId))
                // 列表 VO 不带 manifest (详情端点才带)
                .andExpect(jsonPath("$.data.records[0].manifestJson").doesNotExist());

        // 升序切换: create_time 秒级 DATETIME 同秒时 id 雪花 DESC 兜底,
        // 把 DRAFT 包推到明天制造确定时间差 — 升序时它排最末
        jdbc.update("UPDATE release_artifact SET create_time = UTC_TIMESTAMP() + INTERVAL 1 DAY WHERE id = ?",
                draftId);
        mockMvc.perform(get("/release/artifacts/page")
                        .param("orderBy", "createTime").param("asc", "true")
                        .header("Authorization", "Bearer " + token))
                .andExpect(jsonPath("$.data.records[2].id").value(draftId))
                .andExpect(jsonPath("$.data.records[0].id").value(
                        org.hamcrest.Matchers.not(draftId)));
        // 默认倒序: 明天的 DRAFT 排最前
        mockMvc.perform(get("/release/artifacts/page")
                        .header("Authorization", "Bearer " + token))
                .andExpect(jsonPath("$.data.records[0].id").value(draftId));
        artifactMapper.deleteById(draftId);
    }

    @Test
    void 详情_基本信息manifest与引用计数() throws Exception {
        loginAsServiceOperator();
        String serviceId = createService("rel-svc-detail");
        TopoService svc = topoServiceMapper.selectById(serviceId);
        String artifactId = upload(serviceId, "4.0.0", "detail".getBytes(StandardCharsets.UTF_8), "app-4.0.0.jar");

        // 无引用: 双计数为 0, manifest 完整返回
        mockMvc.perform(get("/release/artifacts/" + artifactId)
                        .header("Authorization", "Bearer " + token))
                .andExpect(jsonPath("$.code").value(0))
                .andExpect(jsonPath("$.data.artifact.artifactVersion").value("4.0.0"))
                .andExpect(jsonPath("$.data.artifact.serviceName").value(svc.getName()))
                .andExpect(jsonPath("$.data.artifact.fileCount").value(1))
                .andExpect(jsonPath("$.data.artifact.manifestJson").exists())
                .andExpect(jsonPath("$.data.artifact.manifestJson").value(
                        org.hamcrest.Matchers.containsString("app-4.0.0.jar")))
                .andExpect(jsonPath("$.data.activeTaskCount").value(0))
                .andExpect(jsonPath("$.data.currentVersionCount").value(0));

        // 挂一个在途单引用 → activeTaskCount = 1
        ReleaseTask activeTask = new ReleaseTask();
        activeTask.setId(IdWorker.getIdStr());
        activeTask.setServiceId(serviceId);
        activeTask.setArtifactId(artifactId);
        activeTask.setKind(ReleaseTaskKind.DEPLOY);
        activeTask.setScopeType(ReleaseScopeType.ALL);
        activeTask.setStatus(ReleaseTaskStatus.DISTRIBUTED);
        activeTask.setRollingIntervalSeconds(0);
        taskMapper.insert(activeTask);
        mockMvc.perform(get("/release/artifacts/" + artifactId)
                        .header("Authorization", "Bearer " + token))
                .andExpect(jsonPath("$.data.activeTaskCount").value(1));

        // 挂一条 SUCCESS 账本行 → currentVersionCount = 1 (现行版本)
        ReleaseItem ledger = new ReleaseItem();
        ledger.setId(IdWorker.getIdStr());
        ledger.setReleaseId(IdWorker.getIdStr());
        ledger.setBatchId(IdWorker.getIdStr());
        ledger.setRowNum(1);
        ledger.setProcessId(IdWorker.getIdStr());
        ledger.setHostId(IdWorker.getIdStr());
        ledger.setAccountId(IdWorker.getIdStr());
        ledger.setIp("10.9.8.7");
        ledger.setUsername("appuser");
        ledger.setDeployPath("/app/detail");
        ledger.setServiceId(serviceId);
        ledger.setPlacementJson("{\"files\":[]}");
        ledger.setToArtifactId(artifactId);
        ledger.setToVersion("4.0.0");
        ledger.setStatus(ReleaseItemStatus.SUCCESS);
        itemMapper.insert(ledger);
        mockMvc.perform(get("/release/artifacts/" + artifactId)
                        .header("Authorization", "Bearer " + token))
                .andExpect(jsonPath("$.data.activeTaskCount").value(1))
                .andExpect(jsonPath("$.data.currentVersionCount").value(1));

        // 不存在 → 30_160
        mockMvc.perform(get("/release/artifacts/" + IdWorker.getIdStr())
                        .header("Authorization", "Bearer " + token))
                .andExpect(jsonPath("$.code").value(30_160));
        taskMapper.deleteById(activeTask.getId());
    }

    /** 建服务集实体 (domainId null = 未归属), 直插 mapper 绕过 HTTP 建域流程 */
    private TopoService serviceInDomain(String name, String domainId) {
        TopoService svc = new TopoService();
        svc.setId(IdWorker.getIdStr());
        svc.setName(name);
        svc.setCategory(io.github.alablan.stoneplus.topology.entity.TopoServiceCategory.APP);
        svc.setDomainId(domainId);
        topoServiceMapper.insert(svc);
        return svc;
    }
}
