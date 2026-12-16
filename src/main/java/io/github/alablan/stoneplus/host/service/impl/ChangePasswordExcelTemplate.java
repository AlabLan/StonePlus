package io.github.alablan.stoneplus.host.service.impl;

import java.util.ArrayList;
import java.util.List;

/**
 * 改密预览 Excel 的列契约 (SPEC_CHANGE_PASSWORD §5.4 D5).
 * <p>
 * 与 {@link AccountExcelTemplate} 同风格: 表头与行构造 <b>抽成公共常量/静态方法</b>,
 * 让生产写出逻辑与测试校验的是同一份契约 —— 否则"列顺序悄悄改了"这类问题只有用户打开
 * Excel 才会发现, 而那时用户正拿着这份文件当密码留档.
 *
 * <h2>为什么是后端生成而不是前端导出</h2>
 * 前端导出要引 SheetJS (体积 + 版本风险), 且需要先拿到全量明文密码再在浏览器里拼 ——
 * 那份明文本来就在 Step3 预览表里; 后端生成的好处是"服务端即用即弃"、前端只需
 * {@code downloadBlob} 一个原生下载, 与"下载模板"同一套机制.
 *
 * <h2>列定义</h2>
 * {@code ip / 用户名 / 账号类型 / 老密码 / 新密码 / 批注}
 * —— 即导入模板砍掉「是否覆盖」(改密没有覆盖语义), 把原「密码」列拆成「老密码 / 新密码」
 * (改密场景下用户真正需要留档的是"改成了什么"和"改之前是什么")。
 * <p>
 * <b>老密码列可能为空</b>: 平台侧无密文或密文解不开时留空, 原因写进批注列 ——
 * 空单元格与"老密码就是空"必须能区分开, 否则事后排查会被误导.
 *
 * @author Yanglf
 */
public final class ChangePasswordExcelTemplate {

    private ChangePasswordExcelTemplate() {
    }

    /** 6 列表头 (与 {@link #rows} 的行序一致) */
    public static final List<List<String>> COLUMN_HEADERS = List.of(
            List.of("ip"),
            List.of("用户名"),
            List.of("账号类型"),
            List.of("老密码"),
            List.of("新密码"),
            List.of("批注")
    );

    /**
     * 单行数据 (列序与 {@link #COLUMN_HEADERS} 对应).
     *
     * @param ip          主机 IP
     * @param username    账号用户名
     * @param accountType 账号类型 (枚举名)
     * @param oldPassword 老密码明文; null / 空 = 平台侧不可得 (原因见 note)
     * @param newPassword 新密码明文
     * @param note        批注 (解密失败 / 策略问题等; 无则空串)
     */
    public record PreviewRow(String ip, String username, String accountType,
                             String oldPassword, String newPassword, String note) {
    }

    /**
     * 按 {@link PreviewRow} 顺序产出行 (EasyExcel 直接吃 {@code List<List<String>>}).
     * <p>
     * null 一律落空串: EasyExcel 遇到 null 单元格行为不稳 (可能整行跳过), 而空串是明确的
     * "这格没有值", 不会让整行数据错位.
     */
    public static List<List<String>> rows(List<PreviewRow> rows) {
        if (rows == null || rows.isEmpty()) return List.of();
        List<List<String>> out = new ArrayList<>(rows.size());
        for (PreviewRow r : rows) {
            out.add(List.of(
                    nz(r.ip()),
                    nz(r.username()),
                    nz(r.accountType()),
                    nz(r.oldPassword()),
                    nz(r.newPassword()),
                    nz(r.note())
            ));
        }
        return out;
    }

    private static String nz(String s) {
        return s == null ? "" : s;
    }
}
