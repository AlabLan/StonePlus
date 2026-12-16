package io.github.alablan.stoneplus.process.dto;

import io.github.alablan.stoneplus.process.entity.ProcessEntryMode;
import io.github.alablan.stoneplus.process.entity.ProcessImportRowStatus;

import java.time.Instant;

/**
 * 服务导入行结果 VO.
 * <p>
 * 用于 {@code GET /process/import/{taskId}/rows} 接口出参.
 * {@code processId} 非空时前端渲染跳服务详情链接;
 * {@code bindTaskId} 二期启用 (自动绑定任务链接).
 *
 * @author Yanglf
 */
public record ProcessImportRowVO(
        String id,
        Integer rowNum,
        String ip,
        String username,
        String serviceName,
        ProcessEntryMode entryMode,
        ProcessImportRowStatus status,
        String errorMessage,
        String warningMessage,
        String hostId,
        String accountId,
        String processId,
        String bindTaskId,
        Instant createTime
) {}
