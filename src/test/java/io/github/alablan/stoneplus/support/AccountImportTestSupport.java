package io.github.alablan.stoneplus.support;

import io.github.alablan.stoneplus.host.service.impl.AccountExcelTemplate;
import com.alibaba.excel.EasyExcel;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.web.multipart.MultipartFile;

import java.io.ByteArrayOutputStream;
import java.util.ArrayList;
import java.util.List;

/**
 * 账号导入 Excel 生成测试 helper.
 * <p>
 * 复用生产路径的 {@link AccountExcelTemplate} 生成 xlsx, 保证测试 xlsx 形态 =
 * {@code AccountImportController.downloadTemplate} 形态, 避免"程序生成 xlsx 与生产模板结构
 * 不一致导致读丢行"问题.
 *
 * @author Yanglf
 */
public final class AccountImportTestSupport {

    private AccountImportTestSupport() {
    }

    /**
     * 生成与生产一致的 xlsx 字节流 (header + sample + 若干数据行).
     *
     * @param dataRows 业务数据行, 每行 5 列: ip/用户名/密码/账号类型/是否覆盖
     * @return xlsx 字节数组
     */
    public static byte[] buildImportXlsx(List<List<String>> dataRows) {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        List<List<String>> all = new ArrayList<>();
        all.addAll(AccountExcelTemplate.SAMPLE_ROW);
        all.addAll(dataRows);
        EasyExcel.write(out)
                .head(AccountExcelTemplate.COLUMN_HEADERS)
                .registerWriteHandler(new AccountExcelTemplate())
                .sheet("账号导入")
                .doWrite(all);
        return out.toByteArray();
    }

    /**
     * 包装成 Spring {@link MultipartFile} (供 {@code IAccountImportService.submit} 接收).
     */
    public static MultipartFile toMultipart(byte[] xlsx, String originalFilename) {
        return new MockMultipartFile("file", originalFilename,
                "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet",
                xlsx);
    }
}
