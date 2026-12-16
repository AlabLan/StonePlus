package io.github.alablan.stoneplus.distribution.support;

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
import org.apache.poi.ss.usermodel.Row;
import org.apache.poi.ss.usermodel.Sheet;
import org.apache.poi.ss.usermodel.Workbook;
import org.apache.poi.ss.util.CellRangeAddressList;

import java.util.List;

/**
 * 文件分发 Excel 模板样式 + 数据验证 (SPEC_FILE_DISTRIBUTION §2.1; 骨架镜像
 * {@code ProcessImportTemplate}).
 * <p>
 * 14 列, 四个下拉列: 源位置 / 源类型 / 目录不存在时创建 / 目标已存在时.
 * 示例行带 {@link #SAMPLE_SUFFIX} 后缀, 解析侧整行跳过 (单一真相源在本类).
 * <p>
 * 模板契约常量 ({@link #COLUMN_HEADERS} / {@link #SAMPLE_ROWS} / 下拉值 /
 * {@link #INSTRUCTIONS}) 由生产 Controller 与测试代码共享, 防止模板/测试漂移
 * 导致导入静默丢行.
 *
 * @author Yanglf
 */
public class FileDistTemplate implements SheetWriteHandler, CellWriteHandler {

    /** 模板示例行后缀 — 解析侧以此整行跳过, 单一真相源 */
    public static final String SAMPLE_SUFFIX = "(示例)";

    // ---- 下拉列中文值 (解析侧引用同一常量, 模板改文案解析自动跟随) ----
    public static final String SRC_LOCATION_REMOTE = "远端主机";
    public static final String SRC_LOCATION_LOCAL = "平台本机";
    public static final String SRC_TYPE_FILE = "文件";
    public static final String SRC_TYPE_DIR = "目录";
    public static final String YES_LABEL = "是";
    public static final String NO_LABEL = "否";
    public static final String POLICY_SKIP = "跳过";
    public static final String POLICY_OVERWRITE = "覆盖";
    public static final String POLICY_BACKUP_OVERWRITE = "备份后覆盖";

    /**
     * 14 列表头, 与 {@link #SAMPLE_ROWS} 列顺序一致; 必填/选填用文字标注 (不用 *,
     * 用户反馈 "* 不清晰"), 特殊语义在括号内点名 (本机源不填 / 目标机执行).
     * 解析按列序不按表头名, 表头文案改动对解析无影响.
     */
    public static final List<List<String>> COLUMN_HEADERS = List.of(
            List.of("行号（必填）"),
            List.of("源位置（必填）"),
            List.of("源类型（必填）"),
            List.of("源主机IP（本机源不填）"),
            List.of("源账号（本机源不填）"),
            List.of("源路径（必填）"),
            List.of("目标主机IP（必填）"),
            List.of("目标账号（必填）"),
            List.of("目标父目录（必填）"),
            List.of("目标名称（选填）"),
            List.of("目录不存在时创建（必填）"),
            List.of("目标已存在时（必填）"),
            List.of("传输前命令（选填·目标机执行）"),
            List.of("传输后命令（选填·目标机执行）")
    );

    /**
     * 模板示例行 (带 {@link #SAMPLE_SUFFIX} 后缀, 导入时整行跳过).
     * 四行演示完整矩阵: 文件/目录 × 不改名/改名 — 统一路径语义 (2026-10-16):
     * 两种模式目标路径都 = 目标父目录, 目标名称都选填 (留空 = 源名称)。
     */
    public static final List<List<String>> SAMPLE_ROWS = List.of(
            // 1. 文件 · 不改名: /data/release/app.tar.gz
            List.of("1" + SAMPLE_SUFFIX, SRC_LOCATION_REMOTE + SAMPLE_SUFFIX, SRC_TYPE_FILE + SAMPLE_SUFFIX,
                    "10.0.0.10" + SAMPLE_SUFFIX, "deploy" + SAMPLE_SUFFIX,
                    "/data/pkg/app.tar.gz" + SAMPLE_SUFFIX,
                    "10.0.0.11" + SAMPLE_SUFFIX, "deploy" + SAMPLE_SUFFIX,
                    "/data/release" + SAMPLE_SUFFIX, "（选填·留空=与源同名）" + SAMPLE_SUFFIX,
                    YES_LABEL + SAMPLE_SUFFIX, POLICY_OVERWRITE + SAMPLE_SUFFIX,
                    "" + SAMPLE_SUFFIX, "tar -xzf /data/release/app.tar.gz -C /data/app" + SAMPLE_SUFFIX),
            // 2. 文件 · 改名: /data/release/app-v2.tar.gz
            List.of("2" + SAMPLE_SUFFIX, SRC_LOCATION_REMOTE + SAMPLE_SUFFIX, SRC_TYPE_FILE + SAMPLE_SUFFIX,
                    "10.0.0.10" + SAMPLE_SUFFIX, "deploy" + SAMPLE_SUFFIX,
                    "/data/pkg/app.tar.gz" + SAMPLE_SUFFIX,
                    "10.0.0.11" + SAMPLE_SUFFIX, "deploy" + SAMPLE_SUFFIX,
                    "/data/release" + SAMPLE_SUFFIX, "app-v2.tar.gz" + SAMPLE_SUFFIX,
                    YES_LABEL + SAMPLE_SUFFIX, POLICY_BACKUP_OVERWRITE + SAMPLE_SUFFIX,
                    "" + SAMPLE_SUFFIX, "" + SAMPLE_SUFFIX),
            // 3. 目录 · 不改名: 解包为 /data/app/config
            List.of("3" + SAMPLE_SUFFIX, SRC_LOCATION_REMOTE + SAMPLE_SUFFIX, SRC_TYPE_DIR + SAMPLE_SUFFIX,
                    "10.0.0.10" + SAMPLE_SUFFIX, "deploy" + SAMPLE_SUFFIX,
                    "/data/app/config" + SAMPLE_SUFFIX,
                    "10.0.0.12" + SAMPLE_SUFFIX, "deploy" + SAMPLE_SUFFIX,
                    "/data/app" + SAMPLE_SUFFIX, "（选填·留空=与源同名）" + SAMPLE_SUFFIX,
                    YES_LABEL + SAMPLE_SUFFIX, POLICY_BACKUP_OVERWRITE + SAMPLE_SUFFIX,
                    "" + SAMPLE_SUFFIX, "" + SAMPLE_SUFFIX),
            // 4. 目录 · 改名: 解包后为 /data/app/config-bak
            List.of("4" + SAMPLE_SUFFIX, SRC_LOCATION_REMOTE + SAMPLE_SUFFIX, SRC_TYPE_DIR + SAMPLE_SUFFIX,
                    "10.0.0.10" + SAMPLE_SUFFIX, "deploy" + SAMPLE_SUFFIX,
                    "/data/app/config" + SAMPLE_SUFFIX,
                    "10.0.0.12" + SAMPLE_SUFFIX, "deploy" + SAMPLE_SUFFIX,
                    "/data/app" + SAMPLE_SUFFIX, "config-bak" + SAMPLE_SUFFIX,
                    YES_LABEL + SAMPLE_SUFFIX, POLICY_BACKUP_OVERWRITE + SAMPLE_SUFFIX,
                    "" + SAMPLE_SUFFIX, "" + SAMPLE_SUFFIX)
    );

    /** 下拉框选项 */
    public static final List<String> SRC_LOCATION_OPTIONS = List.of(SRC_LOCATION_REMOTE, SRC_LOCATION_LOCAL);
    public static final List<String> SRC_TYPE_OPTIONS = List.of(SRC_TYPE_FILE, SRC_TYPE_DIR);
    public static final List<String> YES_NO_OPTIONS = List.of(YES_LABEL, NO_LABEL);
    public static final List<String> EXIST_POLICY_OPTIONS = List.of(POLICY_SKIP, POLICY_OVERWRITE, POLICY_BACKUP_OVERWRITE);

    /** 第二个 sheet「填写说明」内容 (一行一条) */
    public static final List<List<String>> INSTRUCTIONS = List.of(
            List.of("文件分发 — 填写说明"),
            List.of(""),
            List.of("一行 = 一个文件或目录从源到目标的分发; 相同配置直接在 Excel 里复制行, 只改目标。"),
            List.of("源位置：「远端主机」= 源在某个纳管主机上 (需填源主机IP/源账号)；「平台本机」= 源已在平台部署服务器磁盘上 (源主机IP/源账号必须留空)。"),
            List.of("源主机IP / 源账号：仅源位置=「远端主机」时填写; 选「平台本机」时这两列不用填 (从平台磁盘直接读)。"),
            List.of("源类型：「文件」= 分发单个文件；「目录」= 平台自动打包传输后自动解包。两种模式的「目标父目录」填法一致。"),
            List.of("目标父目录：内容将落在此目录下; 不存在时配合「目录不存在时创建」逐级创建。"),
            List.of("目标名称：落位后的名称, 两种模式都可选填; 留空 = 与源名称同名 (示例: 源 /data/pkg/app.tar.gz + 目标父目录 /data/release + 名称 app-v2.tar.gz → 落位 /data/release/app-v2.tar.gz)。"),
            List.of("示例行导读：第 1/2 行演示「文件」模式 (不改名 / 改名), 第 3/4 行演示「目录」模式 (不改名 / 改名); 落位结果 = 目标父目录 / 目标名称(或源名称)。"),
            List.of("目标已存在时：「跳过」= 不动目标; 「覆盖」= 直接覆盖 (文件模式); 「备份后覆盖」= 先把目标备份为 <名称>.stoneplus-dist-bak.时间戳 再覆盖 (目录模式仅支持 跳过/备份后覆盖)。"),
            List.of("传输前命令 / 传输后命令：都在目标主机上执行, 可多行 (单元格内 Alt+Enter)。传输前命令用于传输前的准备 (典型: 停服务、清理旧包); 传输后命令用于传输后的处理 (典型: 解压 tar 包、改名、重启服务)。传输后命令失败时文件已落位成功, 该行仍算失败。"),
            List.of("覆盖会改变文件属主 (变为目标账号); 备份文件由平台创建, 名称带 .stoneplus-dist-bak. 标记。"),
            List.of(""),
            List.of("通用规则：最多 100 行; 带 (示例) 标记的行解析时自动跳过, 请勿删除示例行; 上传解析后先「预检」再「执行」。")
    );

    /** 示例行行索引 (0=表头, 1-4=示例) */
    private static final int FIRST_SAMPLE_ROW_INDEX = 1;
    private static final int LAST_SAMPLE_ROW_INDEX = 4;
    /** 下拉框起始行: 1-indexed, 1=表头, 2-5=示例, 6 起是用户填写区 */
    private static final int FIRST_DATA_ROW = 6;
    /** 下拉框结束行: 留 100 行空间 */
    private static final int LAST_DATA_ROW = 104;
    /** 示例行行高 (pt): 传输后命令等长内容 wrapText 后需 2 行 */
    static final float SAMPLE_ROW_HEIGHT = 32f;

    private CellStyle sampleCellStyle;

    @Override
    public void afterSheetCreate(WriteWorkbookHolder writeWorkbookHolder, WriteSheetHolder writeSheetHolder) {
        Sheet sheet = writeSheetHolder.getSheet();
        Workbook workbook = writeWorkbookHolder.getWorkbook();
        DataValidationHelper helper = sheet.getDataValidationHelper();

        // 列宽 (单位: 字符数, POI 内部 1/256) — 按表头与示例行内容实测调宽 (CJK 字符占 2 个单位),
        // 保证示例行完整可见不截断 (用户反馈); 传输后命令列内容超宽, 由示例行 wrapText + 行高兜底
        int[] widths = {12, 14, 12, 22, 18, 26, 16, 14, 19, 30, 24, 20, 30, 34};
        for (int i = 0; i < widths.length; i++) {
            sheet.setColumnWidth(i, widths[i] * 256);
        }

        // 四个下拉列 (1-based 列号): 2=源位置, 3=源类型, 11=目录创建, 12=目标已存在
        addDropdown(helper, sheet, 2, SRC_LOCATION_OPTIONS);
        addDropdown(helper, sheet, 3, SRC_TYPE_OPTIONS);
        addDropdown(helper, sheet, 11, YES_NO_OPTIONS);
        addDropdown(helper, sheet, 12, EXIST_POLICY_OPTIONS);

        // 示例行样式: 浅黄底 + 灰色斜体 + 自动换行 (长命令列靠换行完整显示)
        sampleCellStyle = workbook.createCellStyle();
        Font font = workbook.createFont();
        font.setColor(IndexedColors.GREY_50_PERCENT.getIndex());
        font.setItalic(true);
        sampleCellStyle.setFont(font);
        sampleCellStyle.setFillForegroundColor(IndexedColors.LIGHT_YELLOW.getIndex());
        sampleCellStyle.setFillPattern(FillPatternType.SOLID_FOREGROUND);
        sampleCellStyle.setWrapText(true);
    }

    @Override
    public void afterCellDispose(CellWriteHandlerContext context) {
        if (Boolean.TRUE.equals(context.getHead())) return;
        Integer rowIdx = context.getRowIndex();
        if (rowIdx == null || rowIdx < FIRST_SAMPLE_ROW_INDEX || rowIdx > LAST_SAMPLE_ROW_INDEX) return;

        Cell cell = context.getCell();
        if (cell == null || sampleCellStyle == null) return;
        cell.setCellStyle(sampleCellStyle);
        // 换行文本需要显式行高 (POI 不自动撑高) — 示例行固定 2 行高度
        Row row = cell.getRow();
        if (row != null && row.getHeightInPoints() < SAMPLE_ROW_HEIGHT) {
            row.setHeightInPoints(SAMPLE_ROW_HEIGHT);
        }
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
