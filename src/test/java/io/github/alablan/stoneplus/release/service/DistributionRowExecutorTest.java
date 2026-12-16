package io.github.alablan.stoneplus.release.service;

import io.github.alablan.stoneplus.config.StonePlusProperties;
import io.github.alablan.stoneplus.file.transport.RemoteFileTransport;
import io.github.alablan.stoneplus.file.transport.RemoteFileTransportFactory;
import io.github.alablan.stoneplus.host.entity.Host;
import io.github.alablan.stoneplus.host.entity.HostAccount;
import io.github.alablan.stoneplus.host.entity.HostStatus;
import io.github.alablan.stoneplus.host.mapper.HostAccountMapper;
import io.github.alablan.stoneplus.host.mapper.HostMapper;
import io.github.alablan.stoneplus.release.entity.ReleaseArtifact;
import io.github.alablan.stoneplus.release.entity.ReleaseItem;
import io.github.alablan.stoneplus.release.enums.ReleaseArtifactStatus;
import io.github.alablan.stoneplus.release.enums.ReleaseItemStage;
import io.github.alablan.stoneplus.release.enums.ReleaseItemStatus;
import io.github.alablan.stoneplus.release.mapper.ReleaseArtifactMapper;
import io.github.alablan.stoneplus.release.mapper.ReleaseItemMapper;
import io.github.alablan.stoneplus.release.mapper.ReleaseTaskMapper;
import io.github.alablan.stoneplus.release.placement.FilePlacement;
import io.github.alablan.stoneplus.release.placement.PlacementSpec;
import io.github.alablan.stoneplus.release.service.ArtifactService.ArtifactFileEntry;
import io.github.alablan.stoneplus.release.support.ReleasePaths;
import com.baomidou.mybatisplus.core.toolkit.IdWorker;
import org.apache.sshd.sftp.client.SftpClient;
import org.apache.sshd.sftp.common.SftpConstants;
import org.apache.sshd.sftp.common.SftpException;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.Mockito;

import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.FileTime;
import java.security.MessageDigest;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * 分发行执行器测试 (SPEC_RELEASE_ROLLBACK_V2 §7, mock transport, 禁连真机) —
 * 逐文件 RESOLVE → TRANSFER (tmp + sha256) → 行置 DISTRIBUTED; 目标文件零触碰.
 * <p>
 * transport 侧用<b>内存假远端文件系统</b> (目录清单 + 文件内容 + 真实 sha256);
 * 包落盘用 @TempDir 真文件.
 *
 * @author Yanglf
 */
class DistributionRowExecutorTest {

    private static final String DEPLOY_PATH = "/data/app";
    private static final String OLD_JAR = "log4j-core-2.17.1.jar";
    private static final String OLD_JAR_2 = "commons-lang-3.11.jar";
    private static final String NEW_JAR = "log4j-core-2.19.0.jar";
    private static final String NEW_JAR_2 = "commons-lang-3.12.jar";
    private static final byte[] OLD_CONTENT = "old-version-content".getBytes(StandardCharsets.UTF_8);
    private static final byte[] NEW_CONTENT = "new-version-content-2026".getBytes(StandardCharsets.UTF_8);

    private DistributionRowExecutor executor;
    private ReleaseItemMapper itemMapper;
    private ReleaseArtifactMapper artifactMapper;
    private RemoteFileTransportFactory transportFactory;

    private RemoteFileTransport transport;

    /** 内存假远端: 目录路径 → (文件名 → 内容) */
    private final Map<String, LinkedHashMap<String, byte[]>> remoteDirs = new HashMap<>();
    /** 执行过的全部远端命令 (I 断言: 分发不触碰目标文件) */
    private final List<String> executedCommands = new ArrayList<>();
    private final List<ReleaseItemStage> stageTrace = new ArrayList<>();

    @BeforeEach
    void setUp() throws Exception {
        itemMapper = mock(ReleaseItemMapper.class);
        artifactMapper = mock(ReleaseArtifactMapper.class);
        transportFactory = mock(RemoteFileTransportFactory.class);
        transport = mock(RemoteFileTransport.class);

        when(transportFactory.open(any())).thenReturn(transport);

        StonePlusProperties properties = new StonePlusProperties();
        properties.getProcess().setProbeTimeout(java.time.Duration.ofMillis(200));
        executor = new DistributionRowExecutor(itemMapper, transportFactory, artifactMapper,
                mock(ReleaseTaskMapper.class), hostMapper(), accountMapper(), properties);

        Mockito.doAnswer(inv -> {
            ReleaseItem it = inv.getArgument(0);
            if (it.getStage() != null) {
                stageTrace.add(it.getStage());
            }
            return 1;
        }).when(itemMapper).updateById(any(ReleaseItem.class));
        when(itemMapper.selectLatestSuccessByProcessId(anyString())).thenReturn(null);

        stubTransportFs();
    }

    private HostMapper hostMapper() {
        HostMapper mapper = mock(HostMapper.class);
        Host host = new Host();
        host.setId("h1");
        host.setStatus(HostStatus.VERIFIED);
        host.setSshPort(22);
        when(mapper.selectById("h1")).thenReturn(host);
        return mapper;
    }

    private HostAccountMapper accountMapper() {
        HostAccountMapper mapper = mock(HostAccountMapper.class);
        when(mapper.selectById("acc1")).thenReturn(new HostAccount());
        return mapper;
    }

    // ============== 假远端文件系统 ==============

    private static final Pattern QUOTED = Pattern.compile("'([^']*)'");

    private List<String> args(String cmd) {
        List<String> out = new ArrayList<>();
        Matcher m = QUOTED.matcher(cmd);
        while (m.find()) {
            out.add(m.group(1));
        }
        return out;
    }

    private byte[] remoteFile(String path) {
        LinkedHashMap<String, byte[]> dir = remoteDirs.get(ReleasePaths.parentOf(path));
        return dir == null ? null : dir.get(ReleasePaths.nameOf(path));
    }

    private void putRemoteFile(String path, byte[] content) {
        remoteDirs.computeIfAbsent(ReleasePaths.parentOf(path), k -> new LinkedHashMap<>())
                .put(ReleasePaths.nameOf(path), content);
    }

    private boolean remoteExists(String path) {
        return remoteDirs.containsKey(path) || remoteFile(path) != null;
    }

    private static String sha256Hex(byte[] content) throws Exception {
        return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(content));
    }

    private void stubTransportFs() throws Exception {
        Mockito.doAnswer(inv -> {
            String path = inv.getArgument(0);
            if (!remoteExists(path)) {
                throw new SftpException(SftpConstants.SSH_FX_NO_SUCH_FILE, "no such file");
            }
            byte[] content = remoteFile(path);
            SftpClient.Attributes attrs = new SftpClient.Attributes();
            if (content == null) {
                attrs.perms(0040000 | 0755);   // 目录
            } else {
                attrs.perms(0100000 | 0644);
                attrs.size(content.length);
            }
            return attrs;
        }).when(transport).stat(anyString());
        Mockito.doAnswer(inv -> {
            String path = inv.getArgument(0);
            LinkedHashMap<String, byte[]> dir = remoteDirs.get(path);
            if (dir == null) {
                throw new SftpException(SftpConstants.SSH_FX_NO_SUCH_FILE, "no such file");
            }
            List<SftpClient.DirEntry> out = new ArrayList<>();
            for (Map.Entry<String, byte[]> e : dir.entrySet()) {
                if (e.getKey().endsWith("/")) {
                    SftpClient.Attributes attrs = new SftpClient.Attributes();
                    attrs.perms(0040000 | 0755);
                    out.add(new SftpClient.DirEntry(e.getKey().substring(0, e.getKey().length() - 1),
                            e.getKey(), attrs));
                } else {
                    out.add(entry(e.getKey(), e.getValue()));
                }
            }
            return out;
        }).when(transport).readDir(anyString());
        when(transport.exec(anyString(), any())).thenAnswer(inv ->
                transportRoute(inv.getArgument(0, String.class)));
        Mockito.doAnswer(inv -> {
            String path = inv.getArgument(0);
            return new ByteArrayOutputStream() {
                @Override
                public void close() {
                    putRemoteFile(path, toByteArray());
                }
            };
        }).when(transport).write(anyString(), anyInt(), any());
    }

    private RemoteFileTransport.ExecResult transportRoute(String cmd) {
        executedCommands.add(cmd);
        List<String> a = args(cmd);
        if (cmd.startsWith("sha256sum")) {
            byte[] content = a.isEmpty() ? null : remoteFile(a.get(0));
            if (content == null) {
                return new RemoteFileTransport.ExecResult(1, "",
                        "sha256sum: " + a + ": No such file or directory", false);
            }
            return new RemoteFileTransport.ExecResult(0,
                    sha256HexCached(content) + "  " + a.get(0) + "\n", "", false);
        }
        if (cmd.startsWith("mkdir -p")) {
            for (String dir : a) {
                remoteDirs.computeIfAbsent(dir, k -> new LinkedHashMap<>());
            }
            return new RemoteFileTransport.ExecResult(0, "", "", false);
        }
        if (cmd.startsWith("find")) {
            String root = a.get(0);
            List<String> files = new ArrayList<>();
            for (Map.Entry<String, LinkedHashMap<String, byte[]>> e : remoteDirs.entrySet()) {
                String dir = e.getKey();
                if (dir.equals(root) || dir.startsWith(root + "/")) {
                    for (String name : e.getValue().keySet()) {
                        if (!name.endsWith("/")) {
                            files.add(dir + "/" + name);
                        }
                    }
                }
            }
            return new RemoteFileTransport.ExecResult(0, String.join("\n", files) + "\n", "", false);
        }
        return new RemoteFileTransport.ExecResult(0, "", "", false);
    }

    private static final Map<byte[], String> SHA_CACHE = new java.util.concurrent.ConcurrentHashMap<>();

    private String sha256HexCached(byte[] content) {
        return SHA_CACHE.computeIfAbsent(content, c -> {
            try {
                return sha256Hex(c);
            } catch (Exception e) {
                throw new IllegalStateException(e);
            }
        });
    }

    private static SftpClient.DirEntry entry(String name, byte[] content) {
        SftpClient.Attributes attrs = new SftpClient.Attributes();
        attrs.perms(0100000 | 0644);
        attrs.size(content == null ? 0 : content.length);
        attrs.modifyTime(FileTime.from(Instant.ofEpochSecond(1730000000L)));
        return new SftpClient.DirEntry(name, name, attrs);
    }

    // ============== 造数 ==============

    private ReleaseItem item(String placementJson) {
        ReleaseItem item = new ReleaseItem();
        item.setId(IdWorker.getIdStr());
        item.setReleaseId("r1");
        item.setBatchId("b1");
        item.setRowNum(1);
        item.setProcessId("p1");
        item.setHostId("h1");
        item.setAccountId("acc1");
        item.setIp("10.10.0.5");
        item.setUsername("app");
        item.setDeployPath(DEPLOY_PATH);
        item.setPlacementJson(placementJson);
        item.setToArtifactId("a1");
        item.setStatus(ReleaseItemStatus.PENDING);
        return item;
    }

    /** 包制品: 双文件 manifest + @TempDir 真落盘 */
    private ReleaseArtifact artifact(String storeRoot) throws Exception {
        Path dir = Files.createTempDirectory("dist-test");
        Files.write(dir.resolve(NEW_JAR), NEW_CONTENT);
        Files.write(dir.resolve(NEW_JAR_2), OLD_CONTENT);   // 第二个文件用旧内容 (内容无所谓)
        ReleaseArtifact a = new ReleaseArtifact();
        a.setId("a1");
        a.setServiceId("svc1");
        a.setArtifactVersion("2.19.0");
        a.setStorePath(dir.toString());
        a.setStatus(ReleaseArtifactStatus.FINALIZED);
        a.setFileCount(2);
        a.setManifestJson(io.github.alablan.stoneplus.common.util.JsonUtils.toJson(
                new ArtifactService.ArtifactManifest("PACKAGE", List.of(
                        new ArtifactFileEntry(NEW_JAR, dir.resolve(NEW_JAR).toString(),
                                sha256Hex(NEW_CONTENT), (long) NEW_CONTENT.length),
                        new ArtifactFileEntry(NEW_JAR_2, dir.resolve(NEW_JAR_2).toString(),
                                sha256Hex(OLD_CONTENT), (long) OLD_CONTENT.length)))));
        return a;
    }

    private String placementJson() {
        return io.github.alablan.stoneplus.common.util.JsonUtils.toJson(new PlacementSpec(
                null, List.of(
                        new FilePlacement(NEW_JAR, "lib", List.of("log4j-core-*.jar"), List.of()),
                        new FilePlacement(NEW_JAR_2, "lib", List.of(), List.of()))));
    }

    // ============== 用例 ==============

    @Test
    void 分发_双文件成功_行置DISTRIBUTED_目标文件零触碰() throws Exception {
        remoteDirs.put(DEPLOY_PATH + "/lib", new LinkedHashMap<>(Map.of(
                OLD_JAR, OLD_CONTENT, OLD_JAR_2, OLD_CONTENT)));
        ReleaseArtifact artifact = artifact(null);
        when(artifactMapper.selectById("a1")).thenReturn(artifact);

        ReleaseItem item = item(placementJson());
        executor.run(item, new ReleaseRunContext("r1", Instant.now().plusSeconds(3600), 2));

        assertThat(item.getStatus())
                .as("failStage=%s cat=%s msg=%s log=%s", item.getFailStage(),
                        item.getErrorCategory(), item.getErrorMessage(), item.getCommandLog())
                .isEqualTo(ReleaseItemStatus.DISTRIBUTED);
        // 子序: RESOLVE → TRANSFER
        assertThat(stageTrace).containsSubsequence(ReleaseItemStage.RESOLVE, ReleaseItemStage.TRANSFER);
        // tmp 落在目标目录 (与落位同文件系统), 名带平台标记
        LinkedHashMap<String, byte[]> lib = remoteDirs.get(DEPLOY_PATH + "/lib");
        assertThat(lib).containsKey(OLD_JAR).containsKey(OLD_JAR_2);   // 目标文件原样
        assertThat(lib.keySet().stream().anyMatch(k -> k.contains(".stoneplus-rel-tmp."))).isTrue();
        assertThat(lib.keySet().stream().filter(k -> k.contains(".stoneplus-rel-tmp.")).count())
                .isEqualTo(2);   // 双文件双 tmp
        // 分发阶段无 cp/mv/rm (不动目标文件)
        assertThat(executedCommands).noneMatch(cmd ->
                cmd.startsWith("cp -p") || cmd.startsWith("mv") || cmd.startsWith("rm"));
        assertThat(item.getResolvedJson()).contains(NEW_JAR).contains(DEPLOY_PATH + "/lib");
        assertThat(item.getBytesTransferred()).isEqualTo((long) (NEW_CONTENT.length + OLD_CONTENT.length));
    }

    @Test
    void 分发_重入幂等_tmp指纹一致跳过传输() throws Exception {
        remoteDirs.put(DEPLOY_PATH + "/lib", new LinkedHashMap<>(Map.of(OLD_JAR, OLD_CONTENT)));
        ReleaseArtifact artifact = artifact(null);
        when(artifactMapper.selectById("a1")).thenReturn(artifact);

        // 预置 tmp 必须用本次执行 item 的 id (评审: 原用例误用另一 item 的 id →
        // tmp 名不匹配, 指纹短路分支根本没执行 = 空转).
        ReleaseItem item = item(placementJson());
        // 两个文件的 tmp 都预置且与包内指纹一致 (artifact(): NEW_JAR=NEW_CONTENT, NEW_JAR_2=OLD_CONTENT).
        // tmp 路径 = deploy_path + targetDir (与执行器 ReleasePaths.tmpPath 同规则).
        putRemoteFile(DEPLOY_PATH + "/lib/" + NEW_JAR + ".stoneplus-rel-tmp." + item.getId() + ".1", NEW_CONTENT);
        putRemoteFile(DEPLOY_PATH + "/lib/" + NEW_JAR_2 + ".stoneplus-rel-tmp." + item.getId() + ".2", OLD_CONTENT);

        executor.run(item, new ReleaseRunContext("r1", Instant.now().plusSeconds(3600), 2));

        assertThat(item.getStatus()).isEqualTo(ReleaseItemStatus.DISTRIBUTED);
        // 指纹短路: 两个文件的 tmp 都已存在且一致 → 无字节传输 (真跑传输则 > 0)
        assertThat(item.getBytesTransferred()).as("tmp 指纹短路应零传输").isZero();
    }

    @Test
    void 分发_多命中未确认_RESOLVE即失败_文件零触碰() throws Exception {
        remoteDirs.put(DEPLOY_PATH + "/lib", new LinkedHashMap<>(Map.of(
                "log4j-core-2.16.1.jar", OLD_CONTENT, OLD_JAR, OLD_CONTENT)));
        ReleaseArtifact artifact = artifact(null);
        when(artifactMapper.selectById("a1")).thenReturn(artifact);

        ReleaseItem item = item(placementJson());
        executor.run(item, new ReleaseRunContext("r1", Instant.now().plusSeconds(3600), 2));

        assertThat(item.getStatus()).isEqualTo(ReleaseItemStatus.FAILED);
        assertThat(item.getFailStage()).isEqualTo(ReleaseItemStage.RESOLVE);
        assertThat(item.getErrorCategory()).hasToString("RESOLVE_UNRESOLVED");
        // RESOLVE 阶段只读 — 目录实况零改动
        assertThat(remoteDirs.get(DEPLOY_PATH + "/lib"))
                .containsOnlyKeys("log4j-core-2.16.1.jar", OLD_JAR);
    }

    @Test
    void 分发_包清单缺文件如实失败() throws Exception {
        remoteDirs.put(DEPLOY_PATH + "/lib", new LinkedHashMap<>(Map.of(OLD_JAR, OLD_CONTENT)));
        ReleaseArtifact artifact = artifact(null);
        // 篡改 placement 指向包里不存在的文件
        when(artifactMapper.selectById("a1")).thenReturn(artifact);
        String bad = io.github.alablan.stoneplus.common.util.JsonUtils.toJson(new PlacementSpec(
                null, List.of(new FilePlacement("ghost.jar", "lib", List.of(), List.of()))));

        ReleaseItem item = item(bad);
        executor.run(item, new ReleaseRunContext("r1", Instant.now().plusSeconds(3600), 2));

        // ghost.jar pattern 缺省 = 精确匹配 → 零命中 = 新增文件 → RESOLVE 过;
        // TRANSFER 时 manifest 找不到 ghost.jar → TARGET_NOT_FOUND
        assertThat(item.getStatus()).isEqualTo(ReleaseItemStatus.FAILED);
        assertThat(item.getFailStage()).isEqualTo(ReleaseItemStage.TRANSFER);
    }
}
