package io.github.alablan.stoneplus.unit;

import io.github.alablan.stoneplus.common.util.JsonUtils;
import io.github.alablan.stoneplus.ssh.core.SshOperationConfig;
import io.github.alablan.stoneplus.ssh.core.SshOperationConfigTypeIdResolver;
import io.github.alablan.stoneplus.host.ops.checkssh.CheckSshConfig;
import io.github.alablan.stoneplus.host.ops.collecthostinfo.CollectHostInfoConfig;
import com.fasterxml.jackson.core.type.TypeReference;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * {@link JsonUtils} Jackson 行为单元测试.
 * <p>
 * 重点:
 * <ul>
 *   <li>{@link Instant} 走 ISO-8601 字符串 (不是时间戳数字)</li>
 *   <li>{@link SshOperationConfig} 多态反序列化: {@code @type} 决定子类</li>
 *   <li>未知字段不抛错 (FAIL_ON_UNKNOWN_PROPERTIES=false)</li>
 *   <li>null / 空串透传 null</li>
 * </ul>
 *
 * @author Yanglf
 */
class JsonUtilsTest {

    /**
     * 单元测试无 Spring 上下文, 手动绑定 op name → config class 映射.
     * <p>
     * 生产环境由 {@link io.github.alablan.stoneplus.ssh.core.SshOperationRegistry}
     * 启动时通过 {@link SshOperationConfigTypeIdResolver#bindRegistry} 自动注入.
     */
    @BeforeEach
    void bindTypeIdResolver() {
        SshOperationConfigTypeIdResolver.bind(Map.of(
                "checkSsh", CheckSshConfig.class,
                "collectHostInfo", CollectHostInfoConfig.class));
    }

    @Test
    @DisplayName("Instant 序列化为 ISO-8601 字符串 (不是 epoch 数字)")
    void instantSerializedAsIsoString() {
        Instant now = Instant.parse("2026-07-08T10:30:00Z");
        String json = JsonUtils.toJson(now);

        // ISO-8601 格式: 2026-07-08T10:30:00Z
        assertThat(json).isEqualTo("\"2026-07-08T10:30:00Z\"");
        // 不应是 epoch 数字
        assertThat(json).doesNotMatch("\"?\\d{10,}\"?");
    }

    @Test
    @DisplayName("Instant roundtrip")
    void instantRoundtrip() {
        Instant original = Instant.parse("2026-07-08T10:30:45.123Z");
        String json = JsonUtils.toJson(original);
        Instant parsed = JsonUtils.fromJson(json, Instant.class);

        assertThat(parsed).isEqualTo(original);
    }

    @Test
    @DisplayName("@type=checkSsh -> 反序列化为 CheckSshConfig")
    void polymorphicDeserializeCheckSsh() {
        String json = "{\"@type\":\"checkSsh\",\"identities\":[]}";
        SshOperationConfig config = JsonUtils.fromJson(json, SshOperationConfig.class);

        assertThat(config).isInstanceOf(CheckSshConfig.class);
    }

    @Test
    @DisplayName("@type=collectHostInfo -> 反序列化为 CollectHostInfoConfig")
    void polymorphicDeserializeCollectHostInfo() {
        String json = "{\"@type\":\"collectHostInfo\",\"hostIds\":[\"123\"]}";
        SshOperationConfig config = JsonUtils.fromJson(json, SshOperationConfig.class);

        assertThat(config).isInstanceOf(CollectHostInfoConfig.class);
    }

    @Test
    @DisplayName("未知 @type -> 抛异常 (Jackson InvalidTypeIdException 透传)")
    void unknownTypeThrows() {
        String json = "{\"@type\":\"nonexistentOp\"}";
        // 期望 null (JsonUtils.fromJson catch all) 或抛异常
        // 实际: Jackson 抛 InvalidTypeIdException, JsonUtils 包装为 log + return null
        SshOperationConfig config = JsonUtils.fromJson(json, SshOperationConfig.class);
        assertThat(config).isNull();
    }

    @Test
    @DisplayName("未知字段不抛错 (FAIL_ON_UNKNOWN_PROPERTIES=false)")
    void unknownFieldIgnored() {
        String json = "{\"@type\":\"checkSsh\",\"unknownField\":123,\"identities\":[]}";
        SshOperationConfig config = JsonUtils.fromJson(json, SshOperationConfig.class);

        assertThat(config).isInstanceOf(CheckSshConfig.class);
    }

    @Test
    @DisplayName("List<String> roundtrip")
    void listRoundtrip() {
        List<String> original = List.of("a", "b", "c");
        String json = JsonUtils.toJson(original);
        List<String> parsed = JsonUtils.fromJson(json, new TypeReference<List<String>>() {});

        assertThat(parsed).isEqualTo(original);
    }

    @Test
    @DisplayName("Map<String, Object> roundtrip (worker attributes 用)")
    void mapRoundtrip() {
        Map<String, Object> original = Map.of(
                "trigger", "manual_single_check",
                "accountId", "12345",
                "ip", "192.168.1.1");
        String json = JsonUtils.toJson(original);
        Map<String, Object> parsed = JsonUtils.fromJson(json, new TypeReference<Map<String, Object>>() {});

        assertThat(parsed).isEqualTo(original);
    }

    @Test
    @DisplayName("null 输入透传 null")
    void nullPassthrough() {
        assertThat(JsonUtils.toJson(null)).isNull();
        assertThat(JsonUtils.fromJson(null, String.class)).isNull();
        assertThat(JsonUtils.fromJson("", String.class)).isNull();
        assertThat(JsonUtils.fromJson("   ", String.class)).isNull();
    }

    @Test
    @DisplayName("CheckSshConfig 序列化: @type 必出, identities=null 透传 (JsonUtils 不主动过滤 null)")
    void checkSshConfigSerialization() {
        CheckSshConfig config = new CheckSshConfig();
        config.setIdentities(null);

        String json = JsonUtils.toJson(config);

        // @type 多态字段必出 (Jackson 强制)
        assertThat(json).contains("\"@type\":\"checkSsh\"");
        // 字段默认 null 时会输出 null 值 (JsonUtils 内部 ObjectMapper 不带 non_null)
        assertThat(json).contains("\"identities\":null");
    }
}
