package io.github.alablan.stoneplus.distribution.support;

import org.junit.jupiter.api.Test;

import java.io.ByteArrayOutputStream;
import java.time.Instant;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * 文件分发支撑层契约 (SPEC_FILE_DISTRIBUTION §0.5 命名族 / §4.1 命令日志).
 *
 * @author Yanglf
 */
class FileDistSupportTest {

    // ---- FileDistPaths ----

    @Test
    void 父目录与末段名称_与预检和行执行器共用一份() {
        assertThat(FileDistPaths.parentOf("/data/pkg/app.tar.gz")).isEqualTo("/data/pkg");
        assertThat(FileDistPaths.parentOf("/a")).isEqualTo("/");
        assertThat(FileDistPaths.parentOf("/")).isEqualTo("/");
        assertThat(FileDistPaths.nameOf("/data/pkg/app.tar.gz")).isEqualTo("app.tar.gz");
        assertThat(FileDistPaths.nameOf("/a")).isEqualTo("a");
    }

    @Test
    void 临时名与备份名带平台标记() {
        assertThat(FileDistPaths.tmpPath("/data/app.tar.gz")).isEqualTo("/data/app.tar.gz.stoneplus-dist-tmp");
        String pack = FileDistPaths.tmpPackPath("/data/app", "task1", 3);
        assertThat(pack).isEqualTo("/data/app/.stoneplus-dist-pack.task1.3.tar");

        String backup = FileDistPaths.backupPath("/data/app.tar.gz", Instant.parse("2026-10-16T06:00:00.123Z"),
                java.time.ZoneId.of("Asia/Shanghai"));
        assertThat(backup).isEqualTo("/data/app.tar.gz.stoneplus-dist-bak.20261016140000123");
        // 毫秒时间戳: 同秒多次分发不碰撞的关键
        assertThat(backup).hasSize("/data/app.tar.gz.stoneplus-dist-bak.".length() + 17);
        // UTC 显式可配 (2026-10-22 前曾固定 UTC, 慢 8h 被用户报告) — 锁"时区真的被尊重"
        String utc = FileDistPaths.backupPath("/data/app.tar.gz", Instant.parse("2026-10-16T06:00:00.123Z"),
                java.time.ZoneOffset.UTC);
        assertThat(utc).isEqualTo("/data/app.tar.gz.stoneplus-dist-bak.20261016060000123");
    }

    @Test
    void 源侧打包产物名含目录名_同父目录多源不撞名() {
        // 2026-10-16 修复: 产物路径只含 taskId 时, 同任务同父目录下不同子目录的
        // 多行并发打包会写同一个 tar 交错损坏 — 名称必须与去重 key (含源目录) 对齐
        String abac = FileDistPaths.packPath("/home/appuser", "t1", "abac");
        String casbin = FileDistPaths.packPath("/home/appuser", "t1", "casbin");
        assertThat(abac).isEqualTo("/home/appuser/.stoneplus-dist-pack.t1.abac.tar");
        assertThat(casbin).isEqualTo("/home/appuser/.stoneplus-dist-pack.t1.casbin.tar");
        assertThat(abac).isNotEqualTo(casbin);
        // 同源路径永远同包 (去重生效的前提)
        assertThat(FileDistPaths.packPath("/home/appuser", "t1", "abac"))
                .isEqualTo(FileDistPaths.packPath("/home/appuser", "t1", "abac"));
        // 与目标侧临时名 (含 rowNum) 天然不同名 — 同主机同父目录传输不自截断
        assertThat(abac).isNotEqualTo(FileDistPaths.tmpPackPath("/home/appuser", "t1", 7));
        // 解包暂存目录: 平台自建、按任务+行隔离, 落位后整目录清理
        assertThat(FileDistPaths.unpackStagingPath("/home/appuser", "t1", 7))
                .isEqualTo("/home/appuser/.stoneplus-dist-unpack.t1.7");
    }

    // ---- DistCommandLog ----

    @Test
    void 用户命令脱敏_保留命令骨架只抹密码() {
        assertThat(DistCommandLog.redact("sshpass -p s3cret scp /a root@h:/b"))
                .isEqualTo("sshpass -p ****** scp /a root@h:/b");
        assertThat(DistCommandLog.redact("mysql -uroot -ps3cret db"))
                .isEqualTo("mysql -uroot -p****** db");
        assertThat(DistCommandLog.redact("cmd --password='x y' run"))
                .isEqualTo("cmd --password=****** run");
        // 无密码命令原样保留
        assertThat(DistCommandLog.redact("tar -xf /data/x.tar -C /data")).isEqualTo("tar -xf /data/x.tar -C /data");
    }

    @Test
    void 平台命令不脱敏_mkdir_p可读() {
        DistCommandLog log = new DistCommandLog();
        log.add("MKDIR", "mkdir -p -- /data/app", 0, "", "", 5, DistCommandLog.SOURCE_PLATFORM);
        assertThat(log.toJson()).contains("mkdir -p -- /data/app");
        assertThat(log.toJson()).doesNotContain("******");
    }

    @Test
    void 输出尾部截断并带标记() {
        DistCommandLog log = new DistCommandLog();
        char[] big = new char[9 * 1024];
        java.util.Arrays.fill(big, 'x');
        log.add("PRE_SHELL", "cat big.log", 0, new String(big), "", 1, DistCommandLog.SOURCE_USER);
        String json = log.toJson();
        assertThat(json).contains("输出过长");
        assertThat(json).doesNotContain(new String(big)); // 原文整体不在 (尾部 8KB + 标记)
    }

    @Test
    void 无命令时toJson返回null_行终态不写空日志() {
        assertThat(new DistCommandLog().toJson()).isNull();
    }

    @Test
    void 备份时区配置可从yml串绑定到ZoneId() {
        // Spring Boot 绑定走 ObjectToObjectConverter (静态 ZoneId.of(String)) — 锁住这个行为,
        // 非法时区串会在启动时绑定失败 (fail fast), 不会静默回退
        org.springframework.boot.context.properties.source.MapConfigurationPropertySource source =
                new org.springframework.boot.context.properties.source.MapConfigurationPropertySource(
                        java.util.Map.of("stone-plus.file-dist.backup-timestamp-zone", "UTC"));
        io.github.alablan.stoneplus.config.StonePlusProperties props =
                new org.springframework.boot.context.properties.bind.Binder(source)
                        .bind("stone-plus", org.springframework.boot.context.properties.bind.Bindable
                                .ofInstance(new io.github.alablan.stoneplus.config.StonePlusProperties()))
                        .get();
        assertThat(props.getFileDist().getBackupTimestampZone()).isEqualTo(java.time.ZoneId.of("UTC"));
        // 缺省 = 北京时间
        assertThat(new io.github.alablan.stoneplus.config.StonePlusProperties().getFileDist().getBackupTimestampZone())
                .isEqualTo(java.time.ZoneId.of("Asia/Shanghai"));
    }

    // ---- FileDistTemplate 契约 ----

    @Test
    void 模板契约_14列且示例行全部带后缀() {
        assertThat(FileDistTemplate.COLUMN_HEADERS).hasSize(14);
        assertThat(FileDistTemplate.SAMPLE_ROWS).isNotEmpty();
        for (List<String> row : FileDistTemplate.SAMPLE_ROWS) {
            assertThat(row).hasSize(14);
            assertThat(row.get(0)).endsWith(FileDistTemplate.SAMPLE_SUFFIX);
        }
        // 下拉值与解析器共用常量: 模板改文案解析自动跟随
        assertThat(FileDistTemplate.SRC_LOCATION_OPTIONS).containsExactly("远端主机", "平台本机");
        assertThat(FileDistTemplate.EXIST_POLICY_OPTIONS).containsExactly("跳过", "覆盖", "备份后覆盖");
    }

    @Test
    void 模板列宽与示例行样式_内容完整可见不截断() throws Exception {
        // 用户反馈: 示例行被列宽截断 — 锁定列宽 (CJK×2 实测调宽) + 示例行 wrapText + 行高
        ByteArrayOutputStream bos = new ByteArrayOutputStream();
        com.alibaba.excel.ExcelWriter writer = com.alibaba.excel.EasyExcel.write(bos).build();
        com.alibaba.excel.write.metadata.WriteSheet dataSheet = com.alibaba.excel.EasyExcel
                .writerSheet(0, "文件分发")
                .head(FileDistTemplate.COLUMN_HEADERS)
                .registerWriteHandler(new FileDistTemplate())
                .build();
        writer.write(FileDistTemplate.SAMPLE_ROWS, dataSheet);
        writer.finish();

        try (org.apache.poi.ss.usermodel.Workbook wb =
                     org.apache.poi.ss.usermodel.WorkbookFactory.create(new java.io.ByteArrayInputStream(bos.toByteArray()))) {
            org.apache.poi.ss.usermodel.Sheet sheet = wb.getSheet("文件分发");
            // 最宽表头 "源主机IP（本机源不填）" 按 CJK×2 需 ≥22 字符单位
            assertThat(sheet.getColumnWidth(3)).isGreaterThanOrEqualTo(22 * 256);
            // 最长路径示例 "/data/pkg/app.tar.gz(示例)" 需 ≥26
            assertThat(sheet.getColumnWidth(5)).isGreaterThanOrEqualTo(26 * 256);
            // 示例行: wrapText + 行高 ≥ 2 行 (传输后命令长内容靠换行完整显示)
            org.apache.poi.ss.usermodel.Row sampleRow = sheet.getRow(1);
            assertThat(sampleRow.getHeightInPoints()).isGreaterThanOrEqualTo(FileDistTemplate.SAMPLE_ROW_HEIGHT);
            assertThat(sampleRow.getCell(13).getCellStyle().getWrapText()).isTrue();
            // 示例内容确实写得进去 (回读第 1 行源路径与传输后命令)
            assertThat(sampleRow.getCell(5).getStringCellValue()).isEqualTo("/data/pkg/app.tar.gz(示例)");
        }
    }
}
