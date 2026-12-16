package io.github.alablan.stoneplus.release.placement;

import java.util.List;

/**
 * 目录探测缓存对外接口 (DESIGN_RELEASE_PLACEMENT_UX §3.4) — probe 行内
 * 目录清单 / 落位解析 / 侦察三件事共享 (同路径只 statDir 一次; 同目录内命中
 * 文件的元数据零额外 stat).
 * <p>
 * 实现类 ({@code DirCache}) 刻意包级私有 — {@code release.service} 包 new 不出来,
 * 获取入口只有 {@link PlacementResolver#newCache(PlacementProbe)} (工厂返回本接口).
 * 不跨请求缓存.
 *
 * @author Yanglf
 */
public interface PlacementCache {

    /** 同路径只探测一次 (首次真 stat, 之后回缓存) */
    PlacementProbe.DirSnapshot statDir(String absPath);

    /**
     * 已缓存目录内的文件元数据 (命中 = 零远端 stat); 目录未缓存或文件不在其中
     * → null (调用方走 {@code probe.statFile} 补).
     */
    PlacementProbe.EntryMeta cachedEntry(String dirPath, String fileName);

    /** 已缓存目录路径清单 (只读; 侦察时判断命中是否落在已探目录内) */
    List<String> cachedDirs();
}
