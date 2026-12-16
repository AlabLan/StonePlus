package io.github.alablan.stoneplus.common.base;

import io.github.alablan.stoneplus.auth.OperatorUtils;
import com.baomidou.mybatisplus.core.handlers.MetaObjectHandler;
import org.apache.ibatis.reflection.MetaObject;
import org.springframework.stereotype.Component;

import java.time.Instant;

/**
 * MyBatis-Plus 审计字段自动填充.
 * <p>
 * 配合 {@link BaseEntity} 使用, 自动填充 createTime / updateTime / createBy / updateBy.
 * <p>
 * <strong>时间字段为 {@link Instant} (UTC), 由 {@link io.github.alablan.stoneplus.common.handler.UtcInstantTypeHandler}
 * 桥接 MySQL {@code DATETIME} 列.</strong>
 *
 * <p>{@code createBy} / {@code updateBy} 填当前登录用户 (见 {@link OperatorUtils#currentUsername()});
 * 无登录上下文 (Quartz / Worker 线程) 兜底 {@code "system"}.
 *
 * @author Yanglf
 */
@Component
public class AuditFillHandler implements MetaObjectHandler {

    @Override
    public void insertFill(MetaObject metaObject) {
        Instant now = Instant.now();
        String currentUser = OperatorUtils.currentUsername();

        strictInsertFill(metaObject, "createTime", Instant.class, now);
        strictInsertFill(metaObject, "updateTime", Instant.class, now);
        strictInsertFill(metaObject, "createBy", String.class, currentUser);
        strictInsertFill(metaObject, "updateBy", String.class, currentUser);
    }

    @Override
    public void updateFill(MetaObject metaObject) {
        strictUpdateFill(metaObject, "updateTime", Instant.class, Instant.now());
        strictUpdateFill(metaObject, "updateBy", String.class, OperatorUtils.currentUsername());
    }
}
