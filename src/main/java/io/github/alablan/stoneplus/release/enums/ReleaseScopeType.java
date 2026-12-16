package io.github.alablan.stoneplus.release.enums;

/**
 * 发版范围类型 (release_task.scope_type, SPEC_RELEASE_ROLLBACK §5.1).
 * <p>
 * 范围弹性是向导的选择器, 提交瞬间冻结为 release_item 清单
 * (拓扑后续变动不影响在途单; DISABLED 实例一律排除).
 *
 * @author Yanglf
 */
public enum ReleaseScopeType {
    /** 服务全量 */
    ALL,
    /** 发布单元 = 服务集 × 集群 (SPEC_SERVICE_TOPOLOGY §1 既定) */
    CLUSTER,
    /** 自定义子集 (processIds, 可小到 1 台; 越界校验 30_166) */
    CUSTOM
}
