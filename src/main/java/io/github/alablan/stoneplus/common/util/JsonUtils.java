package io.github.alablan.stoneplus.common.util;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.SerializationFeature;
import com.fasterxml.jackson.datatype.jsr310.JavaTimeModule;
import lombok.experimental.UtilityClass;
import lombok.extern.slf4j.Slf4j;

/**
 * Jackson 工具.
 * <p>
 * 内部 {@link ObjectMapper} 预配置:
 * <ul>
 *     <li>支持 {@code java.time.*}</li>
 *     <li>忽略未知字段</li>
 *     <li>关闭时间戳序列化 (使用 ISO-8601 字符串)</li>
 * </ul>
 *
 * @author Yanglf
 */
@Slf4j
@UtilityClass
public class JsonUtils {

    private final ObjectMapper MAPPER = new ObjectMapper()
            .registerModule(new JavaTimeModule())
            .disable(SerializationFeature.WRITE_DATES_AS_TIMESTAMPS)
            .disable(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES);

    public String toJson(Object obj) {
        if (obj == null) return null;
        try {
            return MAPPER.writeValueAsString(obj);
        } catch (Exception e) {
            log.error("JSON 序列化失败: {}", obj, e);
            return null;
        }
    }

    public <T> T fromJson(String json, Class<T> clazz) {
        if (json == null || json.isBlank()) return null;
        try {
            return MAPPER.readValue(json, clazz);
        } catch (Exception e) {
            log.error("JSON 反序列化失败: {}", json, e);
            return null;
        }
    }

    public <T> T fromJson(String json, TypeReference<T> typeRef) {
        if (json == null || json.isBlank()) return null;
        try {
            return MAPPER.readValue(json, typeRef);
        } catch (Exception e) {
            log.error("JSON 反序列化失败: {}", json, e);
            return null;
        }
    }
}
