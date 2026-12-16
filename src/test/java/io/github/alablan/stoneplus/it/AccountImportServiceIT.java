package io.github.alablan.stoneplus.it;

import io.github.alablan.stoneplus.host.entity.AccountImportRow;
import io.github.alablan.stoneplus.host.entity.AccountImportTask;
import io.github.alablan.stoneplus.host.entity.AccountType;
import io.github.alablan.stoneplus.host.entity.Host;
import io.github.alablan.stoneplus.host.entity.HostAccount;
import io.github.alablan.stoneplus.host.entity.ImportRowStatus;
import io.github.alablan.stoneplus.host.entity.ImportTaskStatus;
import io.github.alablan.stoneplus.host.service.IAccountImportService.ImportRow;
import io.github.alablan.stoneplus.support.AccountImportTestSupport;
import io.github.alablan.stoneplus.support.CannedCommands;
import io.github.alablan.stoneplus.support.EmbeddedSshdExtension;
import io.github.alablan.stoneplus.support.IntegrationTestBase;
import io.github.alablan.stoneplus.task.entity.Task;
import com.baomidou.mybatisplus.core.toolkit.IdWorker;
import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.test.context.TestPropertySource;
import org.springframework.web.multipart.MultipartFile;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.awaitility.Awaitility.await;

/**
 * {@link io.github.alablan.stoneplus.host.service.impl.AccountImportServiceImpl} IT.
 * <p>
 * 重点: Excel 程序生成 + 解析, 阶段 1 状态机 (SUCCESS/PARTIAL/FAILED), 覆盖/跳过语义, 失败行 error_message.
 * <p>
 * 启用 in-JVM sshd + canned {@code chage -l} 让 stage 2 快速成功.
 * <p>
 * 注: Host 预创建时设 sshPort=embedded sshd 端口, 这样 stage 2 走 SSH 真实连接.
 * 否则走任意 IP 会 socket timeout 10s/account, 5 个账号 50s 远超测试期望时长.
 *
 * @author Yanglf
 */
@ExtendWith(EmbeddedSshdExtension.class)
@TestPropertySource(properties = {
        // helper fan-out 新增 3 类 task 行验证 (commit 6); 关 scheduler 让测试不依赖 Worker
        "stone-plus.task.worker.scheduler-enabled=false"
})
class AccountImportServiceIT extends IntegrationTestBase {

    private static final String CHAGE_FUTURE = """
            Last password change                                    : Jan 01, 2024
            Password expires                                        : Dec 31, 2099
            Password inactive                                       : never
            Account expires                                         : never
            """;

    /** in-JVM sshd 绑在 127.0.0.1:随机端口, 测试统一用 127.0.0.1 让 stage 2 能连上 */
    private static final String TEST_IP = "127.0.0.1";

    @BeforeEach
    void resetCanned() {
        EmbeddedSshdExtension.commands(CannedCommands.builder()
                .defaultOutput(CannedCommands.Output.ok(CHAGE_FUTURE))
                .build());
    }

    /**
     * 预创建 host (sshPort=embedded sshd 端口), 让后续 stage 2 SSH 能连上.
     * <p>
     * quickCreate 调用 hostService.upsertByIp 复用已存在的 host — 预创建一次即可.
     */
    private void precreateHost() {
        createHostWithSshPort(TEST_IP, EmbeddedSshdExtension.port());
    }

    @Test
    @DisplayName("processStage1: 全 OK 5 行 -> task.status=SUCCESS, account_import_row 5 条 SUCCESS")
    void stage1AllSuccess() {
        precreateHost();
        List<ImportRow> rows = List.of(
                new ImportRow(2, TEST_IP, "u1", "p1", AccountType.ROOT, false),
                new ImportRow(3, TEST_IP, "u2", "p2", AccountType.NORMAL, false),
                new ImportRow(4, TEST_IP, "root", "p3", AccountType.ROOT, false),
                new ImportRow(5, TEST_IP, "u3", "p4", AccountType.SUDO_NOPASS, false),
                new ImportRow(6, TEST_IP, "u4", "p5", AccountType.SUDO_PASS, false)
        );
        AccountImportTask task = createPendingTask("all-ok.xlsx", 5);
        importService.processStage1(task.getId(), rows);

        // stage 2 真实 SSH 走 in-JVM sshd 快速成功, 整个流程 <5s
        await().atMost(java.time.Duration.ofSeconds(15))
                .pollInterval(java.time.Duration.ofMillis(200))
                .until(() -> importTaskMapper.selectById(task.getId())
                        .getStatus() == ImportTaskStatus.SUCCESS);

        AccountImportTask after = importTaskMapper.selectById(task.getId());
        assertThat(after.getStatus()).isEqualTo(ImportTaskStatus.SUCCESS);
        assertThat(after.getSuccessCount()).isEqualTo(5);
        assertThat(after.getOverwriteCount()).isEqualTo(0);
        assertThat(after.getFailCount()).isEqualTo(0);

        // 注: stage 2 副作用 (清 password_expire_pending=0) 不在本测试断言.
        // 因为 processStage2 调 processStage1 时是 self-call, @Async 代理被绕过,
        // stage 2 与 stage 1 在同一线程串行执行; 测试看到 status=SUCCESS 时 stage 2 可能尚未完成.
        // stage 2 真路径由 AccountOperationServiceImplExpireIT 单测覆盖.
    }

    @Test
    @DisplayName("processStage1: 混合 6 行 (OK + OVERWRITTEN + SKIPPED + FAILED) -> PARTIAL")
    void stage1Mixed() {
        precreateHost();
        // 预创建 "existing" 账号, 让 row 4/5 的 OVERWRITTEN / SKIPPED 语义生效
        createAccount(TEST_IP, "existing", AccountType.ROOT);
        List<ImportRow> rows = List.of(
                new ImportRow(2, TEST_IP, "new1", "p", AccountType.ROOT, false),
                new ImportRow(3, TEST_IP, "u2", "p", AccountType.NORMAL, false),
                new ImportRow(4, TEST_IP, "existing", "newp", AccountType.ROOT, true),  // OVERWRITTEN
                new ImportRow(5, TEST_IP, "existing", "ignored", AccountType.ROOT, false),  // SKIPPED
                new ImportRow(6, TEST_IP, "u3", "p", null, false)  // FAILED (null type)
        );
        AccountImportTask task = createPendingTask("mixed.xlsx", 5);
        importService.processStage1(task.getId(), rows);

        await().atMost(java.time.Duration.ofSeconds(15))
                .pollInterval(java.time.Duration.ofMillis(200))
                .until(() -> {
                    AccountImportTask t = importTaskMapper.selectById(task.getId());
                    return t.getStatus() == ImportTaskStatus.PARTIAL
                            || t.getStatus() == ImportTaskStatus.SUCCESS
                            || t.getStatus() == ImportTaskStatus.FAILED;
                });

        AccountImportTask after = importTaskMapper.selectById(task.getId());
        assertThat(after.getStatus()).isEqualTo(ImportTaskStatus.PARTIAL);
        assertThat(after.getSuccessCount()).isEqualTo(2);
        assertThat(after.getOverwriteCount()).isEqualTo(1);
        assertThat(after.getFailCount()).isEqualTo(2);

        List<AccountImportRow> rs = importRowMapper.selectByTaskId(task.getId());
        long okCount = rs.stream().filter(r -> r.getStatus() == ImportRowStatus.SUCCESS).count();
        long overwritten = rs.stream().filter(r -> r.getStatus() == ImportRowStatus.OVERWRITTEN).count();
        long skipped = rs.stream().filter(r -> r.getStatus() == ImportRowStatus.SKIPPED).count();
        long failed = rs.stream().filter(r -> r.getStatus() == ImportRowStatus.FAILED).count();
        assertThat(okCount).isEqualTo(2);
        assertThat(overwritten).isEqualTo(1);
        assertThat(skipped).isEqualTo(1);
        assertThat(failed).isEqualTo(1);

        AccountImportRow skippedRow = rs.stream()
                .filter(r -> r.getStatus() == ImportRowStatus.SKIPPED).findFirst().orElseThrow();
        assertThat(skippedRow.getErrorMessage()).contains("账号已存在");

        HostAccount overwrittenAcc = accountMapper.selectByIpAndUsername(TEST_IP, "existing");
        assertThat(credentialService.decrypt(overwrittenAcc.getPassword())).isEqualTo("newp");
    }

    @Test
    @DisplayName("submit: 上传 xlsx (生产模板形态) -> 阶段 1 异步完成, task 状态收敛")
    void submitEndToEnd() {
        precreateHost();
        byte[] xlsx = AccountImportTestSupport.buildImportXlsx(List.of(
                List.of(TEST_IP, "a", "pa", AccountType.ROOT.name(), "否"),
                List.of(TEST_IP, "b", "pb", AccountType.NORMAL.name(), "否"),
                List.of(TEST_IP, "c", "pc", AccountType.SUDO_NOPASS.name(), "否")
        ));
        MultipartFile file = AccountImportTestSupport.toMultipart(xlsx, "submit-test.xlsx");
        AccountImportTask task = importService.submit(file, "submit-test.xlsx");

        await().atMost(java.time.Duration.ofSeconds(15))
                .pollInterval(java.time.Duration.ofMillis(200))
                .until(() -> {
                    AccountImportTask t = importTaskMapper.selectById(task.getId());
                    return t.getStatus() == ImportTaskStatus.SUCCESS
                            || t.getStatus() == ImportTaskStatus.PARTIAL
                            || t.getStatus() == ImportTaskStatus.FAILED;
                });

        AccountImportTask after = importTaskMapper.selectById(task.getId());
        assertThat(after.getStatus()).isEqualTo(ImportTaskStatus.SUCCESS);
        assertThat(after.getSuccessCount()).isEqualTo(3);
        assertThat(after.getFailCount()).isEqualTo(0);

        List<AccountImportRow> rs = importRowMapper.selectByTaskId(task.getId());
        assertThat(rs).hasSize(3);
        assertThat(rs).allMatch(r -> r.getStatus() == ImportRowStatus.SUCCESS);
    }

    @Test
    @DisplayName("submit: 空 Excel (只有 header + sample) -> BusinessException(VALIDATION_ERROR)")
    void submitEmptyFile() {
        byte[] xlsx = AccountImportTestSupport.buildImportXlsx(List.of());
        MultipartFile file = AccountImportTestSupport.toMultipart(xlsx, "empty.xlsx");
        assertThatThrownBy(() -> importService.submit(file, "empty.xlsx"))
                .hasMessageContaining("没有有效数据行");
    }

    // ============== refactor v2 commit 6: helper fan-out 验证 ==============

    @Test
    @DisplayName("refactor v2: processStage1 5 行全成功 → helper fan-out 3 类 op task (import_auto_*)")
    void stage1FansOutImportAutoTasks() {
        precreateHost();
        List<ImportRow> rows = List.of(
                new ImportRow(2, TEST_IP, "u_imp1", "p1", AccountType.ROOT, false),
                new ImportRow(3, TEST_IP, "u_imp2", "p2", AccountType.NORMAL, false),
                new ImportRow(4, TEST_IP, "u_imp3", "p3", AccountType.SUDO_NOPASS, false),
                new ImportRow(5, TEST_IP, "u_imp4", "p4", AccountType.SUDO_PASS, false),
                new ImportRow(6, TEST_IP, "u_imp5", "p5", AccountType.ROOT, false)
        );
        AccountImportTask task = createPendingTask("import-fanout.xlsx", 5);
        importService.processStage1(task.getId(), rows);

        // processStage1 是 @Async + @Transactional, 异步执行
        // 等 task 行入 DB (scheduler 关, 不会跑; 只验 task 表插入)
        await().atMost(java.time.Duration.ofSeconds(15))
                .pollInterval(java.time.Duration.ofMillis(200))
                .until(() -> taskMapper.selectCount(Wrappers.<Task>lambdaQuery()
                        .eq(Task::getOpName, "checkSsh")
                        .eq(Task::getTriggerReason, "import_auto_check_ssh")) == 1);

        // 预期 checkSsh + getExpireTime (host 预创建, newHostIds 空, 不出 collect)
        long checkSshAuto = taskMapper.selectCount(Wrappers.<Task>lambdaQuery()
                .eq(Task::getOpName, "checkSsh")
                .eq(Task::getTriggerReason, "import_auto_check_ssh"));
        long expireAuto = taskMapper.selectCount(Wrappers.<Task>lambdaQuery()
                .eq(Task::getOpName, "getExpireTime")
                .eq(Task::getTriggerReason, "import_auto_get_expire_time"));
        long collectAuto = taskMapper.selectCount(Wrappers.<Task>lambdaQuery()
                .eq(Task::getOpName, "collectHostInfo")
                .eq(Task::getTriggerReason, "import_auto_collect"));

        assertThat(checkSshAuto).as("5 行导入应 fan-out 1 条 import_auto_check_ssh (5 个 accountIds)").isEqualTo(1);
        assertThat(expireAuto).as("5 行导入应 fan-out 1 条 import_auto_get_expire_time (5 个 accountIds)").isEqualTo(1);
        // host 已预存在, stage 1 upsertByIp 不创建新 host → newHostIds 空, 不出 collect
        assertThat(collectAuto).as("host 已预存在时 import_auto_collect = 0 (只有 new host 才采集)").isEqualTo(0);
    }

    @Test
    @DisplayName("refactor v2: 导入覆盖已存在账号 → fan-out import_auto_check_ssh + getExpireTime, 不重采 host")
    void stage1OverwriteFansOutOpTasks() {
        // 预创建 host + 1 个账号
        precreateHost();
        createAccount(TEST_IP, "existing_user", AccountType.ROOT);

        List<ImportRow> rows = List.of(
                new ImportRow(2, TEST_IP, "existing_user", "newpwd", AccountType.ROOT, true)  // OVERWRITTEN
        );
        AccountImportTask task = createPendingTask("overwrite-fanout.xlsx", 1);
        importService.processStage1(task.getId(), rows);

        // 等 @Async 跑完
        await().atMost(java.time.Duration.ofSeconds(15))
                .pollInterval(java.time.Duration.ofMillis(200))
                .until(() -> taskMapper.selectCount(Wrappers.<Task>lambdaQuery()
                        .eq(Task::getOpName, "checkSsh")
                        .eq(Task::getTriggerReason, "import_auto_check_ssh")) == 1);

        // OVERWRITTEN 行 → helper 收到 1 个 accountId → fan-out checkSsh + getExpireTime
        long checkSshAuto = taskMapper.selectCount(Wrappers.<Task>lambdaQuery()
                .eq(Task::getOpName, "checkSsh")
                .eq(Task::getTriggerReason, "import_auto_check_ssh"));
        long expireAuto = taskMapper.selectCount(Wrappers.<Task>lambdaQuery()
                .eq(Task::getOpName, "getExpireTime")
                .eq(Task::getTriggerReason, "import_auto_get_expire_time"));

        assertThat(checkSshAuto).as("OVERWRITTEN 1 行 → 1 条 import_auto_check_ssh").isEqualTo(1);
        assertThat(expireAuto).as("OVERWRITTEN 1 行 → 1 条 import_auto_get_expire_time").isEqualTo(1);
    }

    // ============== 账号标签列 (2026-10-13) ==============

    @Test
    @DisplayName("标签列: 新建账号自动 findOrCreate + 绑定, 表内重复段去重, 大写归小写")
    void stage1NewAccountWithLabels() {
        precreateHost();
        List<ImportRow> rows = List.of(
                new ImportRow(2, TEST_IP, "u_lbl1", "p1", AccountType.ROOT, false,
                        List.of("生产", "核心", "生产")),   // 重复段 → distinct 去重
                new ImportRow(3, TEST_IP, "u_lbl2", "p2", AccountType.NORMAL, false,
                        List.of("PROD"))                    // 大写 → 统一归小写 prod
        );
        AccountImportTask task = createPendingTask("labels.xlsx", 2);
        importService.processStage1(task.getId(), rows);

        await().atMost(java.time.Duration.ofSeconds(15))
                .pollInterval(java.time.Duration.ofMillis(200))
                .until(() -> importTaskMapper.selectById(task.getId())
                        .getStatus() == ImportTaskStatus.SUCCESS);

        AccountImportTask after = importTaskMapper.selectById(task.getId());
        assertThat(after.getStatus()).isEqualTo(ImportTaskStatus.SUCCESS);
        assertThat(after.getSuccessCount()).isEqualTo(2);

        HostAccount acc1 = accountMapper.selectByIpAndUsername(TEST_IP, "u_lbl1");
        assertThat(labelNamesOf(acc1.getId())).containsExactly("核心", "生产");

        HostAccount acc2 = accountMapper.selectByIpAndUsername(TEST_IP, "u_lbl2");
        assertThat(labelNamesOf(acc2.getId())).containsExactly("prod");
    }

    @Test
    @DisplayName("标签列: 覆盖行标签填了 → 全量替换; 留空 → 不动已有标签 (密码照常覆盖)")
    void stage1OverwriteLabelSemantics() {
        precreateHost();
        // 第一轮: 新建账号带标签 标签a
        AccountImportTask t1 = createPendingTask("lbl-create.xlsx", 1);
        importService.processStage1(t1.getId(), List.of(
                new ImportRow(2, TEST_IP, "u_lbl3", "p1", AccountType.ROOT, false, List.of("标签A"))));
        await().atMost(java.time.Duration.ofSeconds(15))
                .pollInterval(java.time.Duration.ofMillis(200))
                .until(() -> importTaskMapper.selectById(t1.getId())
                        .getStatus() == ImportTaskStatus.SUCCESS);

        HostAccount acc = accountMapper.selectByIpAndUsername(TEST_IP, "u_lbl3");
        assertThat(labelNamesOf(acc.getId())).containsExactly("标签a");

        // 第二轮: 覆盖, 标签填 标签B/标签C → 全量替换 (标签a 被移除)
        AccountImportTask t2 = createPendingTask("lbl-replace.xlsx", 1);
        importService.processStage1(t2.getId(), List.of(
                new ImportRow(2, TEST_IP, "u_lbl3", "p2", AccountType.ROOT, true,
                        List.of("标签B", "标签C"))));
        await().atMost(java.time.Duration.ofSeconds(15))
                .pollInterval(java.time.Duration.ofMillis(200))
                .until(() -> importTaskMapper.selectById(t2.getId())
                        .getStatus() == ImportTaskStatus.SUCCESS);

        acc = accountMapper.selectByIpAndUsername(TEST_IP, "u_lbl3");
        assertThat(labelNamesOf(acc.getId())).containsExactly("标签b", "标签c");

        // 第三轮: 覆盖, 标签留空 → 不动已有标签
        AccountImportTask t3 = createPendingTask("lbl-keep.xlsx", 1);
        importService.processStage1(t3.getId(), List.of(
                new ImportRow(2, TEST_IP, "u_lbl3", "p3", AccountType.ROOT, true)));
        await().atMost(java.time.Duration.ofSeconds(15))
                .pollInterval(java.time.Duration.ofMillis(200))
                .until(() -> importTaskMapper.selectById(t3.getId())
                        .getStatus() == ImportTaskStatus.SUCCESS);

        acc = accountMapper.selectByIpAndUsername(TEST_IP, "u_lbl3");
        assertThat(labelNamesOf(acc.getId())).containsExactly("标签b", "标签c");
        assertThat(credentialService.decrypt(acc.getPassword())).isEqualTo("p3");
    }

    @Test
    @DisplayName("submit: 模板 6 列 (含标签列) — 全角/半角分号都拆, 示例行照常跳过且首条数据行不被吞")
    void submitWithLabelColumn() {
        precreateHost();
        byte[] xlsx = AccountImportTestSupport.buildImportXlsx(List.of(
                List.of(TEST_IP, "u_parse", "pp", AccountType.ROOT.name(), "否", "生产；PROD; core ")
        ));
        MultipartFile file = AccountImportTestSupport.toMultipart(xlsx, "parse-labels.xlsx");
        AccountImportTask task = importService.submit(file, "parse-labels.xlsx");

        await().atMost(java.time.Duration.ofSeconds(15))
                .pollInterval(java.time.Duration.ofMillis(200))
                .until(() -> importTaskMapper.selectById(task.getId())
                        .getStatus() == ImportTaskStatus.SUCCESS);

        List<AccountImportRow> rs = importRowMapper.selectByTaskId(task.getId());
        // 旧解析器的 if (num == 1) return 会把这条数据行当表头吞掉; 删分支后靠 "(示例)" 后缀跳示例行
        assertThat(rs).hasSize(1);
        assertThat(rs.get(0).getStatus()).isEqualTo(ImportRowStatus.SUCCESS);

        HostAccount acc = accountMapper.selectByIpAndUsername(TEST_IP, "u_parse");
        assertThat(labelNamesOf(acc.getId())).containsExactly("core", "prod", "生产");
    }

    // ============== 工具 ==============

    /** 取某账号的全部标签名 (排序后返回, 保证断言确定性) */
    private List<String> labelNamesOf(String accountId) {
        List<String> labelIds = accountLabelRelationMapper.selectLabelIdsByAccountId(accountId);
        if (labelIds.isEmpty()) return List.of();
        return accountLabelMapper.selectBatchIds(labelIds).stream()
                .map(io.github.alablan.stoneplus.host.entity.AccountLabel::getLabelName)
                .sorted()
                .toList();
    }

    /** 直接创建 PENDING task (绕开 submit, 因为 submit 走异步 processStage1) */
    private AccountImportTask createPendingTask(String fileName, int totalRows) {
        AccountImportTask t = new AccountImportTask();
        t.setId(String.valueOf(IdWorker.getId()));
        t.setStatus(ImportTaskStatus.PENDING);
        t.setTotalRows(totalRows);
        t.setFileName(fileName);
        t.setOperator("tester");
        importTaskMapper.insert(t);
        return t;
    }
}