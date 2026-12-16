package io.github.alablan.stoneplus.host.entity;

import java.util.Locale;

/**
 * 账号导出范围 ({@code GET /accounts/export?scope=}).
 * <p>
 * 三种范围共用同一 11 列模板 ({@code AccountExportExcelTemplate}): "校验结果"列
 * 按行取 {@code last_check_result}, "失败类型 / 失败原因"两列仅 FAILED 行有值
 * (成功账号的最近 LOGIN_CHECK message 是"登录成功"类文案, 填进去语义错位).
 * <p>
 * 文件名与 sheet 名都由本枚举派生, 防止下载后的文件分不清是哪批账号.
 *
 * @author Yanglf
 */
public enum AccountExportScope {

    /** 最近一次 SSH 校验失败 (last_check_result = FAILED) — 原始范围, 旧密码回灌用 */
    FAILED("失败账号"),

    /** 最近一次 SSH 校验成功 (last_check_result = SUCCESS) */
    SUCCESS("正常账号"),

    /** 全部账号 (含未校验, last_check_result IS NULL 的行也在内) */
    ALL("全部账号");

    private final String label;

    AccountExportScope(String label) {
        this.label = label;
    }

    /** Excel sheet 名 / 日志与确认文案用的人类可读范围名 */
    public String getLabel() {
        return label;
    }

    /** 导出文件名片段 (failed / success / all), 与请求参数值一一对应 */
    public String filenamePart() {
        return name().toLowerCase(Locale.ROOT);
    }
}
