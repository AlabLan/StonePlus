package io.github.alablan.stoneplus.host.entity;

import com.baomidou.mybatisplus.annotation.EnumValue;
import com.fasterxml.jackson.annotation.JsonValue;

/**
 * 账号导入任务主状态.
 * <p>
 * 状态机: {@code PENDING -> PROCESSING -> (SUCCESS|FAILED|PARTIAL)}.
 *
 * @author Yanglf
 */
public enum ImportTaskStatus {

    /** 任务已创建, 等待 stage1 启动 */
    PENDING,
    /** stage1 正在执行 (解析 Excel + 入库) */
    PROCESSING,
    /** 全部行成功 (无失败, 无 SKIPPED) */
    SUCCESS,
    /** 全部行失败 */
    FAILED,
    /** 部分行成功, 部分失败 (允许含 SKIPPED) */
    PARTIAL;

    @EnumValue
    @JsonValue
    private final String code;

    ImportTaskStatus() {
        this.code = name();
    }

    public String getCode() {
        return code;
    }
}
