package io.github.alablan.stoneplus.file.audit;

import io.github.alablan.stoneplus.auth.SecurityContext;
import io.github.alablan.stoneplus.file.dto.FileScope;
import io.github.alablan.stoneplus.file.dto.ScopeKind;
import io.github.alablan.stoneplus.ssh.core.HostIdentity;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * FileAuditService 单元测试 — SPEC_FILE_MANAGEMENT §9.2 + §11.1.1.
 * <p>
 * 覆盖:
 * <ul>
 *     <li>record 字段填充 (操作者 / 目标 / 路径 / 结果 / 冲突计数)</li>
 *     <li>record 异常旁路 (dropped 计数 +1, 不影响业务)</li>
 *     <li>countRecentEdits 正常返回</li>
 *     <li>countRecentEdits 异常退 0 (审计失败不阻塞保存)</li>
 *     <li>truncate 边界 (path / errorMessage 超长截断)</li>
 * </ul>
 *
 * @author Yanglf
 */
@ExtendWith(MockitoExtension.class)
class FileAuditServiceTest {

    @Mock
    private FileOperationLogMapper mapper;

    private FileAuditService service;

    private static FileScope newScope() {
        HostIdentity identity = new HostIdentity("10.0.0.1", "ops", 22);
        return new FileScope("host-1", "account-1", "/opt/myapp", true, ScopeKind.HOST, false, identity);
    }

    @BeforeEach
    void setUp() {
        service = new FileAuditService(mapper);
        // 测试间清理 ThreadLocal (防 mock 状态泄漏)
        SecurityContext.clear();
    }

    @AfterEach
    void tearDown() {
        SecurityContext.clear();
    }

    @Test
    void record_success_fillsAllFields() {
        FileScope fs = newScope();

        service.record(FileOperation.EDIT_SAVE, fs, "/opt/myapp/conf.yml",
                true, null, null, 1024L, 2);

        ArgumentCaptor<FileOperationLog> captor = ArgumentCaptor.forClass(FileOperationLog.class);
        verify(mapper).insert(captor.capture());
        FileOperationLog log = captor.getValue();

        assertThat(log.getOperation()).isEqualTo("EDIT_SAVE");
        assertThat(log.getSuccess()).isTrue();
        assertThat(log.getHostId()).isEqualTo("host-1");
        assertThat(log.getAccountId()).isEqualTo("account-1");
        assertThat(log.getSshUsername()).isEqualTo("ops");
        assertThat(log.getPath()).isEqualTo("/opt/myapp/conf.yml");
        assertThat(log.getRootPath()).isEqualTo("/opt/myapp");
        assertThat(log.getScope()).isEqualTo("HOST");
        assertThat(log.getAffectedCount()).isEqualTo(1024L);
        assertThat(log.getConflictCount()).isEqualTo(2);
        assertThat(log.getErrorCode()).isNull();
        assertThat(log.getErrorMessage()).isNull();
        // 无登录上下文时兜底 "system"
        assertThat(log.getUsername()).isEqualTo("system");
    }

    @Test
    void record_failure_fillsErrorFields() {
        FileScope fs = newScope();

        service.record(FileOperation.DOWNLOAD, fs, "/var/log/app.log",
                false, "30111", "权限不足", null, 0);

        ArgumentCaptor<FileOperationLog> captor = ArgumentCaptor.forClass(FileOperationLog.class);
        verify(mapper).insert(captor.capture());
        FileOperationLog log = captor.getValue();

        assertThat(log.getSuccess()).isFalse();
        assertThat(log.getErrorCode()).isEqualTo("30111");
        assertThat(log.getErrorMessage()).isEqualTo("权限不足");
        assertThat(log.getAffectedCount()).isNull();
        assertThat(log.getConflictCount()).isEqualTo(0);
    }

    @Test
    void record_mapperThrows_doesNotPropagate() {
        FileScope fs = newScope();
        when(mapper.insert(any(FileOperationLog.class))).thenThrow(new RuntimeException("DB down"));

        // 不应抛 — 审计失败旁路 (SPEC §9.2 "任何异常只允许丢审计记录, 不允许影响文件操作")
        service.record(FileOperation.LIST, fs, "/opt/myapp", true, null, null, null, 0);

        // 第二次还能正常处理
        service.record(FileOperation.LIST, fs, "/opt/myapp", true, null, null, null, 0);
        verify(mapper, org.mockito.Mockito.times(2)).insert(any(FileOperationLog.class));
    }

    @Test
    void record_overloadWithoutConflictCount_defaultsToZero() {
        FileScope fs = newScope();

        // 7 参重载应走 default conflictCount=0
        service.record(FileOperation.MKDIR, fs, "/opt/myapp/new", true, null, null, null);

        ArgumentCaptor<FileOperationLog> captor = ArgumentCaptor.forClass(FileOperationLog.class);
        verify(mapper).insert(captor.capture());
        assertThat(captor.getValue().getConflictCount()).isEqualTo(0);
    }

    @Test
    void countRecentEdits_returnsMapperValue() {
        when(mapper.countRecentEdits(eq("host-1"), eq("account-1"), anyString(), anyInt()))
                .thenReturn(3);

        int n = service.countRecentEdits("host-1", "account-1", "/opt/myapp/conf.yml", 5);

        assertThat(n).isEqualTo(3);
    }

    @Test
    void countRecentEdits_mapperThrows_returnsZero() {
        when(mapper.countRecentEdits(anyString(), anyString(), anyString(), anyInt()))
                .thenThrow(new RuntimeException("DB timeout"));

        // 不应抛 — 退 0, 不阻塞保存
        int n = service.countRecentEdits("host-1", "account-1", "/path", 5);

        assertThat(n).isEqualTo(0);
    }

    @Test
    void truncate_longPath_isTruncatedWithSuffix() {
        // path 限制 512 字节; 构造 600 字符 ASCII path 应被截断
        FileScope fs = newScope();
        String longPath = "/" + "a".repeat(600);
        when(mapper.insert(any(FileOperationLog.class))).thenAnswer(inv -> null);

        service.record(FileOperation.PREVIEW, fs, longPath, true, null, null, null, 0);

        ArgumentCaptor<FileOperationLog> captor = ArgumentCaptor.forClass(FileOperationLog.class);
        verify(mapper).insert(captor.capture());
        String stored = captor.getValue().getPath();
        // UTF-8 字节 ≤ 512
        assertThat(stored.getBytes(java.nio.charset.StandardCharsets.UTF_8).length).isLessThanOrEqualTo(512);
        assertThat(stored).endsWith("…(truncated)");
    }

    @Test
    void truncate_shortPath_keptAsIs() {
        FileScope fs = newScope();
        when(mapper.insert(any(FileOperationLog.class))).thenAnswer(inv -> null);

        service.record(FileOperation.LIST, fs, "/opt/myapp", true, null, null, null, 0);

        ArgumentCaptor<FileOperationLog> captor = ArgumentCaptor.forClass(FileOperationLog.class);
        verify(mapper).insert(captor.capture());
        assertThat(captor.getValue().getPath()).isEqualTo("/opt/myapp");
    }
}
