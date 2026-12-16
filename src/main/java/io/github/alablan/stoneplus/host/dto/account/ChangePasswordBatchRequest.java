package io.github.alablan.stoneplus.host.dto.account;

import jakarta.validation.Valid;
import jakarta.validation.constraints.NotEmpty;

import java.util.List;

/**
 * 批量改密请求 (三步向导 Step3 提交 / 导出预览共用).
 * <p>
 * 每个目标自带密码 —— 支持"统一密码"与"逐个不同"两种模式混搭 (SPEC D1):
 * 前端在统一模式下把同一个值铺到每一行, 服务端不区分模式, 只认逐目标的最终值.
 *
 * @param targets 目标清单 (账号 + 新密码); 空清单 → {@code CHANGE_PASSWORD_TARGET_EMPTY}
 * @author Yanglf
 */
public record ChangePasswordBatchRequest(
        @NotEmpty(message = "改密目标不能为空")
        List<@Valid ChangePasswordTarget> targets
) {
}
