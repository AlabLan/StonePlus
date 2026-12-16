package io.github.alablan.stoneplus.unit;

import io.github.alablan.stoneplus.host.entity.AccountType;
import io.github.alablan.stoneplus.host.ops.changepassword.ChangePasswordCommands;
import io.github.alablan.stoneplus.support.RemoteFailureKeywords;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * 改密命令字面量 / stdin 构建 / 输出解析单元测试 (SPEC_CHANGE_PASSWORD §1.1 / §1.2).
 * <p>
 * 最重要的一条不变量: <b>命令串里永远不出现密码</b> —— 密码只走 stdin, 而
 * {@code LoggingSshConnection} 记录 command 但不记录 stdin, 于是 commandLog 从根上
 * 不可能泄漏密码 (不依赖任何正则脱敏).
 */
class ChangePasswordCommandsTest {

    // ============== 命令模板 ==============

    @Test
    void chpasswdCommand_threePrefixForms() {
        assertThat(ChangePasswordCommands.buildChpasswdCommand(AccountType.ROOT)).isEqualTo("chpasswd");
        // sudo 模板两份 LC_ALL=C: 前置锁 sudo 自身消息, 后置锁 chpasswd 进程内的 libpam 消息
        assertThat(ChangePasswordCommands.buildChpasswdCommand(AccountType.SUDO_NOPASS))
                .isEqualTo("LC_ALL=C sudo LC_ALL=C chpasswd");
        assertThat(ChangePasswordCommands.buildChpasswdCommand(AccountType.SUDO_PASS))
                .isEqualTo("LC_ALL=C sudo -S LC_ALL=C chpasswd");
    }

    @Test
    void chpasswdCommand_containsNoPassword() {
        // 命令串是固定字面量, 与密码无关 —— 传什么密码都不应该改变它
        assertThat(ChangePasswordCommands.buildChpasswdCommand(AccountType.ROOT)).doesNotContain(":");
    }

    @Test
    void chpasswdInput_singleLine() {
        assertThat(ChangePasswordCommands.buildChpasswdInput("root", "Abcdef1234!x"))
                .isEqualTo("root:Abcdef1234!x\n");
    }

    @Test
    void chpasswdInput_sudoPass_twoLines() {
        // sudo -S 读第一行做认证; 认证通过后 chpasswd 继续读余下的行
        assertThat(ChangePasswordCommands.buildSudoPassChpasswdInput("sudoPwd", "root", "Abcdef1234!x"))
                .isEqualTo("sudoPwd\nroot:Abcdef1234!x\n");
    }

    @Test
    void sudoInput_singleLineWithNewline() {
        assertThat(ChangePasswordCommands.buildSudoInput("pwd")).isEqualTo("pwd\n");
    }

    // ============== 指纹命令 (远端管道内脱敏) ==============

    @Test
    void fingerprintCommand_masksHashRemotely() {
        String cmd = ChangePasswordCommands.buildShadowFingerprintCommand("root", AccountType.ROOT);
        // 必须带 cut -d: -f2 (只取哈希字段) + sha256sum + cut -c1-16 (只出 16 位) ——
        // 裸 getent shadow 的输出是可离线爆破的密码等价物, 绝不允许落 commandLog
        assertThat(cmd).contains("getent shadow").contains("cut -d: -f2")
                .contains("sha256sum").contains("cut -c1-16");
        assertThat(cmd).doesNotContain("getent shadow root\n");
    }

    @Test
    void fingerprintCommand_sudoPrefixByType() {
        assertThat(ChangePasswordCommands.buildShadowFingerprintCommand("u", AccountType.ROOT))
                .startsWith("getent shadow");
        assertThat(ChangePasswordCommands.buildShadowFingerprintCommand("u", AccountType.SUDO_NOPASS))
                .startsWith("LC_ALL=C sudo getent shadow");
        assertThat(ChangePasswordCommands.buildShadowFingerprintCommand("u", AccountType.SUDO_PASS))
                .startsWith("LC_ALL=C sudo -S getent shadow");
    }

    @Test
    void fingerprintCommand_quotesUsernameAgainstInjection() {
        String cmd = ChangePasswordCommands.buildShadowFingerprintCommand(
                "x'; rm -rf /; echo '", AccountType.ROOT);
        assertThat(cmd).contains("'x'\\''; rm -rf /; echo '\\'''");
    }

    // ============== 指纹解析 ==============

    @Test
    void parseFingerprint_takesFirst16Hex() {
        // sha256sum 输出形如 "<64位hex>  -", cut -c1-16 取前 16 位
        assertThat(ChangePasswordCommands.parseShadowFingerprint("0123456789abcdef0123  -\n"))
                .isEqualTo("0123456789abcdef");
    }

    @Test
    void parseFingerprint_emptyInputHashTreatedAsUnavailable() {
        // 陷阱: 管道退出码取自最后的 cut, getent 失败时整条命令仍 exit 0, 且 sha256sum 给出
        // "空输入的哈希" —— 前后两次相同, 会被误读成"指纹未变化". 必须识别成"不可得".
        assertThat(ChangePasswordCommands.parseShadowFingerprint(
                ChangePasswordCommands.EMPTY_INPUT_FINGERPRINT + "  -")).isNull();
    }

    @Test
    void parseFingerprint_rejectsMalformed() {
        assertThat(ChangePasswordCommands.parseShadowFingerprint(null)).isNull();
        assertThat(ChangePasswordCommands.parseShadowFingerprint("")).isNull();
        assertThat(ChangePasswordCommands.parseShadowFingerprint("abc")).isNull();          // 太短
        assertThat(ChangePasswordCommands.parseShadowFingerprint("zzzzzzzzzzzzzzzz")).isNull(); // 非 hex
    }

    // ============== 失败判定 (已收口到 RemoteFailureKeywords) ==============

    @Test
    void sudoAuthFailure_keywords() {
        assertThat(RemoteFailureKeywords.isSudoAuthFailure("sudo: 1 incorrect password attempt")).isTrue();
        assertThat(RemoteFailureKeywords.isSudoAuthFailure("Sorry, try again.")).isTrue();
        assertThat(RemoteFailureKeywords.isSudoAuthFailure("chpasswd: line 1: user does not exist")).isFalse();
        assertThat(RemoteFailureKeywords.isSudoAuthFailure(null)).isFalse();
    }

    @Test
    void passwordPolicyRejection_keywords() {
        // 远端 PAM 更严时的两类文案 —— 命中后文案要指向"主机侧策略", 否则用户会反复重试同一个值
        assertThat(RemoteFailureKeywords.isChpasswdPolicyRejection("BAD PASSWORD: it is too short")).isTrue();
        assertThat(RemoteFailureKeywords.isChpasswdPolicyRejection("chpasswd: pam_chauthtok() failed")).isTrue();
        assertThat(RemoteFailureKeywords.isChpasswdPolicyRejection("chpasswd: line 1: user does not exist"))
                .isFalse();
        assertThat(RemoteFailureKeywords.isChpasswdPolicyRejection(null)).isFalse();
    }

    @Test
    void chpasswdFailure_isSupersetOfPolicyRejection() {
        // isChpasswdFailure 给 resetExpiry 的"exit 0 但 stderr 有话说"用: 策略拒绝词汇 + 通用 failure
        assertThat(RemoteFailureKeywords.isChpasswdFailure("chpasswd: PAM: Authentication failure")).isTrue();
        assertThat(RemoteFailureKeywords.isChpasswdFailure("BAD PASSWORD: it is too short")).isTrue();
        assertThat(RemoteFailureKeywords.isChpasswdFailure("")).isFalse();
        assertThat(RemoteFailureKeywords.isChpasswdFailure(null)).isFalse();
    }

    @Test
    void chpasswdStdinMisaligned_keywords() {
        // sudo 没消费密码行 → chpasswd 把 sudo 密码行 (无冒号) 当输入 → 喂法翻转重试的触发签名
        assertThat(RemoteFailureKeywords.isChpasswdStdinMisaligned(
                "chpasswd: line 1: missing new password\nchpasswd: error detected, changes ignored")).isTrue();
        assertThat(RemoteFailureKeywords.isChpasswdStdinMisaligned("user 'ghost' does not exist")).isFalse();
        assertThat(RemoteFailureKeywords.isChpasswdStdinMisaligned("BAD PASSWORD: it is too short")).isFalse();
        assertThat(RemoteFailureKeywords.isChpasswdStdinMisaligned(null)).isFalse();
    }

    @Test
    void chageListCommand_reusesResetExpiryLiterals() {
        // 这条命令 sudo 前后各一份 LC_ALL=C: 前置锁 sudo 自身消息, 后置锁 chage 输出
        // (stdout 交 ChageOutputParser 解析 — 中文 locale 下标签/never/日期/冒号全变)
        assertThat(ChangePasswordCommands.buildChageListCommand("u", AccountType.ROOT))
                .isEqualTo("LC_ALL=C chage -l u");
        assertThat(ChangePasswordCommands.buildChageListCommand("u", AccountType.SUDO_PASS))
                .isEqualTo("LC_ALL=C sudo -S LC_ALL=C chage -l u");
    }
}
