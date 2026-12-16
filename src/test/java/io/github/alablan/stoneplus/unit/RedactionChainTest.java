package io.github.alablan.stoneplus.unit;

import io.github.alablan.stoneplus.terminal.redact.OptionPasswordRedactor;
import io.github.alablan.stoneplus.terminal.redact.RedactionChain;
import io.github.alablan.stoneplus.terminal.redact.SshpassRedactor;
import io.github.alablan.stoneplus.terminal.redact.UrlCredentialRedactor;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 脱敏责任链测试.
 * <p>
 * 核心场景是"一条命令多种凭据": 链必须<b>逐级全量应用</b>,
 * 首个命中即止会让后出现的凭据明文进审计表 (历史 bug 回归).
 */
class RedactionChainTest {

    private final RedactionChain chain = new RedactionChain(List.of(
            new SshpassRedactor(), new OptionPasswordRedactor(), new UrlCredentialRedactor()));

    @Test
    void noMatchReturnsOriginalText() {
        var r = chain.redact("ls -l /tmp");
        assertEquals("ls -l /tmp", r.text());
        assertFalse(r.redacted());
    }

    @Test
    void sshpassPositionalPasswordMasked() {
        var r = chain.redact("sshpass -p s3cret ssh root@10.0.0.5");
        assertEquals("sshpass -p ****** ssh root@10.0.0.5", r.text());
        assertTrue(r.redacted());
    }

    @Test
    void mysqlGluedShortOptionMasked() {
        assertEquals("mysql -u root -p******", chain.redact("mysql -u root -psecret").text());
    }

    @Test
    void mysqlSpacedShortOptionMasked() {
        assertEquals("mysql -u root -p ******", chain.redact("mysql -u root -p secret").text());
    }

    @Test
    void longOptionMasked() {
        var r = chain.redact("mongorestore --username admin --password=pa55 --host db");
        assertEquals("mongorestore --username admin --password=****** --host db", r.text());
        assertTrue(r.redacted());
    }

    @Test
    void curlUserAndPasswordBothMasked_multiCredential() {
        var r = chain.redact("curl -u admin:pa55 https://admin:pa55@example.com/api");
        assertEquals("curl -u admin:****** https://admin:******@example.com/api", r.text());
        assertTrue(r.redacted());
    }

    @Test
    void sshpassAndMysqlBothMasked_multiCredential() {
        // 修复前 (首个命中即止): SshpassRedactor 命中后 -ps2 明文进审计表
        var r = chain.redact("sshpass -p s1 mysql -u root -ps2 -e 'select 1'");
        assertFalse(r.text().contains("s1"), "sshpass 密码必须被抹掉");
        assertFalse(r.text().contains("s2"), "mysql 密码必须被抹掉");
        assertTrue(r.text().contains("******"));
        assertTrue(r.redacted());
    }

    @Test
    void commandSkeletonPreserved() {
        // 只抹密码本身, 保留命令骨架 (审计排障价值)
        var r = chain.redact("sshpass -p s3cret rsync -av /data backup@host:/backup");
        assertTrue(r.text().startsWith("sshpass -p ****** rsync -av /data backup@host:/backup"));
    }

    @Test
    void idempotentOnAlreadyMaskedText() {
        // 契约: 节点对已脱敏文本再次匹配必须无副作用 (入参可能是前序节点的结果)
        var first = chain.redact("sshpass -p s3cret ssh host");
        var second = chain.redact(first.text());
        assertEquals(first.text(), second.text());
    }
}
