package io.github.alablan.stoneplus.release.placement;

import io.github.alablan.stoneplus.release.placement.PlacementProbe.DirSnapshot;
import io.github.alablan.stoneplus.release.placement.PlacementProbe.EntryMeta;
import io.github.alablan.stoneplus.release.placement.PlacementResolver.DirProbe;
import io.github.alablan.stoneplus.release.placement.PlacementResolver.ProbeRow;
import io.github.alablan.stoneplus.release.placement.PlacementResolver.ResolveInput;
import io.github.alablan.stoneplus.release.placement.ResolvedFile.TargetDirSource;
import io.github.alablan.stoneplus.release.placement.ResolvedPlacement.VersionCheck;
import io.github.alablan.stoneplus.release.support.ReleaseSnapshots;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * {@link PlacementResolver} 纯核心单测 (DESIGN_RELEASE_PLACEMENT_UX §3.2:
 * 给定目录模拟结果 → 单值目录命中/目录阻断/确认清单完整性/共存检测/验账 —
 * 输入是元数据不是连接, probe 为内存假实现). D2 单值化: 无候选回退、无 find 兜底.
 *
 * @author Yanglf
 */
class PlacementResolverTest {

    private static final int DEPTH = 3;

    /** 内存 probe: 目录路径 → 快照; findFiles 按注册清单前缀过滤; stat/count 可观测 */
    private static final class MemProbe implements PlacementProbe {
        final Map<String, DirSnapshot> dirs = new HashMap<>();
        final List<String> findOutput = new ArrayList<>();
        final AtomicInteger statDirCalls = new AtomicInteger();
        final AtomicInteger statFileCalls = new AtomicInteger();
        final Map<String, EntryMeta> files = new HashMap<>();

        MemProbe dir(String path, EntryMeta... entries) {
            dirs.put(path, DirSnapshot.of(path, List.of(entries)));
            for (EntryMeta e : entries) {
                files.put(path + "/" + e.name(), e);
            }
            return this;
        }

        MemProbe missing(String path) {
            dirs.put(path, DirSnapshot.missing(path));
            return this;
        }

        MemProbe unreadable(String path) {
            dirs.put(path, DirSnapshot.unreadable(path));
            return this;
        }

        @Override
        public DirSnapshot statDir(String absPath) {
            statDirCalls.incrementAndGet();
            return dirs.getOrDefault(absPath, DirSnapshot.missing(absPath));
        }

        @Override
        public List<String> findFiles(String root, int depth) {
            return findOutput.stream().filter(f -> f.startsWith(root)).toList();
        }

        @Override
        public EntryMeta statFile(String absPath) {
            statFileCalls.incrementAndGet();
            return files.get(absPath);
        }
    }

    private static EntryMeta file(String name, long size, long mtime) {
        return new EntryMeta(name, size, mtime);
    }

    private static ResolveInput input(String deployPath, String execStart,
                                      List<ReleaseSnapshots.FileEntry> prev) {
        return new ResolveInput(deployPath, execStart, prev);
    }

    /** 单文件解析便捷: globalDir = 包级单值; targetDir = 文件级覆盖 (null = 跟随包级) */
    private static ResolvedFile resolveOne(MemProbe probe, String deployPath, String execStart,
                                           List<ReleaseSnapshots.FileEntry> prev,
                                           String fileName, String globalDir, String targetDir,
                                           List<String> patterns, List<String> confirmed) {
        return PlacementResolver.resolveFiles(
                new PlacementSpec(globalDir, List.of(
                        new FilePlacement(fileName, targetDir, patterns, confirmed))),
                input(deployPath, execStart, prev), probe).files().get(0);
    }

    // ---- 单值目录命中与回退 ----

    @Test
    void fileLevelTargetDir_wins_overPackageDir() {
        MemProbe probe = new MemProbe()
                .dir("/app/order/lib", file("other.jar", 10, 100))
                .dir("/app/order/WEB-INF/lib", file("app-1.9.0.jar", 2048, 1111));
        ResolvedFile r = resolveOne(probe, "/app/order", null, null,
                "app-2.0.0.jar", "lib", "WEB-INF/lib", List.of("app-*.jar"), List.of());
        assertThat(r.resolved()).isTrue();
        assertThat(r.targetDir()).isEqualTo("/app/order/WEB-INF/lib");   // 文件级覆盖优先
        assertThat(r.targetDirSource()).isEqualTo(TargetDirSource.EXPLICIT);
        assertThat(r.hitFiles()).extracting(ResolvedPlacement.FileHit::name)
                .containsExactly("app-1.9.0.jar");
    }

    @Test
    void packageDir_used_whenFileLevelAbsent() {
        MemProbe probe = new MemProbe()
                .dir("/app/order/lib", file("app-1.9.0.jar", 2048, 1111));
        ResolvedFile r = resolveOne(probe, "/app/order", null, null,
                "app-2.0.0.jar", "lib", null, List.of(), List.of());
        assertThat(r.targetDir()).isEqualTo("/app/order/lib");
        assertThat(r.targetDirSource()).isEqualTo(TargetDirSource.EXPLICIT);
    }

    @Test
    void dotEntry_andNullDir_fallBackToDeployRoot() {
        // 整条 "." = 部署根; targetDir 全空 (回滚恢复行) 也落部署根 (joinDir null 兜底)
        MemProbe probe = new MemProbe().dir("/app/order", file("app-2.0.jar", 1, 1));
        ResolvedFile r1 = resolveOne(probe, "/app/order", null, null,
                "app-2.0.jar", ".", null, List.of(), List.of());
        assertThat(r1.targetDir()).isEqualTo("/app/order");
        assertThat(r1.hitFiles()).extracting(ResolvedPlacement.FileHit::name)
                .containsExactly("app-2.0.jar");   // 空 pattern = 文件名精确匹配
        ResolvedFile r2 = resolveOne(probe, "/app/order", null, null,
                "app-2.0.jar", null, null, List.of(), List.of());
        assertThat(r2.targetDir()).isEqualTo("/app/order");
    }

    // ---- D3: 目录不存在 / 读不了 = 未解析 (不再当新增, 不再 mkdir) ----

    @Test
    void targetDirMissing_unresolved_notNewFile() {
        MemProbe probe = new MemProbe();   // 目录不存在
        ResolvedFile r = resolveOne(probe, "/app/order", null, null,
                "app-2.0.0.jar", "WEB-INF/lib", null, List.of(), List.of());
        assertThat(r.resolved()).isFalse();
        assertThat(r.unresolvedReason()).contains("落位目录不存在");
        assertThat(r.unresolvedReason()).contains("/app/order/WEB-INF/lib");
        assertThat(r.targetDirSource()).isEqualTo(TargetDirSource.NONE);
    }

    @Test
    void targetDirUnreadable_unresolved() {
        MemProbe probe = new MemProbe().unreadable("/app/order/lib");
        ResolvedFile r = resolveOne(probe, "/app/order", null, null,
                "app-2.0.0.jar", "lib", null, List.of(), List.of());
        assertThat(r.resolved()).isFalse();
        assertThat(r.unresolvedReason()).contains("落位目录无法读取");
    }

    // ---- D8: 目录存在零命中 = 新增文件 (已解析, 不备份, 回滚删除) ----

    @Test
    void dirExists_zeroHit_resolvedAsNewFile() {
        MemProbe probe = new MemProbe().dir("/app/order/lib", file("other.jar", 10, 100));
        ResolvedFile r = resolveOne(probe, "/app/order", null, null,
                "app-2.0.0.jar", "lib", null, List.of(), List.of());
        assertThat(r.resolved()).isTrue();
        assertThat(r.targetDir()).isEqualTo("/app/order/lib");
        assertThat(r.hitFiles()).isEmpty();   // 新增文件
        assertThat(r.multiHit()).isFalse();
    }

    // ---- 多命中 / 确认清单完整性 (D9) ----

    @Test
    void multiHit_markedWhenTwoPlusAndUnconfirmed() {
        MemProbe probe = new MemProbe().dir("/app/order/lib",
                file("app-1.9.0.jar", 100, 1), file("app-1.8.0.jar", 90, 2));
        ResolvedFile r = resolveOne(probe, "/app/order", null, null,
                "app-2.0.0.jar", "lib", null, List.of("app-*.jar"), List.of());
        assertThat(r.multiHit()).isTrue();
        assertThat(r.hitFiles()).hasSize(2);
        assertThat(r.resolved()).isTrue();   // 多命中 ≠ 未解析 — 走确认队列
    }

    @Test
    void confirmedFiles_fullSet_hitSubset() {
        MemProbe probe = new MemProbe().dir("/app/order/lib",
                file("app-1.9.0.jar", 100, 1), file("app-1.8.0.jar", 90, 2));
        ResolvedFile r = resolveOne(probe, "/app/order", null, null,
                "app-2.0.0.jar", "lib", null, List.of("app-*.jar"),
                List.of("app-1.9.0.jar"));
        assertThat(r.multiHit()).isFalse();
        assertThat(r.hitFiles()).extracting(ResolvedPlacement.FileHit::name)
                .containsExactly("app-1.9.0.jar");
    }

    @Test
    void confirmedFiles_missingOne_unresolvedAndNamed() {
        // D9 完整性: 勾选 2 个但目录只有 1 个 → 整行未解析并点名缺失文件
        MemProbe probe = new MemProbe().dir("/app/order/lib", file("app-1.8.0.jar", 90, 2));
        ResolvedFile r = resolveOne(probe, "/app/order", null, null,
                "app-2.0.0.jar", "lib", null, List.of("app-*.jar"),
                List.of("app-1.9.0.jar", "app-1.8.0.jar"));
        assertThat(r.resolved()).isFalse();
        assertThat(r.unresolvedReason()).contains("app-1.9.0.jar");
        assertThat(r.targetDirSource()).isEqualTo(TargetDirSource.NONE);
    }

    // ---- 共存检测 (灰字: 同族未命中文件本次不动) ----

    @Test
    void coExistWarn_familyVariantNotInHits_warned() {
        MemProbe probe = new MemProbe().dir("/app/order/lib",
                file("app-1.9.0.jar", 100, 1),              // 命中 (将被替换)
                file("app-jdk8-1.9.0.jar", 90, 2));         // 变体共存 → 告警
        ResolvedFile r = resolveOne(probe, "/app/order", null, null,
                "app-1.9.0.jar", "lib", null, List.of("app-1.9.0.jar"), List.of());
        assertThat(r.coExistWarn()).containsExactly("app-jdk8-1.9.0.jar");
    }

    // ---- 逐文件 (DirCache: 同目录多次探测只 statDir 一次) ----

    @Test
    void multiFile_sameDir_sharedSnapshot() {
        MemProbe probe = new MemProbe().dir("/app/order/lib",
                file("app-1.9.0.jar", 100, 1),
                file("commons-lang-3.12.jar", 500, 2));
        ResolvedFiles files = PlacementResolver.resolveFiles(
                new PlacementSpec("lib", List.of(
                        new FilePlacement("app-2.0.0.jar", null,
                                List.of("app-*.jar"), List.of()),
                        new FilePlacement("commons-lang-3.13.jar", null,
                                List.of("commons-lang-*.jar"), List.of()))),
                input("/app/order", null, null), probe);
        assertThat(files.files()).hasSize(2);
        assertThat(files.allResolved()).isTrue();
        assertThat(files.anyMultiHit()).isFalse();
        assertThat(files.files().get(0).targetDir()).isEqualTo("/app/order/lib");
        assertThat(files.files().get(0).hitFiles()).extracting(ResolvedPlacement.FileHit::name)
                .containsExactly("app-1.9.0.jar");
        assertThat(files.files().get(1).hitFiles()).extracting(ResolvedPlacement.FileHit::name)
                .containsExactly("commons-lang-3.12.jar");
        // 同目录 N 文件只 statDir 一次 (cache 合并)
        assertThat(probe.statDirCalls.get()).isEqualTo(1);
    }

    @Test
    void multiFile_oneUnresolved_allResolvedFalse() {
        MemProbe probe = new MemProbe().missing("/app/order/lib");
        ResolvedFiles files = PlacementResolver.resolveFiles(
                new PlacementSpec("lib", List.of(
                        new FilePlacement("a-new.jar", null, List.of(), List.of()),
                        new FilePlacement("ghost-new.jar", null, List.of(), List.of("ghost.jar")))),
                input("/app/order", null, null), probe);
        assertThat(files.allResolved()).isFalse();
    }

    // ---- 验账 ----

    @Test
    void versionCheck_driftDetectedBySizeOrMtime() {
        List<ReleaseSnapshots.FileEntry> baseline = List.of(
                new ReleaseSnapshots.FileEntry("/app/order/lib/app-1.9.0.jar",
                        "app-1.9.0.jar", 100, 1111));
        MemProbe probe = new MemProbe().dir("/app/order/lib",
                file("app-1.9.0.jar", 123, 1111));   // size 漂移
        ResolvedFile r = resolveOne(probe, "/app/order", null, baseline,
                "app-2.0.0.jar", "lib", null, List.of("app-*.jar"), List.of());
        assertThat(r.fromVersionCheck()).isEqualTo(VersionCheck.DRIFT);
    }

    @Test
    void versionCheck_consistentAndNoBaseline() {
        List<ReleaseSnapshots.FileEntry> baseline = List.of(
                new ReleaseSnapshots.FileEntry("/app/order/lib/app-1.9.0.jar",
                        "app-1.9.0.jar", 100, 1111));
        MemProbe probe = new MemProbe().dir("/app/order/lib", file("app-1.9.0.jar", 100, 1111));
        assertThat(resolveOne(probe, "/app/order", null, baseline,
                "app-2.0.0.jar", "lib", null, List.of("app-*.jar"), List.of()).fromVersionCheck())
                .isEqualTo(VersionCheck.CONSISTENT);
        assertThat(resolveOne(probe, "/app/order", null, null,
                "app-2.0.0.jar", "lib", null, List.of("app-*.jar"), List.of()).fromVersionCheck())
                .isEqualTo(VersionCheck.NO_BASELINE);
    }

    // ---- probeRow (§3.4 三件事: 目录清单 / 解析 / 侦察共享 cache) ----

    @Test
    void probeRow_threeThings_sharedCache_zeroExtraStatInsideTargetDir() {
        MemProbe probe = new MemProbe()
                .dir("/app/order/lib",
                        file("app-1.9.0.jar", 100, 1111),
                        file("app-0901.jar.bak20251001", 90, 999))
                .dir("/app/order/other", file("app-1.8.0.jar", 80, 555));
        probe.findOutput.addAll(List.of(
                "/app/order/lib/app-1.9.0.jar",               // 落位目录内 → cache 零 stat
                "/app/order/lib/app-0901.jar.bak20251001",    // 同上
                "/app/order/other/app-1.8.0.jar",             // 其它目录 → statFile 补
                "/app/order/lib/unrelated.txt"));             // pattern 不过滤 → 丢弃
        int statFileBefore = probe.statFileCalls.get();

        ProbeRow row = PlacementResolver.probeRow(
                new PlacementSpec("lib", List.of(
                        new FilePlacement("app-2.0.0.jar", null, List.of("app-*.jar"), List.of()))),
                input("/app/order", null, null), probe, DEPTH,
                List.of("app-*.jar"), PlacementResolver.newCache(probe));

        // ① 目录清单
        assertThat(row.dir().targetDir()).isEqualTo("lib");
        assertThat(row.dir().absPath()).isEqualTo("/app/order/lib");
        assertThat(row.dir().exists()).isTrue();
        assertThat(row.dir().readable()).isTrue();
        // ② 解析: 命中旧版 1 个
        assertThat(row.resolved()).isNotNull();
        assertThat(row.resolved().allResolved()).isTrue();
        assertThat(row.resolved().files().get(0).hitFiles()).hasSize(1);
        // ③ 侦察: pattern 过滤 + 去重排序 + relDir (app-*.jar 不匹配 .bak20251001 结尾的
        // 同族备份文件 — 正是需求里「不能误当成待替换文件」的语义); 目录内命中零 statFile
        assertThat(row.findHits()).extracting(PlacementResolver.ProbeFileHit::absPath)
                .containsExactly(
                        "/app/order/lib/app-1.9.0.jar",
                        "/app/order/other/app-1.8.0.jar");
        assertThat(row.findHits().get(0).relDir()).isEqualTo("lib");
        assertThat(row.findHits().get(1).size()).isEqualTo(80L);
        assertThat(row.findTruncated()).isFalse();
        assertThat(probe.statFileCalls.get()).isEqualTo(statFileBefore + 1);
        // 目录清单与解析共享 cache: lib 目录只 statDir 一次
        assertThat(probe.statDirCalls.get()).isEqualTo(1);
    }

    @Test
    void probeRow_hitCap50_truncatedFlag() {
        MemProbe probe = new MemProbe();
        for (int i = 0; i < PlacementResolver.FIND_HIT_LIMIT + 10; i++) {
            probe.dir("/app/order/lib", file("app-" + i + ".jar", i, i));
            probe.findOutput.add("/app/order/lib/app-" + i + ".jar");
        }

        ProbeRow row = PlacementResolver.probeRow(
                new PlacementSpec("lib", List.of(
                        new FilePlacement("app-2.0.0.jar", null, List.of("app-*.jar"), List.of()))),
                input("/app/order", null, null), probe, DEPTH,
                List.of("app-*.jar"), PlacementResolver.newCache(probe));

        assertThat(row.findHits()).hasSize(PlacementResolver.FIND_HIT_LIMIT);
        assertThat(row.findTruncated()).isTrue();
    }

    @Test
    void probeRow_platformInternalPaths_excludedBeforeCap() {
        // 连续发版实证: 上次平台备份/临时文件必须不占侦察额度 (排除在截断前)
        MemProbe probe = new MemProbe();
        List<EntryMeta> real = new ArrayList<>();
        real.add(file("app-2.0.0.jar", 100, 1111));
        for (int i = 0; i < PlacementResolver.FIND_HIT_LIMIT; i++) {
            real.add(file("app-0." + i + ".jar", i, i));
            probe.findOutput.add("/app/order/lib/app-0." + i + ".jar");
        }
        probe.dir("/app/order/lib", real.toArray(new EntryMeta[0]));
        for (int i = 0; i < 60; i++) {
            // 备份根内 / 整目录备份标记目录内 / 传输临时文件 — 全部匹配 app-*.jar
            probe.findOutput.add("/app/order/.stoneplus-rel-bak/item-" + i + "/app-1.9.0.jar");
            probe.findOutput.add("/app/order/.stoneplus-rel-bak.item-" + i + ".1732600000000/app-1.9.0.jar");
            probe.findOutput.add("/app/order/lib/app-2.0.0.jar.stoneplus-rel-tmp.item-" + i);
        }

        ProbeRow row = PlacementResolver.probeRow(
                new PlacementSpec("lib", List.of(
                        new FilePlacement("app-9.9.9.jar", null, List.of("app-*.jar"), List.of()))),
                input("/app/order", null, null), probe, DEPTH,
                List.of("app-*.jar"), PlacementResolver.newCache(probe));

        // 平台内部路径全部排除, 真实命中恰好 50 条 → 不截断
        assertThat(row.findHits()).hasSize(PlacementResolver.FIND_HIT_LIMIT);
        assertThat(row.findTruncated()).isFalse();
        assertThat(row.findHits()).extracting(PlacementResolver.ProbeFileHit::absPath)
                .noneMatch(p -> p.contains(".stoneplus-rel-bak") || p.contains(".stoneplus-rel-tmp"));
    }

    @Test
    void isPlatformInternalPath_markerAndTmpAndPlain() {
        assertThat(PlacementResolver.isPlatformInternalPath(
                "/app/.stoneplus-rel-bak/item-1/app.jar")).isTrue();
        assertThat(PlacementResolver.isPlatformInternalPath(
                "/app/.stoneplus-rel-bak.item-1.1732600000000/app.jar")).isTrue();
        assertThat(PlacementResolver.isPlatformInternalPath(
                "/app/lib/app.jar.stoneplus-rel-tmp.item-1")).isTrue();
        assertThat(PlacementResolver.isPlatformInternalPath("/app/lib/app.jar")).isFalse();
    }

    @Test
    void probeRow_dirMissing_dirFlaggedResolvedUnresolved() {
        MemProbe probe = new MemProbe();   // 目录不存在
        ProbeRow row = PlacementResolver.probeRow(
                new PlacementSpec("ghost", List.of(
                        new FilePlacement("app-2.0.0.jar", null, List.of(), List.of()))),
                input("/app/order", null, null), probe, DEPTH,
                List.of("app-2.0.0.jar"), PlacementResolver.newCache(probe));
        assertThat(row.dir().exists()).isFalse();
        assertThat(row.dir().readable()).isFalse();
        assertThat(row.resolved()).isNotNull();
        assertThat(row.resolved().allResolved()).isFalse();
        assertThat(row.resolved().files().get(0).unresolvedReason()).contains("落位目录不存在");
    }

    @Test
    void relDir_rootAndSubDirs() {
        assertThat(PlacementResolver.relDir("/app/order", "/app/order")).isEqualTo(".");
        assertThat(PlacementResolver.relDir("/app/order/lib", "/app/order")).isEqualTo("lib");
        assertThat(PlacementResolver.relDir("/elsewhere", "/app/order")).isEqualTo("/elsewhere");
    }

    // ---- DirProbe 快照形状 ----

    @Test
    void dirProbe_unreadable_hasEmptyEntriesNotReadable() {
        DirProbe probe = DirProbe.of("lib", DirSnapshot.unreadable("/app/order/lib"));
        assertThat(probe.exists()).isTrue();
        assertThat(probe.readable()).isFalse();
        assertThat(probe.entries()).isEmpty();
    }
}
