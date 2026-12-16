package io.github.alablan.stoneplus.file.service;

import io.github.alablan.stoneplus.auth.CurrentUser;
import io.github.alablan.stoneplus.auth.QueryTicketAuthenticator;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

/**
 * 文件下载票据认证器 — {@link QueryTicketAuthenticator} 的 file 包实现.
 * <p>
 * AuthFilter 对 {@code GET /files/download?ticket=} 的票据分支委托本类:
 * 只做"有效性校验 + 建立安全上下文", 不消费票据 (消费在下载 Controller 的 claim).
 *
 * @author Yanglf
 */
@Component
@RequiredArgsConstructor
public class FileDownloadTicketAuthenticator implements QueryTicketAuthenticator {

    private final FileDownloadTicketService ticketService;

    @Override
    public CurrentUser authenticate(String ticket) {
        return ticketService.peekAsUser(ticket);
    }
}
