package io.github.alablan.stoneplus.host.dto.account;

/**
 * 密码生成请求 (向导 Step2 的「生成 ↻」/ 单台弹窗的「自动生成」).
 * <p>
 * 无状态接口: 生成的明文只在响应里回给前端, 不落库不缓存; 用户确认后再随改密请求回来.
 *
 * @param count 生成个数; null / ≤0 按 1 处理 (单台弹窗不传 count), 上限 500
 * @author Yanglf
 */
public record ChangePasswordGenerateRequest(
        Integer count
) {
}
