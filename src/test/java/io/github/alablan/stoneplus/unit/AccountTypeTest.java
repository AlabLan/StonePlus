package io.github.alablan.stoneplus.unit;

import io.github.alablan.stoneplus.host.entity.AccountType;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;

import java.util.stream.Stream;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * {@link AccountType} 矩阵 + 权限语义单元测试.
 * <p>
 * 重点:
 * <ul>
 *   <li>{@link AccountType#getPrivilege} 4 个值严格降序 ROOT(100) > SUDO_NOPASS(80) > SUDO_PASS(60) > NORMAL(0)</li>
 *   <li>{@link AccountType#canOperateOn} 16 个 (self, target) 矩阵 - {@code changePassword} 选 operator 依赖</li>
 *   <li>{@link AccountType#isCanSudo} / {@link AccountType#isSudoRequiresPassword} 4 值</li>
 * </ul>
 *
 * @author Yanglf
 */
class AccountTypeTest {

    // ============== 权限值与排序 ==============

    @Test
    @DisplayName("权限值: ROOT=100 > SUDO_NOPASS=80 > SUDO_PASS=60 > NORMAL=0")
    void privilegeOrdering() {
        assertThat(AccountType.ROOT.getPrivilege()).isEqualTo(100);
        assertThat(AccountType.SUDO_NOPASS.getPrivilege()).isEqualTo(80);
        assertThat(AccountType.SUDO_PASS.getPrivilege()).isEqualTo(60);
        assertThat(AccountType.NORMAL.getPrivilege()).isEqualTo(0);
        // 严格降序
        assertThat(AccountType.ROOT.getPrivilege())
                .isGreaterThan(AccountType.SUDO_NOPASS.getPrivilege());
        assertThat(AccountType.SUDO_NOPASS.getPrivilege())
                .isGreaterThan(AccountType.SUDO_PASS.getPrivilege());
        assertThat(AccountType.SUDO_PASS.getPrivilege())
                .isGreaterThan(AccountType.NORMAL.getPrivilege());
    }

    // ============== canSudo / sudoRequiresPassword ==============

    @Test
    @DisplayName("canSudo: ROOT/SUDO_NOPASS/SUDO_PASS=true, NORMAL=false")
    void canSudo() {
        assertThat(AccountType.ROOT.isCanSudo()).isTrue();
        assertThat(AccountType.SUDO_NOPASS.isCanSudo()).isTrue();
        assertThat(AccountType.SUDO_PASS.isCanSudo()).isTrue();
        assertThat(AccountType.NORMAL.isCanSudo()).isFalse();
    }

    @Test
    @DisplayName("sudoRequiresPassword: ROOT=false, SUDO_NOPASS=true, SUDO_PASS=true, NORMAL=false")
    void sudoRequiresPassword() {
        assertThat(AccountType.ROOT.isSudoRequiresPassword()).isFalse();
        assertThat(AccountType.SUDO_NOPASS.isSudoRequiresPassword()).isTrue();
        assertThat(AccountType.SUDO_PASS.isSudoRequiresPassword()).isTrue();
        assertThat(AccountType.NORMAL.isSudoRequiresPassword()).isFalse();
    }

    // ============== canOperateOn 16 矩阵 ==============

    static Stream<Arguments> canOperateOnMatrix() {
        return Stream.of(
                // ROOT 可改任何人 (包括自己)
                Arguments.of(AccountType.ROOT, "root", "root", true),
                Arguments.of(AccountType.ROOT, "root", "deploy", true),
                Arguments.of(AccountType.ROOT, "root", "alice", true),
                Arguments.of(AccountType.ROOT, "root", "bob", true),

                // SUDO_NOPASS 可改他人, 不可改自己 (避免自锁)
                Arguments.of(AccountType.SUDO_NOPASS, "deploy", "deploy", false),
                Arguments.of(AccountType.SUDO_NOPASS, "deploy", "alice", true),
                Arguments.of(AccountType.SUDO_NOPASS, "deploy", "root", true),
                Arguments.of(AccountType.SUDO_NOPASS, "deploy", "bob", true),

                // SUDO_PASS 同 SUDO_NOPASS 规则
                Arguments.of(AccountType.SUDO_PASS, "deploy", "deploy", false),
                Arguments.of(AccountType.SUDO_PASS, "deploy", "alice", true),
                Arguments.of(AccountType.SUDO_PASS, "deploy", "root", true),
                Arguments.of(AccountType.SUDO_PASS, "deploy", "bob", true),

                // NORMAL 永远不能
                Arguments.of(AccountType.NORMAL, "alice", "alice", false),
                Arguments.of(AccountType.NORMAL, "alice", "root", false),
                Arguments.of(AccountType.NORMAL, "alice", "deploy", false),
                Arguments.of(AccountType.NORMAL, "alice", "bob", false)
        );
    }

    @ParameterizedTest(name = "canOperateOn({0}, target={2}) [self={1}] -> {3}")
    @MethodSource("canOperateOnMatrix")
    @DisplayName("canOperateOn 16 矩阵")
    void canOperateOn(AccountType self, String selfName, String targetName, boolean expected) {
        assertThat(self.canOperateOn(targetName, selfName)).isEqualTo(expected);
    }
}
