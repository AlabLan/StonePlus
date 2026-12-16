package io.github.alablan.stoneplus.host.entity;

import com.baomidou.mybatisplus.annotation.EnumValue;
import com.fasterxml.jackson.annotation.JsonValue;

/**
 * 账号导入行结果状态.
 *
 * @author Yanglf
 */
public enum ImportRowStatus {

    /** 新增成功 (无重名账号, 新写一行) */
    SUCCESS,
    /** 覆盖更新成功 (账号已存在, overwrite=true 覆盖) */
    OVERWRITTEN,
    /** 跳过 (账号已存在, overwrite=false 跳过) */
    SKIPPED,
    /** 该行解析/入库失败 */
    FAILED;

    @EnumValue
    @JsonValue
    private final String code;

    ImportRowStatus() {
        this.code = name();
    }

    public String getCode() {
        return code;
    }
}
