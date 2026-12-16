package io.github.alablan.stoneplus.process.service.internal;

import io.github.alablan.stoneplus.process.dto.ProcessDetailSnapshot.EnvBlock;
import io.github.alablan.stoneplus.process.dto.ProcessDetailSnapshot.EnvVar;
import org.junit.jupiter.api.Test;

import java.util.Map;
import java.util.function.Function;
import java.util.stream.Collectors;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * {@link EnvRedactor} 单测 — key 名单脱敏 + 双保险丝.
 * <p>
 * 取舍哲学 (与 CommandRedactor 同源): 误脱敏代价小, 漏脱敏代价大.
 *
 * @author Yanglf
 */
class EnvRedactorTest {

    private static Map<String, EnvVar> toMap(EnvBlock block) {
        return block.vars().stream().collect(Collectors.toMap(EnvVar::k, Function.identity()));
    }

    @Test
    void sensitiveKeys_masked() {
        // 名单命中: 密码/令牌/凭据/URL 型 (jdbc 凭据内嵌) 全部打码
        String raw = """
                DB_PASS=secret123
                SPRING_DATASOURCE_URL=jdbc:mysql://root:pw@10.0.0.1/db
                MYSQL_PWD=rootpw
                API_TOKEN=abc
                monitor_key=kkk
                """;
        EnvBlock block = EnvRedactor.redact(raw);
        Map<String, EnvVar> m = toMap(block);

        assertThat(m.get("DB_PASS").v()).isEqualTo(EnvRedactor.MASK);
        assertThat(m.get("DB_PASS").masked()).isTrue();
        assertThat(m.get("SPRING_DATASOURCE_URL").masked()).isTrue();  // URL 名单: jdbc 凭据内嵌
        assertThat(m.get("MYSQL_PWD").masked()).isTrue();              // *PWD* 命中
        assertThat(m.get("API_TOKEN").masked()).isTrue();
        assertThat(m.get("monitor_key").masked()).isTrue();            // 大小写不敏感
        assertThat(m.get("DB_PASS").v()).doesNotContain("secret");
    }

    @Test
    void benignKeys_clearValue() {
        String raw = """
                PATH=/usr/bin:/bin:/opt/x=y
                JAVA_HOME=/usr/local/jdk
                LANG=en_US.UTF-8
                TZ=Asia/Shanghai
                """;
        EnvBlock block = EnvRedactor.redact(raw);
        Map<String, EnvVar> m = toMap(block);

        assertThat(m.get("PATH").v()).isEqualTo("/usr/bin:/bin:/opt/x=y");  // value 含 '=' 不误切
        assertThat(m.get("PATH").masked()).isFalse();
        assertThat(m.get("JAVA_HOME").v()).isEqualTo("/usr/local/jdk");
        assertThat(m.get("TZ").masked()).isFalse();
        assertThat(block.count()).isEqualTo(4);
        assertThat(block.truncated()).isFalse();
    }

    @Test
    void outputSortedByKey_stable() {
        String raw = "Z=1\nA=2\nM=3\n";
        EnvBlock block = EnvRedactor.redact(raw);
        assertThat(block.vars()).extracting(EnvVar::k)
                .containsExactly("A", "M", "Z");  // TreeMap 升序, 输出稳定可测
    }

    @Test
    void oversizeValue_truncatedAtLimit() {
        String raw = "BIG=" + "x".repeat(EnvRedactor.MAX_VALUE_LENGTH + 100) + "\nA=1\n";
        EnvBlock block = EnvRedactor.redact(raw);
        EnvVar big = toMap(block).get("BIG");

        assertThat(big.v()).hasSize(EnvRedactor.MAX_VALUE_LENGTH);
        assertThat(big.truncated()).isTrue();
        assertThat(block.truncated()).isTrue();
        assertThat(toMap(block)).containsKey("A");  // 截断不影响后续条目
    }

    @Test
    void totalCapStopsCollecting_andFlagsTruncated() {
        // 层 1 总量保险丝: 单值 1900 字符 (低于单值 2KB 上限, 不触发单值截断)
        // × 110 条 = 209KB > 200KB 上限 → 第 106 条起停止收纳
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < 110; i++) {
            sb.append("VAR_").append(i).append("=").append("v".repeat(1900)).append('\n');
        }
        EnvBlock block = EnvRedactor.redact(sb.toString());

        assertThat(block.truncated()).isTrue();
        assertThat(block.count()).isLessThan(110);
        assertThat(block.vars()).allSatisfy(v -> {
            assertThat(v.v()).hasSize(1900);
            assertThat(v.truncated()).isFalse();
        });
    }

    @Test
    void maskedValues_doNotConsumeBudget() {
        // 打码值恒 6 字符不进总量 — 全敏感名单场景不会因保险丝丢条目
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < 100; i++) {
            sb.append("SECRET_VAR_").append(i).append("=").append("s".repeat(4096)).append('\n');
        }
        EnvBlock block = EnvRedactor.redact(sb.toString());

        assertThat(block.count()).isEqualTo(100);
        assertThat(block.vars()).allMatch(EnvVar::masked);
        assertThat(block.truncated()).isFalse();
    }

    @Test
    void malformedLines_skipped() {
        // 多行 value 的尾段 (无 '=') / 空 key / 空行 → 全部跳过
        String raw = "\nNOEQUALS_LINE\n=somewhere\nKEY=ok\nTAIL_OF_PREVIOUS\n";
        EnvBlock block = EnvRedactor.redact(raw);
        assertThat(block.count()).isEqualTo(1);
        assertThat(toMap(block)).containsOnlyKeys("KEY");
    }

    @Test
    void blankInput_emptyBlock() {
        assertThat(EnvRedactor.redact(null).count()).isZero();
        assertThat(EnvRedactor.redact("").vars()).isEmpty();
        assertThat(EnvRedactor.redact("   \n").vars()).isEmpty();
    }

    @Test
    void isSensitive_patternCoverage() {
        assertThat(EnvRedactor.isSensitive("DB_PASS")).isTrue();
        assertThat(EnvRedactor.isSensitive("db_pass")).isTrue();      // 大小写不敏感
        assertThat(EnvRedactor.isSensitive("PASSWORD")).isTrue();
        assertThat(EnvRedactor.isSensitive("MYSQL_PWD")).isTrue();    // *PWD*
        assertThat(EnvRedactor.isSensitive("SPRING_DATASOURCE_URL")).isTrue();  // *URL*
        assertThat(EnvRedactor.isSensitive("SSL_CERT")).isTrue();     // *CERT*
        assertThat(EnvRedactor.isSensitive("PATH")).isFalse();
        assertThat(EnvRedactor.isSensitive("LANG")).isFalse();
        assertThat(EnvRedactor.isSensitive("JAVA_HOME")).isFalse();   // *KEY* 不误伤 HOME
        assertThat(EnvRedactor.isSensitive(null)).isFalse();
    }

    @Test
    void benignExactKeys_exemptedDespitePatternHit() {
        // 精确豁免: 系统固定名良性变量 (目录路径 / 连接元数据, 无凭据) — 误打码 = 丢诊断线索
        String raw = """
                PWD=/opt/myapp
                OLDPWD=/home/appuser
                SSH_CONNECTION=192.168.1.20 52344 10.0.0.5 22
                SSH_AUTH_SOCK=/tmp/ssh-XXXX/agent.1234
                """;
        EnvBlock block = EnvRedactor.redact(raw);
        Map<String, EnvVar> m = toMap(block);

        assertThat(m.get("PWD").v()).isEqualTo("/opt/myapp");           // *PWD* 命中但精确豁免
        assertThat(m.get("PWD").masked()).isFalse();
        assertThat(m.get("OLDPWD").masked()).isFalse();
        assertThat(m.get("SSH_CONNECTION").v()).contains("192.168.1.20");  // *CONN* 命中但精确豁免
        assertThat(m.get("SSH_AUTH_SOCK").masked()).isFalse();          // *AUTH* 命中但精确豁免
        assertThat(block.count()).isEqualTo(4);
    }

    @Test
    void benignExemption_isCaseSensitiveExactOnly() {
        // 豁免只认系统规范拼写 — 小写 "pwd" 这类同名变体 (可能被人塞了密) 仍按敏感打码,
        // 前缀/后缀变体 (PWD_FAKE / MY_PWD) 也不放行
        EnvBlock block = EnvRedactor.redact("pwd=secret\nPWD_FAKE=/x\nMY_PWD=y\nPWD=/opt/ok\n");
        Map<String, EnvVar> m = toMap(block);

        assertThat(m.get("pwd").masked()).isTrue();
        assertThat(m.get("PWD_FAKE").masked()).isTrue();
        assertThat(m.get("MY_PWD").masked()).isTrue();
        assertThat(m.get("PWD").v()).isEqualTo("/opt/ok");
    }
}
