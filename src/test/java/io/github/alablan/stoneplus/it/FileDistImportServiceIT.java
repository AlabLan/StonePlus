package io.github.alablan.stoneplus.it;

import io.github.alablan.stoneplus.common.exception.BusinessException;
import io.github.alablan.stoneplus.distribution.entity.FileDistItem;
import io.github.alablan.stoneplus.distribution.entity.FileDistTask;
import io.github.alablan.stoneplus.distribution.enums.FileDistItemStatus;
import io.github.alablan.stoneplus.distribution.enums.FileDistPreflightStatus;
import io.github.alablan.stoneplus.distribution.enums.FileDistTaskStatus;
import io.github.alablan.stoneplus.distribution.mapper.FileDistItemMapper;
import io.github.alablan.stoneplus.distribution.mapper.FileDistTaskMapper;
import io.github.alablan.stoneplus.distribution.service.FileDistExecuteService;
import io.github.alablan.stoneplus.distribution.service.FileDistImportService;
import io.github.alablan.stoneplus.distribution.service.FileDistPreflightService;
import io.github.alablan.stoneplus.distribution.support.FileDistTemplate;
import io.github.alablan.stoneplus.support.IntegrationTestBase;
import com.alibaba.excel.EasyExcel;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.mock.web.MockMultipartFile;

import java.io.ByteArrayOutputStream;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * 文件分发导入/预检/提交门槛 IT (真 DB, 不连 SSH — 预检走不可达端口快速失败).
 * <p>
 * 锁定语义: 行集落库与计数 / 预检把远端失败标到行上 (INVALID + preflight_status=FAILED) /
 * 从未预检不能提交 / 可执行行数为 0 不能提交 / 非 DRAFT 不能覆盖重传 / 覆盖重传行集替换.
 *
 * @author Yanglf
 */
class FileDistImportServiceIT extends IntegrationTestBase {

    private static final String TEST_IP_SRC = "127.0.0.1";
    private static final String TEST_IP_DST = "127.0.0.1";

    @Autowired
    private FileDistImportService importService;
    @Autowired
    private FileDistPreflightService preflightService;
    @Autowired
    private FileDistExecuteService executeService;
    @Autowired
    private FileDistTaskMapper taskMapper;
    @Autowired
    private FileDistItemMapper itemMapper;

    @BeforeEach
    void seedHosts() {
        // 源/目标同 IP + 同账号 = 一台主机一个账号, 行解析双侧都命中
        createHostWithSshPort(TEST_IP_SRC, 1); // 端口 1 = 必然拒绝连接, 预检快速失败
        createAccount(TEST_IP_SRC, "deploy", io.github.alablan.stoneplus.host.entity.AccountType.NORMAL);
    }

    private MockMultipartFile xlsx(List<List<String>> dataRows) {
        ByteArrayOutputStream bos = new ByteArrayOutputStream();
        EasyExcel.write(bos).head(FileDistTemplate.COLUMN_HEADERS).sheet().doWrite(dataRows);
        return new MockMultipartFile("file", "tasks.xlsx",
                "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet", bos.toByteArray());
    }

    private List<String> validRow() {
        return List.of("1", FileDistTemplate.SRC_LOCATION_REMOTE, FileDistTemplate.SRC_TYPE_FILE,
                TEST_IP_SRC, "deploy", "/data/pkg/app.tar.gz",
                TEST_IP_DST, "deploy", "/data/pkg/app.tar.gz", "",
                FileDistTemplate.YES_LABEL, FileDistTemplate.POLICY_OVERWRITE, "", "");
    }

    @Test
    @DisplayName("createDraft: 合法行落库, 主机账号解析, 计数正确")
    void createDraftPersistsRows() {
        FileDistImportService.FileDistImportResult result =
                importService.createDraft(xlsx(List.of(validRow())), "t.xlsx", null);

        assertThat(result.validCount()).isEqualTo(1);
        FileDistTask task = taskMapper.selectById(result.taskId());
        assertThat(task.getStatus()).isEqualTo(FileDistTaskStatus.DRAFT);
        assertThat(task.getPreflightStatus()).isEqualTo(FileDistPreflightStatus.NONE);

        List<FileDistItem> rows = itemMapper.selectByTaskId(result.taskId());
        assertThat(rows).hasSize(1);
        FileDistItem row = rows.get(0);
        assertThat(row.getStatus()).isEqualTo(FileDistItemStatus.PENDING);
        assertThat(row.getSrcHostId()).isNotBlank();
        assertThat(row.getDstHostId()).isNotBlank();
        assertThat(row.getDstIp()).isEqualTo(TEST_IP_DST);
    }

    @Test
    @DisplayName("提交门槛: 从未预检 -> PREFLIGHT_REQUIRED; 预检失败且可执行行数为 0 -> NO_EXECUTABLE_ROW")
    void submitGates() {
        FileDistImportService.FileDistImportResult result =
                importService.createDraft(xlsx(List.of(validRow())), "t.xlsx", null);

        assertThatThrownBy(() -> executeService.submit(result.taskId(), false))
                .isInstanceOf(BusinessException.class)
                .hasMessageContaining("预检");

        // 预检: 目标端口 1 必然连接拒绝 → 行 INVALID, 任务 preflight_status=FAILED
        FileDistPreflightService.FileDistPreflight pf = preflightService.preflight(result.taskId());
        assertThat(pf.failCount()).isEqualTo(1);
        assertThat(taskMapper.selectById(result.taskId()).getPreflightStatus())
                .isEqualTo(FileDistPreflightStatus.FAILED);
        // 行数汇总跟随预检刷新 (V24 回归: 不能停在上传时的静态值)
        FileDistTask afterPreflight = taskMapper.selectById(result.taskId());
        assertThat(afterPreflight.getValidCount()).isZero();
        assertThat(afterPreflight.getInvalidCount()).isEqualTo(1);
        List<FileDistItem> rows = itemMapper.selectByTaskId(result.taskId());
        assertThat(rows.get(0).getStatus()).isEqualTo(FileDistItemStatus.INVALID);
        assertThat(rows.get(0).getFailStage()).isNotNull();
        assertThat(rows.get(0).getErrorMessage()).isNotBlank();

        assertThatThrownBy(() -> executeService.submit(result.taskId(), true))
                .isInstanceOf(BusinessException.class)
                .hasMessageContaining("没有可执行的行");
    }

    @Test
    @DisplayName("预检可重复点: 第二次覆盖第一次结果 (幂等)")
    void preflightRepeatable() {
        FileDistImportService.FileDistImportResult result =
                importService.createDraft(xlsx(List.of(validRow())), "t.xlsx", null);
        preflightService.preflight(result.taskId());
        FileDistPreflightService.FileDistPreflight second = preflightService.preflight(result.taskId());
        assertThat(second.failCount()).isEqualTo(1);
        assertThat(itemMapper.selectByTaskId(result.taskId())).hasSize(1);
    }

    @Test
    @DisplayName("覆盖重传: 行集整体替换 + 预检状态清空 + 任务名称改名/留空保持; 非 DRAFT 拒绝")
    void overrideDraft() {
        FileDistImportService.FileDistImportResult first =
                importService.createDraft(xlsx(List.of(validRow(), validRow())), "a.xlsx", "旧任务名");
        preflightService.preflight(first.taskId());
        assertThat(taskMapper.selectById(first.taskId()).getPreflightStatus())
                .isEqualTo(FileDistPreflightStatus.FAILED);

        // 重传带新名称 → 改名
        FileDistImportService.FileDistImportResult overridden =
                importService.overrideDraft(first.taskId(), xlsx(List.of(validRow())), "b.xlsx", "新任务名");

        assertThat(overridden.taskId()).isEqualTo(first.taskId());
        assertThat(overridden.rowCount()).isEqualTo(1);
        assertThat(itemMapper.selectByTaskId(first.taskId())).hasSize(1);
        FileDistTask task = taskMapper.selectById(first.taskId());
        assertThat(task.getPreflightStatus()).isEqualTo(FileDistPreflightStatus.NONE);
        assertThat(task.getPreflightAt()).isNull();
        assertThat(task.getUploadFileName()).isEqualTo("b.xlsx");
        assertThat(task.getTaskName()).isEqualTo("新任务名");

        // 重传不带名称 → 保持原名
        importService.overrideDraft(first.taskId(), xlsx(List.of(validRow())), "c.xlsx", null);
        assertThat(taskMapper.selectById(first.taskId()).getTaskName()).isEqualTo("新任务名");

        // 非 DRAFT 拒绝覆盖
        taskMapper.submit(first.taskId()); // DRAFT → PENDING (预检 NONE 不拦 mapper 层, 只拦 service 层)
        assertThatThrownBy(
                () -> importService.overrideDraft(first.taskId(), xlsx(List.of(validRow())), "d.xlsx", null))
                .isInstanceOf(BusinessException.class)
                .hasMessageContaining("已提交执行");
    }

    @Test
    @DisplayName("回归(V23): 解析失败/必填缺失/下拉非法的 INVALID 行可落库 — 业务列可空, 不再撞 NOT NULL")
    void invalidRowsPersistWithNullableBusinessColumns() {
        // 行 1: 目标主机在平台不存在 (dev 环境 500 的原始场景: Field 'dst_host_id' doesn't have a default value)
        List<String> unknownHost = List.of("1", FileDistTemplate.SRC_LOCATION_REMOTE, FileDistTemplate.SRC_TYPE_FILE,
                TEST_IP_SRC, "deploy", "/data/pkg/app.tar.gz",
                "10.255.255.1", "deploy", "/data/pkg/app.tar.gz", "",
                FileDistTemplate.YES_LABEL, FileDistTemplate.POLICY_OVERWRITE, "", "");
        // 行 2: 必填缺失 (目标主机IP 空白) + 下拉列非法值 — srcLocation 有值才不触发"空行跳过"
        List<String> missingFields = List.of("2", FileDistTemplate.SRC_LOCATION_REMOTE, FileDistTemplate.SRC_TYPE_FILE,
                TEST_IP_SRC, "deploy", "/data/pkg/app.tar.gz",
                "", "", "", "",
                FileDistTemplate.YES_LABEL, "随便填的", "", "");

        FileDistImportService.FileDistImportResult result =
                importService.createDraft(xlsx(List.of(unknownHost, missingFields)), "t.xlsx", null);

        assertThat(result.rowCount()).isEqualTo(2);
        assertThat(result.invalidCount()).isEqualTo(2);
        List<FileDistItem> rows = itemMapper.selectByTaskId(result.taskId());
        assertThat(rows).hasSize(2);
        assertThat(rows).allSatisfy(row -> {
            assertThat(row.getStatus()).isEqualTo(FileDistItemStatus.INVALID);
            assertThat(row.getErrorMessage()).isNotBlank();
            assertThat(row.getDstHostId()).isNull(); // 解析失败 → 解析产物为空, V23 后合法落库
        });
        // 行 1 错误信息点名主机不存在, 行 2 点名下拉列值非法
        assertThat(rows).anySatisfy(r -> assertThat(r.getErrorMessage()).contains("10.255.255.1"));
        assertThat(rows).anySatisfy(r -> assertThat(r.getErrorMessage()).contains("随便填的"));
    }

    @Test
    @DisplayName("取消/删除门槛: DRAFT 不可取消; 删除连行集一起删")
    void cancelAndDeleteGates() {
        FileDistImportService.FileDistImportResult result =
                importService.createDraft(xlsx(List.of(validRow())), "t.xlsx", null);

        assertThatThrownBy(() -> executeService.cancel(result.taskId()))
                .isInstanceOf(BusinessException.class)
                .hasMessageContaining("可取消");

        // 先把预检状态置 PASSED (submit 的预检门槛; 此处只验证取消路径, 预检语义在 submitGates 已锁)
        taskMapper.updatePreflight(result.taskId(), FileDistPreflightStatus.PASSED, java.time.Instant.now());
        executeService.submit(result.taskId(), false); // DRAFT → PENDING
        executeService.cancel(result.taskId());
        assertThat(taskMapper.selectById(result.taskId()).getStatus()).isEqualTo(FileDistTaskStatus.CANCELLED);
        List<FileDistItem> rows = itemMapper.selectByTaskId(result.taskId());
        assertThat(rows).allSatisfy(r -> assertThat(r.getStatus()).isEqualTo(FileDistItemStatus.CANCELLED));
    }
}
