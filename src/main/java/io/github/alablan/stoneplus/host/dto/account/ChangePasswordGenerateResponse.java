package io.github.alablan.stoneplus.host.dto.account;

import java.util.List;

/**
 * 密码生成响应.
 * <p>
 * 顺带回带策略说明: 前端输入框旁直接展示 {@code passwordPolicy}, 用户手输时不用猜规则,
 * 也让"生成出来的为什么长这样"有据可依.
 *
 * @param passwords 生成的明文密码列表 (长度 = 请求的 count)
 * @param passwordPolicy 策略一句话说明 (与后端 {@code PasswordPolicy.describe()} 同源)
 * @author Yanglf
 */
public record ChangePasswordGenerateResponse(
        List<String> passwords,
        String passwordPolicy
) {
}
