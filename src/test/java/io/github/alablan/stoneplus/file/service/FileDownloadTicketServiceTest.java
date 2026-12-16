package io.github.alablan.stoneplus.file.service;

import io.github.alablan.stoneplus.auth.CurrentUser;
import io.github.alablan.stoneplus.config.StonePlusProperties;
import io.github.alablan.stoneplus.file.dto.FileScope;
import io.github.alablan.stoneplus.file.dto.ScopeKind;
import io.github.alablan.stoneplus.file.service.FileDownloadTicketService.DownloadClaim;
import io.github.alablan.stoneplus.ssh.core.HostIdentity;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.time.Instant;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * 一次性下载票据单元测试 (SPEC_FILE_MANAGEMENT §4.2.2).
 *
 * @author Yanglf
 */
class FileDownloadTicketServiceTest {

    private FileDownloadTicketService service;
    private StonePlusProperties properties;

    @BeforeEach
    void setUp() {
        properties = new StonePlusProperties();
        service = new FileDownloadTicketService(properties);
    }

    private FileScope scope() {
        return new FileScope("h1", "a1", "/home/ops", true, ScopeKind.HOST, false,
                new HostIdentity("10.0.0.5", "ops", 22));
    }

    private CurrentUser user() {
        return new CurrentUser("u1", "alice", "session-token", "s1");
    }

    @Test
    void issuedTicketPeeksAsSameUserWithoutConsuming() {
        DownloadClaim claim = service.issue(scope(), "/home/ops/conf.yml", "conf.yml", 1024, user());

        CurrentUser peeked = service.peekAsUser(claim.ticket());
        assertThat(peeked).isNotNull();
        assertThat(peeked.userId()).isEqualTo("u1");
        assertThat(peeked.username()).isEqualTo("alice");
        // peek 不消费 — 可重复校验
        assertThat(service.peekAsUser(claim.ticket())).isNotNull();
        assertThat(service.size()).isEqualTo(1);
    }

    @Test
    void claimConsumesExactlyOnce() {
        DownloadClaim claim = service.issue(scope(), "/home/ops/conf.yml", "conf.yml", 1024, user());

        DownloadClaim first = service.claim(claim.ticket());
        assertThat(first).isNotNull();
        assertThat(first.path()).isEqualTo("/home/ops/conf.yml");
        assertThat(first.scope().hostId()).isEqualTo("h1");
        assertThat(first.filename()).isEqualTo("conf.yml");

        // 单次使用: 第二次 claim 拿不到
        assertThat(service.claim(claim.ticket())).isNull();
        assertThat(service.size()).isEqualTo(0);
    }

    @Test
    void unknownOrBlankTicketIsRejected() {
        assertThat(service.peekAsUser("nonexistent")).isNull();
        assertThat(service.claim("nonexistent")).isNull();
        assertThat(service.peekAsUser("")).isNull();
        assertThat(service.claim(null)).isNull();
    }

    @Test
    void expiredTicketIsRejectedByPeekAndClaim() {
        DownloadClaim claim = service.issue(scope(), "/x", "x", 1, user());
        // 直接篡改签发时间模拟过期 (60s TTL)
        DownloadClaim expired = new DownloadClaim(claim.ticket(), claim.userId(), claim.username(),
                claim.scope(), claim.path(), claim.filename(), claim.size(),
                Instant.now().minusSeconds(properties.getFile().getDownloadTicketTtl().getSeconds() + 1));
        service.forcePutForTest(expired);

        assertThat(service.peekAsUser(expired.ticket())).isNull();
        assertThat(service.claim(expired.ticket())).isNull();
    }

    @Test
    void purgeExpiredRemovesOnlyStaleEntries() {
        DownloadClaim fresh = service.issue(scope(), "/fresh", "fresh", 1, user());
        DownloadClaim stale = service.issue(scope(), "/stale", "stale", 1, user());
        DownloadClaim expired = new DownloadClaim(stale.ticket(), stale.userId(), stale.username(),
                stale.scope(), stale.path(), stale.filename(), stale.size(),
                Instant.now().minusSeconds(3600));
        service.forcePutForTest(expired);

        service.purgeExpired();
        assertThat(service.size()).isEqualTo(1);
        assertThat(service.claim(fresh.ticket())).isNotNull();
    }

    @Test
    void ticketsAreUniquePerIssue() {
        DownloadClaim a = service.issue(scope(), "/a", "a", 1, user());
        DownloadClaim b = service.issue(scope(), "/a", "a", 1, user());
        assertThat(a.ticket()).isNotEqualTo(b.ticket());
        assertThat(a.ticket()).hasSize(64);
    }
}
