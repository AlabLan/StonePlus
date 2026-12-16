package io.github.alablan.stoneplus.release.dto;

import java.util.List;

/**
 * 范围解析出的实例快照 (SPEC_RELEASE_ROLLBACK §5.1) — preview 试算与 BA4 创建冻结
 * 共用的冻结数据源 (I7: 创建时刻实况定格进 release_item 快照列).
 * <p>字段与 release_item 冻结列一一对应 (hostId/ip/username/deployPath/clusterNames),
 * execStart 供落位 execStartWarn 比对.
 *
 * @param processId    process_managed.id (V31 不可变锚点)
 * @param hostId       主机 id (冻结列)
 * @param accountId    账号 id (冻结列)
 * @param processName  进程名 (展示)
 * @param ip           主机 IP 快照
 * @param username     账号快照 (SSH 身份 = ip+username)
 * @param deployPath   部署路径快照
 * @param execStart    启动命令 (落位一致性告警比对源)
 * @param clusterNames 提交时所在集群名数组 (审计展示)
 * @author Yanglf
 */
public record ScopeInstance(
        String processId,
        String hostId,
        String accountId,
        String processName,
        String ip,
        String username,
        String deployPath,
        String execStart,
        List<String> clusterNames
) {

    public ScopeInstance {
        clusterNames = clusterNames == null ? List.of() : List.copyOf(clusterNames);
    }
}
