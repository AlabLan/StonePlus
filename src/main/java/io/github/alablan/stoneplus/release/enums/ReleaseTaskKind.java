package io.github.alablan.stoneplus.release.enums;

/**
 * 发布单类型 (release_task.kind, SPEC_RELEASE_ROLLBACK §0/§7).
 * <p>
 * 回滚 = 反向发版: 一张 {@code kind=ROLLBACK} 的发布单, 与正向发版
 * 共用同一引擎、同一状态机、同一审计, 不另设回滚通道.
 *
 * @author Yanglf
 */
public enum ReleaseTaskKind {
    /** 正向发版 */
    DEPLOY,
    /** 回滚单 (to = 源单 from; 复用源 item 的 placement_json, pattern 对称) */
    ROLLBACK
}
