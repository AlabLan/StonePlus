package io.github.alablan.stoneplus.process.service.impl;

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
 * 服务导入 Excel 模板样式 + 验证 (镜像 {@link AccountExcelTemplate} 骨架).
 * <p>
 * 1) 给入口模式 (E 列) 加数据验证下拉框.
 * 2) 给第 2 行 (示例数据) 加浅黄底 + 灰色斜体, 提示用户这是模板示例.
 * 3) 第二个 sheet「填写说明」由 Controller 单独写入 (本类只挂在数据 sheet 上).
 * <p>
 * 模板契约常量 ({@link #COLUMN_HEADERS} / {@link #SAMPLE_ROW} / {@link #ENTRY_MODE_OPTIONS} /
 * {@link #INSTRUCTIONS}) 由生产 Controller 和测试代码共享, 防止模板/测试漂移导致导入静默丢行.
 * <p>
 * 列语义 (2026-10-10 与需求方定稿):
 * <ul>
 *     <li>多值列 (包含/排除特征, 服务标签) 用英文分号分隔, 全角分号也认; 段首尾空白自动去掉</li>
 *     <li>部署路径禁空格和 shell 元字符 (Service 黑名单); 启动/停止命令不受此限且可多行
 *     (Excel 内 Alt+Enter, 走 heredoc 落地)</li>
 *     <li>标签不存在会自动创建 (颜色随机), 名称统一转小写</li>
 *     <li>IP / SSH 账号不存在时该行失败并说明, 不自动创建</li>
 * </ul>
 *
 * @author Yanglf
 */
public class ProcessImportTemplate implements SheetWriteHandler, CellWriteHandler {

    /** 模板示例行后缀 — 解析侧 (ProcessImportServiceImpl) 以此整行跳过, 单一真相源 (勿在别处重写字面量) */
    public static final String SAMPLE_SUFFIX = "(示例)";

    /** 入口模式中文值 — 下拉选项 (ENTRY_MODE_OPTIONS) 与解析器 (parseEntryMode) 共用的单一真相源 */
    public static final String ENTRY_MODE_RUNNING_LABEL = "已运行";
    public static final String ENTRY_MODE_PENDING_LABEL = "待启动";

    /** 11 列表头, 与 {@link #SAMPLE_ROW} 列顺序一致; {@code *} 标必填 (解析按列序, 星号纯展示) */
    public static final List<List<String>> COLUMN_HEADERS = List.of(
            List.of("IP*"),
            List.of("SSH用户名*"),
            List.of("服务名*"),
            List.of("部署路径*"),
            List.of("入口模式*"),
            List.of("启动命令"),
            List.of("停止命令"),
            List.of("包含特征*"),
            List.of("排除特征"),
            List.of("工作目录特征"),
            List.of("服务标签")
    );

    /**
     * 模板示例行 (带 {@link #SAMPLE_SUFFIX} 后缀, 导入时整行跳过).
     * 演示点: 包含特征分号分隔两段 / 停止命令留空=默认优雅停止 / 工作目录特征与部署路径同值.
     */
    public static final List<List<String>> SAMPLE_ROW = List.of(
            List.of("192.168.1.10" + SAMPLE_SUFFIX, "appadmin" + SAMPLE_SUFFIX,
                    "order-service" + SAMPLE_SUFFIX, "/opt/order-service" + SAMPLE_SUFFIX,
                    ENTRY_MODE_RUNNING_LABEL + SAMPLE_SUFFIX, "sh bin/start.sh" + SAMPLE_SUFFIX, "",
                    "order-service.jar; -Dspring.profiles.active=prod" + SAMPLE_SUFFIX, "",
                    "/opt/order-service" + SAMPLE_SUFFIX, "订单; 生产" + SAMPLE_SUFFIX)
    );

    /** 入口模式下拉框值 (E 列) — 中文值, 解析侧容错兼容 RUNNING/PENDING 英文 */
    public static final List<String> ENTRY_MODE_OPTIONS =
            List.of(ENTRY_MODE_RUNNING_LABEL, ENTRY_MODE_PENDING_LABEL);

    /** 第二个 sheet「填写说明」内容 (一行一条) */
    public static final List<List<String>> INSTRUCTIONS = List.of(
            List.of("服务纳管批量导入 — 填写说明"),
            List.of(""),
            List.of("IP*：服务所在主机的 IP；主机不存在时该行失败，请先在「主机管理」创建。"),
            List.of("SSH用户名*：用于纳管该服务的 SSH 执行账号；账号不存在时该行失败，请先在「SSH账号管理」创建。"),
            List.of("服务名*：同一主机下服务名不能重复；重复行会被跳过（不会覆盖已有配置）。"),
            List.of("部署路径*：绝对路径（如 /opt/order-service），不能包含空格和特殊字符。"),
            List.of("入口模式*：「已运行」= 服务现在就在运行；「待启动」= 先登记，以后由平台启动（此时启动命令必填）。"),
            List.of("启动命令：入口模式为「待启动」时必填；支持多行命令（单元格内 Alt+Enter 换行）。"),
            List.of("停止命令：留空 = 使用平台默认的优雅停止策略；填了则用你的停止命令，${MAIN_PID} 会被替换成实际进程号。"),
            List.of("包含特征*：用于在进程列表中唯一找到该服务的关键词，多个用英文分号 ; 分隔（全角分号；也可以），多个都要命中。"),
            List.of("排除特征：命中这些关键词的进程会被排除，多个用分号分隔；可选。"),
            List.of("工作目录特征：进程的工作目录前缀（如 /opt/order-service）；可选，只填一个。"),
            List.of("服务标签：多个用分号分隔；不存在的标签会自动创建（颜色随机，名称统一转为小写）。"),
            List.of(""),
            List.of("通用规则：最多 10000 行；首行示例请勿删除；建议先导入 1 行验证效果再批量导入。")
    );

    /** 示例行索引 (0=表头, 1=示例) */
    private static final int SAMPLE_ROW_INDEX = 1;
    /** 下拉框起始行: 1-indexed, 1=表头, 2=示例, 3 起是用户填写区 */
    private static final int FIRST_DATA_ROW = 3;
    /** 下拉框结束行: 留 10000 行空间, 10000+2=10002 */
    private static final int LAST_DATA_ROW = 10002;

    /** 缓存: 示例行单元格样式 (在 afterSheetCreate 中创建一次, 11 个单元格共用) */
    private CellStyle sampleCellStyle;

    @Override
    public void afterSheetCreate(WriteWorkbookHolder writeWorkbookHolder, WriteSheetHolder writeSheetHolder) {
        Sheet sheet = writeSheetHolder.getSheet();
        Workbook workbook = writeWorkbookHolder.getWorkbook();
        DataValidationHelper helper = sheet.getDataValidationHelper();

        // 列宽 (单位: 字符数, POI 内部 1/256): 适配最长内容 + "(示例)" 后缀
        sheet.setColumnWidth(0, 22 * 256);   // IP
        sheet.setColumnWidth(1, 18 * 256);   // SSH用户名
        sheet.setColumnWidth(2, 26 * 256);   // 服务名
        sheet.setColumnWidth(3, 30 * 256);   // 部署路径
        sheet.setColumnWidth(4, 16 * 256);   // 入口模式
        sheet.setColumnWidth(5, 32 * 256);   // 启动命令
        sheet.setColumnWidth(6, 32 * 256);   // 停止命令
        sheet.setColumnWidth(7, 48 * 256);   // 包含特征 (示例值最长)
        sheet.setColumnWidth(8, 24 * 256);   // 排除特征
        sheet.setColumnWidth(9, 30 * 256);   // 工作目录特征
        sheet.setColumnWidth(10, 22 * 256);  // 服务标签

        // E 列 (1-indexed 5): 入口模式
        addDropdown(helper, sheet, 5, ENTRY_MODE_OPTIONS);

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
