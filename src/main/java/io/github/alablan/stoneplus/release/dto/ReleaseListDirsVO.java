package io.github.alablan.stoneplus.release.dto;

import io.swagger.v3.oas.annotations.media.Schema;

import java.time.Instant;
import java.util.List;

/**
 * 目录清单探查出参 (SPEC_RELEASE_ROLLBACK_V2 §7): 逐实例逐目录的只读元数据快照.
 * <p>
 * 前端「探测一次」拿到后本地缓存, pattern 输入停顿只做本地 fnmatch, 不再发请求.
 * {@link Dir#targetDir()} = 请求原样 (相对候选或绝对路径), {@link Dir#absPath()} =
 * 拼 deploy_path 后的绝对路径 (前端预演与后端落位用同一基准).
 * <p>
 * 嵌套 record 显式命名 — 避免 springdoc 裸名 Item/Entry 撞其它域组件.
 *
 * @param items    逐实例目录快照 (顺序 = 范围解析顺序)
 * @param probedAt 探测完成时刻 (前端显示「上次探测」时间戳)
 * @author Yanglf
 */
public record ReleaseListDirsVO(List<Item> items, Instant probedAt) {

    @Schema(name = "ReleaseDirProbeItem")
    public record Item(String processId, String deployPath, List<Dir> dirs) {
    }

    /** 目录快照: entries 只含普通文件; 不存在/读不了均为空表, 用 exists/readable 区分 */
    @Schema(name = "ReleaseDirProbe")
    public record Dir(String targetDir, String absPath, boolean exists, boolean readable, List<Entry> entries) {

        public Dir {
            entries = entries == null ? List.of() : List.copyOf(entries);
        }
    }

    @Schema(name = "ReleaseDirEntry")
    public record Entry(String name, long size, long mtimeMillis) {
    }
}
