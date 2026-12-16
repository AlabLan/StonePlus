package io.github.alablan.stoneplus.user.service;

import io.github.alablan.stoneplus.auth.PasswordEncoder;
import io.github.alablan.stoneplus.config.StonePlusProperties;
import io.github.alablan.stoneplus.permission.entity.SysPolicy;
import io.github.alablan.stoneplus.permission.service.IPolicyService;
import io.github.alablan.stoneplus.user.entity.User;
import io.github.alablan.stoneplus.user.mapper.UserMapper;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * UserBootstrap.seedAdmin 三分支幂等性单测.
 * <p>
 * 背景: 2026-11-05 prod 启动事故 — 老库 (user 表已有 admin, sys_policy 全空)
 * 触发 DuplicateKeyException('admin' for key 'uk_username'). 旧幂等判定只看
 * countAdminRoleBindings(), 对"从未跑过权限种子的老库"必为 false → 必然撞索引.
 * 本测试固化修复后的三分支语义, 防回归.
 * <p>
 * 纯 Mockito 单测: 不走 Spring context、不连 DB; 第四个分支 (密码文件)
 * 真写 logs/.admin-password, 用例级清理.
 */
@ExtendWith(MockitoExtension.class)
class UserBootstrapTest {

    private static final Path PASSWORD_FILE = Paths.get("logs", ".admin-password");

    @Mock
    private UserMapper userMapper;
    @Mock
    private PasswordEncoder passwordEncoder;
    @Mock
    private IPolicyService policyService;

    /** 真实配置对象 (默认值 username=admin / email / phone), 不 mock. */
    private StonePlusProperties properties;
    private UserBootstrap bootstrap;

    @BeforeEach
    void setUp() {
        properties = new StonePlusProperties();
        bootstrap = new UserBootstrap(userMapper, passwordEncoder, properties, policyService);
    }

    @AfterEach
    void cleanUpPasswordFile() throws Exception {
        Files.deleteIfExists(PASSWORD_FILE);
    }

    @Test
    void seedAdmin_skipsEverythingWhenAdminBindingAlreadyExists() {
        when(userMapper.countAdminRoleBindings()).thenReturn(1L);

        bootstrap.seedAdmin();

        // 已初始化库: 连 user 表都不再查 (幂等短路), 绝不写 user / g 行 / 密码文件
        verify(userMapper, never()).selectByUsername(anyString());
        verify(userMapper, never()).insert(any(User.class));
        verify(policyService, never()).insertGIfAbsent(anyString(), anyString());
    }

    @Test
    void seedAdmin_backfillsAdminBindingWhenLegacyUserExists() {
        // 复刻 prod 事故现场: user 表已有 admin, sys_policy 全空 (count = 0)
        User legacy = new User();
        legacy.setId("2093265076122763266");
        legacy.setUsername("admin");
        when(userMapper.countAdminRoleBindings()).thenReturn(0L);
        when(userMapper.selectByUsername("admin")).thenReturn(legacy);

        bootstrap.seedAdmin();

        // 老库升级路径: 只补 g 绑定, 绝不 INSERT user (撞 uk_username 的回归防线)
        verify(userMapper, never()).insert(any(User.class));
        verify(policyService).insertGIfAbsent(
                SysPolicy.userSubject("2093265076122763266"),
                SysPolicy.roleSubject("ADMIN"));
    }

    @Test
    void seedAdmin_createsUserAndBindingForFreshDatabase() throws Exception {
        when(userMapper.countAdminRoleBindings()).thenReturn(0L);
        when(userMapper.selectByUsername("admin")).thenReturn(null);
        when(passwordEncoder.encode(anyString())).thenReturn("bcrypt-hash");

        bootstrap.seedAdmin();

        verify(userMapper).insert(any(User.class));
        // 全新库: user 行 + g 绑定 + 密码文件, 三件套齐全
        // (mock insert 不回填雪花 ID, g_subject 为 "u:null", 用 nullable 匹配)
        verify(policyService).insertGIfAbsent(
                org.mockito.ArgumentMatchers.nullable(String.class),
                org.mockito.ArgumentMatchers.eq("r:ADMIN"));
        assertThat(PASSWORD_FILE).exists();
        String content = Files.readString(PASSWORD_FILE);
        assertThat(content).startsWith("admin:");
    }
}
