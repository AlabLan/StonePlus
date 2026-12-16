package io.github.alablan.stoneplus.distribution.service;

import io.github.alablan.stoneplus.common.exception.BusinessException;
import io.github.alablan.stoneplus.config.StonePlusProperties;
import io.github.alablan.stoneplus.distribution.entity.FileDistItem;
import io.github.alablan.stoneplus.distribution.entity.FileDistTask;
import io.github.alablan.stoneplus.distribution.enums.FileDistExistPolicy;
import io.github.alablan.stoneplus.distribution.enums.FileDistItemStatus;
import io.github.alablan.stoneplus.distribution.enums.FileDistPreflightStatus;
import io.github.alablan.stoneplus.distribution.enums.FileDistSrcLocation;
import io.github.alablan.stoneplus.distribution.enums.FileDistSrcType;
import io.github.alablan.stoneplus.distribution.enums.FileDistTaskStatus;
import io.github.alablan.stoneplus.distribution.mapper.FileDistItemMapper;
import io.github.alablan.stoneplus.distribution.mapper.FileDistTaskMapper;
import io.github.alablan.stoneplus.distribution.support.FileDistTemplate;
import io.github.alablan.stoneplus.host.entity.Host;
import io.github.alablan.stoneplus.host.entity.HostAccount;
import io.github.alablan.stoneplus.host.entity.HostStatus;
import io.github.alablan.stoneplus.host.mapper.HostAccountMapper;
import io.github.alablan.stoneplus.host.mapper.HostMapper;
import com.alibaba.excel.EasyExcel;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.mock.web.MockMultipartFile;

import java.io.ByteArrayOutputStream;
import java.util.ArrayList;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * {@link FileDistImportService} 单测 — 解析 + 静态校验各分支 + 覆盖重传
 * (mock mapper, 真 EasyExcel 内存 xlsx, 不连 DB; 镜像 ProcessImportServiceImplTest 形态).
 * <p>
 * 锁定语义: 示例行靠后缀识别 (不做 num==1 盲跳) / 必填缺失点名列名 / 目录禁裸覆盖 /
 * 目标名称两模式通用 / 本机源禁源主机 / 全部行 INVALID 保持 DRAFT / 覆盖重传仅限 DRAFT.
 *
 * @author Yanglf
 */
@ExtendWith(MockitoExtension.class)
class FileDistImportServiceTest {

    @Mock
    private FileDistTaskMapper taskMapper;
    @Mock
    private FileDistItemMapper itemMapper;
    @Mock
    private HostMapper hostMapper;
    @Mock
    private HostAccountMapper accountMapper;

    private FileDistImportService service;

    @BeforeEach
    void setUp() {
        service = new FileDistImportService(taskMapper, itemMapper, hostMapper, accountMapper,
                new StonePlusProperties());
        lenient().when(itemMapper.insert(any(FileDistItem.class))).thenReturn(1);
    }

    // ============== 内存 xlsx 构造 (head 对齐生产行为, 服务导入实证的坑) ==============

    private static MockMultipartFile xlsx(List<List<String>> dataRows) {
        ByteArrayOutputStream bos = new ByteArrayOutputStream();
        EasyExcel.write(bos).head(FileDistTemplate.COLUMN_HEADERS).sheet().doWrite(dataRows);
        return new MockMultipartFile("file", "tasks.xlsx",
                "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet", bos.toByteArray());
    }

    /** 一行合法的远端文件模式数据 (源 10.0.0.10/deploy → 目标 10.0.0.11/deploy) */
    private static List<String> validFileRow() {
        return List.of("1", FileDistTemplate.SRC_LOCATION_REMOTE, FileDistTemplate.SRC_TYPE_FILE,
                "10.0.0.10", "deploy", "/data/pkg/app.tar.gz",
                "10.0.0.11", "deploy", "/data/pkg/app.tar.gz", "",
                FileDistTemplate.YES_LABEL, FileDistTemplate.POLICY_OVERWRITE, "", "");
    }

    private void stubHosts() {
        Host src = new Host();
        src.setId("h1");
        src.setIp("10.0.0.10");
        src.setStatus(HostStatus.VERIFIED);
        Host dst = new Host();
        dst.setId("h2");
        dst.setIp("10.0.0.11");
        dst.setStatus(HostStatus.VERIFIED);
        lenient().when(hostMapper.selectByIp("10.0.0.10")).thenReturn(src);
        lenient().when(hostMapper.selectByIp("10.0.0.11")).thenReturn(dst);
        HostAccount srcAcc = new HostAccount();
        srcAcc.setId("a1");
        srcAcc.setHostId("h1");
        srcAcc.setUsername("deploy");
        HostAccount dstAcc = new HostAccount();
        dstAcc.setId("a2");
        dstAcc.setHostId("h2");
        dstAcc.setUsername("deploy");
        lenient().when(accountMapper.selectByIpAndUsername("10.0.0.10", "deploy")).thenReturn(srcAcc);
        lenient().when(accountMapper.selectByIpAndUsername("10.0.0.11", "deploy")).thenReturn(dstAcc);
    }

    @Nested
    class CreateDraft {

        @Test
        void 合法文件模式行_落库为PENDING并解析主机账号() {
            stubHosts();
            FileDistImportService.FileDistImportResult result =
                    service.createDraft(xlsx(List.of(validFileRow())), "tasks.xlsx", null);

            assertThat(result.taskId()).isNotBlank();
            assertThat(result.rowCount()).isEqualTo(1);
            assertThat(result.validCount()).isEqualTo(1);
            assertThat(result.invalidCount()).isZero();

            ArgumentCaptor<FileDistTask> taskCap = ArgumentCaptor.forClass(FileDistTask.class);
            verify(taskMapper).insert(taskCap.capture());
            FileDistTask task = taskCap.getValue();
            assertThat(task.getStatus()).isEqualTo(FileDistTaskStatus.DRAFT);
            assertThat(task.getPreflightStatus()).isEqualTo(FileDistPreflightStatus.NONE);

            ArgumentCaptor<FileDistItem> itemCap = ArgumentCaptor.forClass(FileDistItem.class);
            verify(itemMapper).insert(itemCap.capture());
            FileDistItem item = itemCap.getValue();
            assertThat(item.getStatus()).isEqualTo(FileDistItemStatus.PENDING);
            assertThat(item.getSrcHostId()).isEqualTo("h1");
            assertThat(item.getDstHostId()).isEqualTo("h2");
            assertThat(item.getSrcAccountId()).isEqualTo("a1");
            assertThat(item.getDstAccountId()).isEqualTo("a2");
            assertThat(item.getExistPolicy()).isEqualTo(FileDistExistPolicy.OVERWRITE);
        }

        @Test
        void 尾斜杠路径归一化_填不填斜杠等价() {
            stubHosts();
            // 实测 bug 回归: 尾斜杠让 nameOf 得空串 — 远端目录 tar 失败, 本机目录静默传空目录
            List<String> row = List.of("1", FileDistTemplate.SRC_LOCATION_REMOTE, FileDistTemplate.SRC_TYPE_DIR,
                    "10.0.0.10", "deploy", "/data/app/config/",
                    "10.0.0.11", "deploy", "/data/app/", "conf/",
                    FileDistTemplate.YES_LABEL, FileDistTemplate.POLICY_BACKUP_OVERWRITE, "", "");
            FileDistImportService.FileDistImportResult result = service.createDraft(xlsx(List.of(row)), "t.xlsx", null);

            ArgumentCaptor<FileDistItem> cap = ArgumentCaptor.forClass(FileDistItem.class);
            verify(itemMapper).insert(cap.capture());
            assertThat(result.validCount()).isEqualTo(1);
            assertThat(cap.getValue().getSrcPath()).isEqualTo("/data/app/config");
            assertThat(cap.getValue().getDstPath()).isEqualTo("/data/app");
            assertThat(cap.getValue().getDstName()).isEqualTo("conf");
        }

        @Test
        void 多重尾斜杠_同样归一() {
            stubHosts();
            List<String> row = List.of("1", FileDistTemplate.SRC_LOCATION_REMOTE, FileDistTemplate.SRC_TYPE_FILE,
                    "10.0.0.10", "deploy", "/data/pkg//app.tar.gz///",
                    "10.0.0.11", "deploy", "/data/app///", "",
                    FileDistTemplate.YES_LABEL, FileDistTemplate.POLICY_OVERWRITE, "", "");
            service.createDraft(xlsx(List.of(row)), "t.xlsx", null);

            ArgumentCaptor<FileDistItem> cap = ArgumentCaptor.forClass(FileDistItem.class);
            verify(itemMapper).insert(cap.capture());
            // 只剥尾部; 中间双斜杠是用户意图, 不动
            assertThat(cap.getValue().getSrcPath()).isEqualTo("/data/pkg//app.tar.gz");
            assertThat(cap.getValue().getDstPath()).isEqualTo("/data/app");
        }

        @Test
        void 根路径_行INVALID点名() {
            stubHosts();
            List<String> row = List.of("1", FileDistTemplate.SRC_LOCATION_REMOTE, FileDistTemplate.SRC_TYPE_DIR,
                    "10.0.0.10", "deploy", "/",
                    "10.0.0.11", "deploy", "/data/app", "",
                    FileDistTemplate.YES_LABEL, FileDistTemplate.POLICY_BACKUP_OVERWRITE, "", "");
            FileDistImportService.FileDistImportResult result = service.createDraft(xlsx(List.of(row)), "t.xlsx", null);

            ArgumentCaptor<FileDistItem> cap = ArgumentCaptor.forClass(FileDistItem.class);
            verify(itemMapper).insert(cap.capture());
            assertThat(result.invalidCount()).isEqualTo(1);
            assertThat(cap.getValue().getErrorMessage()).contains("不能是根目录");
        }

        @Test
        void 目标名称填根斜杠_行INVALID提示不能含斜杠() {
            stubHosts();
            List<String> row = List.of("1", FileDistTemplate.SRC_LOCATION_REMOTE, FileDistTemplate.SRC_TYPE_DIR,
                    "10.0.0.10", "deploy", "/data/app/config",
                    "10.0.0.11", "deploy", "/data/app", "/",
                    FileDistTemplate.YES_LABEL, FileDistTemplate.POLICY_BACKUP_OVERWRITE, "", "");
            FileDistImportService.FileDistImportResult result = service.createDraft(xlsx(List.of(row)), "t.xlsx", null);

            ArgumentCaptor<FileDistItem> cap = ArgumentCaptor.forClass(FileDistItem.class);
            verify(itemMapper).insert(cap.capture());
            assertThat(result.invalidCount()).isEqualTo(1);
            assertThat(cap.getValue().getErrorMessage()).contains("不能包含 /");
        }

        @Test
        void 目录模式合法行_落库PENDING() {
            stubHosts();
            List<String> row = List.of("1", FileDistTemplate.SRC_LOCATION_REMOTE, FileDistTemplate.SRC_TYPE_DIR,
                    "10.0.0.10", "deploy", "/data/app/config",
                    "10.0.0.11", "deploy", "/data/app", "conf",
                    FileDistTemplate.YES_LABEL, FileDistTemplate.POLICY_BACKUP_OVERWRITE, "", "");
            FileDistImportService.FileDistImportResult result = service.createDraft(xlsx(List.of(row)), "t.xlsx", null);

            ArgumentCaptor<FileDistItem> cap = ArgumentCaptor.forClass(FileDistItem.class);
            verify(itemMapper).insert(cap.capture());
            assertThat(result.validCount()).isEqualTo(1);
            assertThat(cap.getValue().getSrcType()).isEqualTo(FileDistSrcType.DIR);
            assertThat(cap.getValue().getDstName()).isEqualTo("conf");
        }

        @Test
        void 示例行与空行跳过_不吞第一条数据行() {
            stubHosts();
            List<List<String>> rows = new ArrayList<>();
            // 模板示例行 (带后缀)
            rows.add(List.of("1" + FileDistTemplate.SAMPLE_SUFFIX,
                    FileDistTemplate.SRC_LOCATION_REMOTE + FileDistTemplate.SAMPLE_SUFFIX,
                    FileDistTemplate.SRC_TYPE_FILE + FileDistTemplate.SAMPLE_SUFFIX,
                    "10.0.0.10" + FileDistTemplate.SAMPLE_SUFFIX, "deploy" + FileDistTemplate.SAMPLE_SUFFIX,
                    "/data/pkg/app.tar.gz" + FileDistTemplate.SAMPLE_SUFFIX,
                    "10.0.0.11" + FileDistTemplate.SAMPLE_SUFFIX, "deploy" + FileDistTemplate.SAMPLE_SUFFIX,
                    "/data/pkg/app.tar.gz" + FileDistTemplate.SAMPLE_SUFFIX, "",
                    FileDistTemplate.YES_LABEL, FileDistTemplate.POLICY_OVERWRITE, "", ""));
            rows.add(List.of("", "", "", "", "", "", "", "", "", "", "", "", "", "")); // 空行
            rows.add(validFileRow()); // 第一条真实数据行必须被解析到
            service.createDraft(xlsx(rows), "t.xlsx", null);

            ArgumentCaptor<FileDistItem> cap = ArgumentCaptor.forClass(FileDistItem.class);
            verify(itemMapper).insert(cap.capture());
            // rowNum = Excel「行号」列的值 (展示定位, 空缺才回退有效行序号计数器);
            // 示例行靠 "(示例)" 后缀在 invoke 内识别跳过 — 不做 num==1 盲跳, 第一条数据行不会被吞
            assertThat(cap.getValue().getRowNum()).isEqualTo(1);
        }

        @Test
        void 必填缺失_行INVALID并点名列名() {
            List<String> row = List.of("1", FileDistTemplate.SRC_LOCATION_REMOTE, FileDistTemplate.SRC_TYPE_FILE,
                    "", "", "/data/a.tar.gz", "10.0.0.11", "", "", "", "", "", "", "");
            FileDistImportService.FileDistImportResult result = service.createDraft(xlsx(List.of(row)), "t.xlsx", null);

            ArgumentCaptor<FileDistItem> cap = ArgumentCaptor.forClass(FileDistItem.class);
            verify(itemMapper).insert(cap.capture());
            FileDistItem item = cap.getValue();
            assertThat(result.invalidCount()).isEqualTo(1);
            assertThat(item.getStatus()).isEqualTo(FileDistItemStatus.INVALID);
            assertThat(item.getErrorMessage()).contains("源主机IP");
        }

        @Test
        void 下拉值非法_行INVALID提示合法值() {
            List<String> row = List.of("1", "云端主机", FileDistTemplate.SRC_TYPE_FILE,
                    "10.0.0.10", "deploy", "/data/a.tar.gz", "10.0.0.11", "deploy", "/data/a.tar.gz",
                    "", FileDistTemplate.YES_LABEL, FileDistTemplate.POLICY_OVERWRITE, "", "");
            service.createDraft(xlsx(List.of(row)), "t.xlsx", null);

            ArgumentCaptor<FileDistItem> cap = ArgumentCaptor.forClass(FileDistItem.class);
            verify(itemMapper).insert(cap.capture());
            assertThat(cap.getValue().getStatus()).isEqualTo(FileDistItemStatus.INVALID);
            assertThat(cap.getValue().getErrorMessage())
                    .contains("源位置").contains("远端主机 / 平台本机").contains("云端主机");
        }

        @Test
        void 文件模式填目标名称_合法落库保留改名() {
            // 2026-10-16 统一语义: 目标名称两种模式通用 (落位名, 留空=源名称) — 文件模式获得改名能力
            stubHosts();
            List<String> row = List.of("1", FileDistTemplate.SRC_LOCATION_REMOTE, FileDistTemplate.SRC_TYPE_FILE,
                    "10.0.0.10", "deploy", "/data/a.tar.gz", "10.0.0.11", "deploy", "/data/release",
                    "b.tar.gz", FileDistTemplate.YES_LABEL, FileDistTemplate.POLICY_OVERWRITE, "", "");
            service.createDraft(xlsx(List.of(row)), "t.xlsx", null);

            ArgumentCaptor<FileDistItem> cap = ArgumentCaptor.forClass(FileDistItem.class);
            verify(itemMapper).insert(cap.capture());
            assertThat(cap.getValue().getStatus()).isEqualTo(FileDistItemStatus.PENDING);
            assertThat(cap.getValue().getDstName()).isEqualTo("b.tar.gz");
            assertThat(cap.getValue().getDstPath()).isEqualTo("/data/release");
        }

        @Test
        void 目录模式选裸覆盖_行INVALID() {
            List<String> row = List.of("1", FileDistTemplate.SRC_LOCATION_REMOTE, FileDistTemplate.SRC_TYPE_DIR,
                    "10.0.0.10", "deploy", "/data/app/config", "10.0.0.11", "deploy", "/data/app",
                    "", FileDistTemplate.YES_LABEL, FileDistTemplate.POLICY_OVERWRITE, "", "");
            service.createDraft(xlsx(List.of(row)), "t.xlsx", null);

            ArgumentCaptor<FileDistItem> cap = ArgumentCaptor.forClass(FileDistItem.class);
            verify(itemMapper).insert(cap.capture());
            assertThat(cap.getValue().getStatus()).isEqualTo(FileDistItemStatus.INVALID);
            assertThat(cap.getValue().getErrorMessage()).contains("备份后覆盖");
        }

        @Test
        void 平台本机源填了源主机_行INVALID() {
            List<String> row = List.of("1", FileDistTemplate.SRC_LOCATION_LOCAL, FileDistTemplate.SRC_TYPE_FILE,
                    "10.0.0.10", "", "/data/a.tar.gz", "10.0.0.11", "deploy", "/data/a.tar.gz",
                    "", FileDistTemplate.YES_LABEL, FileDistTemplate.POLICY_OVERWRITE, "", "");
            service.createDraft(xlsx(List.of(row)), "t.xlsx", null);

            ArgumentCaptor<FileDistItem> cap = ArgumentCaptor.forClass(FileDistItem.class);
            verify(itemMapper).insert(cap.capture());
            assertThat(cap.getValue().getStatus()).isEqualTo(FileDistItemStatus.INVALID);
            assertThat(cap.getValue().getErrorMessage()).contains("平台本机").contains("留空");
        }

        @Test
        void 相对路径_行INVALID() {
            List<String> row = List.of("1", FileDistTemplate.SRC_LOCATION_REMOTE, FileDistTemplate.SRC_TYPE_FILE,
                    "10.0.0.10", "deploy", "data/a.tar.gz", "10.0.0.11", "deploy", "/data/a.tar.gz",
                    "", FileDistTemplate.YES_LABEL, FileDistTemplate.POLICY_OVERWRITE, "", "");
            service.createDraft(xlsx(List.of(row)), "t.xlsx", null);

            ArgumentCaptor<FileDistItem> cap = ArgumentCaptor.forClass(FileDistItem.class);
            verify(itemMapper).insert(cap.capture());
            assertThat(cap.getValue().getStatus()).isEqualTo(FileDistItemStatus.INVALID);
            assertThat(cap.getValue().getErrorMessage()).contains("绝对路径");
        }

        @Test
        void 系统虚拟目录_行INVALID() {
            List<String> row = List.of("1", FileDistTemplate.SRC_LOCATION_REMOTE, FileDistTemplate.SRC_TYPE_FILE,
                    "10.0.0.10", "deploy", "/proc/self/environ", "10.0.0.11", "deploy", "/data/a",
                    "", FileDistTemplate.YES_LABEL, FileDistTemplate.POLICY_OVERWRITE, "", "");
            service.createDraft(xlsx(List.of(row)), "t.xlsx", null);

            ArgumentCaptor<FileDistItem> cap = ArgumentCaptor.forClass(FileDistItem.class);
            verify(itemMapper).insert(cap.capture());
            assertThat(cap.getValue().getStatus()).isEqualTo(FileDistItemStatus.INVALID);
            assertThat(cap.getValue().getErrorMessage()).contains("系统虚拟目录");
        }

        @Test
        void 目标主机不存在_行INVALID点名IP() {
            when(hostMapper.selectByIp("10.0.0.11")).thenReturn(null);
            List<String> row = List.of("1", FileDistTemplate.SRC_LOCATION_REMOTE, FileDistTemplate.SRC_TYPE_FILE,
                    "10.0.0.10", "deploy", "/data/a.tar.gz", "10.0.0.11", "deploy", "/data/a.tar.gz",
                    "", FileDistTemplate.YES_LABEL, FileDistTemplate.POLICY_OVERWRITE, "", "");
            service.createDraft(xlsx(List.of(row)), "t.xlsx", null);

            ArgumentCaptor<FileDistItem> cap = ArgumentCaptor.forClass(FileDistItem.class);
            verify(itemMapper).insert(cap.capture());
            assertThat(cap.getValue().getStatus()).isEqualTo(FileDistItemStatus.INVALID);
            assertThat(cap.getValue().getErrorMessage()).contains("10.0.0.11").contains("不存在");
        }

        @Test
        void 目标主机禁用_行INVALID() {
            Host dst = new Host();
            dst.setId("h2");
            dst.setIp("10.0.0.11");
            dst.setStatus(HostStatus.DISABLED);
            when(hostMapper.selectByIp("10.0.0.11")).thenReturn(dst);
            List<String> row = List.of("1", FileDistTemplate.SRC_LOCATION_REMOTE, FileDistTemplate.SRC_TYPE_FILE,
                    "10.0.0.10", "deploy", "/data/a.tar.gz", "10.0.0.11", "deploy", "/data/a.tar.gz",
                    "", FileDistTemplate.YES_LABEL, FileDistTemplate.POLICY_OVERWRITE, "", "");
            service.createDraft(xlsx(List.of(row)), "t.xlsx", null);

            ArgumentCaptor<FileDistItem> cap = ArgumentCaptor.forClass(FileDistItem.class);
            verify(itemMapper).insert(cap.capture());
            assertThat(cap.getValue().getStatus()).isEqualTo(FileDistItemStatus.INVALID);
            assertThat(cap.getValue().getErrorMessage()).contains("禁用");
        }

        @Test
        void 账号与主机不匹配_行INVALID() {
            stubHosts();
            HostAccount wrong = new HostAccount();
            wrong.setId("a9");
            wrong.setHostId("h-other");
            wrong.setUsername("deploy");
            when(accountMapper.selectByIpAndUsername("10.0.0.11", "deploy")).thenReturn(wrong);
            List<String> row = List.of("1", FileDistTemplate.SRC_LOCATION_REMOTE, FileDistTemplate.SRC_TYPE_FILE,
                    "10.0.0.10", "deploy", "/data/a.tar.gz", "10.0.0.11", "deploy", "/data/a.tar.gz",
                    "", FileDistTemplate.YES_LABEL, FileDistTemplate.POLICY_OVERWRITE, "", "");
            service.createDraft(xlsx(List.of(row)), "t.xlsx", null);

            ArgumentCaptor<FileDistItem> cap = ArgumentCaptor.forClass(FileDistItem.class);
            verify(itemMapper).insert(cap.capture());
            assertThat(cap.getValue().getStatus()).isEqualTo(FileDistItemStatus.INVALID);
            assertThat(cap.getValue().getErrorMessage()).contains("不匹配");
        }

        @Test
        void 全部行INVALID_草稿保持DRAFT且可执行行数为0() {
            // 至少留一个身份列让行不被判为"空行" (全空行不进解析)
            List<String> row = List.of("1", "", FileDistTemplate.SRC_TYPE_FILE, "", "", "/data/a.tar.gz",
                    "", "", "", "", "", "", "", "");
            FileDistImportService.FileDistImportResult result = service.createDraft(xlsx(List.of(row)), "t.xlsx", null);

            ArgumentCaptor<FileDistTask> cap = ArgumentCaptor.forClass(FileDistTask.class);
            verify(taskMapper).insert(cap.capture());
            assertThat(cap.getValue().getStatus()).isEqualTo(FileDistTaskStatus.DRAFT);
            assertThat(result.validCount()).isZero();
            assertThat(result.invalidCount()).isEqualTo(1);
        }

        @Test
        void 行数超上限_整个文件拒绝() {
            List<List<String>> rows = new ArrayList<>();
            for (int i = 0; i < 101; i++) {
                rows.add(List.of(String.valueOf(i + 1), FileDistTemplate.SRC_LOCATION_REMOTE,
                        FileDistTemplate.SRC_TYPE_FILE, "10.0.0.10", "deploy", "/data/a" + i + ".tar.gz",
                        "10.0.0.11", "deploy", "/data/a" + i + ".tar.gz", "",
                        FileDistTemplate.YES_LABEL, FileDistTemplate.POLICY_OVERWRITE, "", ""));
            }
            assertThatThrownBy(() -> service.createDraft(xlsx(rows), "t.xlsx", null))
                    .isInstanceOf(BusinessException.class)
                    .hasMessageContaining("100")
                    .hasMessageContaining("拆分");
            verify(taskMapper, never()).insert(any(FileDistTask.class));
        }

        @Test
        void 无数据行_整个文件拒绝() {
            assertThatThrownBy(() -> service.createDraft(xlsx(List.of()), "t.xlsx", null))
                    .isInstanceOf(BusinessException.class)
                    .hasMessageContaining("没有有效数据行");
        }
    }

    @Nested
    class OverrideDraft {

        @Test
        void 覆盖草稿_行集替换且预检清空() {
            FileDistTask draft = new FileDistTask();
            draft.setId("t1");
            draft.setStatus(FileDistTaskStatus.DRAFT);
            draft.setRowCount(3);
            draft.setValidCount(2);
            draft.setInvalidCount(1);
            draft.setPreflightStatus(FileDistPreflightStatus.PASSED);
            when(taskMapper.selectById("t1")).thenReturn(draft);
            stubHosts();

            FileDistImportService.FileDistImportResult result =
                    service.overrideDraft("t1", xlsx(List.of(validFileRow())), "new.xlsx", null);

            assertThat(result.taskId()).isEqualTo("t1");
            verify(itemMapper).delete(any());
            verify(taskMapper).refreshAfterReimport(eq("t1"), eq(1), eq(1), eq(0), eq("new.xlsx"), isNull());
            // 覆盖不新建任务
            verify(taskMapper, never()).insert(any(FileDistTask.class));
        }

        @Test
        void 任务不存在_报NOT_FOUND() {
            when(taskMapper.selectById("nope")).thenReturn(null);
            assertThatThrownBy(() -> service.overrideDraft("nope", xlsx(List.of(validFileRow())), "t.xlsx", null))
                    .isInstanceOf(BusinessException.class)
                    .hasMessageContaining("不存在");
        }

        @Test
        void 任务非DRAFT_拒绝覆盖() {
            FileDistTask running = new FileDistTask();
            running.setId("t1");
            running.setStatus(FileDistTaskStatus.RUNNING);
            when(taskMapper.selectById("t1")).thenReturn(running);
            assertThatThrownBy(() -> service.overrideDraft("t1", xlsx(List.of(validFileRow())), "t.xlsx", null))
                    .isInstanceOf(BusinessException.class)
                    .hasMessageContaining("已提交执行");
        }
    }

    @Nested
    class 下拉解析器 {

        @Test
        void 位置解析_中文精确匹配与英文兜底() {
            assertThat(FileDistImportService.parseSrcLocation("远端主机")).isEqualTo(FileDistSrcLocation.REMOTE);
            assertThat(FileDistImportService.parseSrcLocation("平台本机")).isEqualTo(FileDistSrcLocation.LOCAL);
            assertThat(FileDistImportService.parseSrcLocation("remote")).isEqualTo(FileDistSrcLocation.REMOTE);
            assertThat(FileDistImportService.parseSrcLocation("LOCAL")).isEqualTo(FileDistSrcLocation.LOCAL);
            assertThat(FileDistImportService.parseSrcLocation("别的")).isNull();
            assertThat(FileDistImportService.parseSrcLocation(null)).isNull();
        }

        @Test
        void 类型与开关与策略解析() {
            assertThat(FileDistImportService.parseSrcType("目录")).isEqualTo(FileDistSrcType.DIR);
            assertThat(FileDistImportService.parseSrcType("file")).isEqualTo(FileDistSrcType.FILE);
            assertThat(FileDistImportService.parseYesNo("是")).isEqualTo(true);
            assertThat(FileDistImportService.parseYesNo("否")).isEqualTo(false);
            assertThat(FileDistImportService.parsePolicy("备份后覆盖")).isEqualTo(FileDistExistPolicy.BACKUP_OVERWRITE);
            assertThat(FileDistImportService.parsePolicy("skip")).isEqualTo(FileDistExistPolicy.SKIP);
            assertThat(FileDistImportService.parsePolicy("xxx")).isNull();
        }
    }
}
