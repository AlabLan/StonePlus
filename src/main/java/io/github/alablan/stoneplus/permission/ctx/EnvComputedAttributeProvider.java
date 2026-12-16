package io.github.alablan.stoneplus.permission.ctx;

import org.springframework.stereotype.Component;

import java.time.LocalDate;
import java.time.LocalTime;
import java.time.ZoneId;
import java.time.ZonedDateTime;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 环境派生属性维度 (env.hourOfDay/dayOfWeek/isWorkTime), 由 env.timestamp 派生.
 * <p>
 * 与普通 provider 的区别: 采集基准面是<b>已合并(含 ctxOverride)后的时间戳</b>,
 * 由 {@link ContextAssembler} 在覆盖键合并后调用 {@link #compute(long)};
 * 时区取系统默认 (与 RuleFunctions 的 timeBetween/dateBetween 解析时区一致).
 * isWorkTime = 周一至周五 09:00(含)-18:00(不含).
 *
 * @author Yanglf
 */
@Component
public class EnvComputedAttributeProvider implements AttributeProvider {

    /** 工作日起止 (isWorkTime). */
    static final int WORK_START_HOUR = 9;
    static final int WORK_END_HOUR = 18;

    private static final List<AttributeMeta> METAS = List.of(
            new AttributeMeta("env.hourOfDay", "当前小时(0-23)", AttributeDataType.NUMBER,
                    AttributeUiComponent.NUMBER_INPUT, AttributeDimension.ENV_COMPUTED),
            new AttributeMeta("env.dayOfWeek", "星期(1-7, 周一=1)", AttributeDataType.NUMBER,
                    AttributeUiComponent.NUMBER_INPUT, AttributeDimension.ENV_COMPUTED),
            new AttributeMeta("env.isWorkTime", "是否工作时间(周一至五 09:00-18:00)", AttributeDataType.BOOLEAN,
                    AttributeUiComponent.SWITCH, AttributeDimension.ENV_COMPUTED));

    @Override
    public List<AttributeMeta> declare() {
        return METAS;
    }

    /** SPI 路径 (无合并后时间戳时退化用现时刻). */
    @Override
    public Map<String, Object> collect(AttributeCollectContext context) {
        return compute(System.currentTimeMillis());
    }

    /** 由基准时间戳派生 (系统默认时区). */
    public Map<String, Object> compute(long timestampMillis) {
        ZonedDateTime zdt = ZonedDateTime.ofInstant(
                java.time.Instant.ofEpochMilli(timestampMillis), ZoneId.systemDefault());
        LocalTime time = zdt.toLocalTime();
        LocalDate date = zdt.toLocalDate();
        int dayOfWeek = date.getDayOfWeek().getValue(); // 周一=1..周日=7
        boolean workday = dayOfWeek >= 1 && dayOfWeek <= 5;
        boolean workHours = time.getHour() >= WORK_START_HOUR && time.getHour() < WORK_END_HOUR;
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("env.hourOfDay", time.getHour());
        out.put("env.dayOfWeek", dayOfWeek);
        out.put("env.isWorkTime", workday && workHours);
        return out;
    }
}
