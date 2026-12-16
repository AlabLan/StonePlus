package io.github.alablan.stoneplus.it.release;

import io.github.alablan.stoneplus.file.transport.RemoteFileTransport;
import io.github.alablan.stoneplus.file.transport.RemoteFileTransportFactory;
import io.github.alablan.stoneplus.host.entity.AccountType;
import io.github.alablan.stoneplus.process.entity.ProcessBusinessState;
import io.github.alablan.stoneplus.process.entity.ProcessEntryMode;
import io.github.alablan.stoneplus.process.entity.ProcessManaged;
import io.github.alablan.stoneplus.process.mapper.ProcessManagedMapper;
import io.github.alablan.stoneplus.release.entity.ReleaseArtifact;
import io.github.alablan.stoneplus.release.enums.ReleaseArtifactSource;
import io.github.alablan.stoneplus.release.mapper.ReleaseArtifactMapper;
import io.github.alablan.stoneplus.release.mapper.ReleaseItemMapper;
import io.github.alablan.stoneplus.support.IntegrationTestBase;
import io.github.alablan.stoneplus.topology.entity.TopoInstanceStatus;
import io.github.alablan.stoneplus.topology.service.ITopologyService;
import io.github.alablan.stoneplus.user.entity.UserStatus;
import com.baomidou.mybatisplus.core.toolkit.IdWorker;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.apache.sshd.sftp.client.SftpClient;
import org.apache.sshd.sftp.common.SftpConstants;
import org.apache.sshd.sftp.common.SftpException;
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

import java.nio.file.attribute.FileTime;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * 落位试算端点 IT (SPEC_RELEASE_ROLLBACK §11: 构造 mock 探测结果 → 多命中/单命中/
 * 未解析分组正确; 全链 HTTP → 范围解析 → transport 探测 (mock, 禁连真机) → 纯核心解析).
 * <p>
 * seam: {@link RemoteFileTransportFactory} 被 @TestConfiguration mock 替换 —
 * {@code RemoteFileTransport} (final) 用 Mockito inline 桩 readDir/stat 结果,
 * 覆盖单命中/多命中/零命中 find 兜底未解析三实例 + 共存/execStart 告警.
 *
 * @author Yanglf
 */
@TestPropertySource(properties = {
        "stone-plus.release.store-path=target/test-release-artifacts",
        "stone-plus.auth.filter-enabled=true", "stone-plus.auth.rbac-enabled=true"})
class ReleasePreviewResolveIT extends IntegrationTestBase {

    @TestConfiguration
    static class MockTransportConfig {
        @Bean
        @Primary
        RemoteFileTransportFactory mockTransportFactory() {
            return mock(RemoteFileTransportFactory.class);
        }
    }

    @Autowired private RemoteFileTransportFactory transportFactory;
    @Autowired private ReleaseArtifactMapper artifactMapper;
    @Autowired private ReleaseItemMapper itemMapper;
    @Autowired private ProcessManagedMapper processManagedMapper;
    @Autowired private ITopologyService topologyService;
    @Autowired private ObjectMapper mapper;

    private String token;
    private RemoteFileTransport transport;
    private final Map<String, List<SftpClient.DirEntry>> dirs = new HashMap<>();

    // ---- 造数与 transport 桩 ----

    private static SftpClient.DirEntry file(String name, long size, long mtimeSeconds) {
        SftpClient.Attributes attrs = new SftpClient.Attributes();
        // MINA isRegularFile() 判据是 Unix 权限位 (perm & 0170000 == 0100000), 不是 type 字段
        attrs.perms(0100000 | 0644);
        attrs.size(size);
        attrs.modifyTime(FileTime.from(Instant.ofEpochSecond(mtimeSeconds)));
        return new SftpClient.DirEntry(name, name, attrs);
    }

    private void stubDir(String path, SftpClient.DirEntry... entries) throws Exception {
        dirs.put(path, List.of(entries));
        // doReturn 风格: 不真调旧桩 (setUp 已把 stat 默认桩成抛 NO_SUCH_FILE);
        // throws Exception 仅为编译器满足 stat/readDir 的受检异常声明
        Mockito.doReturn(new SftpClient.Attributes()).when(transport).stat(path);
        Mockito.doReturn(List.of(entries)).when(transport).readDir(path);
    }

    private String loginAsServiceOperator() throws Exception {
        createUser("rel-prev-op", "Pass1234", List.of("SERVICE_OPERATOR"), UserStatus.ACTIVE);
        token = loginAndGetToken("rel-prev-op", "Pass1234");
        return token;
    }

    /** 建主机/账号/进程 + 绑定服务集, 返回 processId */
    private String createInstance(String ip, String username, String deployPath, String execStart) {
        var host = createHost(ip);
        var account = createAccount(ip, username, AccountType.NORMAL);
        ProcessManaged p = new ProcessManaged();
        p.setHostId(host.getId());
        p.setAccountId(account.getId());
        p.setName("order-app-" + ip.replace('.', '-'));
        p.setEntryMode(ProcessEntryMode.RUNNING);
        p.setDeployPath(deployPath);
        p.setBusinessState(ProcessBusinessState.ACTIVE);
        p.setExecStart(execStart);
        processManagedMapper.insert(p);
        return p.getId();
    }

    private String createServiceWithInstance(String processId) {
        String serviceId = topologyService.createService(
                new io.github.alablan.stoneplus.topology.dto.TopoServiceCreateRequest(
                        "rel-prev-svc-" + IdWorker.getIdStr(),
                        io.github.alablan.stoneplus.topology.entity.TopoServiceCategory.APP, null, null)).id();
        topologyService.bind(new io.github.alablan.stoneplus.topology.dto.TopoBindRequest(
                List.of(processId), serviceId, null));
        return serviceId;
    }

    private String createServiceOnly() {
        return topologyService.createService(
                new io.github.alablan.stoneplus.topology.dto.TopoServiceCreateRequest(
                        "rel-prev-svc-" + IdWorker.getIdStr(),
                        io.github.alablan.stoneplus.topology.entity.TopoServiceCategory.APP, null, null)).id();
    }

    private String previewBody(String serviceId, String artifactId, String targetDir,
                               List<String> patterns) throws Exception {
        Map<String, Object> draft = new HashMap<>();
        draft.put("targetDir", targetDir);   // D2 单值化
        // v2 逐文件: patterns 显式下发到包内每个文件 (v1 契约保持)
        ReleaseArtifact art = artifactMapper.selectById(artifactId);
        List<Map<String, Object>> files = new ArrayList<>();
        if (art.getManifestJson() != null) {
            for (var f : mapper.readTree(art.getManifestJson()).at("/files")) {
                Map<String, Object> fp = new HashMap<>();
                fp.put("artifactFile", f.get("fileName").asText());
                if (patterns != null) {
                    fp.put("patterns", patterns);
                }
                files.add(fp);
            }
        }
        draft.put("files", files);
        Map<String, Object> req = new HashMap<>();
        req.put("serviceId", serviceId);
        req.put("scope", Map.of("type", "ALL"));
        req.put("placementDraft", draft);
        req.put("artifactId", artifactId);
        String body = mockMvc.perform(MockMvcRequestBuilders.post("/release/preview/resolve")
                        .header("Authorization", "Bearer " + token)
                        .contentType("application/json")
                        .content(mapper.writeValueAsString(req)))
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString();
        return body;
    }

    @BeforeEach
    void setUpStubs() throws Exception {
        loginAsServiceOperator();
        dirs.clear();
        transport = mock(RemoteFileTransport.class);
        when(transportFactory.open(any())).thenReturn(transport);
        // 未 stub 的目录一律 "不存在"
        when(transport.stat(anyString())).thenThrow(
                new SftpException(SftpConstants.SSH_FX_NO_SUCH_FILE, "no such file"));
    }

    @AfterEach
    void tearDown() {
        Mockito.reset(transportFactory);
    }

    // ---- 用例 ----

    @Test
    void preview_chain_singleHit_multiHit_unresolved_grouping() throws Exception {
        String p1 = createInstance("10.9.1.1", "appuser", "/app/order", "java -jar /app/order/lib/app.jar");
        String p2 = createInstance("10.9.1.2", "appuser", "/app/order2", null);
        String p3 = createInstance("10.9.1.3", "appuser", "/app/order3", null);
        String serviceId = createServiceOnly();
        topologyService.bind(new io.github.alablan.stoneplus.topology.dto.TopoBindRequest(
                List.of(p1, p2, p3), serviceId, null));

        // 制品 (经 HTTP 上传全链: 建包 → 追加 → finalize)
        byte[] content = "preview-artifact".getBytes(java.nio.charset.StandardCharsets.UTF_8);
        String artifactId = uploadReal(serviceId, "2.0.0");

        // 远端实况桩:
        //  p1 (/app/order): lib/ 单命中 app-1.9.0.jar; execStart 引用 app.jar ≠ 命中 → execStartWarn
        //  p2 (/app/order2): lib/ 双命中 (版本号命名布局) → multiHit 待确认
        //  p3 (/app/order3): lib/ 空 → 回退 app/lib 也空 → find 兜底无结果 → 未解析
        stubDir("/app/order/lib", file("app-1.9.0.jar", 100, 1700000000),
                file("log4j-core-jdk8-2.17.1.jar", 90, 1700000001));
        stubDir("/app/order2/lib", file("app-1.9.0.jar", 100, 1700000000),
                file("app-1.8.0.jar", 95, 1699999999));
        stubDir("/app/order3/lib");
        stubDir("/app/order3/app/lib");
        when(transport.exec(anyString(), any())).thenReturn(
                new RemoteFileTransport.ExecResult(0, "", "", false));   // find 无输出

        String body = previewBody(serviceId, artifactId, "lib", List.of("app-*.jar"));

        var root = mapper.readTree(body).at("/data");
        // groups (v2 P5): resolved=3 (p3 零命中=新增文件也算已解析)
        // multiHit=[p2]; v2 无「未解析」路径 (单目录零命中=新增)
        assertThat(root.at("/groups/resolvedCount").asLong()).isEqualTo(3);
        assertThat(root.at("/groups/multiHit/0").asText()).isEqualTo(p2);
        assertThat(root.at("/groups/unresolved").isArray()).isTrue();
        assertThat(root.at("/groups/unresolved").size()).isZero();

        // items 逐实例断言 (v2 逐文件: files[0] = app-2.0.jar)
        for (var item : root.at("/items")) {
            String pid = item.at("/processId").asText();
            var resolved = item.at("/resolved");
            var file0 = resolved.at("/files/0");
            if (pid.equals(p1)) {
                assertThat(resolved.at("/allResolved").asBoolean()).isTrue();
                assertThat(file0.at("/targetDir").asText()).isEqualTo("/app/order/lib");
                assertThat(file0.at("/targetDirSource").asText()).isEqualTo("EXPLICIT");
                assertThat(file0.at("/multiHit").asBoolean()).isFalse();
                assertThat(file0.at("/hitFiles/0/name").asText()).isEqualTo("app-1.9.0.jar");
            } else if (pid.equals(p2)) {
                assertThat(resolved.at("/allResolved").asBoolean()).isTrue();
                assertThat(file0.at("/multiHit").asBoolean()).isTrue();
                assertThat(file0.at("/hitFiles").size()).isEqualTo(2);
                assertThat(file0.at("/fromVersionCheck").asText()).isEqualTo("NO_BASELINE");
            } else if (pid.equals(p3)) {
                // v2 P5: 候选零命中 → 新增文件落位 (回滚时删除), 已解析
                assertThat(resolved.at("/allResolved").asBoolean()).isTrue();
                assertThat(file0.at("/hitFiles").size()).isEqualTo(0);
            }
        }
    }

    @Test
    void preview_shadowArtifact_rejected30_170_and_restoreManifest_rejected30_164() throws Exception {
        String p1 = createInstance("10.9.2.1", "appuser", "/app/solo", null);
        String serviceId = createServiceWithInstance(p1);

        // 影子制品 (MANUAL) → 30_170
        ReleaseArtifact shadow = new ReleaseArtifact();
        shadow.setId(IdWorker.getIdStr());
        shadow.setServiceId(serviceId);
        shadow.setArtifactVersion("0.1.0");
        shadow.setFileCount(0);
        shadow.setStatus(io.github.alablan.stoneplus.release.enums.ReleaseArtifactStatus.FINALIZED);
        shadow.setSource(ReleaseArtifactSource.MANUAL);
        artifactMapper.insert(shadow);
        mockMvc.perform(MockMvcRequestBuilders.post("/release/preview/resolve")
                        .header("Authorization", "Bearer " + token).contentType("application/json")
                        .content(mapper.writeValueAsString(Map.of(
                                "serviceId", serviceId,
                                "scope", Map.of("type", "ALL"),
                                "placementDraft", Map.of("targetDir", "lib"),
                                "artifactId", shadow.getId()))))
                .andExpect(jsonPath("$.code").value(30_170));

        // v2: 无 RESTORE_MANIFEST 语义 (回滚单不经 preview) —
        // 改验 DRAFT 包 → 30_171 (I10 包引用门)
        ReleaseArtifact draft = new ReleaseArtifact();
        draft.setId(IdWorker.getIdStr());
        draft.setServiceId(serviceId);
        draft.setArtifactVersion("0.2.0-draft");
        draft.setFileCount(0);
        draft.setStatus(io.github.alablan.stoneplus.release.enums.ReleaseArtifactStatus.DRAFT);
        draft.setSource(ReleaseArtifactSource.UPLOADED);
        artifactMapper.insert(draft);
        mockMvc.perform(MockMvcRequestBuilders.post("/release/preview/resolve")
                        .header("Authorization", "Bearer " + token).contentType("application/json")
                        .content(mapper.writeValueAsString(Map.of(
                                "serviceId", serviceId,
                                "scope", Map.of("type", "ALL"),
                                "placementDraft", Map.of("targetDir", "lib"),
                                "artifactId", draft.getId()))))
                .andExpect(jsonPath("$.code").value(30_174));

        // 不存在的制品 → 30_160
        mockMvc.perform(MockMvcRequestBuilders.post("/release/preview/resolve")
                        .header("Authorization", "Bearer " + token).contentType("application/json")
                        .content(mapper.writeValueAsString(Map.of(
                                "serviceId", serviceId,
                                "scope", Map.of("type", "ALL"),
                                "placementDraft", Map.of("targetDir", "lib"),
                                "artifactId", IdWorker.getIdStr()))))
                .andExpect(jsonPath("$.code").value(30_160));

        // CUSTOM 越界 (不属该服务集的 processId) → 30_166
        String stranger = createInstance("10.9.2.9", "appuser", "/app/stranger", null);
        String realArtifact = uploadReal(serviceId, "1.5.0");
        mockMvc.perform(MockMvcRequestBuilders.post("/release/preview/resolve")
                        .header("Authorization", "Bearer " + token).contentType("application/json")
                        .content(mapper.writeValueAsString(Map.of(
                                "serviceId", serviceId,
                                "scope", Map.of("type", "CUSTOM", "processIds", List.of(stranger)),
                                "placementDraft", Map.of("targetDir", "lib"),
                                "artifactId", realArtifact))))
                .andExpect(jsonPath("$.code").value(30_166));
    }

    @Test
    void listDirs_一次探测缓存_逐实例逐目录只读元数据() throws Exception {
        String p1 = createInstance("10.9.9.1", "appuser", "/app/ldir", null);
        String p2 = createInstance("10.9.9.2", "appuser", "/app/ldir2", null);
        String serviceId = createServiceOnly();
        topologyService.bind(new io.github.alablan.stoneplus.topology.dto.TopoBindRequest(
                List.of(p1, p2), serviceId, null));
        // p1/lib 可读且有两个普通文件; p2/lib 不存在 (setUp 默认 stat 抛 NO_SUCH_FILE)
        stubDir("/app/ldir/lib", file("app-1.9.0.jar", 100, 1700000000),
                file("app-1.8.0.jar", 90, 1699999999));

        Map<String, Object> req = new HashMap<>();
        req.put("serviceId", serviceId);
        req.put("scope", Map.of("type", "ALL"));
        req.put("targetDirs", List.of("lib", "."));
        String body = mockMvc.perform(MockMvcRequestBuilders.post("/release/preview/list-dirs")
                        .header("Authorization", "Bearer " + token)
                        .contentType("application/json")
                        .content(mapper.writeValueAsString(req)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(0))
                .andReturn().getResponse().getContentAsString();
        var root = mapper.readTree(body).at("/data");
        assertThat(root.at("/items").size()).isEqualTo(2);
        assertThat(root.at("/probedAt").asText()).isNotBlank();

        for (var item : root.at("/items")) {
            var dirs = item.at("/dirs");
            assertThat(dirs.size()).isEqualTo(2);
            var lib = dirs.get(0);
            assertThat(lib.at("/targetDir").asText()).isEqualTo("lib");
            String deployPath = item.at("/deployPath").asText();
            assertThat(lib.at("/absPath").asText()).isEqualTo(deployPath + "/lib");
            var rootDir = dirs.get(1);
            assertThat(rootDir.at("/targetDir").asText()).isEqualTo(".");
            assertThat(rootDir.at("/absPath").asText()).isEqualTo(deployPath);
            if (item.at("/processId").asText().equals(p1)) {
                assertThat(lib.at("/exists").asBoolean()).isTrue();
                assertThat(lib.at("/readable").asBoolean()).isTrue();
                assertThat(lib.at("/entries").size()).isEqualTo(2);
                assertThat(lib.at("/entries/0/name").asText()).isEqualTo("app-1.9.0.jar");
                assertThat(lib.at("/entries/0/mtimeMillis").asLong()).isEqualTo(1700000000000L);
            } else {
                assertThat(lib.at("/exists").asBoolean()).isFalse();
                assertThat(lib.at("/readable").asBoolean()).isFalse();
                assertThat(lib.at("/entries").size()).isZero();
            }
        }
    }

    @Test
    void listDirs_非法目录与范围越界_前置拒绝() throws Exception {
        String p1 = createInstance("10.9.9.9", "appuser", "/app/ldir3", null);
        String serviceId = createServiceWithInstance(p1);

        // 目录合法性复用 PlacementSpecValidator (与 preview/创建冻结同一道门)
        mockMvc.perform(MockMvcRequestBuilders.post("/release/preview/list-dirs")
                        .header("Authorization", "Bearer " + token).contentType("application/json")
                        .content(mapper.writeValueAsString(Map.of(
                                "serviceId", serviceId,
                                "scope", Map.of("type", "ALL"),
                                "targetDirs", List.of("../etc")))))
                .andExpect(jsonPath("$.code").value(10_001));

        // 空目录表 → 30_001? 用 VALIDATION_ERROR (10_001) 统一前置拦
        mockMvc.perform(MockMvcRequestBuilders.post("/release/preview/list-dirs")
                        .header("Authorization", "Bearer " + token).contentType("application/json")
                        .content(mapper.writeValueAsString(Map.of(
                                "serviceId", serviceId,
                                "scope", Map.of("type", "ALL"),
                                "targetDirs", List.of()))))
                .andExpect(jsonPath("$.code").value(10_001));

        // CUSTOM 越界 → 30_166
        String stranger = createInstance("10.9.9.8", "appuser", "/app/stranger2", null);
        mockMvc.perform(MockMvcRequestBuilders.post("/release/preview/list-dirs")
                        .header("Authorization", "Bearer " + token).contentType("application/json")
                        .content(mapper.writeValueAsString(Map.of(
                                "serviceId", serviceId,
                                "scope", Map.of("type", "CUSTOM", "processIds", List.of(stranger)),
                                "targetDirs", List.of("lib")))))
                .andExpect(jsonPath("$.code").value(30_166));
    }

    private String uploadReal(String serviceId, String version) throws Exception {
        String created = mockMvc.perform(MockMvcRequestBuilders.post("/release/artifacts")
                        .param("serviceId", serviceId).param("version", version)
                        .header("Authorization", "Bearer " + token))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
        String pid = mapper.readTree(created).at("/data/id").asText();
        mockMvc.perform(MockMvcRequestBuilders.multipart("/release/artifacts/" + pid + "/files")
                        .file(new org.springframework.mock.web.MockMultipartFile(
                                "file", "app-" + version + ".jar", "application/octet-stream",
                                ("real-" + version).getBytes(java.nio.charset.StandardCharsets.UTF_8)))
                        .header("Authorization", "Bearer " + token))
                .andExpect(status().isOk());
        mockMvc.perform(MockMvcRequestBuilders.post("/release/artifacts/" + pid + "/finalize")
                        .header("Authorization", "Bearer " + token))
                .andExpect(status().isOk());
        return pid;
    }

    @Test
    void preview_disabledAndForeignInstances_excluded_allDisabled_scopeEmpty30_165() throws Exception {
        String p1 = createInstance("10.9.3.1", "appuser", "/app/only", null);
        String serviceId = createServiceWithInstance(p1);
        String artifactId = uploadReal(serviceId, "1.0.0");

        // DISABLED 实例被排除 → 范围空 → 30_165
        var page = topologyService.pageInstances(
                io.github.alablan.stoneplus.common.base.PageQuery.of(1, 10), null, serviceId, null,
                TopoInstanceStatus.ENABLED, null, true, null, null, null, null);
        String instanceId = page.records().get(0).id();
        topologyService.updateInstance(instanceId, new io.github.alablan.stoneplus.topology.dto.TopoInstanceUpdateRequest(
                null, TopoInstanceStatus.DISABLED, null));

        mockMvc.perform(MockMvcRequestBuilders.post("/release/preview/resolve")
                        .header("Authorization", "Bearer " + token).contentType("application/json")
                        .content(mapper.writeValueAsString(Map.of(
                                "serviceId", serviceId,
                                "scope", Map.of("type", "ALL"),
                                "placementDraft", Map.of("targetDir", "lib"),
                                "artifactId", artifactId))))
                .andExpect(jsonPath("$.code").value(30_165));
    }
}
