package io.github.alablan.stoneplus.file.detect;

import io.github.alablan.stoneplus.common.exception.BusinessException;
import io.github.alablan.stoneplus.common.response.ResultCode;
import io.github.alablan.stoneplus.config.StonePlusProperties;
import io.github.alablan.stoneplus.file.dto.TextKind;
import io.github.alablan.stoneplus.file.io.FileIo;
import io.github.alablan.stoneplus.file.io.RemoteFileStat;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * 文本探测三态单元测试 (SPEC_FILE_MANAGEMENT §3).
 * <p>
 * 核心回归点: BINARY 与 UNKNOWN 必须可区分 (探测命令挂掉 ≠ "文件是二进制").
 * <p>
 * V13.5: 远端原语改为经 {@link FileIo} 注入 —— 探测策略只有一份, 普通通道与 sudo
 * 高权限通道共用, 所以这里的桩同时代表两条通道的行为.
 *
 * @author Yanglf
 */
class TextDetectorTest {

    private FileIo io;
    private TextDetector detector;

    @BeforeEach
    void setUp() {
        io = mock(FileIo.class);
        detector = new TextDetector(new StonePlusProperties());
    }

    private static RemoteFileStat stat(boolean regular, boolean dir) {
        return new RemoteFileStat(regular, dir, false, 0, "root", "root", null, 0644);
    }

    private void stubRegularFile() {
        when(io.stat(anyString())).thenReturn(stat(true, false));
    }

    private void stubEncoding(String out) {
        when(io.mimeEncoding(anyString())).thenReturn(out);
    }

    private void stubPrefix(byte[] bytes) {
        when(io.readPrefix(anyString(), anyInt())).thenReturn(bytes);
    }

    @Test
    void nonRegularFileIsBinaryWithoutProbing() {
        when(io.stat(anyString())).thenReturn(stat(false, true));

        TextDetector.DetectResult r = detector.detect(io, "/tmp/dir", 0);

        assertThat(r.kind()).isEqualTo(TextKind.BINARY);
    }

    @Test
    void fileCommandBinaryReportIsBinary() {
        stubRegularFile();
        stubEncoding("binary");

        TextDetector.DetectResult r = detector.detect(io, "/tmp/app.jar", 1024);

        assertThat(r.kind()).isEqualTo(TextKind.BINARY);
    }

    @Test
    void fileCommandEncodingReportIsText() {
        stubRegularFile();
        stubEncoding("utf-8");

        TextDetector.DetectResult r = detector.detect(io, "/tmp/conf.yml", 2048);

        assertThat(r.kind()).isEqualTo(TextKind.TEXT);
        assertThat(r.encoding()).isEqualTo("utf-8");
    }

    @Test
    void unknown8bitIsRejectedAsBinary() {
        stubRegularFile();
        stubEncoding("unknown-8bit");

        // 无法保真回写的编码拒绝编辑 — 按 UTF-8 重写即静默损坏
        assertThat(detector.detect(io, "/tmp/legacy", 100).kind()).isEqualTo(TextKind.BINARY);
    }

    @Test
    void commandUnavailableFallsBackToNulDetection() {
        stubRegularFile();
        // file 命令不可用 (通道返回 null) → 走降级嗅探
        stubEncoding(null);
        byte[] binary = "MZ\u0000\u0001binary-content".getBytes();
        stubPrefix(binary);

        TextDetector.DetectResult r = detector.detect(io, "/tmp/blob", 100);

        assertThat(r.kind()).isEqualTo(TextKind.BINARY);
        assertThat(r.encoding()).isNull();
    }

    @Test
    void unreadableOutputFallsBackToNulDetection() {
        stubRegularFile();
        // file 存在但抱怨打不开 — 仍是"探测不可用", 不是"文件是二进制"
        stubEncoding("cannot open '/tmp/x' (No such file or directory)");
        stubPrefix("hello\nworld\n".getBytes(java.nio.charset.StandardCharsets.UTF_8));

        assertThat(detector.detect(io, "/tmp/x", 12).kind()).isEqualTo(TextKind.TEXT);
    }

    @Test
    void commandMissingAndUtf8ContentPassesDegrade() {
        stubRegularFile();
        stubEncoding(null);
        byte[] text = "你好, world\nhostname=app-01\n".getBytes(java.nio.charset.StandardCharsets.UTF_8);
        stubPrefix(text);

        TextDetector.DetectResult r = detector.detect(io, "/tmp/env", 100);

        assertThat(r.kind()).isEqualTo(TextKind.TEXT);
        assertThat(r.encoding()).isNull();
    }

    @Test
    void probeAndReadFailureIsUnknown_notBinary() {
        stubRegularFile();
        // 主策略不可用 + 降级读取抛异常 → UNKNOWN (探测挂了, 不是"文件是二进制")
        stubEncoding(null);
        when(io.readPrefix(anyString(), anyInt()))
                .thenThrow(new BusinessException(ResultCode.FILE_OPERATION_FAILED, "sftp broken"));

        TextDetector.DetectResult r = detector.detect(io, "/tmp/mystery", 100);

        assertThat(r.kind()).isEqualTo(TextKind.UNKNOWN);
    }

    @Test
    void emptyFileIsText() {
        stubRegularFile();
        stubEncoding(null);
        stubPrefix(new byte[0]);

        assertThat(detector.detect(io, "/tmp/empty.log", 0).kind()).isEqualTo(TextKind.TEXT);
    }

    @Test
    void lowPrintableRatioIsBinary() {
        stubRegularFile();
        stubEncoding(null);
        // 无 NUL 但大量控制字节 (0x01-0x08 等) → 可打印率低于阈值
        byte[] garbage = new byte[256];
        for (int i = 0; i < garbage.length; i++) {
            garbage[i] = (byte) (i % 16 < 10 ? 0x01 + (i % 8) : 0x41);
        }
        stubPrefix(garbage);

        assertThat(detector.detect(io, "/tmp/garbage", 256).kind()).isEqualTo(TextKind.BINARY);
    }

    @Test
    void tooLargeFlagFollowsEditLimit() {
        stubRegularFile();
        stubEncoding("utf-8");

        StonePlusProperties props = new StonePlusProperties();
        long limit = props.getFile().getMaxEditBytes();
        assertThat(detector.detect(io, "/tmp/small.conf", limit - 1).tooLarge()).isFalse();
        assertThat(detector.detect(io, "/tmp/big.conf", limit + 1).tooLarge()).isTrue();
    }

    // ============== 尾部采样 (V13.6 tail 场景, PROPOSAL_FILE_TAIL §9.6) ==============

    @Test
    void tailSampling_sniffsFromTail_notHead() {
        stubRegularFile();
        // file 命令不可用 → 降级嗅探走 readRange 且必须从尾部取窗口
        stubEncoding(null);
        org.mockito.ArgumentCaptor<Long> offset = org.mockito.ArgumentCaptor.forClass(Long.class);
        org.mockito.ArgumentCaptor<Integer> length = org.mockito.ArgumentCaptor.forClass(Integer.class);
        when(io.readRange(anyString(), offset.capture(), length.capture()))
                .thenReturn("GBK tail text\n".getBytes(java.nio.charset.StandardCharsets.UTF_8));

        TextDetector.DetectResult r = detector.detect(io, "/var/log/app.log", 1_048_576L, true);

        assertThat(r.kind()).isEqualTo(TextKind.TEXT);
        // 8KB 窗口贴着 EOF: offset = size - 8192, length = 8192
        assertThat(offset.getValue()).isEqualTo(1_048_576L - 8192L);
        assertThat(length.getValue()).isEqualTo(8192);
        org.mockito.Mockito.verify(io, org.mockito.Mockito.never()).readPrefix(anyString(), anyInt());
    }

    @Test
    void tailSampling_smallFileClampsToSize() {
        stubRegularFile();
        stubEncoding(null);
        org.mockito.ArgumentCaptor<Long> offset = org.mockito.ArgumentCaptor.forClass(Long.class);
        org.mockito.ArgumentCaptor<Integer> length = org.mockito.ArgumentCaptor.forClass(Integer.class);
        when(io.readRange(anyString(), offset.capture(), length.capture()))
                .thenReturn("tiny\n".getBytes(java.nio.charset.StandardCharsets.UTF_8));

        detector.detect(io, "/var/log/small.log", 5L, true);

        assertThat(offset.getValue()).isZero();
        assertThat(length.getValue()).isEqualTo(5);
    }

    @Test
    void headSampling_stillUsesReadPrefix() {
        // 既有调用方 (preview) 的旧签名零改动 — 仍走 readPrefix
        stubRegularFile();
        stubEncoding(null);
        stubPrefix("head text\n".getBytes(java.nio.charset.StandardCharsets.UTF_8));

        detector.detect(io, "/tmp/conf", 100);

        org.mockito.Mockito.verify(io).readPrefix(anyString(), anyInt());
        org.mockito.Mockito.verify(io, org.mockito.Mockito.never())
                .readRange(anyString(), org.mockito.ArgumentMatchers.anyLong(), org.mockito.ArgumentMatchers.anyInt());
    }

    @Test
    void attrsOverload_skipsRemoteStat() {
        // attrs 已由调用方取过 (tail 场景: 手动刷新每次都是真实远端往返) —
        // 探测自身绝不再 stat, 否则"省一次"白省
        stubEncoding(null);
        // sampleFromTail=true 走尾部采样 readRange (不是 readPrefix)
        when(io.readRange(anyString(), org.mockito.ArgumentMatchers.anyLong(), anyInt()))
                .thenReturn("tail text\n".getBytes(java.nio.charset.StandardCharsets.UTF_8));

        TextDetector.DetectResult r =
                detector.detect(io, "/var/log/app.log", stat(true, false), 1_048_576L, true);

        assertThat(r.kind()).isEqualTo(TextKind.TEXT);
        org.mockito.Mockito.verify(io, org.mockito.Mockito.never()).stat(anyString());
    }
}
