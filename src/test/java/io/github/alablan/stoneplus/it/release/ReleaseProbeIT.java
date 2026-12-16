package io.github.alablan.stoneplus.it.release;

import io.github.alablan.stoneplus.file.transport.RemoteFileTransport;
import io.github.alablan.stoneplus.file.transport.RemoteFileTransportFactory;
import io.github.alablan.stoneplus.host.entity.AccountType;
import io.github.alablan.stoneplus.process.entity.ProcessBusinessState;
import io.github.alablan.stoneplus.process.entity.ProcessEntryMode;
import io.github.alablan.stoneplus.process.entity.ProcessManaged;
import io.github.alablan.stoneplus.process.mapper.ProcessManagedMapper;
import io.github.alablan.stoneplus.release.enums.ReleaseArtifactSource;
import io.github.alablan.stoneplus.release.enums.ReleaseArtifactStatus;
import io.github.alablan.stoneplus.release.entity.ReleaseArtifact;
import io.github.alablan.stoneplus.release.mapper.ReleaseArtifactMapper;
import io.github.alablan.stoneplus.support.IntegrationTestBase;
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
import java.util.concurrent.atomic.AtomicInteger;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * 统一探测端点 IT (DESIGN_RELEASE_PLACEMENT_UX §3.4/§5, D11 三合一) —
 * 一次调用返回 dir/resolved/findHits 三块; find 按 derivePlacements 补缺省后的
 * patterns 并集过滤 (patterns 空表按精确名仍能侦察到); 落位目录内命中走 cache
 * 零 statFile; 50 条截断; 一致性冲突落该实例 unresolved 不整体 400; FIND_ONLY.
 * transport 全 mock (禁连真机红线).
 *
 * @author Yanglf
 */
@TestPropertySource(properties = {
        "stone-plus.release.store-path=target/test-release-artifacts",
        "stone-plus.auth.filter-enabled=true", "stone-plus.auth.rbac-enabled=true"})
class ReleaseProbeIT extends IntegrationTestBase {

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
    @Autowired private ProcessManagedMapper processManagedMapper;
    @Autowired private ITopologyService topologyService;
    @Autowired private ObjectMapper mapper;

    private String token;
    private RemoteFileTransport transport;
    /** statFile 语义的可观测计数: 落位目录外文件的 stat 次数 (cache 命中应为 0) */
    private final AtomicInteger outsideStatCount = new AtomicInteger();

    private static SftpClient.DirEntry file(String name, long size, long mtimeSeconds) {
        SftpClient.Attributes attrs = new SftpClient.Attributes();
        attrs.perms(0100000 | 0644);
        attrs.size(size);
        attrs.modifyTime(FileTime.from(Instant.ofEpochSecond(mtimeSeconds)));
        return new SftpClient.DirEntry(name, name, attrs);
    }

    private void stubDir(String path, SftpClient.DirEntry... entries) throws Exception {
        Mockito.doReturn(new SftpClient.Attributes()).when(transport).stat(path);
        Mockito.doReturn(List.of(entries)).when(transport).readDir(path);
    }

    /** 目录外文件的 stat 桩 (statFile 语义) + 调用计数 */
    private void stubOutsideFile(String path) throws Exception {
        AtomicInteger ignored = new AtomicInteger();
        Mockito.doAnswer(inv -> {
            outsideStatCount.incrementAndGet();
            ignored.incrementAndGet();
            SftpClient.Attributes attrs = new SftpClient.Attributes();
            attrs.perms(0100000 | 0644);
            attrs.size(80L);
            attrs.modifyTime(FileTime.from(Instant.ofEpochSecond(1700000000L)));
            return attrs;
        }).when(transport).stat(path);
    }

    private String loginAsServiceOperator() throws Exception {
        createUser("rel-probe-op", "Pass1234", List.of("SERVICE_OPERATOR"), UserStatus.ACTIVE);
        token = loginAndGetToken("rel-probe-op", "Pass1234");
        return token;
    }

    private String createInstance(String ip, String deployPath) {
        var host = createHost(ip);
        var account = createAccount(ip, "appuser", AccountType.NORMAL);
        ProcessManaged p = new ProcessManaged();
        p.setHostId(host.getId());
        p.setAccountId(account.getId());
        p.setName("probe-app-" + ip.replace('.', '-'));
        p.setEntryMode(ProcessEntryMode.RUNNING);
        p.setDeployPath(deployPath);
        p.setBusinessState(ProcessBusinessState.ACTIVE);
        processManagedMapper.insert(p);
        return p.getId();
    }

    private String createServiceBound(List<String> processIds) {
        String serviceId = topologyService.createService(
                new io.github.alablan.stoneplus.topology.dto.TopoServiceCreateRequest(
                        "rel-probe-svc-" + IdWorker.getIdStr(),
                        io.github.alablan.stoneplus.topology.entity.TopoServiceCategory.APP, null, null)).id();
        topologyService.bind(new io.github.alablan.stoneplus.topology.dto.TopoBindRequest(
                processIds, serviceId, null));
        return serviceId;
    }

    private String uploadArtifact(String serviceId, String version) throws Exception {
        String body = mockMvc.perform(MockMvcRequestBuilders.post("/release/artifacts")
                        .param("serviceId", serviceId).param("version", version)
                        .header("Authorization", "Bearer " + token))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
        String pid = mapper.readTree(body).at("/data/id").asText();
        mockMvc.perform(MockMvcRequestBuilders.multipart("/release/artifacts/" + pid + "/files")
                        .file(new org.springframework.mock.web.MockMultipartFile(
                                "file", "app-" + version + ".jar", "application/octet-stream",
                                ("probe-" + version).getBytes(java.nio.charset.StandardCharsets.UTF_8)))
                        .header("Authorization", "Bearer " + token))
                .andExpect(status().isOk());
        mockMvc.perform(MockMvcRequestBuilders.post("/release/artifacts/" + pid + "/finalize")
                        .header("Authorization", "Bearer " + token))
                .andExpect(status().isOk());
        return pid;
    }

    /** probe 请求体 (patterns 可空 = 缺省精确名; confirms 可空; mode 可空 = FULL) */
    private Map<String, Object> probeRequest(String serviceId, String artifactId,
                                             String scopeType, List<String> processIds,
                                             List<Map<String, Object>> files,
                                             List<Map<String, Object>> confirms,
                                             String mode) {
        Map<String, Object> req = new HashMap<>();
        req.put("serviceId", serviceId);
        Map<String, Object> scope = new HashMap<>();
        scope.put("type", scopeType);
        if (processIds != null) {
            scope.put("processIds", processIds);
        }
        req.put("scope", scope);
        req.put("artifactId", artifactId);
        Map<String, Object> draft = new HashMap<>();
        draft.put("targetDir", "lib");
        draft.put("files", files == null ? List.of() : files);
        req.put("placementDraft", draft);
        if (confirms != null) {
            req.put("confirms", confirms);
        }
        if (mode != null) {
            req.put("mode", mode);
        }
        return req;
    }

    private String postProbe(Map<String, Object> req) throws Exception {
        return mockMvc.perform(MockMvcRequestBuilders.post("/release/preview/probe")
                        .header("Authorization", "Bearer " + token)
                        .contentType("application/json")
                        .content(mapper.writeValueAsString(req)))
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString();
    }

    @BeforeEach
    void setUpStubs() throws Exception {
        loginAsServiceOperator();
        outsideStatCount.set(0);
        transport = mock(RemoteFileTransport.class);
        when(transportFactory.open(any())).thenReturn(transport);
        // 未 stub 的目录一律 "不存在"
        when(transport.stat(anyString())).thenThrow(
                new SftpException(SftpConstants.SSH_FX_NO_SUCH_FILE, "no such file"));
        when(transport.exec(anyString(), any())).thenReturn(
                new RemoteFileTransport.ExecResult(0, "", "", false));   // find 默认无输出
    }

    @AfterEach
    void tearDown() {
        Mockito.reset(transportFactory);
    }

    // ---- 用例 1: 三块一次返回 + cache 零 statFile + 并集过滤 ----

    @Test
    void probe_三块一次返回_目录内命中零statFile_并集过滤与relDir() throws Exception {
        String pid = createInstance("10.9.6.1", "/app/pr1");
        String serviceId = createServiceBound(List.of(pid));
        String artifactId = uploadArtifact(serviceId, "2.0.0");

        // 落位目录 lib: 旧版本 1 个 (命中) + 同族备份文件 (pattern 不匹配 → 不进侦察)
        stubDir("/app/pr1/lib", file("app-1.9.0.jar", 100, 1700000000),
                file("app-0901.jar.bak20251001", 90, 1699999999));
        // 其它目录: 同族旧版本 1 个 (侦察命中 → statFile 补元数据, 计数 +1)
        stubOutsideFile("/app/pr1/x/app-1.8.0.jar");
        when(transport.exec(anyString(), any())).thenReturn(
                new RemoteFileTransport.ExecResult(0, String.join("\n",
                        "/app/pr1/lib/app-1.9.0.jar",
                        "/app/pr1/lib/app-0901.jar.bak20251001",
                        "/app/pr1/x/app-1.8.0.jar",
                        "/app/pr1/lib/unrelated.txt") + "\n", "", false));

        List<Map<String, Object>> files = new ArrayList<>();
        files.add(Map.of("artifactFile", "app-2.0.0.jar", "patterns", List.of("app-*.jar")));
        String body = postProbe(probeRequest(serviceId, artifactId, "ALL", null, files, null, null));
        assertThat(mapper.readTree(body).at("/code").asInt()).as(body).isZero();

        var root = mapper.readTree(body).at("/data");
        assertThat(root.at("/probedAt").asText()).isNotBlank();
        assertThat(root.at("/groups/resolvedCount").asLong()).isEqualTo(1);

        var item = root.at("/items/0");
        assertThat(item.at("/processId").asText()).isEqualTo(pid);
        // ① 目录清单
        assertThat(item.at("/dir/targetDir").asText()).isEqualTo("lib");
        assertThat(item.at("/dir/absPath").asText()).isEqualTo("/app/pr1/lib");
        assertThat(item.at("/dir/exists").asBoolean()).isTrue();
        assertThat(item.at("/dir/entries").size()).isEqualTo(2);
        // ② 解析
        assertThat(item.at("/resolved/allResolved").asBoolean()).isTrue();
        assertThat(item.at("/resolved/files/0/hitFiles/0/name").asText()).isEqualTo("app-1.9.0.jar");
        // ③ 侦察: pattern 过滤 (备份文件/unrelated 不进), absPath 排序, relDir 正确
        assertThat(item.at("/findHits").size()).isEqualTo(2);
        assertThat(item.at("/findHits/0/absPath").asText()).isEqualTo("/app/pr1/lib/app-1.9.0.jar");
        assertThat(item.at("/findHits/0/relDir").asText()).isEqualTo("lib");
        assertThat(item.at("/findHits/0/size").asLong()).isEqualTo(100L);
        assertThat(item.at("/findHits/1/absPath").asText()).isEqualTo("/app/pr1/x/app-1.8.0.jar");
        assertThat(item.at("/findHits/1/relDir").asText()).isEqualTo("x");
        assertThat(item.at("/findTruncated").asBoolean()).isFalse();
        // cache 命中: 目录内 1 条命中零 statFile, 仅其它目录命中付 1 次 stat
        assertThat(outsideStatCount.get()).isEqualTo(1);
    }

    // ---- 用例 2: patterns 缺省 (空表) 按 derivePlacements 精确名仍能侦察到 ----

    @Test
    void probe_patterns缺省_按精确名侦察_同名旧版可发现() throws Exception {
        String pid = createInstance("10.9.6.2", "/app/pr2");
        String serviceId = createServiceBound(List.of(pid));
        String artifactId = uploadArtifact(serviceId, "2.0.0");

        // 同名覆盖场景: 旧版与新包同名 (精确名匹配), 用户没改 pattern (files 空 = 缺省)
        stubDir("/app/pr2/lib", file("app-2.0.0.jar", 100, 1700000000));
        when(transport.exec(anyString(), any())).thenReturn(
                new RemoteFileTransport.ExecResult(0, "/app/pr2/lib/app-2.0.0.jar\n", "", false));

        String body = postProbe(probeRequest(serviceId, artifactId, "ALL", null, List.of(), null, null));
        var item = mapper.readTree(body).at("/data/items/0");
        // 缺省精确名侦察到同名旧版 (照字面"取草稿并集"是一条也匹配不到的 — 契约锁死)
        assertThat(item.at("/findHits").size()).isEqualTo(1);
        assertThat(item.at("/findHits/0/name").asText()).isEqualTo("app-2.0.0.jar");
        // 解析: 精确命中同名旧版 1 个
        assertThat(item.at("/resolved/files/0/hitFiles").size()).isEqualTo(1);
    }

    // ---- 用例 3: 一致性冲突 → 该实例 unresolved, 不整体 400 ----

    @Test
    void probe_一致性冲突_该实例标红_不整体400() throws Exception {
        String p1 = createInstance("10.9.6.3", "/app/pr3");
        String p2 = createInstance("10.9.6.4", "/app/pr4");
        String serviceId = createServiceBound(List.of(p1, p2));
        String artifactId = uploadArtifact(serviceId, "2.0.0");

        stubDir("/app/pr3/lib", file("app-1.9.0.jar", 100, 1700000000));
        stubDir("/app/pr4/lib", file("app-1.9.0.jar", 100, 1700000000));

        // p1 的 confirm 混合覆盖/null (跟随全局) → 同机文件落两目录, 冲突
        List<Map<String, Object>> files = new ArrayList<>();
        files.add(Map.of("artifactFile", "app-2.0.0.jar", "patterns", List.of("app-*.jar")));
        List<Map<String, Object>> confirms = new ArrayList<>();
        confirms.add(Map.of(
                "processId", p1,
                "files", List.of(
                        Map.of("fileName", "app-2.0.0.jar", "targetDir", "lib2"),
                        Map.of("fileName", "app-2.0.0.jar", "targetDir", "lib")),
                "multiHitConfirmed", false));
        String body = postProbe(probeRequest(serviceId, artifactId, "ALL", null, files, confirms, null));
        assertThat(mapper.readTree(body).at("/code").asInt()).as(body).isZero();

        var root = mapper.readTree(body).at("/data");
        // 冲突实例: dir 标不存在 + resolved 整行未解析点名
        for (var item : root.at("/items")) {
            if (item.at("/processId").asText().equals(p1)) {
                assertThat(item.at("/dir/exists").asBoolean()).isFalse();
                assertThat(item.at("/resolved/allResolved").asBoolean()).isFalse();
                assertThat(item.at("/resolved/files/0/unresolvedReason").asText()).contains("多个值");
            } else {
                // p2 无冲突 → 正常探测
                assertThat(item.at("/dir/exists").asBoolean()).isTrue();
                assertThat(item.at("/resolved/allResolved").asBoolean()).isTrue();
            }
        }
        assertThat(root.at("/groups/unresolved/0").asText()).isEqualTo(p1);
    }

    // ---- 用例 4: FIND_ONLY 单实例重侦察 (只回 find, groups 空) ----

    @Test
    void probe_findOnly_只回find_groups空Groups() throws Exception {
        String pid = createInstance("10.9.6.5", "/app/pr5");
        String serviceId = createServiceBound(List.of(pid));
        String artifactId = uploadArtifact(serviceId, "2.0.0");

        stubDir("/app/pr5/lib", file("app-1.9.0.jar", 100, 1700000000));
        when(transport.exec(anyString(), any())).thenReturn(
                new RemoteFileTransport.ExecResult(0, "/app/pr5/lib/app-1.9.0.jar\n", "", false));

        List<Map<String, Object>> files = new ArrayList<>();
        files.add(Map.of("artifactFile", "app-2.0.0.jar", "patterns", List.of("app-*.jar")));
        String body = postProbe(probeRequest(serviceId, artifactId, "CUSTOM", List.of(pid),
                files, null, "FIND_ONLY"));
        assertThat(mapper.readTree(body).at("/code").asInt()).as(body).isZero();

        var root = mapper.readTree(body).at("/data");
        var item = root.at("/items/0");
        assertThat(item.at("/dir").isNull() || item.at("/dir").isMissingNode()).isTrue();
        assertThat(item.at("/resolved").isNull() || item.at("/resolved").isMissingNode()).isTrue();
        assertThat(item.at("/findHits").size()).isEqualTo(1);
        assertThat(item.at("/findHits/0/relDir").asText()).isEqualTo("lib");
        // FIND_ONLY groups = 空 Groups (不是 null)
        assertThat(root.at("/groups/resolvedCount").asLong()).isZero();
        assertThat(root.at("/groups/multiHit").size()).isZero();
        assertThat(root.at("/groups/unresolved").size()).isZero();
    }

    // ---- 用例 5: 50 条截断 + findTruncated ----

    @Test
    void probe_find命中超50_截断并标findTruncated() throws Exception {
        String pid = createInstance("10.9.6.6", "/app/pr6");
        String serviceId = createServiceBound(List.of(pid));
        String artifactId = uploadArtifact(serviceId, "2.0.0");

        List<String> lines = new ArrayList<>();
        for (int i = 0; i < 60; i++) {
            String path = "/app/pr6/x/v" + i + "/app-1.8." + i + ".jar";
            stubOutsideFile(path);
            lines.add(path);
        }
        when(transport.exec(anyString(), any())).thenReturn(
                new RemoteFileTransport.ExecResult(0, String.join("\n", lines) + "\n", "", false));

        List<Map<String, Object>> files = new ArrayList<>();
        files.add(Map.of("artifactFile", "app-2.0.0.jar", "patterns", List.of("app-*.jar")));
        String body = postProbe(probeRequest(serviceId, artifactId, "ALL", null, files, null, null));
        var item = mapper.readTree(body).at("/data/items/0");
        assertThat(item.at("/findHits").size()).isEqualTo(50);
        assertThat(item.at("/findTruncated").asBoolean()).isTrue();
    }

    // ---- 用例 6: 缺省 targetDir 缺失 → 10_001 ----

    @Test
    void probe_未填落位目录_10_001() throws Exception {
        String pid = createInstance("10.9.6.7", "/app/pr7");
        String serviceId = createServiceBound(List.of(pid));
        String artifactId = uploadArtifact(serviceId, "2.0.0");

        Map<String, Object> req = probeRequest(serviceId, artifactId, "ALL", null, List.of(), null, null);
        ((Map<String, Object>) req.get("placementDraft")).put("targetDir", "");
        mockMvc.perform(MockMvcRequestBuilders.post("/release/preview/probe")
                        .header("Authorization", "Bearer " + token)
                        .contentType("application/json")
                        .content(mapper.writeValueAsString(req)))
                .andExpect(jsonPath("$.code").value(10_001));
    }
}
