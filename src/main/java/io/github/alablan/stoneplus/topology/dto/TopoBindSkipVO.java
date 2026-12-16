package io.github.alablan.stoneplus.topology.dto;

/** 批量绑定行级跳过明细 (镜像 ProcessBatchSkipVO: reason 为用户可读文案). */
public record TopoBindSkipVO(String processId, String name, String reason) {
}
