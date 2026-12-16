package io.github.alablan.stoneplus.permission.service;

import io.github.alablan.stoneplus.permission.dto.DraftDiffVO;
import io.github.alablan.stoneplus.permission.dto.DraftPolicyLine;
import io.github.alablan.stoneplus.permission.dto.DraftStateVO;
import io.github.alablan.stoneplus.permission.dto.PublishResultVO;
import io.github.alablan.stoneplus.permission.dto.RoleGrantsVO;
import io.github.alablan.stoneplus.permission.dto.SnapshotVO;
import io.github.alablan.stoneplus.permission.entity.SysPolicy;

import java.util.List;
import java.util.Map;

/**
 * 策略行服务 (SPEC_PERMISSION_SYSTEM §4) — Phase 2: 草稿(整集工作副本)/发布/快照/恢复.
 * <p>
 * 语义 (D8/D9/D10):
 * <ul>
 *     <li>草稿 = 生效 p 集的完整工作副本 (仅 p; g 恒 PUBLISHED 直改直生效, D10)</li>
 *     <li>首次编辑自动克隆 PUBLISHED→草稿区 (幂等); 草稿集带乐观锁 token 防并发覆盖</li>
 *     <li>发布 = 单事务原子全量替换 (发布前快照→替换→新快照 is_head→提交后 reload)</li>
 *     <li>恢复快照 = 恢复到草稿区, 须人工再发布</li>
 * </ul>
 * PUBLISHED 集唯一性 {@code (policy_type, sub_code, obj_code, rule_expr, eft)} 在此强校验,
 * 重复拒绝 {@code POLICY_DUPLICATE}.
 *
 * @author Yanglf
 */
public interface IPolicyService {

    /** 全部 PUBLISHED 行 (p+g, Adapter 数据源的 Service 镜像). */
    List<SysPolicy> listAllPublished();

    /** PUBLISHED p 行. */
    List<SysPolicy> listPublishedP();

    /** catalog 树用: obj_code → 授权角色码列表 (PUBLISHED p 行, 通配按其字面值归属). */
    Map<String, List<String>> publishedGrantMapByObj();

    // ============ grants (Phase 2: 草稿口径) ============

    /** 某角色的授权 (obj_code 集合): 草稿存在时取草稿口径并回 hasDraft=true, 否则 PUBLISHED. */
    RoleGrantsVO getRoleGrants(String roleCode);

    /**
     * 写角色授权集 (写=写草稿区): 首次编辑自动克隆生效集→草稿,
     * 差集替换该角色草稿行, 权限点编码校验, GRANT_UPDATE 审计 (scope=DRAFT).
     * <b>不 reload Enforcer</b> — 草稿不影响运行时判定, 生效须走 {@link #publish()}.
     */
    RoleGrantsVO updateRoleGrants(String roleCode, List<String> permCodes);

    // ============ 草稿 (D8 整集草稿) ============

    /** 草稿 vs 生效 diff + 乐观锁 token. */
    DraftDiffVO draftDiff();

    /** 当前草稿区的乐观锁 token (无草稿 = "EMPTY"; Policy Inspector 视图用, 只读). */
    String currentDraftToken();

    /**
     * 当前草稿口径完整 p 行集 (GET /draft/lines): 草稿优先, 无草稿回退 PUBLISHED —
     * 前端整集重构后提交 {@link #saveDraft(List, String)} 的源视图;
     * 行 DTO 回带 conditionJson 原文 (反序列化回语法树, D11 双字段制).
     */
    List<DraftPolicyLine> listDraftLines();

    /** 整集覆盖草稿区 (需 expectedToken 乐观锁; 首次自动克隆). */
    DraftStateVO saveDraft(List<DraftPolicyLine> policies, String expectedToken);

    /** 丢弃草稿 (清空草稿区). */
    DraftStateVO discardDraft();

    // ============ 发布 / 快照 / 恢复 ============

    /**
     * 发布 (单事务): 发布前自动快照 → 原子全量替换 PUBLISHED p 集 →
     * 新快照 is_head → 提交后 reload Enforcer → PUBLISH 审计.
     * 兼容重载 — 等价于 {@link #publish(String) publish(null)}.
     */
    PublishResultVO publish();

    /**
     * 带备注发布 (Policy Inspector PV8/PV9): remark 非空时覆盖新 head 快照 description,
     * 并无条件写入 PUBLISH 审计 detail["remark"] (checksum 去重吞新快照行时仍在审计留痕);
     * head 快照 name = "发布 {operator} +{增} −{删}" (内容级计数).
     */
    PublishResultVO publish(String remark);

    List<SnapshotVO> listSnapshots();

    /**
     * 手动创建快照 (Policy Inspector PV10): 对当前 PUBLISHED 建 head=false 快照
     * (kind=MANUAL, checksum 同内容去重复用行 id); name 缺省自动生成;
     * + SNAPSHOT_CREATE 审计.
     */
    SnapshotVO createManualSnapshot(String name, String description);

    /**
     * 编辑快照备注 (Policy Inspector PV11): 仅 name/description 可变 (null = 不改),
     * snapshot_data/checksum 任何路径禁改; 不存在 → SNAPSHOT_NOT_FOUND;
     * + SNAPSHOT_REMARK 审计 (before/after).
     */
    SnapshotVO updateSnapshotMeta(String snapshotId, String name, String description);

    /** 恢复快照到草稿区 (D9 不直接生效); 返回恢复后的草稿状态. */
    DraftStateVO restoreSnapshot(String snapshotId);

    // ============ 低层幂等原语 (Seed / UserRoleBinding / Simulation 复用) ============

    boolean pExists(String subCode, String objCode);

    /** 幂等插 PUBLISHED p 行 (no_rule / allow); 已存在返回 null, 否则返回新行. */
    SysPolicy insertPIfAbsent(String subCode, String objCode);

    boolean gExists(String gSubject, String gRole);

    /** 幂等插 g 行 (恒 PUBLISHED, D10); 已存在返回 null, 否则返回新行. */
    SysPolicy insertGIfAbsent(String gSubject, String gRole);

    /** 删除指定 g 边; 返回删除行数. */
    int deleteG(String gSubject, String gRole);

    /** 列出某 g_subject 的全部绑定角色 (r:{code} 字面值). */
    List<String> listGRolesOf(String gSubject);

    /** 草稿区 p 行 (仿真 DRAFT scope 用; 无草稿返回空表). */
    List<SysPolicy> listDraftP();

    /** PUBLISHED g 行 (仿真 DRAFT scope 需叠加 g 数据源, g 不进草稿). */
    List<SysPolicy> listPublishedG();
}
