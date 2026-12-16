package io.github.alablan.stoneplus.schedule.dto;

import io.github.alablan.stoneplus.common.util.JsonUtils;
import io.github.alablan.stoneplus.schedule.entity.ScheduledTask;

import java.time.Instant;

/**
 * 定时调度 VO.
 * <p>
 * nextFireTime / lastFireTime 来自 Quartz 实时查询 (业务表不落 next/last fire 字段),
 * 未注册到 Quartz 时为 null.
 *
 * @author Yanglf
 */
public record ScheduledTaskVO(
        String id,
        String name,
        String opName,
        TargetFilter targetFilter,
        String cronExpression,
        String timezone,
        Boolean enabled,
        String creator,
        Instant createTime,
        Instant updateTime,
        Instant nextFireTime,
        Instant lastFireTime
) {

    public static ScheduledTaskVO from(ScheduledTask ent, Instant nextFireTime, Instant lastFireTime) {
        return new ScheduledTaskVO(
                ent.getId(),
                ent.getName(),
                ent.getOpName(),
                JsonUtils.fromJson(ent.getTargetFilter(), TargetFilter.class),
                ent.getCronExpression(),
                ent.getTimezone(),
                ent.getEnabled(),
                ent.getCreator(),
                ent.getCreateTime(),
                ent.getUpdateTime(),
                nextFireTime,
                lastFireTime
        );
    }
}
