package io.github.alablan.stoneplus.file.service;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * POSIX 9 位权限工具单元测试 (SPEC_FILE_MANAGEMENT §1.3.3 缺口 5).
 *
 * @author Yanglf
 */
class PosixPermissionsTest {

    @Test
    void permBitsStripTypeBits() {
        // 0100644 (regular file) → 0644
        assertThat(PosixPermissions.permBits(0100644)).isEqualTo(0644);
        // 0040755 (directory) → 0755
        assertThat(PosixPermissions.permBits(0040755)).isEqualTo(0755);
    }

    @Test
    void toDisplayBuildsLsStyleString() {
        assertThat(PosixPermissions.toDisplay('-', 0644)).isEqualTo("-rw-r--r--");
        assertThat(PosixPermissions.toDisplay('d', 0755)).isEqualTo("drwxr-xr-x");
        assertThat(PosixPermissions.toDisplay('l', 0777)).isEqualTo("lrwxrwxrwx");
        assertThat(PosixPermissions.toDisplay('-', 0600)).isEqualTo("-rw-------");
        assertThat(PosixPermissions.toDisplay('-', 0)).isEqualTo("----------");
    }

    @Test
    void parseOctalAcceptsThreeAndFourDigitForms() {
        assertThat(PosixPermissions.parseOctal("644")).isEqualTo(0644);
        assertThat(PosixPermissions.parseOctal("0755")).isEqualTo(0755);
        assertThat(PosixPermissions.parseOctal(" 600 ")).isEqualTo(0600);
    }

    @Test
    void parseOctalRejectsInvalid() {
        assertThat(PosixPermissions.parseOctal(null)).isEqualTo(-1);
        assertThat(PosixPermissions.parseOctal("")).isEqualTo(-1);
        assertThat(PosixPermissions.parseOctal("abc")).isEqualTo(-1);
        assertThat(PosixPermissions.parseOctal("999")).isEqualTo(-1);
        assertThat(PosixPermissions.parseOctal("12345")).isEqualTo(-1);
        assertThat(PosixPermissions.parseOctal("64")).isEqualTo(-1);
    }

    @Test
    void toOctalRoundTrips() {
        assertThat(PosixPermissions.toOctal(0644)).isEqualTo("644");
        assertThat(PosixPermissions.toOctal(0755)).isEqualTo("755");
    }

    @Test
    void effectiveTriplePrefersOwnerThenGroupThenOther() {
        // 0640: owner rw / group r / other 0
        int bits = 0640;
        assertThat(PosixPermissions.effectiveTriple(bits, true, true, false)).isEqualTo(6);
        assertThat(PosixPermissions.effectiveTriple(bits, false, true, false)).isEqualTo(4);
        assertThat(PosixPermissions.effectiveTriple(bits, false, false, false)).isEqualTo(0);
    }

    @Test
    void effectiveTripleRootIgnoresPermissionBits() {
        // uid=0 无视 9 位权限: 其他属主的全黑文件 (0600) root 也可读写
        assertThat(PosixPermissions.effectiveTriple(0600, false, false, true)).isEqualTo(7);
        assertThat(PosixPermissions.effectiveTriple(0, false, false, true)).isEqualTo(7);
        // isRoot 优先于 owner/group 判定
        assertThat(PosixPermissions.effectiveTriple(0, true, true, true)).isEqualTo(7);
    }

    @Test
    void canReadAndCanWrite() {
        assertThat(PosixPermissions.canRead(4)).isTrue();
        assertThat(PosixPermissions.canRead(2)).isFalse();
        assertThat(PosixPermissions.canWrite(2)).isTrue();
        assertThat(PosixPermissions.canWrite(5)).isFalse();
    }

    @Test
    void withTypeBitsPreservesTypeInformation() {
        // chmod 0755 on a regular file (0100644) → 0100755, 类型位不动
        assertThat(PosixPermissions.withTypeBits(0100644, 0755)).isEqualTo(0100755);
        // 目录同理
        assertThat(PosixPermissions.withTypeBits(0040755, 0700)).isEqualTo(0040700);
        // 越界 permBits 被钳制
        assertThat(PosixPermissions.withTypeBits(0100644, 010777 & PosixPermissions.PERM_MASK)).isEqualTo(0100777);
    }
}
