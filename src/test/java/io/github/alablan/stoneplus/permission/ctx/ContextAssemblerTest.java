package io.github.alablan.stoneplus.permission.ctx;

import io.github.alablan.stoneplus.auth.ClientInfoExtractor;
import io.github.alablan.stoneplus.auth.UserAgentParser;
import io.github.alablan.stoneplus.user.entity.User;
import io.github.alablan.stoneplus.user.entity.UserStatus;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * AttributeProvider / ContextAssembler 单测:
 * 三维装配 / 嵌套 Map 结构 / ctxOverride 优先级 / 覆盖后时间戳驱动派生维度.
 *
 * @author Yanglf
 */
class ContextAssemblerTest {

    private ContextAssembler assembler;

    @BeforeEach
    void setUp() {
        EnvComputedAttributeProvider computed = new EnvComputedAttributeProvider();
        assembler = new ContextAssembler(
                List.of(new UserStaticAttributeProvider(),
                        new EnvRawAttributeProvider(new ClientInfoExtractor(), new UserAgentParser()),
                        computed),
                computed);
    }

    @Test
    @SuppressWarnings("unchecked")
    void userDimensionNested_andTimestampAlwaysPresent() {
        User user = new User();
        user.setId("42");
        user.setUsername("alice");
        user.setEmail("a@b.c");
        user.setStatus(UserStatus.ACTIVE);

        Map<String, Object> ctx = assembler.assemble(user, null, null);
        Map<String, Object> userNode = (Map<String, Object>) ctx.get("user");
        assertThat(userNode).containsEntry("id", "42")
                .containsEntry("username", "alice")
                .containsEntry("status", "ACTIVE");
        Map<String, Object> envNode = (Map<String, Object>) ctx.get("env");
        // 无 request: ip 缺席, timestamp 必须在 (时间窗规则需要基准)
        assertThat(envNode).doesNotContainKey("ip").containsKey("timestamp");
        assertThat(envNode).containsKeys("hourOfDay", "dayOfWeek", "isWorkTime");

        // ROLE 目标 (user=null): user 维度缺席
        Map<String, Object> roleCtx = assembler.assemble(null, null, null);
        assertThat(roleCtx).doesNotContainKey("user");
    }

    @Test
    @SuppressWarnings("unchecked")
    void ctxOverride_flatAndNested_bothApplied() {
        Map<String, Object> ctx = assembler.assemble(null, null, Map.of(
                "env.ip", "10.20.1.5",
                "user", Map.of("region", "east")));
        Map<String, Object> envNode = (Map<String, Object>) ctx.get("env");
        assertThat(envNode).containsEntry("ip", "10.20.1.5");
        Map<String, Object> userNode = (Map<String, Object>) ctx.get("user");
        assertThat(userNode).containsEntry("region", "east");
    }

    @Test
    @SuppressWarnings("unchecked")
    void overriddenTimestamp_drivesComputedDimension_butExplicitKeyWins() {
        // 固定到某个周一 10:00 (系统默认时区)
        LocalDateTime mondayTen = LocalDateTime.of(2026, 11, 2, 10, 0); // 2026-11-02 是周一
        long ts = mondayTen.atZone(ZoneId.systemDefault()).toInstant().toEpochMilli();
        Map<String, Object> ctx = assembler.assemble(null, null, Map.of("env.timestamp", ts));
        Map<String, Object> envNode = (Map<String, Object>) ctx.get("env");
        assertThat(envNode).containsEntry("timestamp", ts)
                .containsEntry("hourOfDay", 10)
                .containsEntry("dayOfWeek", 1)
                .containsEntry("isWorkTime", true);

        // 显式覆盖派生键: 以 override 为准
        Map<String, Object> ctx2 = assembler.assemble(null, null,
                Map.of("env.timestamp", ts, "env.isWorkTime", false));
        assertThat((Map<String, Object>) ctx2.get("env"))
                .containsEntry("isWorkTime", false)
                .containsEntry("hourOfDay", 10);
    }

    @Test
    void declaredKeys_coverAllThreeDimensions() {
        assertThat(assembler.declaredKeys()).contains(
                "user.id", "user.status",
                "env.ip", "env.timestamp",
                "env.hourOfDay", "env.dayOfWeek", "env.isWorkTime");
        assertThat(assembler.allMetas())
                .allMatch(m -> m.key() != null && m.dataType() != null && m.dimension() != null);
    }
}
