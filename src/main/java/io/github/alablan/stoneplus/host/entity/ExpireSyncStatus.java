package io.github.alablan.stoneplus.host.entity;

import com.baomidou.mybatisplus.annotation.EnumValue;
import com.fasterxml.jackson.annotation.JsonValue;

/**
 * 账号导入任务 - expire_time 同步子状态 (保留枚举, 当前流程不再走 stage 2).
 * <p>
 * 历史流程: 与 {@link ImportTaskStatus} 正交, 主任务 SUCCESS 后, 同步子任务单独跟踪 expire_time 拉取.
 * 当前流程: expire_time 同步已并入通用任务系统 (由 {@code OpOrchestrationHelper.afterImport}
 * 触发 {@code getExpireTime} task), 本枚举保留枚举值以兼容历史 DB 行.
 * <p>
 * 状态机: {@code WAITING -> RUNNING -> (DONE|PARTIAL)}.
 *
 * @author Yanglf
 */
public enum ExpireSyncStatus {

    /** 等待子任务启动 (主任务 SUCCESS 后) */
    WAITING,
    /** 子任务正在执行 (异步调 getExpireTime Operation) */
    RUNNING,
    /** 全部账号 expire_time 已同步 */
    DONE,
    /** 部分账号同步成功, 部分失败 */
    PARTIAL;

    @EnumValue
    @JsonValue
    private final String code;

    ExpireSyncStatus() {
        this.code = name();
    }

    public String getCode() {
        return code;
    }
}
