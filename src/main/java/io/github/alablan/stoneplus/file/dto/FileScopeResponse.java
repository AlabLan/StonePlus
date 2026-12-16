package io.github.alablan.stoneplus.file.dto;

/**
 * GET /files/scope 响应 — 入口根目录解析结果.
 *
 * @param root           根目录 (canonical 后)
 * @param allowEscape    是否允许越界 (主机入口 true / 服务入口 false)
 * @param kind           入口类型
 * @param homeUnresolved 主机入口下 home 解析失败降级为 "/", 前端提示"无法确定 home 目录"
 * @author Yanglf
 */
public record FileScopeResponse(
        String root,
        boolean allowEscape,
        ScopeKind kind,
        boolean homeUnresolved
) {
}
