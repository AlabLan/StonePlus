package io.github.alablan.stoneplus.release.placement;

import java.util.List;

/**
 * 落位探测 seam — {@link PlacementResolver} 纯核心与传输层之间的唯一边界
 * (SPEC_RELEASE_ROLLBACK §5.2: 探测操作只有 readDir/stat + 可选限深 find).
 * <p>
 * 引入动机: SftpClient 非线程安全且 {@code RemoteFileTransport} 是 final 富客户端,
 * 纯单测要「输入是元数据不是连接」(§11) — 生产侧 {@code TransportPlacementProbe}
 * 包一条 transport, 测试侧内存 Map 假实现, 解析核心两个世界共用.
 * <p>调用契约: 同一 probe 实例的调用方保证串行 (同身份锁内), 实现自身不做同步.
 *
 * @author Yanglf
 */
public interface PlacementProbe {

    /**
     * stat + readDir 一次拿全: 目录元数据快照.
     * 目录不存在 → {@code exists=false, entries=null}; 存在但无权读取 →
     * {@code exists=true, entries=null} (调用方按「读不了」归 unresolved, 不与不存在混淆).
     */
    DirSnapshot statDir(String absPath);

    /**
     * 限深 find (侦察, DESIGN_RELEASE_PLACEMENT_UX §3.4): 在 root 子树 {@code depth}
     * 层内列出全部普通文件的绝对路径 (匹配过滤由解析核心做 — 用 {@code -print} 输出
     * 而非 {@code -name} 逐 pattern 拼命令, 规避 BusyBox/GNU 差异).
     * 失败/无权限返回空表 (侦察是尽力而为, 不抛).
     */
    List<String> findFiles(String root, int depth);

    /**
     * 单文件 stat (D5 侦察元数据, §3.4 前置项): 返回 size/mtime (mtime 毫秒;
     * 不可知为 -1). 不存在/异常/非普通文件 → null (调用方跳过该条).
     * probeRow 用它补 find 命中在落位目录之外的元数据 (目录内命中走 DirCache 零 stat).
     */
    EntryMeta statFile(String absPath);

    /** 目录快照: path 绝对路径; entries 含普通文件 (不含 . / ..), null = 存在但读不了 */
    record DirSnapshot(String path, boolean exists, List<EntryMeta> entries) {

        public static DirSnapshot missing(String path) {
            return new DirSnapshot(path, false, null);
        }

        public static DirSnapshot unreadable(String path) {
            return new DirSnapshot(path, true, null);
        }

        public static DirSnapshot of(String path, List<EntryMeta> entries) {
            return new DirSnapshot(path, true, entries == null ? List.of() : List.copyOf(entries));
        }

        public boolean readable() {
            return exists && entries != null;
        }
    }

    /** 目录条目元数据 (size/mtime 取自 stat; mtime 统一毫秒) */
    record EntryMeta(String name, long size, long mtimeMillis) {
    }
}
