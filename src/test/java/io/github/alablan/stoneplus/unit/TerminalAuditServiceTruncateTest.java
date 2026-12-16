package io.github.alablan.stoneplus.unit;

import io.github.alablan.stoneplus.auth.CurrentUser;
import io.github.alablan.stoneplus.config.StonePlusProperties;
import io.github.alablan.stoneplus.ssh.shell.ShellSession;
import io.github.alablan.stoneplus.terminal.ManagedSession;
import io.github.alablan.stoneplus.terminal.OpenRequest;
import io.github.alablan.stoneplus.terminal.audit.TerminalAuditService;
import io.github.alablan.stoneplus.terminal.entity.TerminalSessionCommand;
import io.github.alablan.stoneplus.terminal.mapper.TerminalSessionCommandMapper;
import io.github.alablan.stoneplus.terminal.mapper.TerminalSessionMapper;
import io.github.alablan.stoneplus.permission.service.IUserRoleBindingService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;

/**
 * 命令截断预算测试 — {@code TerminalAuditService.truncate}.
 * <p>
 * 关键不变量: 落库文本总字节 ≤ min(maxCommandBytes, TEXT 容量) 且截断落在字符边界,
 * 不会切碎多字节字符 (否则审计表出现乱码).
 */
class TerminalAuditServiceTruncateTest {

    private static final String SUFFIX = "…(truncated)";

    private final TerminalSessionMapper sessionMapper = mock(TerminalSessionMapper.class);
    private final TerminalSessionCommandMapper commandMapper = mock(TerminalSessionCommandMapper.class);
    private final StonePlusProperties properties = new StonePlusProperties();
    private final IUserRoleBindingService bindingService = mock(IUserRoleBindingService.class);
    private final TerminalAuditService service =
            new TerminalAuditService(sessionMapper, commandMapper, properties, bindingService);

    @BeforeEach
    void resetConfig() {
        properties.getTerminal().getLimits().setMaxCommandBytes(4096);
    }

    private ManagedSession session() {
        CurrentUser user = new CurrentUser("1", "tester", "token", "s1");
        OpenRequest request = new OpenRequest(user, "h1", "10.0.0.5", 22, "a1", "root", "127.0.0.1");
        ShellSession shell = mock(ShellSession.class);
        return new ManagedSession("sess1", shell, request);
    }

    private String captureStoredCommand() {
        ArgumentCaptor<TerminalSessionCommand> captor =
                ArgumentCaptor.forClass(TerminalSessionCommand.class);
        verify(commandMapper).insert(captor.capture());
        return captor.getValue().getCommand();
    }

    @Test
    void shortCommandStoredAsIs() {
        service.recordCommand(session(), "ls -l", false, 0L);
        assertEquals("ls -l", captureStoredCommand());
    }

    @Test
    void asciiOverBudgetTruncatedWithSuffix() {
        service.recordCommand(session(), "a".repeat(4200), false, 0L);
        String stored = captureStoredCommand();
        // 预算 4096 - 后缀 14 字节 = 4082 payload, 总长 4094 字符, 远小于 TEXT 64KB
        assertEquals(4082 + SUFFIX.length(), stored.length());
        assertTrue(stored.endsWith(SUFFIX));
    }

    @Test
    void chineseTruncatedOnCharBoundary() {
        // "中" 3 字节; 6000 bytes > 4096: 截断必须回退到字符首字节, 不出现半个字符
        service.recordCommand(session(), "中".repeat(2000), false, 0L);
        String stored = captureStoredCommand();
        // 4082 = 3*1360 + 2 → 回退 2 字节, 保留 1360 个完整 "中"
        int payloadChars = stored.length() - SUFFIX.length();
        assertEquals(1360, payloadChars);
        assertEquals("中".repeat(1360) + SUFFIX, stored);
    }

    @Test
    void oversizedConfigClampedToTextCapacity() {
        // 运维把上限调到 200KB: 预算钳到 TEXT 容量 (65535) - 后缀 = 65521
        properties.getTerminal().getLimits().setMaxCommandBytes(200_000);
        service.recordCommand(session(), "a".repeat(300_000), false, 0L);
        String stored = captureStoredCommand();
        assertEquals(65521 + SUFFIX.length(), stored.length());
        assertTrue(stored.endsWith(SUFFIX));
    }
}
