package io.github.alablan.stoneplus.host.entity;

import com.baomidou.mybatisplus.annotation.EnumValue;
import com.fasterxml.jackson.annotation.JsonValue;

/**
 * 主机创建来源 (来源维度, 与 {@link HostStatus} 正交).
 * <p>
 * 创建时一次性写入, 不可变: 用户改 ip、改 hostname、改标签都不会改变来源.
 *
 * <h2>序列化策略</h2>
 * {@link JsonValue} 与 {@link EnumValue} 同时绑定到 {@link #code}, 由构造器强制 {@code code == name()},
 * DB 列与 HTTP 出入参统一为语义化字符串, 前端可"复制粘贴回填".
 *
 * @author Yanglf
 */
public enum CreatedSource {

    /** Excel 批量导入 (AccountImportController) 自动创建 */
    IMPORT,
    /** 用户通过 HostController.create 手动创建 */
    MANUAL,
    /** 预留: 自动发现 / API 同步 / 其他系统接入 */
    DISCOVERY;

    @EnumValue
    @JsonValue
    private final String code;

    CreatedSource() {
        this.code = name();
    }

    public String getCode() {
        return code;
    }
}