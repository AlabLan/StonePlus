package io.github.alablan.stoneplus.file.elevated;

import io.github.alablan.stoneplus.host.entity.AccountType;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * {@link SudoCommands} 单测 — 锁命令字面量.
 * <p>
 * 这些字符串一旦漂移, 后果是"在 root 身份下执行了别的东西", 所以逐条钉死:
 * 提权前缀 / stdin 载荷 / NUL 分隔的 printf 格式 / 位置参数式写入脚本 / 上限截断.
 *
 * @author Yanglf
 */
class SudoCommandsTest {

    @Test
    void prefix_matchesAccountType() {
        assertThat(SudoCommands.prefix(AccountType.ROOT)).isEmpty();
        // LC_ALL=C 前置贴 sudo: 锁 sudo 自身消息 (中文主机下 SudoSession 靠英文关键词分类 30_126/30_125/30_127)
        assertThat(SudoCommands.prefix(AccountType.SUDO_NOPASS)).isEqualTo("LC_ALL=C sudo -n -p '' ");
        assertThat(SudoCommands.prefix(AccountType.SUDO_PASS)).isEqualTo("LC_ALL=C sudo -S -p '' ");
    }

    @Test
    void prefix_normalOrNull_isEmpty_notNull() {
        // NORMAL 不该走到这里 (30_125 已拦), 但拼接绝不能产出 null 造成命令变形
        assertThat(SudoCommands.prefix(AccountType.NORMAL)).isEmpty();
        assertThat(SudoCommands.prefix(null)).isEmpty();
    }

    @Test
    void needsPasswordStdin_onlySudoPass() {
        assertThat(SudoCommands.needsPasswordOnStdin(AccountType.SUDO_PASS)).isTrue();
        assertThat(SudoCommands.needsPasswordOnStdin(AccountType.SUDO_NOPASS)).isFalse();
        assertThat(SudoCommands.needsPasswordOnStdin(AccountType.ROOT)).isFalse();
        assertThat(SudoCommands.needsPasswordOnStdin(AccountType.NORMAL)).isFalse();
    }

    @Test
    void sudoStdin_endsWithNewline() {
        // sudo 按行读密码, 少了换行它会一直等 → 表现为超时
        assertThat(SudoCommands.sudoStdin("p@ss w0rd")).isEqualTo("p@ss w0rd\n");
    }

    @Test
    void readlinkF_quotesPath() {
        assertThat(SudoCommands.readlinkF("/etc/ssh/sshd_config"))
                .isEqualTo("readlink -f -- '/etc/ssh/sshd_config'");
    }

    @Test
    void readlinkF_escapesSingleQuote() {
        // 路径里带单引号不能截断命令 — POSIX 结束引号 + 转义 + 重新开始引号
        assertThat(SudoCommands.readlinkF("/tmp/it's here"))
                .isEqualTo("readlink -f -- '/tmp/it'\\''s here'");
    }

    @Test
    void readPrefix_capsBytes() {
        assertThat(SudoCommands.readPrefix("/var/log/app.log", 5_242_881L))
                .isEqualTo("head -c 5242881 -- '/var/log/app.log'");
    }

    @Test
    void readRange_offsetIsOneBasedAndHeadCapsOutput() {
        // tail 的 +N 是 1-based (N = offset + 1); head -c 必须带 —— stdout 在 JVM 端
        // 全量缓冲, 没有 head 截断一个小 offset 就能把 10GB 拉进堆
        assertThat(SudoCommands.readRange("/var/log/app.log", 1_048_576L, 262_144))
                .isEqualTo("tail -c +1048577 -- '/var/log/app.log' | head -c 262144");
    }

    @Test
    void readRange_zeroOffsetIsWholeFileStillCapped() {
        // 全文件窗口 (小文件) 也必须封顶 — 原语对任意 offset 诚实
        assertThat(SudoCommands.readRange("/tmp/a", 0L, 10))
                .isEqualTo("tail -c +1 -- '/tmp/a' | head -c 10");
    }

    @Test
    void readRange_quotesPath() {
        // 路径带单引号: POSIX 结束引号 + 转义 + 重新开始引号 (与 readlinkF 同一套)
        assertThat(SudoCommands.readRange("/tmp/it's here", 5L, 10))
                .isEqualTo("tail -c +6 -- '/tmp/it'\\''s here' | head -c 10");
    }

    @Test
    void md5_and_mimeEncoding_useSameCommandsAsPlainChannel() {
        assertThat(SudoCommands.md5("/etc/passwd")).isEqualTo("md5sum -- '/etc/passwd'");
        assertThat(SudoCommands.mimeEncoding("/etc/passwd"))
                .isEqualTo("file -b --mime-encoding -- '/etc/passwd'");
    }

    @Test
    void listDir_isNulSeparatedAndByteCapped() {
        String cmd = SudoCommands.listDir("/root", 1024L);

        assertThat(cmd).startsWith("find -P '/root' -mindepth 1 -maxdepth 1 -printf ");
        // 7 个字段全部 NUL 分隔, 末尾也有分隔符 (解析侧据此判断记录完整性)
        assertThat(cmd).contains("'%f\\0%y\\0%s\\0%u\\0%g\\0%T@\\0%m\\0'");
        assertThat(cmd).endsWith("2>/dev/null | head -c 1024");
    }

    @Test
    void statPath_isSinglePathWithMaxdepthZero() {
        assertThat(SudoCommands.statPath("/etc/ssh/sshd_config"))
                .isEqualTo("find -P '/etc/ssh/sshd_config' -maxdepth 0 -printf "
                        + "'%f\\0%y\\0%s\\0%u\\0%g\\0%T@\\0%m\\0' 2>/dev/null");
    }

    @Test
    void mktempDir_usesUnpredictableTemplate() {
        // 0700 + 随机名是唯一挡住 /tmp 预置软链攻击的东西
        assertThat(SudoCommands.mktempDir()).isEqualTo("mktemp -d /tmp/stone-plus-sudo-XXXXXX");
    }

    @Test
    void overwriteFrom_passesPathsAsPositionalArgs() {
        String cmd = SudoCommands.overwriteFrom("/tmp/d/payload", "/etc/ssh/sshd_config");

        // 路径走 $1/$2 而不是拼进脚本串: 脚本内容恒定, 断掉一切注入路径
        assertThat(cmd).isEqualTo(
                "sh -c 'cat -- \"$1\" > \"$2\"' stone-plus '/tmp/d/payload' '/etc/ssh/sshd_config'");
    }

    @Test
    void overwriteFrom_keepsRedirectionNotCopy() {
        // > 是原地截断 (保 inode / 属主 / 权限位); cp / tee / 删了重建都会改变这些属性
        assertThat(SudoCommands.overwriteFrom("/tmp/a", "/etc/b")).contains("> \"$2\"");
        assertThat(SudoCommands.overwriteFrom("/tmp/a", "/etc/b")).doesNotContain(" cp ");
    }

    @Test
    void removeTree_quotesDir() {
        assertThat(SudoCommands.removeTree("/tmp/stone-plus-sudo-Ab12"))
                .isEqualTo("rm -rf -- '/tmp/stone-plus-sudo-Ab12'");
    }

    @Test
    void testDirectory_quotesPath() {
        assertThat(SudoCommands.testDirectory("/root")).isEqualTo("test -d -- '/root'");
    }
}
