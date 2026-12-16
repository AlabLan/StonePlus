package io.github.alablan.stoneplus.release.support;

import io.github.alablan.stoneplus.common.util.JsonUtils;
import lombok.experimental.UtilityClass;

import java.util.List;

/**
 * 发版域快照 JSON 形状约定 (BA2 定义, BA3 执行器按此写库 — 单一真相源).
 * <p>
 * 两个 JSON 列共用同一行形状:
 * <ul>
 *     <li>{@code release_item.after_snapshot_json} — 落位完成实况 (REPLACE 步写),
 *     下次 RESOLVE 的验账基线 (§6.2 步 1 / §5.3 验账比对按 name 匹配 size/mtime)</li>
 *     <li>{@code release_item.backup_manifest_json} — 备份清单 (BACKUP 步写, D8 原名记账),
 *     RESTORE_MANIFEST 回滚的恢复依据 (§7)</li>
 * </ul>
 * path 统一存绝对路径, name 冗余存末段文件名 (验账按 name 匹配, 免切路径);
 * mtime 统一毫秒 (远端 stat 秒 ×1000). 解析失败/空串一律归 null (旧数据兼容).
 * <p>
 * BA3 补充: {@code bakPath} / {@code sha256} 两列仅 backup_manifest_json 使用 —
 * bakPath = 备份文件在目标机上的绝对路径 (D8 原名记账的实际落点, 恢复直接 cp 回),
 * sha256 = 备份文件的指纹 (回滚 RESOLVE 抽验「备份完好」, 失败采集为 null → 恢复侧降级 size 校验);
 * after_snapshot 中恒为 null. UNPACK_CLEAN 整目录换是单条目: bakPath = 整目录迁移落点,
 * size = -1 / sha256 = null 标记「目录条目」(恢复走 mv 而非 cp).
 *
 * @author Yanglf
 */
@UtilityClass
public class ReleaseSnapshots {

    /** 快照/清单共用行形状 */
    public record FileEntry(String path, String name, long size, long mtimeMillis, String bakPath, String sha256) {

        /** 4 参便捷构造 (after_snapshot / 制品 manifest 场景: bakPath/sha256 恒 null) */
        public FileEntry(String path, String name, long size, long mtimeMillis) {
            this(path, name, size, mtimeMillis, null, null);
        }

        /** 目录条目判定 (UNPACK_CLEAN 整目录换): size = -1 即目录, 恢复走 mv */
        public boolean directory() {
            return size < 0;
        }
    }

    /** 序列化 (null 输入 → null, 调用方直接落库) */
    public String toJson(List<FileEntry> entries) {
        return JsonUtils.toJson(entries);
    }

    /** 反序列化; null/blank/坏 JSON → null (验账侧按无基线处理) */
    public List<FileEntry> parse(String json) {
        if (json == null || json.isBlank()) {
            return null;
        }
        List<FileEntry> entries = JsonUtils.fromJson(json, new com.fasterxml.jackson.core.type.TypeReference<>() {
        });
        return entries == null || entries.isEmpty() ? null : entries;
    }
}
