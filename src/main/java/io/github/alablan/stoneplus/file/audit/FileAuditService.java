package io.github.alablan.stoneplus.file.audit;

import io.github.alablan.stoneplus.auth.SecurityContext;
import io.github.alablan.stoneplus.file.dto.FileScope;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

import java.util.concurrent.atomic.AtomicLong;

/**
 * 文件操作审计落库 — 旁路能力, <b>任何异常只允许丢审计记录, 不允许影响文件操作</b>
 * (与 TerminalAuditService 同一口径: 审计失败影响可用性是主次颠倒).
 *
 * @author Yanglf
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class FileAuditService {

    private static final int PATH_COLUMN_LIMIT = 512;
    private static final int ERROR_COLUMN_LIMIT = 512;
    private static final String TRUNCATION_SUFFIX = "…(truncated)";

    private final FileOperationLogMapper mapper;

    /** 旁路计数 — 丢审计时留个可观测的尾巴 */
    private final AtomicLong dropped = new AtomicLong();

    /**
     * 记录一条文件操作审计.
     *
     * @param operation     操作类型
     * @param scope         入口作用域
     * @param path          操作路径 (canonical 后)
     * @param success       是否成功
     * @param errorCode     失败业务码 (成功传 null)
     * @param errorMessage  失败文案 (成功传 null)
     * @param affectedCount 删除=条目数 / 上传下载=字节数 (其余 null)
     */
    public void record(FileOperation operation, FileScope scope, String path, boolean success,
                       String errorCode, String errorMessage, Long affectedCount) {
        record(operation, scope, path, success, errorCode, errorMessage, affectedCount, 0, false);
    }

    /**
     * 记录一条文件操作审计 — 含 conflict_count (SPEC §11.1.1 P0).
     *
     * @param conflictCount 本次保存前 5 分钟窗口内, 同一 host+account+path 成功 EDIT_SAVE 次数.
     *                      仅 EDIT_SAVE 路径有效, 其它操作传 0.
     */
    public void record(FileOperation operation, FileScope scope, String path, boolean success,
                       String errorCode, String errorMessage, Long affectedCount, int conflictCount) {
        record(operation, scope, path, success, errorCode, errorMessage, affectedCount, conflictCount, false);
    }

    /**
     * 记录一条文件操作审计 — 含 conflict_count 与 elevated (V13.5 sudo 高权限通道).
     * <p>
     * 成败皆记, 与其它重载同一口径.
     *
     * @param elevated 本次操作是否以 sudo / root 身份执行. 高权限通道下 ssh_username 仍是
     *                 登录账号名, 不加这个标记就答不出"谁用 root 身份动过这个文件";
     *                 <b>失败也要如实记</b> —— "提权被拒"与"提权后操作失败"是两条不同的痕迹.
     */
    public void record(FileOperation operation, FileScope scope, String path, boolean success,
                       String errorCode, String errorMessage, Long affectedCount, int conflictCount,
                       boolean elevated) {
        try {
            FileOperationLog entity = new FileOperationLog();
            var user = SecurityContext.get();
            if (user != null) {
                entity.setUserId(user.userId());
                entity.setUsername(user.username());
            } else {
                // Quartz / 测试 / 鉴权关闭上下文 — 与 OperatorUtils 兜底口径一致
                entity.setUserId(null);
                entity.setUsername("system");
            }
            entity.setHostId(scope.hostId());
            entity.setHostIp(scope.identity().ip());
            entity.setAccountId(scope.accountId());
            entity.setSshUsername(scope.identity().user());
            entity.setScope(scope.kind().name());
            entity.setRootPath(truncate(scope.root(), PATH_COLUMN_LIMIT));
            entity.setPath(truncate(path, PATH_COLUMN_LIMIT));
            entity.setOperation(operation.name());
            entity.setSuccess(success);
            entity.setErrorCode(errorCode);
            entity.setErrorMessage(truncate(errorMessage, ERROR_COLUMN_LIMIT));
            entity.setAffectedCount(affectedCount);
            entity.setConflictCount(conflictCount);
            entity.setElevated(elevated);
            mapper.insert(entity);
        } catch (Exception e) {
            long droppedCount = dropped.incrementAndGet();
            log.warn("[file] 审计落库失败 (第 {} 次, 不影响业务): {}", droppedCount, e.toString());
        }
    }

    /** 字符边界截断 — 不硬切 UTF-8 续字节 (与 TerminalAuditService.truncate 同思路) */
    private String truncate(String s, int limit) {
        if (s == null) {
            return null;
        }
        byte[] bytes = s.getBytes(java.nio.charset.StandardCharsets.UTF_8);
        if (bytes.length <= limit) {
            return s;
        }
        int budget = limit - TRUNCATION_SUFFIX.getBytes(java.nio.charset.StandardCharsets.UTF_8).length;
        int end = budget;
        while (end > 0 && (bytes[end] & 0xC0) == 0x80) {
            end--;
        }
        return new String(bytes, 0, end, java.nio.charset.StandardCharsets.UTF_8) + TRUNCATION_SUFFIX;
    }

    /**
     * 5 分钟窗口内, 同一 host+account+path 成功 EDIT_SAVE 次数 (SPEC §11.1.1 P0).
     * <p>
     * 审计查询接口 — 与 record 同一"审计失败不影响业务"口径, 调用方无需自己 try-catch.
     *
     * @param hostId        主机 ID (精确到具体机器)
     * @param accountId     SSH 账号 ID (限定具体登录身份)
     * @param path          canonical 后文件路径
     * @param windowMinutes 窗口分钟数 (SPEC §11.1.1 写 5 分钟)
     * @return 窗口内已有成功 EDIT_SAVE 次数; 查询异常退 0
     */
    public int countRecentEdits(String hostId, String accountId, String path, int windowMinutes) {
        try {
            return mapper.countRecentEdits(hostId, accountId, path, windowMinutes);
        } catch (Exception e) {
            log.debug("[file] conflict_count 查询失败, 退 0: {}", e.toString());
            return 0;
        }
    }
}
