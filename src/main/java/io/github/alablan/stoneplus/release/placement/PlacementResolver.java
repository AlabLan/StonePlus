package io.github.alablan.stoneplus.release.placement;

import io.github.alablan.stoneplus.release.placement.PlacementProbe.DirSnapshot;
import io.github.alablan.stoneplus.release.placement.PlacementProbe.EntryMeta;
import io.github.alablan.stoneplus.release.support.ArtifactVersionNames;
import io.github.alablan.stoneplus.release.support.ReleaseSnapshots;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;

/**
 * 落位解析纯核心 (DESIGN_RELEASE_PLACEMENT_UX §3.2, D2/D3/D9) — preview/probe 试算
 * 端点与行执行器 RESOLVE 步共用; 输入是目录元数据 (经 {@link PlacementProbe} seam)
 * 不是连接, 单测纯内存.
 * <p>
 * D2 单值化: 目录 = 用户指定的<b>单个</b>落位目录 (文件级覆盖优先, 回退包级单值,
 * 再回退 deploy_path 根 — 仅回滚恢复行 targetDir 为 null), <b>无候选回退、无 find 兜底</b>
 * (find 降级为 probe 的侦察建议, 不参与落位决策).
 * <p>
 * 单文件解析顺序 (每文件独立走一遍):
 * <ol>
 *     <li>statDir 该实例最终落位目录: 不存在 → 整行未解析「落位目录不存在」
 *     (D3: 不再 mkdir、不再当新增); 存在但读不了 → 未解析「落位目录无法读取」</li>
 *     <li>可读 → pattern 匹配; 有 confirmedFiles → 按确认清单取文件且
 *     <b>名字集合必须与目录实况完全相等</b> (D9 完整性: 缺一即未解析并点名,
 *     与 ReleaseTaskService.sameNameSet / 30_167 语义统一 — preview 阶段即暴露)</li>
 *     <li>命中 ≥2 且无 confirmedFiles → multiHit 待确认; 命中 0 → 新增文件
 *     (P5/D8: 已解析、不备份、回滚删除; UI 黄色警告不阻塞)</li>
 * </ol>
 *
 * @author Yanglf
 */
public final class PlacementResolver {

    /** 侦察 find 输出行数硬上限 (防深目录大 stdout 全量进内存, §3.4) */
    public static final int FIND_OUTPUT_LINE_CAP = 2000;
    /** 侦察命中每实例上限 (超出截断, UI 显示「仅显示前 50 条」) */
    public static final int FIND_HIT_LIMIT = 50;

    private PlacementResolver() {
    }

    /** 单实例解析输入 (除 probe 外全部是冻结/派生数据) */
    public record ResolveInput(
            /** 部署路径快照 (绝对路径, 相对条目的 join 基准) */
            String deployPath,
            /** 纳管启动命令 (execStart, 可空) — execStartWarn 比对源 */
            String execStart,
            /** 上次 SUCCESS 行 after_snapshot (可空 = 无基线) */
            List<ReleaseSnapshots.FileEntry> previousSnapshot
    ) {
    }

    /**
     * 逐文件解析 (主入口) — 每文件独立探测, 目录清单共享 (同实例同目录只 statDir 一次).
     * probeDepth 参数已随 find 兜底删除而无用, 签名不再保留.
     */
    public static ResolvedFiles resolveFiles(PlacementSpec spec, ResolveInput input,
                                             PlacementProbe probe) {
        return resolveFiles(newCache(probe), spec, input);
    }

    /** 缓存版解析 (probe 行内与目录清单共享同一 cache) */
    public static ResolvedFiles resolveFiles(PlacementCache cache, PlacementSpec spec,
                                             ResolveInput input) {
        List<ResolvedFile> files = new ArrayList<>(spec.files().size());
        boolean allResolved = true;
        boolean anyMultiHit = false;
        for (FilePlacement fp : spec.files()) {
            ResolvedFile r = resolveOne(spec, input, fp, cache);
            files.add(r);
            if (!r.resolved()) {
                allResolved = false;
            }
            if (r.multiHit()) {
                anyMultiHit = true;
            }
        }
        return new ResolvedFiles(files, allResolved, anyMultiHit);
    }

    /** 单文件解析 (逐文件计划的核心; 文件级覆盖目录优先于包级单值) */
    private static ResolvedFile resolveOne(PlacementSpec spec, ResolveInput input,
                                           FilePlacement fp, PlacementCache cache) {
        String fileName = fp.artifactFile();
        List<String> effectivePatterns = fp.patterns().isEmpty()
                ? List.of(fileName)   // 单命中语义: pattern 缺省 = 文件名精确匹配
                : fp.patterns();
        String finalDir = joinDir(input.deployPath(),
                fp.targetDir() != null ? fp.targetDir() : spec.targetDir());

        DirSnapshot snap = cache.statDir(finalDir);
        // D3: 目录不存在 / 读不了 = 整行未解析 (不再 mkdir、不再当新增)
        if (!snap.exists()) {
            return unresolvedOne(fileName, "落位目录不存在: " + finalDir);
        }
        if (!snap.readable()) {
            return unresolvedOne(fileName, "落位目录无法读取: " + finalDir);
        }

        List<EntryMeta> hits;
        boolean multiHit;
        String unresolved = null;
        if (!fp.confirmedFiles().isEmpty()) {
            // D9 确认清单完整性: 名字集合必须与目录实况完全相等 (顺序无关)
            Set<String> confirmed = new HashSet<>(fp.confirmedFiles());
            hits = snap.entries().stream()
                    .filter(e -> confirmed.contains(e.name()))
                    .toList();
            Set<String> hitNames = new HashSet<>();
            hits.forEach(h -> hitNames.add(h.name()));
            if (!hitNames.equals(confirmed)) {
                Set<String> missing = new HashSet<>(confirmed);
                missing.removeAll(hitNames);
                return unresolvedOne(fileName, "本次勾选的文件已不在目录中: 缺少 " + Set.copyOf(missing));
            }
            multiHit = false;
        } else {
            hits = matchEntries(snap, effectivePatterns);
            multiHit = hits.size() >= 2;
        }
        return finishOne(fileName, input, snap, hits, multiHit,
                ResolvedFile.TargetDirSource.EXPLICIT, unresolved);
    }

    /** 未解析便捷 (目录级阻断 / 确认清单缺一) */
    private static ResolvedFile unresolvedOne(String fileName, String reason) {
        return new ResolvedFile(fileName, null, ResolvedFile.TargetDirSource.NONE,
                List.of(), false, List.of(),
                ResolvedPlacement.VersionCheck.NO_BASELINE, reason);
    }

    private static ResolvedFile finishOne(String fileName, ResolveInput input,
                                              DirSnapshot chosen,
                                              List<EntryMeta> hits,
                                              boolean multiHit,
                                              ResolvedFile.TargetDirSource source,
                                              String unresolved) {
        List<ResolvedPlacement.FileHit> fileHits = hits.stream()
                .map(e -> new ResolvedPlacement.FileHit(e.name(), e.size(), e.mtimeMillis()))
                .toList();
        List<String> hitNames = hits.stream().map(EntryMeta::name).toList();
        List<String> coExist = chosen == null ? List.of()
                : coExistWarn(chosen, hitNames, fileName);
        return new ResolvedFile(fileName,
                chosen == null ? null : chosen.path(),
                source, fileHits, multiHit, coExist,
                versionCheck(input.previousSnapshot(), hitNames, hits),
                unresolved);
    }

    // ============== probe (DESIGN_RELEASE_PLACEMENT_UX §3.4 三件事封装) ==============

    /** 单实例目录探测结论 (probe Item.dir 数据源) */
    public record DirProbe(String targetDir, String absPath, boolean exists, boolean readable,
                           List<EntryMeta> entries) {

        static DirProbe of(String targetDir, DirSnapshot snap) {
            return new DirProbe(targetDir, snap.path(), snap.exists(), snap.readable(),
                    snap.readable() && snap.entries() != null ? snap.entries() : List.of());
        }
    }

    /** 侦察命中 (含元数据; relDir = 相对部署目录, 根 = ".") */
    public record ProbeFileHit(String absPath, String relDir, String name,
                               long size, long mtimeMillis) {
    }

    /** probeRow 三件事结论 (resolved=null = 解析降级; findHits 空 = 侦察扑空/降级) */
    public record ProbeRow(DirProbe dir, ResolvedFiles resolved,
                           List<ProbeFileHit> findHits, boolean findTruncated) {
    }

    /** cache 工厂 (实现类不外泄 — service 包只能拿到 PlacementCache 接口) */
    public static PlacementCache newCache(PlacementProbe probe) {
        return new DirCache(probe);
    }

    /**
     * probe 单行三件事 (同一身份锁内串行, 共享 cache, 各自 try/catch 降级互不拖垮):
     * <ol>
     *     <li>目录清单: statDir 该实例最终落位目录 → 存在性 + entries (前端本地 fnmatch)</li>
     *     <li>落位解析: resolveFiles (与 ① 共用 cache, 同目录只 stat 一次)</li>
     *     <li>侦察: find 部署目录限深 → 按 patterns 并集过滤 → 元数据先查 cache
     *     (落位目录内命中零 statFile), 仅其它目录命中才逐条 statFile</li>
     * </ol>
     *
     * @param patterns 侦察过滤式并集 (调用方按 derivePlacements 补缺省后取并集, §3.4)
     */
    public static ProbeRow probeRow(PlacementSpec spec, ResolveInput input, PlacementProbe probe,
                                    int probeDepth, List<String> patterns, PlacementCache cache) {
        // ① 目录清单 (cache 与 ② 共享)
        DirProbe dirProbe = null;
        try {
            String finalDir = joinDir(input.deployPath(), spec.targetDir());
            dirProbe = DirProbe.of(spec.targetDir(), cache.statDir(finalDir));
        } catch (Exception ignore) {
            // 建连/认证异常 → dir=null, 该实例由 service 层行级降级呈现
        }
        // ② 落位解析
        ResolvedFiles resolved = null;
        try {
            resolved = resolveFiles(cache, spec, input);
        } catch (Exception ignore) {
            // 解析降级 — 不拖垮 ①③
        }
        // ③ 侦察 (平台内部路径先排除 → find 输出行数硬上限 → 过滤 → 去重排序 → 50 条截断)
        List<ProbeFileHit> findHits = List.of();
        boolean truncated = false;
        try {
            List<String> lines = probe.findFiles(input.deployPath(), probeDepth).stream()
                    // 平台备份根 (.stoneplus-rel-bak/)、整目录备份标记 (.stoneplus-rel-bak.*)
                    // 与传输临时文件 (.stoneplus-rel-tmp.*) 是平台自己的内部路径, 从来不是
                    // 备份/落位对象 — 先排除再计截断额度, 否则连续发版时上次备份会吃掉
                    // 2000 行输出与 50 条命中 (2026-11-26 实证)
                    .filter(p -> !isPlatformInternalPath(p))
                    .toList();
            if (lines.size() >= FIND_OUTPUT_LINE_CAP) {
                truncated = true;
                lines = lines.subList(0, FIND_OUTPUT_LINE_CAP);
            }
            List<String> filtered = lines.stream()
                    .filter(p -> patterns.stream().anyMatch(pt -> globMatch(pt, nameOf(p))))
                    .toList();
            Set<String> distinct = new java.util.TreeSet<>();   // 去重 + absPath 排序
            filtered.forEach(distinct::add);
            if (distinct.size() > FIND_HIT_LIMIT) {
                truncated = true;
            }
            List<ProbeFileHit> hits = new ArrayList<>();
            for (String abs : distinct) {
                if (hits.size() >= FIND_HIT_LIMIT) {
                    break;
                }
                String parent = parentOf(abs);
                String name = nameOf(abs);
                EntryMeta meta = cache.cachedEntry(parent, name);
                if (meta == null) {
                    meta = probe.statFile(abs);   // 目录外命中才付远端 stat
                }
                if (meta == null) {
                    continue;   // 文件已消失 — 跳过
                }
                hits.add(new ProbeFileHit(abs, relDir(parent, input.deployPath()),
                        name, meta.size(), meta.mtimeMillis()));
            }
            findHits = List.copyOf(hits);
        } catch (Exception ignore) {
            // 侦察降级 — findHits 空
        }
        return new ProbeRow(dirProbe, resolved, findHits, truncated);
    }

    /**
     * 平台内部路径判定 (备份根 / 整目录备份标记 / 传输临时文件) — 命名族收口在
     * {@link io.github.alablan.stoneplus.release.support.ReleasePaths}, 与执行侧同一份常量.
     */
    static boolean isPlatformInternalPath(String absPath) {
        if (nameOf(absPath).contains(io.github.alablan.stoneplus.release.support.ReleasePaths.TMP_MARKER)) {
            return true;   // 传输临时文件 (*.stoneplus-rel-tmp.<itemId>)
        }
        // 备份根 / 整目录备份标记是目录 — 逐路径段判定 (段本身命中即内部路径)
        for (String seg : absPath.split("/")) {
            if (seg.equals(io.github.alablan.stoneplus.release.support.ReleasePaths.BACKUP_ROOT_DIR)
                    || seg.startsWith(io.github.alablan.stoneplus.release.support.ReleasePaths.BACKUP_DIR_MARKER)) {
                return true;
            }
        }
        return false;
    }

    /**
     * 相对目录展示: deployPath 自身 = "."; 子目录剥前缀; 其余原样 (理论不发生).
     * public: probe 账本目录反显 (ReleasePreviewService) 与前端「当前位置」同一换算基准.
     */
    public static String relDir(String absDir, String deployPath) {
        String base = deployPath == null ? "" : deployPath.endsWith("/")
                ? deployPath.substring(0, deployPath.length() - 1) : deployPath;
        if (absDir.equals(base) || base.isEmpty()) {
            return ".";
        }
        return absDir.startsWith(base + "/") ? absDir.substring(base.length() + 1) : absDir;
    }

    // ============== 目录缓存 (同实例同目录只探测一次) ==============

    /**
     * 目录探测缓存 — 同一次解析内同路径只 statDir 一次 (逐文件共目录场景
     * Tomcat lib 十几个文件只需 1 次 readDir). 不跨请求缓存. 包级私有:
     * 对外只暴露 {@link PlacementCache} 接口.
     */
    static final class DirCache implements PlacementCache {
        private final PlacementProbe probe;
        private final Map<String, DirSnapshot> cache = new HashMap<>();

        DirCache(PlacementProbe probe) {
            this.probe = probe;
        }

        @Override
        public DirSnapshot statDir(String dir) {
            return cache.computeIfAbsent(dir, probe::statDir);
        }

        @Override
        public EntryMeta cachedEntry(String dirPath, String fileName) {
            DirSnapshot snap = cache.get(dirPath);
            if (snap == null || !snap.readable()) {
                return null;
            }
            return snap.entries().stream()
                    .filter(e -> e.name().equals(fileName))
                    .findFirst().orElse(null);
        }

        @Override
        public List<String> cachedDirs() {
            return List.copyOf(cache.keySet());
        }
    }

    // ============== 警告与验账 ==============

    /** 共存检测: 目录内与制品基名同族、但不被本次命中的文件 */
    private static List<String> coExistWarn(DirSnapshot dir,
                                                List<String> hitNames, String fileName) {
        Set<String> excluded = new HashSet<>(hitNames);
        List<String> warn = new ArrayList<>();
        if (dir.entries() == null) {
            return warn;   // 存在但读不了 — 无法枚举, 不告警
        }
        for (EntryMeta e : dir.entries()) {
            if (!excluded.contains(e.name()) && ArtifactVersionNames.isClassConflict(fileName, e.name())) {
                warn.add(e.name());
            }
        }
        return warn;
    }

    /** 验账: 命中文件与上次快照按 name 比对 size/mtime; 只告警不阻断 */
    static ResolvedPlacement.VersionCheck versionCheck(List<ReleaseSnapshots.FileEntry> baseline,
                                                           List<String> hitNames,
                                                           List<EntryMeta> hits) {
        if (baseline == null || baseline.isEmpty() || hits.isEmpty()) {
            return ResolvedPlacement.VersionCheck.NO_BASELINE;
        }
        Map<String, ReleaseSnapshots.FileEntry> byName = new HashMap<>();
        for (ReleaseSnapshots.FileEntry e : baseline) {
            byName.put(e.name(), e);
        }
        boolean anyCompared = false;
        for (EntryMeta hit : hits) {
            ReleaseSnapshots.FileEntry prev = byName.get(hit.name());
            if (prev == null) {
                continue;   // 上次没有的文件 = 本次新增, 不算漂移
            }
            anyCompared = true;
            boolean sizeKnown = hit.size() >= 0 && prev.size() >= 0;
            boolean mtimeKnown = hit.mtimeMillis() >= 0 && prev.mtimeMillis() >= 0;
            if ((sizeKnown && hit.size() != prev.size())
                    || (mtimeKnown && hit.mtimeMillis() != prev.mtimeMillis())) {
                return ResolvedPlacement.VersionCheck.DRIFT;
            }
        }
        return anyCompared ? ResolvedPlacement.VersionCheck.CONSISTENT
                : ResolvedPlacement.VersionCheck.NO_BASELINE;
    }

    // ============== 小工具 ==============

    /**
     * 落位目录 → 绝对路径 ("." = deployPath 自身; 绝对条目原样; 相对 join;
     * null/blank = 未指定, 等价 "." — 仅回滚恢复行会出现, 正向由 Validator 拦空).
     * public: preview/list-dirs 的目录预演与落位解析共用同一路径基准 (SPEC §7).
     */
    public static String joinDir(String deployPath, String entry) {
        if (entry == null || entry.isBlank() || entry.equals(".")) {
            return deployPath;
        }
        return entry.startsWith("/") ? entry : joinPath(deployPath, entry);
    }

    private static List<EntryMeta> matchEntries(DirSnapshot snap,
                                                   List<String> patterns) {
        List<EntryMeta> matched = new ArrayList<>();
        if (snap.entries() == null) {
            return matched;   // 存在但读不了 — 按空目录处理 (不抛)
        }
        for (EntryMeta e : snap.entries()) {
            if (patterns.stream().anyMatch(p -> globMatch(p, e.name()))) {
                matched.add(e);
            }
        }
        return matched;
    }

    /** fnmatch 风格 glob: * 任意串 / ? 单字符, 其余字面; 单 pattern 编译一次 */
    static boolean globMatch(String pattern, String name) {
        if (!pattern.contains("*") && !pattern.contains("?")) {
            return pattern.equals(name);
        }
        return Pattern.compile(globToRegex(pattern)).matcher(name).matches();
    }

    private static String globToRegex(String glob) {
        StringBuilder sb = new StringBuilder();
        for (char c : glob.toCharArray()) {
            switch (c) {
                case '*' -> sb.append(".*");
                case '?' -> sb.append('.');
                default -> sb.append(Pattern.quote(String.valueOf(c)));
            }
        }
        return sb.toString();
    }

    static String joinPath(String parent, String name) {
        return parent.endsWith("/") ? parent + name : parent + "/" + name;
    }

    /** 末段名称: /a/b/c → c, /a → a (FileDistPreflight 同语义) */
    static String nameOf(String path) {
        String p = path.endsWith("/") ? path.substring(0, path.length() - 1) : path;
        int idx = p.lastIndexOf('/');
        return idx < 0 ? p : p.substring(idx + 1);
    }

    static String parentOf(String path) {
        String p = path.endsWith("/") ? path.substring(0, path.length() - 1) : path;
        int idx = p.lastIndexOf('/');
        if (idx <= 0) {
            return "/";
        }
        return p.substring(0, idx);
    }
}
