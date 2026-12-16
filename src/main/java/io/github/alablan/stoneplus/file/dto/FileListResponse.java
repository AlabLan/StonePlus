package io.github.alablan.stoneplus.file.dto;

import java.util.List;

/**
 * GET /files/list 响应 (SPEC_FILE_MANAGEMENT §6.2).
 *
 * @param root             本次入口根目录
 * @param allowEscape      是否允许越界
 * @param breadcrumbs      逐级路径 (前端直接渲染面包屑)
 * @param entries          条目 (目录优先, 其次按名称)
 * @param totalCount       服务端遍历到的条目总数 (不含 . / ..)
 * @param truncated        超出单目录上限被截断 — 前端必须提示"目录过大, 仅显示前 N 项"
 * @param estimatedTotal   估计的全量条目数 (SPEC §11.1.2): 未截断时 = totalCount; 截断时 = max(totalCount, listEntryLimit).
 *                         v1 不做精确统计 (走 shell 慢), 用户看到 ≥ 列表上限 时知道"实际可能更多",
 *                         引导"全量搜索请使用终端 find 命令".
 * @author Yanglf
 */
public record FileListResponse(
        String root,
        boolean allowEscape,
        List<String> breadcrumbs,
        List<FileEntry> entries,
        int totalCount,
        boolean truncated,
        int estimatedTotal
) {
}
