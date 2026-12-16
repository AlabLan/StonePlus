package io.github.alablan.stoneplus.auth;

/**
 * 查询参数票据认证 SPI — 供"无法携带 Authorization header"的场景扩展使用.
 * <p>
 * 当前消费方: 文件下载 {@code GET /files/download?ticket=...} (浏览器原生下载是
 * 顶层导航, 传不了 header; 一次性票据 60 秒 + 单次使用, 见 SPEC_FILE_MANAGEMENT §4.2.2).
 * <p>
 * <b>为什么是 auth 包里的接口而不是 auth 直接依赖 file 包</b>: auth 是底层包
 * (user/host/terminal/file 都依赖它), 反向依赖会成环 — 与
 * {@code WS_TERMINAL_PATH} 常量放 auth 的决策同一逻辑. 实现类由 file 包提供,
 * AuthFilter 通过 Spring 注入 (无实现时该分支整体不生效).
 *
 * @author Yanglf
 */
public interface QueryTicketAuthenticator {

    /**
     * 校验票据并返回对应操作者身份.
     *
     * @param ticket 票据字符串 (query param 原值)
     * @return 有效返回 {@link CurrentUser}; 无效 / 过期 / 不存在返回 null (调用方应 401)
     */
    CurrentUser authenticate(String ticket);
}
