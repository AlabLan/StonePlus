package io.github.alablan.stoneplus.distribution.dto;

/**
 * 文件分发行详情 VO — 行全量字段 + 命令日志 (JSON 字符串, 前端解析渲染).
 *
 * @author Yanglf
 */
public record FileDistRowDetailVO(FileDistRowVO row, String commandLog) {
}
