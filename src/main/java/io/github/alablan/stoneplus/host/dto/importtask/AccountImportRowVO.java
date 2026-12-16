package io.github.alablan.stoneplus.host.dto.importtask;

import io.github.alablan.stoneplus.host.entity.AccountType;
import io.github.alablan.stoneplus.host.entity.ImportRowStatus;

import java.time.Instant;

/**
 * 账号导入行结果 VO.
 * <p>
 * 用于 {@code GET /accounts/import/{taskId}/rows} 接口出参.
 *
 * @author Yanglf
 */
public record AccountImportRowVO(
        String id,
        Integer rowNum,
        String ip,
        String username,
        AccountType accountType,
        Boolean overwrite,
        ImportRowStatus status,
        String errorMessage,
        Boolean hostCreated,
        String accountId,
        Instant createTime
) {}
