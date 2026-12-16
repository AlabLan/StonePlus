package io.github.alablan.stoneplus.process.entity;

import com.baomidou.mybatisplus.annotation.EnumValue;
import com.fasterxml.jackson.annotation.JsonValue;

/**
 * 服务导入行结果状态.
 * <p>
 * 刻意不复用账号导入的 {@code ImportRowStatus}: 值集不同 — 无 OVERWRITTEN
 * (同主机同账号下同名服务一律 SKIPPED 不覆盖, 2026-10-10 设计决策; V26 唯一域收窄).
 *
 * @author Yanglf
 */
public enum ProcessImportRowStatus {

    /** 创建成功 (可能带 warningMessage 说明) */
    SUCCESS,
    /** 跳过: 同主机同账号下同名服务已存在 (不覆盖参数值) 或表内重复行 */
    SKIPPED,
    /** 该行解析/校验/入库失败 */
    FAILED;

    @EnumValue
    @JsonValue
    private final String code;

    ProcessImportRowStatus() {
        this.code = name();
    }

    public String getCode() {
        return code;
    }
}
