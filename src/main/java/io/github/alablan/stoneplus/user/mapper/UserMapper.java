package io.github.alablan.stoneplus.user.mapper;

import io.github.alablan.stoneplus.user.entity.User;
import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;

import java.util.List;

/**
 * 用户主表 Mapper.
 * <p>
 * 提供按 username / email / phone 的精确查询 (注册时查重 + 登录时按 username 反查).
 * 登录按 username 走; 修改时按 id / email / phone 查重.
 *
 * @author Yanglf
 */
@Mapper
public interface UserMapper extends BaseMapper<User> {

    @Select("SELECT * FROM user WHERE username = #{username} LIMIT 1")
    User selectByUsername(@Param("username") String username);

    @Select("SELECT * FROM user WHERE email = #{email} LIMIT 1")
    User selectByEmail(@Param("email") String email);

    @Select("SELECT * FROM user WHERE phone = #{phone} LIMIT 1")
    User selectByPhone(@Param("phone") String phone);

    /**
     * 统计绑定了 r:ADMIN 的用户数 — v3 起 UserBootstrap 的幂等判定
     * ("是否存在绑定 r:ADMIN 的用户", 用 g 行查询, 不再看 user.role 列).
     */
    @Select("SELECT COUNT(DISTINCT g_subject) FROM sys_policy WHERE policy_type = 'g' AND g_role = 'r:ADMIN'")
    long countAdminRoleBindings();

    /**
     * 指定用户是否绑定了 r:ADMIN (0/1) — admin 自助改密后删 .admin-password 的判定口径.
     */
    @Select("SELECT COUNT(*) FROM sys_policy WHERE policy_type = 'g' AND g_role = 'r:ADMIN' AND g_subject = #{subject}")
    int countAdminBindingOf(@Param("subject") String gSubject);

    /**
     * 给定角色码集中, sys_role 已存在的数量 — 审批角色多选的合法性强校验 (事务内, 提交前拒绝).
     */
    @Select("""
            <script>
            SELECT COUNT(*) FROM sys_role WHERE code IN
            <foreach collection='codes' item='c' open='(' separator=',' close=')'>#{c}</foreach>
            </script>
            """)
    int countExistingRoleCodes(@Param("codes") List<String> codes);
}
