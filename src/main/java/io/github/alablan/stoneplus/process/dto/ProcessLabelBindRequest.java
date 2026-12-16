package io.github.alablan.stoneplus.process.dto;

import java.util.List;

/**
 * 服务-标签绑定 Request (1:n, 全量替换).
 * <p>
 * {@code labelIds} 为空列表 = 清空该服务的全部标签; {@code null} 视为清空.
 *
 * @author Yanglf
 */
public record ProcessLabelBindRequest(
        List<String> labelIds
) {}
