package io.github.alablan.stoneplus.user.dto.admin;

import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

import java.util.List;

/**
 * 审批注册请求 (SPEC §4.3 POST /admin/users/{id}/approve).
 * <p>
 * v3 契约:
 * <ul>
 *     <li>目标用户 status 必须 = PENDING_APPROVAL → 否则 {@code USER_NOT_PENDING}</li>
 *     <li>{@code roles} 角色码多选 (sys_role 已存在) — <b>禁含 {@code ADMIN}</b>,
 *         否则 {@code USER_CANNOT_APPROVE_TO_ADMIN}; 空列表 = 仅推进状态不授权 (零权限用户)</li>
 *     <li>审批通过 = status→ACTIVE + 写 g 绑定 (事件监听 AFTER_COMMIT 同步)</li>
 * </ul>
 *
 * @author Yanglf
 */
public record ApproveUserRequest(
        @NotNull @Size(max = 16) List<String> roles
) {
    public ApproveUserRequest {
        roles = roles == null ? List.of() : List.copyOf(roles);
    }
}
