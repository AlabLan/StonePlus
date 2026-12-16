package io.github.alablan.stoneplus.topology.dto;

import jakarta.validation.constraints.NotEmpty;

import java.util.List;

/** 批量解绑 Request (删 topo_instance + 级联清成员关系). */
public record TopoUnbindRequest(
        @NotEmpty List<String> instanceIds) {
}
