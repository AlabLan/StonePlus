package io.github.alablan.stoneplus.host.service.impl;

import com.alibaba.excel.write.handler.SheetWriteHandler;
import com.alibaba.excel.write.metadata.holder.WriteSheetHolder;
import com.alibaba.excel.write.metadata.holder.WriteWorkbookHolder;
import org.apache.poi.ss.usermodel.Sheet;

import java.util.List;

/**
 * 账号导出 Excel 的表头契约 + 列宽 — 三种范围
 * ({@link io.github.alablan.stoneplus.host.entity.AccountExportScope} FAILED / SUCCESS / ALL)
 * <b>共用同一套 11 列</b>, sheet 名由 Controller 按范围传.
 * <p>
 * 与导入模板 {@link AccountExcelTemplate} 的区别:
 * <ul>
 *     <li><b>没有数据验证下拉框</b> — 导出文件是数据快照, 不用于直接回灌 (重新导入时
 *     用户把密码列替换成新密码、补上「是否覆盖」列后走批量导入);</li>
 *     <li><b>没有示例行</b> — 数据行即真实数据, 不加 "(示例)" 染色.</li>
 * </ul>
 * <p>
 * 范围差异不体现在表头, 而在单元格:
 * <ul>
 *     <li>"校验结果"列按行取 {@code last_check_result} (成功 / 失败 / 未校验) —
 *     FAILED 范围恒为"失败", ALL 范围逐行混合;</li>
 *     <li>"失败类型 / 失败原因"两列仅 FAILED 行有值, 成功/未校验行留空.</li>
 * </ul>
 * <p>
 * 列契约 (11 列) 由生产 Controller 和测试代码共享, 防止模板与装配逻辑漂移:
 * <ol>
 *     <li>ip</li>
 *     <li>主机名</li>
 *     <li>用户名</li>
 *     <li>密码 (明文 — 高敏, 见 {@code AccountExportController} 权限口径)</li>
 *     <li>账号类型 (枚举 name, 与导入模板同词表)</li>
 *     <li>标签 (名称按「、」拼接)</li>
 *     <li>最近校验时间 (按请求时区格式化)</li>
 *     <li>校验结果 (按行: 成功 / 失败 / 未校验)</li>
 *     <li>失败类型 ({@code FailureCategory} 枚举 name, 仅失败行)</li>
 *     <li>失败原因 (最近一次 LOGIN_CHECK 历史的 message 原文, 仅失败行)</li>
 *     <li>密码过期时间 (三态: 时间 / 待查询 / 永不过期)</li>
 * </ol>
 *
 * @author Yanglf
 */
public class AccountExportExcelTemplate implements SheetWriteHandler {

    /** 11 列表头, 与 {@code AccountExportService} 装配的行数据列顺序一一对应. */
    public static final List<List<String>> COLUMN_HEADERS = List.of(
            List.of("ip"),
            List.of("主机名"),
            List.of("用户名"),
            List.of("密码"),
            List.of("账号类型"),
            List.of("标签"),
            List.of("最近校验时间"),
            List.of("校验结果"),
            List.of("失败类型"),
            List.of("失败原因"),
            List.of("密码过期时间")
    );

    @Override
    public void afterSheetCreate(WriteWorkbookHolder writeWorkbookHolder, WriteSheetHolder writeSheetHolder) {
        Sheet sheet = writeSheetHolder.getSheet();
        // 列宽 (单位: 字符数, POI 内部 1/256)
        sheet.setColumnWidth(0, 20 * 256);   // ip
        sheet.setColumnWidth(1, 24 * 256);   // 主机名
        sheet.setColumnWidth(2, 20 * 256);   // 用户名
        sheet.setColumnWidth(3, 32 * 256);   // 密码 (覆盖长口令)
        sheet.setColumnWidth(4, 14 * 256);   // 账号类型
        sheet.setColumnWidth(5, 24 * 256);   // 标签
        sheet.setColumnWidth(6, 22 * 256);   // 最近校验时间
        sheet.setColumnWidth(7, 10 * 256);   // 校验结果
        sheet.setColumnWidth(8, 22 * 256);   // 失败类型
        sheet.setColumnWidth(9, 60 * 256);   // 失败原因 (原始 message, 最长 500)
        sheet.setColumnWidth(10, 22 * 256);  // 密码过期时间
    }
}
