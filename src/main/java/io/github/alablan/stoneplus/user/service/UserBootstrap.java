package io.github.alablan.stoneplus.user.service;

import io.github.alablan.stoneplus.auth.PasswordEncoder;
import io.github.alablan.stoneplus.config.StonePlusProperties;
import io.github.alablan.stoneplus.permission.constant.BuiltinRoles;
import io.github.alablan.stoneplus.permission.entity.SysPolicy;
import io.github.alablan.stoneplus.permission.service.IPolicyService;
import io.github.alablan.stoneplus.user.entity.User;
import io.github.alablan.stoneplus.user.entity.UserStatus;
import io.github.alablan.stoneplus.user.mapper.UserMapper;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.context.annotation.Profile;
import org.springframework.core.annotation.Order;
import org.springframework.stereotype.Component;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.nio.file.attribute.PosixFilePermission;
import java.nio.file.attribute.PosixFilePermissions;
import java.security.SecureRandom;
import java.util.Base64;
import java.util.Set;

/**
 * 种子 admin (SPEC §8.3).
 * <p>
 * 启动时执行 (三分支, 前两个命中即返回):
 * <ol>
 *     <li>查"是否存在绑定 {@code r:ADMIN} 的用户" (v3: g 行查询, user.role 列已退役);
 *         存在 → 直接 return (幂等, 不重置; 防覆盖 admin 改过的密码)</li>
 *     <li>无 ADMIN 绑定但 user 表已有同名种子用户 (老库升级: 从未跑过权限种子,
 *         sys_policy 全空) → 只补 g 行 {@code u:{id}→r:ADMIN}, 不 INSERT user
 *         (否则撞 {@code uk_username} 唯一索引, SpringApplication 直接挂)</li>
 *     <li>全新库 → {@code SecureRandom.nextBytes(16)} → Base64 → 24 字符密码;
 *         BCrypt 编码后存 user 表 (status=ACTIVE) + 落 g 行 {@code u:{id}→r:ADMIN};
 *         明文密码落 {@code logs/.admin-password} (chmod 600) + log.warn banner</li>
 * </ol>
 * <p>
 * 幂等保证: 以"DB 里有 ADMIN 绑定"为准, 文件状态仅辅助; 三分支各自可重入.
 * <p>
 * 删除时机: admin 自己改密成功后由 {@link UserServiceImpl#changePassword} 联动
 * 调 {@link #deletePasswordFile()}; admin 重置别人密码**不**删 (重置语义).
 * <p>
 * 测试 profile 关闭 — IT 用例自己 seed admin, 避免 ApplicationRunner 自动建 + cleanupTables truncate 来回 race.
 *
 * @author Yanglf
 */
@Slf4j
@Component
@Profile("!test")
@Order(Integer.MIN_VALUE + 10)
@RequiredArgsConstructor
public class UserBootstrap implements ApplicationRunner {

    private static final SecureRandom RANDOM = new SecureRandom();
    private static final int PASSWORD_BYTES = 16;
    /** 24 字符 Base64 (16 字节) — 足够安全且可读 */
    private static final Path ADMIN_PASSWORD_FILE = Paths.get("logs", ".admin-password");

    private final UserMapper userMapper;
    private final PasswordEncoder passwordEncoder;
    private final StonePlusProperties properties;
    /** v3: 首个 admin 的 g 绑定 (u:{id}→r:ADMIN) 经 permission 低层原语落库 */
    private final IPolicyService policyService;

    @Override
    public void run(ApplicationArguments args) {
        seedAdmin();
    }

    /**
     * 幂等 seed — 暴露 public 让测试可显式调 (不走 ApplicationRunner).
     * <p>
     * DB 已有 ADMIN → return; 否则生成随机密码 + 落盘 + banner.
     */
    public void seedAdmin() {
        StonePlusProperties.Auth.SeedAdmin seed = properties.getAuth().getSeedAdmin();
        if (userMapper.countAdminRoleBindings() > 0) {
            log.info("[bootstrap] ADMIN 绑定已存在, 跳过种子 (幂等)");
            return;
        }
        // 老库升级路径: user 表已有同名用户但从未跑过权限种子 (sys_policy 全空) —
        // 只补 r:ADMIN g 绑定, 绝不 INSERT (否则撞 uk_username 唯一索引, 启动失败)
        User existing = userMapper.selectByUsername(seed.getUsername());
        if (existing != null) {
            policyService.insertGIfAbsent(SysPolicy.userSubject(existing.getId()),
                    SysPolicy.roleSubject(BuiltinRoles.ADMIN));
            log.warn("[bootstrap] 存量用户 {} (id={}) 无 r:ADMIN 绑定, 已补绑 (老库升级路径, 密码不变)",
                    seed.getUsername(), existing.getId());
            return;
        }
        String password = generatePassword();

        User admin = new User();
        admin.setUsername(seed.getUsername());
        admin.setPasswordHash(passwordEncoder.encode(password));
        admin.setEmail(seed.getEmail().toLowerCase());
        admin.setPhone(seed.getPhone());
        admin.setStatus(UserStatus.ACTIVE);
        // createTime / createBy / updateTime / updateBy 由 AuditFillHandler 自动填
        userMapper.insert(admin);
        // v3: 超管身份唯一落在 g 绑定 (本 Runner @Order 早于权限种子, g 行无需等 sys_role ADMIN 定义)
        policyService.insertGIfAbsent(SysPolicy.userSubject(admin.getId()), SysPolicy.roleSubject(BuiltinRoles.ADMIN));

        writePasswordFile(seed.getUsername(), password);

        log.warn("\n" +
                        "================================================================\n" +
                        " BOOTSTRAP ADMIN PASSWORD GENERATED\n" +
                        "   username : {}\n" +
                        "   password : {}\n" +
                        "   file     : logs/.admin-password\n" +
                        " Please login now and change the password immediately.\n" +
                        " This password will NOT be shown again in subsequent restarts.\n" +
                        "================================================================",
                seed.getUsername(), password);
    }

    /** 16 字节 SecureRandom → 24 字符 Base64 URL-safe (无 padding). */
    private String generatePassword() {
        byte[] bytes = new byte[PASSWORD_BYTES];
        RANDOM.nextBytes(bytes);
        return Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
    }

    /** 写 logs/.admin-password (chmod 600). 失败 log.error 不影响主流程 (文件是辅助标记). */
    private void writePasswordFile(String username, String password) {
        try {
            Files.createDirectories(ADMIN_PASSWORD_FILE.getParent());
            String content = username + ":" + password + "\n";
            Files.writeString(ADMIN_PASSWORD_FILE, content, StandardCharsets.UTF_8);
            try {
                Set<PosixFilePermission> perms = PosixFilePermissions.fromString("rw-------");
                Files.setPosixFilePermissions(ADMIN_PASSWORD_FILE, perms);
            } catch (UnsupportedOperationException e) {
                // Windows / 某些 FS 不支持 POSIX 权限, 跳过
                log.debug("[bootstrap] 非 POSIX 文件系统, 跳过 chmod 600");
            }
        } catch (Exception e) {
            log.error("[bootstrap] 写 .admin-password 文件失败 (admin 已创建, 不影响)", e);
        }
    }

    /**
     * 删除 logs/.admin-password — admin 自助改密成功后由 {@link UserServiceImpl#changePassword} 调.
     * <p>
     * 失败 log.warn 不抛异常: 文件是辅助标记, 删失败不影响改密主流程.
     */
    public static void deletePasswordFile() {
        try {
            boolean deleted = Files.deleteIfExists(ADMIN_PASSWORD_FILE);
            if (deleted) {
                log.info("[bootstrap] 已删除 logs/.admin-password (admin 完成首次改密)");
            }
        } catch (Exception e) {
            log.warn("[bootstrap] 删除 .admin-password 失败 (不影响主流程)", e);
        }
    }
}