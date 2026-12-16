package io.github.alablan.stoneplus.host.service.impl;

import com.alibaba.excel.write.handler.CellWriteHandler;
import com.alibaba.excel.write.handler.SheetWriteHandler;
import com.alibaba.excel.write.handler.context.CellWriteHandlerContext;
import com.alibaba.excel.write.metadata.holder.WriteSheetHolder;
import com.alibaba.excel.write.metadata.holder.WriteWorkbookHolder;
import org.apache.poi.ss.usermodel.Cell;
import org.apache.poi.ss.usermodel.CellStyle;
import org.apache.poi.ss.usermodel.DataValidation;
import org.apache.poi.ss.usermodel.DataValidationConstraint;
import org.apache.poi.ss.usermodel.DataValidationHelper;
import org.apache.poi.ss.usermodel.FillPatternType;
import org.apache.poi.ss.usermodel.Font;
import org.apache.poi.ss.usermodel.IndexedColors;
import org.apache.poi.ss.usermodel.Sheet;
import org.apache.poi.ss.usermodel.Workbook;
import org.apache.poi.ss.util.CellRangeAddressList;

import java.util.List;

/**
 * Excel 模板样式 + 验证.
 * <p>
 * 1) 给 account_type (D 列) / overwrite (E 列) 加数据验证下拉框.
 * 2) 给第 2 行 (示例数据) 加浅黄底+灰色斜体, 提示用户这是模板示例.
 * <p>
 * 模板契约常量 ({@link #COLUMN_HEADERS} / {@link #SAMPLE_ROW} / {@link #ACCOUNT_TYPES} /
 * {@link #OVERWRITE_OPTIONS}) 由生产 Controller 和测试代码共享, 防止模板与测试 xlsx 形态
 * 漂移导致导入静默丢行.
 */
public class AccountExcelTemplate implements SheetWriteHandler, CellWriteHandler {

    /** 6 列表头, 与 {@link #SAMPLE_ROW} 列顺序一致; {@code 账号标签} 为可选列 (无星号, 解析按列序). */
    public static final List<List<String>> COLUMN_HEADERS = List.of(
            List.of("ip"),
            List.of("用户名"),
            List.of("密码"),
            List.of("账号类型"),
            List.of("是否覆盖"),
            List.of("账号标签")
    );

    /**
     * 模板示例行 (带 "(示例)" 后缀, 导入时被整行跳过).
     * 账号标签演示分号分隔 (2026-10-13 新增列; 不存在的标签自动创建, 名称统一转小写).
     */
    public static final List<List<String>> SAMPLE_ROW = List.of(
            List.of("192.168.1.10(示例)", "root(示例)", "Example@123(示例)", "ROOT(示例)", "否(示例)",
                    "生产;核心(示例)")
    );

    /** 账号类型下拉框值 (D 列), 与 {@code AccountType} 枚举 name 一一对应. */
    public static final List<String> ACCOUNT_TYPES = List.of(
            "ROOT", "SUDO_NOPASS", "SUDO_PASS", "NORMAL"
    );

    /** 是否覆盖下拉框值 (E 列): "否"=false, "是"=true. */
    public static final List<String> OVERWRITE_OPTIONS = List.of("否", "是");

    /** 示例行索引 (0=表头, 1=示例) */
    private static final int SAMPLE_ROW_INDEX = 1;
    /** 下拉框起始行: 1-indexed, 1=表头, 2=示例, 3 起是用户填写区 */
    private static final int FIRST_DATA_ROW = 3;
    /** 下拉框结束行: 留 10000 行空间, 10000+2=10002 */
    private static final int LAST_DATA_ROW = 10002;

    /** 缓存: 示例行单元格样式 (在 afterSheetCreate 中创建一次, 6 个单元格共用) */
    private CellStyle sampleCellStyle;

    @Override
    public void afterSheetCreate(WriteWorkbookHolder writeWorkbookHolder, WriteSheetHolder writeSheetHolder) {
        Sheet sheet = writeSheetHolder.getSheet();
        Workbook workbook = writeWorkbookHolder.getWorkbook();
        DataValidationHelper helper = sheet.getDataValidationHelper();

        // 列宽 (单位: 字符数, POI 内部 1/256): 适配最长内容 + "(示例)" 后缀, 避免默认窄列遮挡
        sheet.setColumnWidth(0, 22 * 256);  // ip (e.g. 192.168.1.10(示例))
        sheet.setColumnWidth(1, 32 * 256);  // 用户名 (Linux 最大用户名长度 32)
        sheet.setColumnWidth(2, 40 * 256);  // 密码 (覆盖长口令/短语)
        sheet.setColumnWidth(3, 22 * 256);  // 账号类型 (e.g. SUDO_NOPASS(示例))
        sheet.setColumnWidth(4, 14 * 256);  // 是否覆盖
        sheet.setColumnWidth(5, 22 * 256);  // 账号标签 (分号分隔, 多个时较宽)

        // D 列 (1-indexed 4): 账号类型
        addDropdown(helper, sheet, 4, ACCOUNT_TYPES);
        // E 列 (1-indexed 5): 是否覆盖
        addDropdown(helper, sheet, 5, OVERWRITE_OPTIONS);

        // 示例行样式: 浅黄底 + 灰色斜体
        sampleCellStyle = workbook.createCellStyle();
        Font font = workbook.createFont();
        font.setColor(IndexedColors.GREY_50_PERCENT.getIndex());
        font.setItalic(true);
        sampleCellStyle.setFont(font);
        sampleCellStyle.setFillForegroundColor(IndexedColors.LIGHT_YELLOW.getIndex());
        sampleCellStyle.setFillPattern(FillPatternType.SOLID_FOREGROUND);
    }

    @Override
    public void afterCellDispose(CellWriteHandlerContext context) {
        // 只给示例行染色, 跳过表头和其他数据行
        if (Boolean.TRUE.equals(context.getHead())) return;
        if (context.getRowIndex() == null || context.getRowIndex() != SAMPLE_ROW_INDEX) return;

        Cell cell = context.getCell();
        if (cell == null || sampleCellStyle == null) return;
        cell.setCellStyle(sampleCellStyle);
    }

    private void addDropdown(DataValidationHelper helper, Sheet sheet, int columnIndex, List<String> options) {
        DataValidationConstraint constraint = helper.createExplicitListConstraint(
                options.toArray(new String[0]));
        CellRangeAddressList range = new CellRangeAddressList(
                FIRST_DATA_ROW - 1, LAST_DATA_ROW - 1, columnIndex - 1, columnIndex - 1);
        DataValidation validation = helper.createValidation(constraint, range);
        validation.setSuppressDropDownArrow(true);
        validation.setShowErrorBox(true);
        sheet.addValidationData(validation);
    }
}
