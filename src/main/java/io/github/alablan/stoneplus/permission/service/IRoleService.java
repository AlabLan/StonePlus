package io.github.alablan.stoneplus.permission.service;

import io.github.alablan.stoneplus.permission.dto.RoleCreateRequest;
import io.github.alablan.stoneplus.permission.dto.RoleParentsVO;
import io.github.alablan.stoneplus.permission.dto.RoleUpdateRequest;
import io.github.alablan.stoneplus.permission.dto.RoleVO;

import java.util.List;

/**
 * 角色 CRUD (SPEC_PERMISSION_SYSTEM §5) — builtin 保护 + 审计.
 *
 * @author Yanglf
 */
public interface IRoleService {

    List<RoleVO> listAll();

    RoleVO getByCode(String code);

    /** 创建角色 (code 格式与唯一性强校验) + ROLE_CREATE 审计. */
    RoleVO create(RoleCreateRequest req);

    /** 更新角色 (code 不可改; status 可禁用) + ROLE_DISABLE 审计 (禁用时). */
    RoleVO update(String code, RoleUpdateRequest req);

    /**
     * 删除角色 — builtin 拒删; 级联清理该角色的 p/g 策略行并记 ROLE_DELETE 审计.
     */
    void delete(String code);

    /** 角色码是否存在. */
    boolean exists(String code);

    /** 角色父继承集 (v3 块4): g 行 r:{code} → r:{parent}. */
    RoleParentsVO getParents(String code);

    /**
     * 设置角色父继承集 — 全量替换 g 行 (审计 REQUIRES_NEW).
     * <p>
     * 约束: 子角色为 ADMIN 拒改 (ROLE_ADMIN_IMMUTABLE); 父角色含 ADMIN 拒绝
     * (ROLE_ADMIN_INHERIT_FORBIDDEN — 他人继承超管不允许); 成环拒绝 (ROLE_INHERIT_CYCLE).
     */
    RoleParentsVO setParents(String code, List<String> parentCodes);
}
