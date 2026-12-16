package io.github.alablan.stoneplus.file.service;

import io.github.alablan.stoneplus.common.exception.BusinessException;
import io.github.alablan.stoneplus.common.response.ResultCode;
import io.github.alablan.stoneplus.config.StonePlusProperties;
import io.github.alablan.stoneplus.file.detect.TextDetector;
import io.github.alablan.stoneplus.file.dto.FileScope;
import io.github.alablan.stoneplus.file.dto.ScopeKind;
import io.github.alablan.stoneplus.file.dto.TextKind;
import io.github.alablan.stoneplus.file.io.FileIo;
import io.github.alablan.stoneplus.file.io.FileIoFactory;
import io.github.alablan.stoneplus.file.io.RemoteFileStat;
import io.github.alablan.stoneplus.host.entity.AccountType;
import io.github.alablan.stoneplus.ssh.core.HostIdentity;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.nio.charset.StandardCharsets;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * {@link FileTailService} 行边界规则单测 (PROPOSAL_FILE_TAIL §9.3) —
 * mock {@link FileIo} 隔离通道, 只锁"窗口字节 → 响应字段"这一段纯逻辑:
 * 首残行裁剪 / 尾半行留给下一轮 / 无换行碎片 / 两个不变量
 * ({@code truncated ≡ offset>0}, {@code partialLine ≡ size>cursor}).
 * <p>
 * cursor 直接喂给二期增量的 {@code fromOffset} — 算错一格,
 * 二期就会整行跳过或死读, 所以逐条钉死.
 *
 * @author Yanglf
 */
@ExtendWith(MockitoExtension.class)
class FileTailServiceTest {

    private static final String PATH = "/var/log/app.log";

    @Mock
    private FileIoFactory fileIoFactory;

    @Mock
    private TextDetector textDetector;

    @Mock
    private FileIo io;

    private StonePlusProperties properties;
    private FileTailService service;

    @BeforeEach
    void setUp() {
        properties = new StonePlusProperties();
        service = new FileTailService(fileIoFactory, textDetector, properties);
        lenient().when(fileIoFactory.open(any(FileScope.class), anyBoolean())).thenReturn(io);
        lenient().when(io.canonical(anyString())).thenAnswer(inv -> inv.getArgument(0));
    }

    private static FileScope scope() {
        return new FileScope("h1", "a1", "/home/ops", true, ScopeKind.HOST, false,
                new HostIdentity("10.0.0.1", "ops", 22), AccountType.NORMAL);
    }

    private static RemoteFileStat stat(long size) {
        return new RemoteFileStat(true, false, false, size, "root", "root", null, 0644);
    }

    private void stubWindow(long size, byte[] window) {
        stubWindow(size, window, new TextDetector.DetectResult(TextKind.TEXT, null, false));
    }

    /** det 可指定探测结果 — 供编码类用例定制, 避免"stubWindow 之后再重复桩" (strict-stubs 会报未使用) */
    private void stubWindow(long size, byte[] window, TextDetector.DetectResult det) {
        properties.getFile().setTailBytes((long) window.length);
        when(io.stat(PATH)).thenReturn(stat(size));
        when(textDetector.detect(any(), anyString(), any(RemoteFileStat.class), anyLong(), anyBoolean()))
                .thenReturn(det);
        when(io.readRange(PATH, size - window.length, window.length)).thenReturn(window);
    }

    // ============== 行边界规则 ==============

    @Test
    void wholeFile_noTrimAndCursorAtSize() {
        // 小文件 (窗口覆盖全文件): 不裁首行, 文件以 \n 结束 → cursor = size, 无半行
        byte[] window = "line1\nline2\n".getBytes(StandardCharsets.UTF_8);
        stubWindow(window.length, window);

        var r = service.tail(scope(), PATH, new CanonicalPathRef(), false);

        assertThat(r.offset()).isZero();
        assertThat(r.cursor()).isEqualTo(window.length);
        assertThat(r.truncated()).isFalse();
        assertThat(r.partialLine()).isFalse();
        assertThat(r.content()).isEqualTo("line1\nline2\n");
        // tail 是纯只读: 绝不碰 md5 (10GB 文件算 md5 = 远端全文件扫描)
        verify(io, never()).md5(anyString());
    }

    @Test
    void tailWindow_dropsFirstPartialLine() {
        // 窗口起点切在行中间: 从首个 \n 之后开始, truncated=true
        // size=31, tailBytes=11, start=20, 窗口 = "ab\ncdefghi\n"
        byte[] window = "ab\ncdefghi\n".getBytes(StandardCharsets.UTF_8);
        stubWindow(31L, window);

        var r = service.tail(scope(), PATH, new CanonicalPathRef(), false);

        assertThat(r.offset()).isEqualTo(23L);
        assertThat(r.cursor()).isEqualTo(31L);
        assertThat(r.truncated()).isTrue();
        assertThat(r.partialLine()).isFalse();
        assertThat(r.content()).isEqualTo("cdefghi\n");
    }

    @Test
    void trailingIncompleteLine_staysOutAndCursorPinsAtLastNewline() {
        // 尾半行留在原地: content 止于最后一个 \n, cursor 停在其后 —
        // 二期从 cursor 续读时当前行补完不会被整行跳过 (§9.3 歧义钉死点)
        // size=32, tailBytes=12, start=20, 窗口 = "ab\ncd\nefghij"
        byte[] window = "ab\ncd\nefghij".getBytes(StandardCharsets.UTF_8);
        stubWindow(32L, window);

        var r = service.tail(scope(), PATH, new CanonicalPathRef(), false);

        assertThat(r.offset()).isEqualTo(23L);
        assertThat(r.cursor()).isEqualTo(26L);
        assertThat(r.truncated()).isTrue();
        assertThat(r.partialLine()).isTrue();
        assertThat(r.content()).isEqualTo("cd\n");
    }

    @Test
    void windowWithoutNewline_showsFragmentAndCursorDoesNotAdvance() {
        // 超长行碎片 (窗口内没有 \n): 整块原样展示, cursor 停在 offset 不前进 —
        // 裁成空反而没用; 二期 maxLineBytes 强制吐出才推进 cursor
        // size=30, tailBytes=10, start=20, 窗口 = "0123456789"
        byte[] window = "0123456789".getBytes(StandardCharsets.UTF_8);
        stubWindow(30L, window);

        var r = service.tail(scope(), PATH, new CanonicalPathRef(), false);

        assertThat(r.offset()).isEqualTo(20L);
        assertThat(r.cursor()).isEqualTo(20L);
        assertThat(r.truncated()).isTrue();
        assertThat(r.partialLine()).isTrue();
        assertThat(r.content()).isEqualTo("0123456789");
    }

    @Test
    void tailBytesMisconfigured_clampedToCeiling() {
        // 误配 >2GB: 不钳制的话 (int) 转型静默溢出成负数, readRange 收到负
        // length 返回空数组 — 无报错的空快照. 硬顶 8MB, 窗口按 8MB 读.
        byte[] window = "a\nb\n".getBytes(StandardCharsets.UTF_8);
        long size = 1_000_000_000L;
        properties.getFile().setTailBytes(3L * 1024 * 1024 * 1024);
        when(io.stat(PATH)).thenReturn(stat(size));
        when(textDetector.detect(any(), anyString(), any(RemoteFileStat.class), anyLong(), anyBoolean()))
                .thenReturn(new TextDetector.DetectResult(TextKind.TEXT, null, false));
        when(io.readRange(PATH, size - (8L * 1024 * 1024), 8 * 1024 * 1024)).thenReturn(window);

        var r = service.tail(scope(), PATH, new CanonicalPathRef(), false);

        // 窗口确实是 8MB (start = size - 8MB), 不是溢出的负数, 也不是 3GB
        verify(io).readRange(PATH, size - 8L * 1024 * 1024, 8 * 1024 * 1024);
        assertThat(r.offset()).isEqualTo(size - 8L * 1024 * 1024 + 2);
        assertThat(r.content()).isEqualTo("b\n");
        assertThat(r.cursor()).isEqualTo(size);
    }

    @Test
    void emptyFile_allZeroesAndFlags() {
        // 空文件: 窗口 0, readRange 都不碰
        when(io.stat(PATH)).thenReturn(stat(0L));
        when(textDetector.detect(any(), anyString(), any(RemoteFileStat.class), anyLong(), anyBoolean()))
                .thenReturn(new TextDetector.DetectResult(TextKind.TEXT, null, false));

        var r = service.tail(scope(), PATH, new CanonicalPathRef(), false);

        assertThat(r.content()).isEmpty();
        assertThat(r.offset()).isZero();
        assertThat(r.cursor()).isZero();
        assertThat(r.truncated()).isFalse();
        assertThat(r.partialLine()).isFalse();
        assertThat(r.reset()).isFalse();
        verify(io, never()).readRange(anyString(), anyLong(), org.mockito.ArgumentMatchers.anyInt());
    }

    @Test
    void binaryRejectedWithFileNotText() {
        // 与 preview 同一套判定, 无"强制查看"逃生门
        when(io.stat(PATH)).thenReturn(stat(100L));
        when(textDetector.detect(any(), anyString(), any(RemoteFileStat.class), anyLong(), anyBoolean()))
                .thenReturn(new TextDetector.DetectResult(TextKind.BINARY, null, true));

        assertThatThrownBy(() -> service.tail(scope(), PATH, new CanonicalPathRef(), false))
                .isInstanceOf(BusinessException.class)
                .extracting(e -> ((BusinessException) e).getCode())
                .isEqualTo(ResultCode.FILE_NOT_TEXT.getCode());
    }

    @Test
    void gbkWindow_decodesWithDetectedEncoding() {
        // GBK 的 "中文\n" — 按探测编码解码, 不经字符串往返损坏
        byte[] gbk = {(byte) 0xD6, (byte) 0xD0, (byte) 0xCE, (byte) 0xC4, '\n'};
        stubWindow(gbk.length, gbk, new TextDetector.DetectResult(TextKind.TEXT, "gbk", false));

        var r = service.tail(scope(), PATH, new CanonicalPathRef(), false);

        assertThat(r.encoding()).isEqualTo("gbk");
        assertThat(r.content()).isEqualTo("中文\n");
    }

    @Test
    void unknownEncodingFallsBackToUtf8Decode() {
        // 探测出的编码 JVM 不支持 → 退 UTF-8, 不炸 500
        byte[] window = "plain\n".getBytes(StandardCharsets.UTF_8);
        stubWindow(window.length, window,
                new TextDetector.DetectResult(TextKind.TEXT, "no-such-charset", false));

        var r = service.tail(scope(), PATH, new CanonicalPathRef(), false);

        assertThat(r.encoding()).isEqualTo("no-such-charset");
        assertThat(r.content()).isEqualTo("plain\n");
    }

    @Test
    void elevatedFlagPassesThroughToChannel() {
        byte[] window = "x\n".getBytes(StandardCharsets.UTF_8);
        stubWindow(2L, window);

        service.tail(scope(), PATH, new CanonicalPathRef(), true);

        verify(fileIoFactory).open(any(FileScope.class), eq(true));
    }
}




