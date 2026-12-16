package io.github.alablan.stoneplus.topology.dto;

import io.github.alablan.stoneplus.process.dto.PortBinding;
import io.github.alablan.stoneplus.process.entity.ProcessBusinessState;
import io.github.alablan.stoneplus.topology.entity.TopoInstanceStatus;

import java.time.Instant;
import java.util.List;

/**
 * 拓扑实例 VO — 候选列表 / 实例分页 / 批量加入页共用 (同一联表投影).
 * <p>
 * 未绑行: id / serviceId / serviceName 为 null, 绑定信息照常展示但前端锁定勾选;
 * clusterIds / clusterNames 只对已绑行非空.
 * <p>
 * processStartTime / listeningPorts 透传进程身份字段 (已运行 / 监听端口列, 口径与通用服务清单一致):
 * listeningPorts 三态 null = 未采集/未知 (旧格式解析失败同样兜底 null), 只对业务态 ACTIVE 的行有展示意义.
 * <p>
 * labelIds 透传服务标签 (批量加入页/详情实例表辅助判断归属, 口径同 process_managed 的 labelIds 列),
 * 批量回填防 N+1, 未绑行照常携带 (标签属于进程锚点, 与绑定无关).
 * <p>
 * 尾段 mainPid/execStart/execStop/debugRunning/lastMatchCount/lastHealthCheckAt 透传进程身份与
 * 状态字段 (口径同 ProcessManagedVO 同名列): 前三者供通用启停确认层展示真实策略 (ProcessActionTarget
 * 四元的其余一元是 processName), 后三者供状态角标 (DEBUG / 候选 N) 与最近探活列.
 */
public record TopoInstanceVO(String id, String serviceId, String serviceName, String processId,
        String processName, String ip, String username, String deployPath,
        ProcessBusinessState businessState, TopoInstanceStatus status, String remark,
        List<String> clusterIds, List<String> clusterNames, List<String> labelIds,
        Instant createTime, Instant updateTime, Instant processStartTime, List<PortBinding> listeningPorts,
        Integer mainPid, String execStart, String execStop,
        Boolean debugRunning, Integer lastMatchCount, Instant lastHealthCheckAt) {

    public TopoInstanceVO {
        clusterIds = clusterIds == null ? List.of() : List.copyOf(clusterIds);
        clusterNames = clusterNames == null ? List.of() : List.copyOf(clusterNames);
        labelIds = labelIds == null ? List.of() : List.copyOf(labelIds);
        listeningPorts = listeningPorts == null ? null : List.copyOf(listeningPorts);
    }
}
