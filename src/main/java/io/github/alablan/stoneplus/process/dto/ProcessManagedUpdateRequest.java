package io.github.alablan.stoneplus.process.dto;

import io.github.alablan.stoneplus.process.entity.ProcessEntryMode;
import jakarta.validation.constraints.Size;

import java.util.List;

/**
 * 更新进程纳管 Request.
 * <p>
 * 字段白名单: 实际可改 {@code name} / {@code entryMode} / {@code execStart} / {@code execStop}
 * 4 项. {@code deployPath} 保留字段但 <strong>只读 (V31, 2026-11-07)</strong> — 路径是实例
 * 物理身份 (host_id, account_id, deploy_path) 三元组的一部分, 与 hostId / accountId 同类不可改:
 * Service 层判等, 值不同抛 {@code 30_087} (改归属或迁移目录 = 删除后重新纳管)。
 * 字段刻意不删 — 删掉会让调用方误以为"传了被忽略", 显式拒绝比静默忽略诚实。
 * <p>
 * <strong>特征不在本接口的白名单里 (v2, 2026-09-22 收口)</strong> — 特征写入走唯一专用端点
 * {@code PUT /process/{id}/match-patterns} (结构校验 + SSH 再匹 + lastMatchCount 审计).
 * 此前 update 曾接受 matchPatterns 但前端从未使用 (编辑对话框不带特征字段), 属潜在后门, 已删除.
 * <p>
 * 所有字段可选; null 字段走 MyBatis-Plus 全局 {@code NOT_NULL} 策略 (等价于"该字段不动").
 * <p>
 * <strong>{@code name}</strong> (v4, 2026-09-01): 允许改名 — 服务名只是展示用, 业务关联全部按
 * {@code processId} 走; Service 层校验「同 host 同账号下唯一 (V26 收窄, 排除自身)」+ 非空.
 * <p>
 * <strong>勘误 (V31)</strong>: 此处曾写"{@code execStart} / {@code execStop} 允许传 {@code null}
 * 清空 (字段策略 Always)" — 不实。实体两字段未挂 {@code ALWAYS}, 全局 {@code update-strategy:
 * NOT_NULL} 下传 {@code null} 不生成 SET 子句, 实际语义是"不带即不动", <strong>清空做不到</strong>
 * (真要支持需补 {@code FieldStrategy.ALWAYS} 或手写 SQL, 单独立项)。
 *
 * @author Yanglf
 */
public record ProcessManagedUpdateRequest(
        @Size(max = 128) String name,
        ProcessEntryMode entryMode,
        @Size(max = 512) String deployPath,
        String execStart,
        String execStop
) {}
