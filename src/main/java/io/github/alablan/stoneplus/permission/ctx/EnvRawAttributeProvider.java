package io.github.alablan.stoneplus.permission.ctx;

import io.github.alablan.stoneplus.auth.ClientInfoExtractor;
import io.github.alablan.stoneplus.auth.UserAgentParser;
import jakarta.servlet.http.HttpServletRequest;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 环境原始属性维度 (env.ip/device/browser/os/timestamp).
 * <p>
 * ip/device/browser/os 由当前 HTTP 请求提取 ({@link ClientInfoExtractor} +
 * {@link UserAgentParser}); 无请求上下文时仅 {@code env.timestamp} 仍可用
 * (时间窗类规则在仿真/后台判定下依然需要基准时刻).
 *
 * @author Yanglf
 */
@Component
@RequiredArgsConstructor
public class EnvRawAttributeProvider implements AttributeProvider {

    private static final List<AttributeMeta> METAS = List.of(
            new AttributeMeta("env.ip", "客户端IP", AttributeDataType.IP,
                    AttributeUiComponent.IP_INPUT, AttributeDimension.ENV_RAW),
            new AttributeMeta("env.device", "设备类型", AttributeDataType.STRING,
                    AttributeUiComponent.SELECT, AttributeDimension.ENV_RAW),
            new AttributeMeta("env.browser", "浏览器", AttributeDataType.STRING,
                    AttributeUiComponent.TEXT_INPUT, AttributeDimension.ENV_RAW),
            new AttributeMeta("env.os", "操作系统", AttributeDataType.STRING,
                    AttributeUiComponent.TEXT_INPUT, AttributeDimension.ENV_RAW),
            new AttributeMeta("env.timestamp", "当前时刻(epoch毫秒)", AttributeDataType.DATETIME,
                    AttributeUiComponent.DATE_RANGE, AttributeDimension.ENV_RAW));

    private final ClientInfoExtractor clientInfoExtractor;
    private final UserAgentParser userAgentParser;

    @Override
    public List<AttributeMeta> declare() {
        return METAS;
    }

    @Override
    public Map<String, Object> collect(AttributeCollectContext context) {
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("env.timestamp", System.currentTimeMillis());
        HttpServletRequest request = context == null ? null : context.request();
        if (request == null) {
            return out;
        }
        String ua = clientInfoExtractor.extractUserAgent(request);
        UserAgentParser.Parsed parsed = userAgentParser.parse(ua);
        out.put("env.ip", clientInfoExtractor.extractIp(request));
        out.put("env.device", parsed.device());
        out.put("env.browser", parsed.browser());
        out.put("env.os", parsed.os());
        return out;
    }
}
