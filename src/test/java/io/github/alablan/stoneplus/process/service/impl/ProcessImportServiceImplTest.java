package io.github.alablan.stoneplus.process.service.impl;

import io.github.alablan.stoneplus.common.exception.BusinessException;
import io.github.alablan.stoneplus.common.response.ResultCode;
import io.github.alablan.stoneplus.common.util.ImportCellUtils;
import io.github.alablan.stoneplus.host.entity.Host;
import io.github.alablan.stoneplus.host.entity.HostAccount;
import io.github.alablan.stoneplus.host.entity.HostStatus;
import io.github.alablan.stoneplus.host.entity.ImportTaskStatus;
import io.github.alablan.stoneplus.host.mapper.HostAccountMapper;
import io.github.alablan.stoneplus.host.mapper.HostMapper;
import io.github.alablan.stoneplus.process.entity.ProcessEntryMode;
import io.github.alablan.stoneplus.process.entity.ProcessImportRow;
import io.github.alablan.stoneplus.process.entity.ProcessImportRowStatus;
import io.github.alablan.stoneplus.process.entity.ProcessImportTask;
import io.github.alablan.stoneplus.process.entity.ProcessLabel;
import io.github.alablan.stoneplus.process.entity.ProcessManaged;
import io.github.alablan.stoneplus.process.mapper.ProcessImportRowMapper;
import io.github.alablan.stoneplus.process.mapper.ProcessImportTaskMapper;
import io.github.alablan.stoneplus.process.service.IProcessLabelService;
import io.github.alablan.stoneplus.process.service.IProcessManagedService;
import com.alibaba.excel.EasyExcel;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.test.util.ReflectionTestUtils;

import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * {@link ProcessImportServiceImpl} 单测 — 行处理各分支 + 解析工具 + 终态判定
 * (mock mapper/service, 真 EasyExcel 内存 xlsx, 不连 DB).
 * <p>
 * 锁定语义 (2026-10-10 设计决策):
 * IP/账号缺失一律 FAILED 不自动建 / 同主机同账号同名或同路径服务 SKIPPED 不覆盖 (V26/V31) /
 * 表内重复 SKIPPED / 标签失败降级 warning 不废服务 / 示例行与空行跳过.
 *
 * @author Yanglf
 */
@ExtendWith(MockitoExtension.class)
class ProcessImportServiceImplTest {

    @Mock
    private ProcessImportTaskMapper taskMapper;
    @Mock
    private ProcessImportRowMapper importRowMapper;
    @Mock
    private HostMapper hostMapper;
    @Mock
    private HostAccountMapper accountMapper;
    @Mock
    private IProcessManagedService processManagedService;
    @Mock
    private IProcessLabelService processLabelService;

    private ProcessImportServiceImpl service;

    /** 共享 task 状态: submit 里 insert/updateById/updateStage1Result/getById 都操作同一个对象 */
    private final java.util.concurrent.atomic.AtomicReference<ProcessImportTask> taskRef =
            new java.util.concurrent.atomic.AtomicReference<>();

    @BeforeEach
    void setUp() {
        service = new ProcessImportServiceImpl(importRowMapper, hostMapper, accountMapper,
                processManagedService, processLabelService);
        // ServiceImpl 的 baseMapper 由 MyBatis-Plus 注入, 单测里手工塞
        ReflectionTestUtils.setField(service, "baseMapper", taskMapper);

        // task 生命周期 stub: 让 mock 维护同一实例, submit 返回值能看到终态
        // (lenient: 纯函数/模板契约用例不触达 mock)
        org.mockito.Mockito.lenient().when(taskMapper.selectById(anyString()))
                .thenAnswer(inv -> taskRef.get());
        org.mockito.Mockito.lenient().when(taskMapper.insert(any(ProcessImportTask.class)))
                .thenAnswer(inv -> {
                    taskRef.set(inv.getArgument(0));
                    return 1;
                });
        org.mockito.Mockito.lenient().when(taskMapper.updateById(any(ProcessImportTask.class)))
                .thenAnswer(inv -> {
                    taskRef.set(inv.getArgument(0));
                    return 1;
                });
        org.mockito.Mockito.lenient()
                .when(taskMapper.updateStage1Result(anyString(), any(), any(), any(), any(), any()))
                .thenAnswer(inv -> {
                    ProcessImportTask t = taskRef.get();
                    t.setStatus(inv.getArgument(1));
                    t.setSuccessCount(inv.getArgument(2));
                    t.setSkipCount(inv.getArgument(3));
                    t.setFailCount(inv.getArgument(4));
                    return 1;
                });
        // 标签默认桩 (lenient: 个别用例不触达); 需要精确断言的用例在用例内覆盖
        org.mockito.Mockito.lenient()
                .when(processLabelService.findOrCreateByName(anyString()))
                .thenAnswer(inv -> label("l1", inv.getArgument(0)));
    }

    // ============== 工具方法 ==============

    private static Host host() {
        Host h = new Host();
        h.setId("h1");
        h.setIp("192.168.1.10");
        h.setStatus(HostStatus.VERIFIED);
        return h;
    }

    private static HostAccount account() {
        HostAccount a = new HostAccount();
        a.setId("a1");
        a.setHostId("h1");
        a.setIp("192.168.1.10");
        a.setUsername("appadmin");
        return a;
    }

    private static ProcessLabel label(String id, String name) {
        ProcessLabel l = new ProcessLabel();
        l.setId(id);
        l.setLabelName(name);
        return l;
    }

    private static ProcessManaged created(String id) {
        ProcessManaged p = new ProcessManaged();
        p.setId(id);
        return p;
    }

    /** 内存 xlsx: 真 head 写表头 (读侧 headRowNumber=1 会吞掉), 数据行进 invoke */
    private static MockMultipartFile excel(List<List<String>> dataRows) {
        try (ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            EasyExcel.write(out)
                    .head(ProcessImportTemplate.COLUMN_HEADERS)
                    .sheet()
                    .doWrite(dataRows);
            return new MockMultipartFile("file", "t.xlsx",
                    "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet",
                    out.toByteArray());
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }

    /** 一行完整有效的数据 (全部 11 列) */
    private static List<String> validRow() {
        return List.of("192.168.1.10", "appadmin", "order-service", "/opt/order-service",
                "已运行", "sh bin/start.sh", "",
                "order-service.jar; -Dspring.profiles.active=prod", "", "/opt/order-service",
                "订单; 生产");
    }

    private void stubHappyPath() {
        org.mockito.Mockito.lenient().when(hostMapper.selectByIp("192.168.1.10")).thenReturn(host());
        org.mockito.Mockito.lenient()
                .when(accountMapper.selectByIpAndUsername("192.168.1.10", "appadmin")).thenReturn(account());
        org.mockito.Mockito.lenient()
                .when(processManagedService.create(any(ProcessManaged.class))).thenReturn(created("p1"));
    }

    private List<ProcessImportRow> capturedRows() {
        ArgumentCaptor<ProcessImportRow> captor = ArgumentCaptor.forClass(ProcessImportRow.class);
        verify(importRowMapper, org.mockito.Mockito.atLeastOnce()).insert(captor.capture());
        return captor.getAllValues();
    }

    // ============== 行处理分支 ==============

    @Nested
    class RowProcessing {

        @Test
        void validRow_createsDraft_bindsLabels() {
            stubHappyPath();
            when(processLabelService.findOrCreateByName("订单")).thenReturn(label("l1", "订单"));
            when(processLabelService.findOrCreateByName("生产")).thenReturn(label("l2", "生产"));

            service.submit(excel(List.of(validRow())), "t.xlsx");

            List<ProcessImportRow> rows = capturedRows();
            assertThat(rows).hasSize(1);
            ProcessImportRow r = rows.get(0);
            assertThat(r.getStatus()).isEqualTo(ProcessImportRowStatus.SUCCESS);
            assertThat(r.getHostId()).isEqualTo("h1");
            assertThat(r.getAccountId()).isEqualTo("a1");
            assertThat(r.getProcessId()).isEqualTo("p1");
            assertThat(r.getWarningMessage()).isNull();
            assertThat(r.getAutoMatch()).isFalse();          // 二期预留列, 一期恒 false
            assertThat(r.getBindTaskId()).isNull();

            // create 收到的实体: 特征 JSON 化 + exclude 空 → null
            ArgumentCaptor<ProcessManaged> entity = ArgumentCaptor.forClass(ProcessManaged.class);
            verify(processManagedService).create(entity.capture());
            assertThat(entity.getValue().getName()).isEqualTo("order-service");
            assertThat(entity.getValue().getEntryMode()).isEqualTo(ProcessEntryMode.RUNNING);
            assertThat(entity.getValue().getMatchPatternsJson())
                    .contains("order-service.jar").contains("-Dspring.profiles.active=prod");
            assertThat(entity.getValue().getExcludePatternsJson()).isNull();
            assertThat(entity.getValue().getCwdPattern()).isEqualTo("/opt/order-service");
            verify(processManagedService).updateLabels(eq("p1"), eq(List.of("l1", "l2")));
        }

        @Test
        void hostMissing_failsWithGuidance() {
            stubHappyPath();
            when(hostMapper.selectByIp("192.168.1.10")).thenReturn(null);

            service.submit(excel(List.of(validRow())), "t.xlsx");

            ProcessImportRow r = capturedRows().get(0);
            assertThat(r.getStatus()).isEqualTo(ProcessImportRowStatus.FAILED);
            assertThat(r.getErrorMessage()).contains("主机管理").contains("192.168.1.10");
            verify(processManagedService, never()).create(any());
        }

        @Test
        void hostDisabled_fails() {
            stubHappyPath();
            Host disabled = host();
            disabled.setStatus(HostStatus.DISABLED);
            when(hostMapper.selectByIp("192.168.1.10")).thenReturn(disabled);

            service.submit(excel(List.of(validRow())), "t.xlsx");

            ProcessImportRow r = capturedRows().get(0);
            assertThat(r.getStatus()).isEqualTo(ProcessImportRowStatus.FAILED);
            assertThat(r.getErrorMessage()).contains("已禁用");
        }

        @Test
        void accountMissing_failsWithGuidance() {
            stubHappyPath();
            when(accountMapper.selectByIpAndUsername("192.168.1.10", "appadmin")).thenReturn(null);

            service.submit(excel(List.of(validRow())), "t.xlsx");

            ProcessImportRow r = capturedRows().get(0);
            assertThat(r.getStatus()).isEqualTo(ProcessImportRowStatus.FAILED);
            assertThat(r.getErrorMessage()).contains("SSH账号管理");
        }

        @Test
        void duplicateName_skippedNotFailed() {
            stubHappyPath();
            when(processManagedService.create(any(ProcessManaged.class)))
                    .thenThrow(new BusinessException(ResultCode.PROCESS_MANAGED_NAME_DUPLICATE));

            service.submit(excel(List.of(validRow())), "t.xlsx");

            ProcessImportRow r = capturedRows().get(0);
            assertThat(r.getStatus()).isEqualTo(ProcessImportRowStatus.SKIPPED);
            assertThat(r.getErrorMessage()).contains("该主机该账号下").contains("不覆盖");
        }

        @Test
        void duplicateDeployPath_skippedNotFailed() {
            // V31: deploy_path 重复与 name 重复同口径 — "已存在不覆盖"降级 SKIPPED
            stubHappyPath();
            when(processManagedService.create(any(ProcessManaged.class)))
                    .thenThrow(new BusinessException(ResultCode.PROCESS_MANAGED_DEPLOY_PATH_DUPLICATE));

            service.submit(excel(List.of(validRow())), "t.xlsx");

            ProcessImportRow r = capturedRows().get(0);
            assertThat(r.getStatus()).isEqualTo(ProcessImportRowStatus.SKIPPED);
            assertThat(r.getErrorMessage()).contains("同路径纳管").contains("不覆盖");
        }

        @Test
        void otherCreateValidationError_failsWithCreateMessage() {
            stubHappyPath();
            when(processManagedService.create(any(ProcessManaged.class)))
                    .thenThrow(new BusinessException(ResultCode.PROCESS_MANAGED_DEPLOY_PATH_INVALID));

            service.submit(excel(List.of(validRow())), "t.xlsx");

            ProcessImportRow r = capturedRows().get(0);
            assertThat(r.getStatus()).isEqualTo(ProcessImportRowStatus.FAILED);
            assertThat(r.getErrorMessage())
                    .isEqualTo(ResultCode.PROCESS_MANAGED_DEPLOY_PATH_INVALID.getMessage());
        }

        @Test
        void inFileDuplicate_skipped() {
            stubHappyPath();
            service.submit(excel(List.of(validRow(), validRow())), "t.xlsx");

            List<ProcessImportRow> rows = capturedRows();
            assertThat(rows).hasSize(2);
            assertThat(rows.get(0).getStatus()).isEqualTo(ProcessImportRowStatus.SUCCESS);
            assertThat(rows.get(1).getStatus()).isEqualTo(ProcessImportRowStatus.SKIPPED);
            assertThat(rows.get(1).getErrorMessage()).contains("第 1 行"); // 数据区第 1 行 = 首条有效数据
        }

        @Test
        void inFileDuplicateDeployPath_skipped() {
            // V31: 表内去重第二维度 — 同 IP + 同用户名 + 同部署路径、服务名不同
            // (绕过 name 去重) → 落到 path 去重, 第 2 行 SKIPPED
            stubHappyPath();
            List<String> renamed = new ArrayList<>(validRow());
            renamed.set(2, "order-service-2");
            service.submit(excel(List.of(validRow(), renamed)), "t.xlsx");

            List<ProcessImportRow> rows = capturedRows();
            assertThat(rows).hasSize(2);
            assertThat(rows.get(0).getStatus()).isEqualTo(ProcessImportRowStatus.SUCCESS);
            assertThat(rows.get(1).getStatus()).isEqualTo(ProcessImportRowStatus.SKIPPED);
            assertThat(rows.get(1).getErrorMessage()).contains("部署路径").contains("第 1 行");
        }

        @Test
        void sameServiceDifferentUsername_bothCreated() {
            // V26: 表内去重域 = IP+用户名+服务名 — 同 IP 同服务名不同 SSH 账号是两行合法数据
            stubHappyPath();
            HostAccount secondAccount = account();
            secondAccount.setId("a2");
            secondAccount.setUsername("appuser");
            org.mockito.Mockito.lenient()
                    .when(accountMapper.selectByIpAndUsername("192.168.1.10", "appuser"))
                    .thenReturn(secondAccount);

            List<String> row2 = List.of("192.168.1.10", "appuser", "order-service",
                    "/opt/order-service-2", "已运行", "sh bin/start.sh", "",
                    "order-service.jar", "", "/opt/order-service-2", "订单");
            service.submit(excel(List.of(validRow(), row2)), "t.xlsx");

            List<ProcessImportRow> rows = capturedRows();
            assertThat(rows).hasSize(2);
            assertThat(rows.get(0).getStatus()).isEqualTo(ProcessImportRowStatus.SUCCESS);
            assertThat(rows.get(1).getStatus()).isEqualTo(ProcessImportRowStatus.SUCCESS);
            assertThat(rows.get(0).getAccountId()).isEqualTo("a1");
            assertThat(rows.get(1).getAccountId()).isEqualTo("a2");
            // 两行都真实走到 create (没有被表内去重拦掉)
            verify(processManagedService, org.mockito.Mockito.times(2)).create(any());
        }

        @Test
        void missingRequiredFields_failsListingColumns() {
            stubHappyPath();
            // 缺部署路径 + 包含特征为空串
            service.submit(excel(List.of(List.of("192.168.1.10", "appadmin", "order-service",
                    "", "已运行", "", "", "  ", "", "", ""))), "t.xlsx");

            ProcessImportRow r = capturedRows().get(0);
            assertThat(r.getStatus()).isEqualTo(ProcessImportRowStatus.FAILED);
            assertThat(r.getErrorMessage()).contains("部署路径").contains("包含特征");
        }

        @Test
        void invalidEntryMode_fails() {
            stubHappyPath();
            service.submit(excel(List.of(List.of("192.168.1.10", "appadmin", "order-service",
                    "/opt/app", "随便写的", "", "", "a", "", "", ""))), "t.xlsx");

            ProcessImportRow r = capturedRows().get(0);
            assertThat(r.getStatus()).isEqualTo(ProcessImportRowStatus.FAILED);
            assertThat(r.getErrorMessage()).contains("入口模式").contains("已运行").contains("待启动")
                    .contains("随便写的");
        }

        @Test
        void labelFailure_degradesToWarning_keepsService() {
            stubHappyPath();
            when(processLabelService.findOrCreateByName("订单"))
                    .thenThrow(new BusinessException(ResultCode.VALIDATION_ERROR, "标签名不能为空"));

            service.submit(excel(List.of(validRow())), "t.xlsx");

            ProcessImportRow r = capturedRows().get(0);
            assertThat(r.getStatus()).isEqualTo(ProcessImportRowStatus.SUCCESS);
            assertThat(r.getWarningMessage()).contains("标签绑定失败").contains("标签名不能为空");
            assertThat(r.getProcessId()).isEqualTo("p1");
        }

        @Test
        void sampleRowAndBlankRow_skipped() {
            stubHappyPath();
            service.submit(excel(List.of(
                    ProcessImportTemplate.SAMPLE_ROW.get(0),      // 示例行 → 整行跳过
                    List.of("", "", "", "", "", "", "", "", "", "", ""),  // 空行 → 跳过
                    validRow())), "t.xlsx");

            List<ProcessImportRow> rows = capturedRows();
            assertThat(rows).hasSize(1);
            assertThat(rows.get(0).getStatus()).isEqualTo(ProcessImportRowStatus.SUCCESS);
        }

        @Test
        void allSuccess_taskTerminalSuccess() {
            stubHappyPath();

            service.submit(excel(List.of(validRow(), validRow())), "t.xlsx");
            // 同 IP + 同用户名 + 同服务名 → 第 2 行表内 SKIPPED, 但 skip 不算失败 → 任务 SUCCESS
            ProcessImportTask task = taskRef.get();
            assertThat(task.getStatus()).isEqualTo(ImportTaskStatus.SUCCESS);
            assertThat(task.getSuccessCount()).isEqualTo(1);
            assertThat(task.getSkipCount()).isEqualTo(1);
            assertThat(task.getFailCount()).isEqualTo(0);
        }
    }

    // ============== 纯函数 ==============

    @Nested
    class PureFunctions {

        @Test
        void splitMultiValue_halfAndFullWidthSemicolon_stripAndDropEmpty() {
            // 2026-10-13 工具提升: splitMultiValue 移至 common/util/ImportCellUtils (账号导入共用)
            assertThat(ImportCellUtils.splitMultiValue("a; b；；c"))
                    .containsExactly("a", "b", "c");
            // 中间空格保留 (特征可能真的含空格)
            assertThat(ImportCellUtils.splitMultiValue("order service;x"))
                    .containsExactly("order service", "x");
            // 全角空格剥掉 (strip, 非 trim)
            assertThat(ImportCellUtils.splitMultiValue("　a　;b")).containsExactly("a", "b");
            assertThat(ImportCellUtils.splitMultiValue(null)).isEmpty();
            assertThat(ImportCellUtils.splitMultiValue(";;;")).isEmpty();
        }

        @Test
        void parseEntryMode_chineseAndEnglish_forgiving() {
            assertThat(ProcessImportServiceImpl.parseEntryMode("已运行")).isEqualTo(ProcessEntryMode.RUNNING);
            assertThat(ProcessImportServiceImpl.parseEntryMode("待启动")).isEqualTo(ProcessEntryMode.PENDING);
            assertThat(ProcessImportServiceImpl.parseEntryMode("running")).isEqualTo(ProcessEntryMode.RUNNING);
            assertThat(ProcessImportServiceImpl.parseEntryMode(" PENDING ")).isEqualTo(ProcessEntryMode.PENDING);
            assertThat(ProcessImportServiceImpl.parseEntryMode("别的")).isNull();
            assertThat(ProcessImportServiceImpl.parseEntryMode(null)).isNull();
        }

        @Test
        void deriveImportStatus_skipNotFailure() {
            assertThat(ProcessImportServiceImpl.deriveImportStatus(2, 0, 0)).isEqualTo(ImportTaskStatus.SUCCESS);
            assertThat(ProcessImportServiceImpl.deriveImportStatus(0, 3, 0)).isEqualTo(ImportTaskStatus.SUCCESS);
            assertThat(ProcessImportServiceImpl.deriveImportStatus(0, 0, 3)).isEqualTo(ImportTaskStatus.FAILED);
            assertThat(ProcessImportServiceImpl.deriveImportStatus(1, 1, 1)).isEqualTo(ImportTaskStatus.PARTIAL);
        }
    }

    // ============== 模板契约 ==============

    @Test
    void templateContract_headersAndSampleRowAligned() {
        assertThat(ProcessImportTemplate.COLUMN_HEADERS).hasSize(11);
        assertThat(ProcessImportTemplate.SAMPLE_ROW).hasSize(1);
        assertThat(ProcessImportTemplate.SAMPLE_ROW.get(0)).hasSize(11);
        // 示例行每格带 (示例) 后缀 (空格演示"可空"列除外)
        assertThat(ProcessImportTemplate.SAMPLE_ROW.get(0))
                .allSatisfy(cell -> assertThat(cell.endsWith("(示例)") || cell.isEmpty()).isTrue());
        // 表头必填标记
        assertThat(ProcessImportTemplate.COLUMN_HEADERS.get(0).get(0)).isEqualTo("IP*");
        assertThat(ProcessImportTemplate.COLUMN_HEADERS.get(4).get(0)).isEqualTo("入口模式*");
        assertThat(ProcessImportTemplate.COLUMN_HEADERS.get(7).get(0)).isEqualTo("包含特征*");
        assertThat(ProcessImportTemplate.ENTRY_MODE_OPTIONS).containsExactly("已运行", "待启动");
        assertThat(ProcessImportTemplate.INSTRUCTIONS).isNotEmpty();
    }
}
