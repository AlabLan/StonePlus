package io.github.alablan.stoneplus.permission.ctx;

import io.github.alablan.stoneplus.user.entity.User;
import jakarta.servlet.http.HttpServletRequest;

/**
 * AttributeProvider.collect 的输入上下文.
 *
 * @param user    目标用户 ({@code null} = ROLE 目标仿真等无用户场景)
 * @param request 当前 HTTP 请求 ({@code null} = 无请求上下文, 如后台线程/纯用户仿真)
 * @author Yanglf
 */
public record AttributeCollectContext(User user, HttpServletRequest request) {
}
