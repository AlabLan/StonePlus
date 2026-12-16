package io.github.alablan.stoneplus.file.elevated;

import io.github.alablan.stoneplus.common.exception.BusinessException;
import io.github.alablan.stoneplus.common.response.ResultCode;
import io.github.alablan.stoneplus.file.io.RemoteFileStat;
import org.junit.jupiter.api.Test;

import java.time.Instant;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * {@link ElevatedListing} 解析单测 — 高权限列目录的正确性全压在这一层.
 * <p>
 * 重点在<b>失败可见</b>: 远端 find 不支持 {@code -printf} 时不能悄悄变成"空目录",
 * 那会让用户以为 root 的目录里什么都没有.
 *
 * @author Yanglf
 */
class ElevatedListingTest {

    /** 拼一条完整记录 (以 NUL 结尾), 字段顺序与 FIND_PRINTF 一致 */
    private static String record(String name, String type, String size, String owner,
                                 String group, String mtime, String mode) {
        return String.join("\0", name, type, size, owner, group, mtime, mode) + "\0";
    }

    @Test
    void parsesMultipleCompleteRecords() {
        String out = record("etc", "d", "4096", "root", "root", "1758000000.500000000", "755")
                + record(".bashrc", "f", "571", "root", "wheel", "1758000001.000000000", "644");

        ElevatedListing.Listing listing = ElevatedListing.parse(out, 0);

        assertThat(listing.truncated()).isFalse();
        assertThat(listing.entries()).hasSize(2);
        ElevatedListing.Entry dir = listing.entries().get(0);
        assertThat(dir.name()).isEqualTo("etc");
        assertThat(dir.stat().directory()).isTrue();
        assertThat(dir.stat().regularFile()).isFalse();
        assertThat(dir.stat().size()).isEqualTo(4096);
        assertThat(dir.stat().permBits()).isEqualTo(0755);
        assertThat(dir.stat().modifyTime()).isEqualTo(Instant.ofEpochSecond(1758000000L, 500_000_000));

        ElevatedListing.Entry file = listing.entries().get(1);
        assertThat(file.name()).isEqualTo(".bashrc");
        assertThat(file.stat().regularFile()).isTrue();
        assertThat(file.stat().owner()).isEqualTo("root");
        assertThat(file.stat().group()).isEqualTo("wheel");
    }

    @Test
    void emptyOutputIsEmptyListing_notError() {
        // find 对"不存在的路径"输出为空 → 由调用方 (ElevatedLister / SudoFileIo) 用 test -d
        // 或 find -maxdepth 0 分辨, 解析层只负责如实返回
        ElevatedListing.Listing listing = ElevatedListing.parse("", 0);

        assertThat(listing.entries()).isEmpty();
        assertThat(listing.truncated()).isFalse();
    }

    @Test
    void symlinkIsMarkedAsSymlinkNotDirectory() {
        String out = record("link", "l", "7", "root", "root", "1758000002.000000000", "777");

        RemoteFileStat s = ElevatedListing.parse(out, 0).entries().get(0).stat();

        assertThat(s.symbolicLink()).isTrue();
        assertThat(s.directory()).isFalse();
        assertThat(s.regularFile()).isFalse();
    }

    @Test
    void setuidAndStickyBitsAreMaskedToNineBits() {
        // %m 给的是不带前导零的 8 进制, 含 setuid/setgid/sticky (4755 / 1777) —
        // 必须剥到低 9 位, 与 PosixPermissions 同口径, 否则权限串会多出一位
        assertThat(ElevatedListing.parse(record("su", "f", "1", "root", "root", "1.0", "4755"), 0)
                .entries().get(0).stat().permBits()).isEqualTo(0755);
        assertThat(ElevatedListing.parse(record("tmp", "d", "1", "root", "root", "1.0", "1777"), 0)
                .entries().get(0).stat().permBits()).isEqualTo(0777);
    }

    @Test
    void nanosecondFractionIsRightPadded() {
        // find 会去掉末尾零: "…0.5" 是 500ms, 直接当纳秒会差 1000 倍
        assertThat(ElevatedListing.parseEpochSeconds("1758000000.5"))
                .isEqualTo(Instant.ofEpochSecond(1758000000L, 500_000_000));
        assertThat(ElevatedListing.parseEpochSeconds("1758000000"))
                .isEqualTo(Instant.ofEpochSecond(1758000000L));
        assertThat(ElevatedListing.parseEpochSeconds("garbage")).isNull();
        assertThat(ElevatedListing.parseEpochSeconds(null)).isNull();
    }

    @Test
    void partialTailIsDroppedAndMarkedTruncated() {
        // head -c 命中上限: 末尾半条记录必须丢弃, 而不是拼出一条名字被截断的假条目
        String out = record("good", "f", "1", "root", "root", "1.0", "644")
                + "halfwritten\0f\0001\0roo";

        ElevatedListing.Listing listing = ElevatedListing.parse(out, 0);

        assertThat(listing.entries()).hasSize(1);
        assertThat(listing.entries().get(0).name()).isEqualTo("good");
        assertThat(listing.truncated()).isTrue();
    }

    @Test
    void hittingByteCapIsMarkedTruncatedEvenWhenRecordsAreComplete() {
        String out = record("a", "f", "1", "root", "root", "1.0", "644");

        assertThat(ElevatedListing.parse(out, out.length()).truncated()).isTrue();
        assertThat(ElevatedListing.parse(out, out.length() + 1L).truncated()).isFalse();
    }

    @Test
    void literalBackslashZeroFailsLoudly() {
        // BusyBox find / 其它实现把 \0 当字面文本 → 有内容却一个 NUL 都没有.
        // 必须报错: 悄悄返回空 = 用户以为 root 的目录是空的
        assertThatThrownBy(() -> ElevatedListing.parse("etc\\0d\\04096\\0root\\0root\\01.0\\0755\\0", 0))
                .isInstanceOf(BusinessException.class)
                .extracting(e -> ((BusinessException) e).getCode())
                .isEqualTo(ResultCode.FILE_OP_UNSUPPORTED.getCode());
    }

    @Test
    void fileNamesWithSpacesAndNewlinesSurvive() {
        // 为什么必须用 NUL 分隔: 文件名可以含空格与换行, 用换行分隔会劈出假记录
        String out = record("my file\nsecond line.txt", "f", "12", "ops", "ops", "1.0", "644");

        ElevatedListing.Listing listing = ElevatedListing.parse(out, 0);

        assertThat(listing.entries()).hasSize(1);
        assertThat(listing.entries().get(0).name()).isEqualTo("my file\nsecond line.txt");
    }

    @Test
    void missingPasswdEntryFallsBackToNumericOwner() {
        // find 在 /etc/passwd 里查不到就原样输出数字 — 与 ls -n 语义一致, 不装瞎
        String out = record("orphan", "f", "1", "1001", "1001", "1.0", "600");

        RemoteFileStat s = ElevatedListing.parse(out, 0).entries().get(0).stat();

        assertThat(s.owner()).isEqualTo("1001");
        assertThat(s.group()).isEqualTo("1001");
    }

    @Test
    void malformedNumericFieldsDegradeWithoutThrowing() {
        String out = record("weird", "f", "not-a-number", "root", "root", "nope", "abc");

        RemoteFileStat s = ElevatedListing.parse(out, 0).entries().get(0).stat();

        assertThat(s.size()).isZero();
        assertThat(s.permBits()).isZero();
        assertThat(s.modifyTime()).isNull();
        assertThat(s.regularFile()).isTrue();
    }
}
