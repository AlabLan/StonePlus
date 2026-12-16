package io.github.alablan.stoneplus.host.dto.account;

import java.util.List;

/**
 * 改密目标预解析请求 (向导 Step1 快捷 chip / Step3 预检).
 * <p>
 * 与 {@code POST /accounts/change-password/batch} 的区别: 这里<b>不带密码</b>, 只回答
 * "这批目标是谁、规模多大、会不会有人改不了" —— 纯 DB 查询, 秒回, 可在用户勾选时反复调.
 *
 * @param accountIds       显式账号 ID (与 labelIds 取并集; 两者皆空 = 全部可检查账号)
 * @param labelIds         账号标签 ID (OR 语义)
 * @param credentialStatus 凭据状态筛选; null / ALL = 不筛
 * @author Yanglf
 */
public record ChangePasswordResolveRequest(
        List<String> accountIds,
        List<String> labelIds,
        CredentialStatus credentialStatus
) {
}
