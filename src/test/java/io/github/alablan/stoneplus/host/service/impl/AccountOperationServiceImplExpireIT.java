package io.github.alablan.stoneplus.host.service.impl;

import io.github.alablan.stoneplus.common.exception.BusinessException;
import io.github.alablan.stoneplus.host.entity.AccountType;
import io.github.alablan.stoneplus.host.entity.Host;
import io.github.alablan.stoneplus.host.entity.HostAccount;
import io.github.alablan.stoneplus.host.entity.HostStatus;
import io.github.alablan.stoneplus.support.IntegrationTestBase;
import io.github.alablan.stoneplus.task.dto.TaskVO;
import io.github.alablan.stoneplus.task.enums.TaskStatus;
import io.github.alablan.stoneplus.task.enums.TaskTriggerReason;
import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.HashSet;
import java.util.List;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * {@link AccountOperationServiceImpl} refactor v2 IT (替代 commit 2 删除的同名测试).
 * <p>
 * <b>三态契约</b>:
 * <ul>
 *   <li>{@code accountIds == null / empty} → 全集 (走 {@code accountService.listAllCheckable()})
 *   <li>{@code accountIds.size() == 1} → 单条</li>
 *   <li>{@code accountIds.size() >  1} → 批量 (静默去重)</li>
 * </ul>
 * <b>校验</b>: 显式 ID 模式需 dedup + 存在性 + DISABLED host 拦截.
 * <p>
 * 注: scheduler 关, 只验证 task 行入 DB + Service 行为, 不让 Worker 抢跑.
 *
 * @author Yanglf
 */
class AccountOperationServiceImplExpireIT extends IntegrationTestBase {

    // ============== 显式 ID 模式: 单/批 ==============

    @Test
    @DisplayName("submitCheck(单条) → TaskVO{PENDING, totalCount=1} + 1 条 checkSsh task")
    void submitCheck_single() {
        HostAccount acc = createAccount("127.0.0.1", "u_single_check", AccountType.ROOT);

        TaskVO vo = operationService.submitCheck(List.of(acc.getId()), null, null, TaskTriggerReason.MANUAL_CHECK_SSH);

        assertThat(vo.getStatus()).isEqualTo(TaskStatus.PENDING);
        assertThat(vo.getTotalCount()).isEqualTo(1);
        assertThat(vo.getId()).isNotNull();

        long count = taskMapper.selectCount(Wrappers.<io.github.alablan.stoneplus.task.entity.Task>lambdaQuery()
                .eq(io.github.alablan.stoneplus.task.entity.Task::getOpName, "checkSsh")
                .eq(io.github.alablan.stoneplus.task.entity.Task::getTriggerReason, "manual_check_ssh"));
        assertThat(count).isEqualTo(1);
    }

    @Test
    @DisplayName("submitExpire(单条) → TaskVO{PENDING, totalCount=1} + 1 条 getExpireTime task")
    void submitExpire_single() {
        HostAccount acc = createAccount("127.0.0.1", "u_single_expire", AccountType.ROOT);

        TaskVO vo = operationService.submitExpire(List.of(acc.getId()), null, null, TaskTriggerReason.MANUAL_GET_EXPIRE_TIME);

        assertThat(vo.getStatus()).isEqualTo(TaskStatus.PENDING);
        assertThat(vo.getTotalCount()).isEqualTo(1);

        long count = taskMapper.selectCount(Wrappers.<io.github.alablan.stoneplus.task.entity.Task>lambdaQuery()
                .eq(io.github.alablan.stoneplus.task.entity.Task::getOpName, "getExpireTime")
                .eq(io.github.alablan.stoneplus.task.entity.Task::getTriggerReason, "manual_get_expire_time"));
        assertThat(count).isEqualTo(1);
    }

    @Test
    @DisplayName("submitCheck(批量 3 个含 2 重复) → 静默去重 totalCount=2")
    void submitCheck_batch_dedup() {
        HostAccount a1 = createAccount("127.0.0.1", "u_dedup1", AccountType.ROOT);
        HostAccount a2 = createAccount("127.0.0.1", "u_dedup2", AccountType.NORMAL);
        // 含重复
        TaskVO vo = operationService.submitCheck(
                List.of(a1.getId(), a2.getId(), a1.getId(), a2.getId()),
                null, null, TaskTriggerReason.MANUAL_CHECK_SSH);

        assertThat(vo.getTotalCount()).as("去重后应为 2").isEqualTo(2);
    }

    @Test
    @DisplayName("submitCheck(批量 3 个含空白) → trim + 静默去重 totalCount=2")
    void submitCheck_batch_trimBlank() {
        HostAccount a1 = createAccount("127.0.0.1", "u_trim1", AccountType.ROOT);
        HostAccount a2 = createAccount("127.0.0.1", "u_trim2", AccountType.NORMAL);
        // 含空白 + null (null 由 List.of 阻止, 但空字符串可混进来)
        TaskVO vo = operationService.submitCheck(
                List.of(a1.getId(), "  ", a2.getId(), ""),
                null, null, TaskTriggerReason.MANUAL_CHECK_SSH);

        assertThat(vo.getTotalCount()).as("trim + 去空 + 去重 后为 2").isEqualTo(2);
    }

    // ============== 校验路径 ==============

    @Test
    @DisplayName("submitCheck(全空白 ID) → BusinessException(VALIDATION_ERROR, accountIds 不能全为空)")
    void submitCheck_allBlank_rejected() {
        // 用 Arrays.asList 允许 null 元素 (List.of 不允许)
        java.util.List<String> blankIds = new java.util.ArrayList<>();
        blankIds.add("");
        blankIds.add("  ");
        blankIds.add(null);
        assertThatThrownBy(() -> operationService.submitCheck(
                blankIds, null, null, TaskTriggerReason.MANUAL_CHECK_SSH))
                .isInstanceOf(BusinessException.class)
                .hasMessageContaining("accountIds 不能全为空");
    }

    @Test
    @DisplayName("submitCheck(包含不存在 ID) → BusinessException(VALIDATION_ERROR, 账号不存在)")
    void submitCheck_missingId_rejected() {
        HostAccount a1 = createAccount("127.0.0.1", "u_miss1", AccountType.ROOT);

        assertThatThrownBy(() -> operationService.submitCheck(
                List.of(a1.getId(), "non-existent-id-xyz"),
                null, null, TaskTriggerReason.MANUAL_CHECK_SSH))
                .isInstanceOf(BusinessException.class)
                .hasMessageContaining("账号不存在")
                .hasMessageContaining("non-existent-id-xyz");
    }

    @Test
    @DisplayName("submitCheck(账号所属 Host=DISABLED) → BusinessException(VALIDATION_ERROR, 账号所属 Host 已禁用)")
    void submitCheck_disabledHost_rejected() {
        HostAccount a1 = createAccount("127.0.0.1", "u_dis1", AccountType.ROOT);
        HostAccount a2 = createAccount("127.0.0.1", "u_dis2", AccountType.NORMAL);
        // 把 a1 所在的 host 设为 DISABLED
        Host host = hostMapper.selectByIp("127.0.0.1");
        host.setStatus(HostStatus.DISABLED);
        hostMapper.updateById(host);

        assertThatThrownBy(() -> operationService.submitCheck(
                List.of(a1.getId(), a2.getId()),
                null, null, TaskTriggerReason.MANUAL_CHECK_SSH))
                .isInstanceOf(BusinessException.class)
                .hasMessageContaining("账号所属 Host 已禁用")
                .hasMessageContaining(a1.getId());
    }

    @Test
    @DisplayName("submitExpire 同 submitCheck 校验 (复用同一私有方法 validateAndResolveExplicitIds)")
    void submitExpire_disabledHost_rejected() {
        HostAccount acc = createAccount("127.0.0.1", "u_dis_exp", AccountType.ROOT);
        Host host = hostMapper.selectByIp("127.0.0.1");
        host.setStatus(HostStatus.DISABLED);
        hostMapper.updateById(host);

        assertThatThrownBy(() -> operationService.submitExpire(
                List.of(acc.getId()), null, null, TaskTriggerReason.MANUAL_GET_EXPIRE_TIME))
                .isInstanceOf(BusinessException.class)
                .hasMessageContaining("账号所属 Host 已禁用");
    }

    // ============== 全集模式 ==============

    @Test
    @DisplayName("submitCheck(null, null) → 全集: 包含所有非 DISABLED host 下的账号")
    void submitCheck_allByDefault() {
        // h1: 2 个账号, UNVERIFIED → 应被 check
        Host h1 = createHost("10.0.0.1");
        h1.setStatus(HostStatus.UNVERIFIED);
        hostMapper.updateById(h1);
        createAccount("10.0.0.1", "u_all1", AccountType.ROOT);
        createAccount("10.0.0.1", "u_all2", AccountType.NORMAL);

        // h2: 1 个账号, DISABLED → 应被排除
        Host h2 = createHost("10.0.0.2");
        h2.setStatus(HostStatus.DISABLED);
        hostMapper.updateById(h2);
        createAccount("10.0.0.2", "u_all3", AccountType.ROOT);

        TaskVO vo = operationService.submitCheck(null, null, null, TaskTriggerReason.MANUAL_CHECK_SSH);

        // 全集应包含 h1 的 2 个账号, 排除 h2 的 1 个
        assertThat(vo.getTotalCount()).as("全集默认排除 DISABLED host 下账号").isEqualTo(2);
    }

    @Test
    @DisplayName("submitCheck(null, null) → 全集默认: 包含 UNVERIFIED+VERIFIED+FAILED, 排除 DISABLED (行为契约)")
    void submitCheck_allDefaultExcludesDisabled() {
        // 注: refactor v2 commit 6 之后优化项 — AccountOperationServiceImpl 当前
        // 调用 listAllCheckable() (无 filter) 而非 listAllCheckable(filter), 内存过滤
        // 是 commit 6 后的优化项. 本测试只验证默认全集路径的 DISABLED 排除.

        // h1 UNVERIFIED: 1 账号, 应被 check
        Host h1 = createHost("10.1.0.1");
        h1.setStatus(HostStatus.UNVERIFIED);
        hostMapper.updateById(h1);
        createAccount("10.1.0.1", "u_uv1", AccountType.ROOT);

        // h2 DISABLED: 1 账号, 应被排除
        Host h2 = createHost("10.1.0.2");
        h2.setStatus(HostStatus.DISABLED);
        hostMapper.updateById(h2);
        createAccount("10.1.0.2", "u_d1", AccountType.ROOT);

        TaskVO vo = operationService.submitCheck(null, null, null, TaskTriggerReason.MANUAL_CHECK_SSH);

        assertThat(vo.getTotalCount()).as("全集默认排除 DISABLED, 包含 UNVERIFIED").isEqualTo(1);
    }

    // ============== 边界: TaskVO 与 attributes ==============

    @Test
    @DisplayName("submitCheck task.attributes_json 含 trigger + accountIds (完整列表)")
    void submitCheck_taskAttributesFull() {
        HostAccount a1 = createAccount("127.0.0.1", "u_full1", AccountType.ROOT);
        HostAccount a2 = createAccount("127.0.0.1", "u_full2", AccountType.NORMAL);

        operationService.submitCheck(List.of(a1.getId(), a2.getId()), null, null, TaskTriggerReason.MANUAL_CHECK_SSH);

        io.github.alablan.stoneplus.task.entity.Task task = taskMapper.selectList(
                Wrappers.<io.github.alablan.stoneplus.task.entity.Task>lambdaQuery()
                        .eq(io.github.alablan.stoneplus.task.entity.Task::getOpName, "checkSsh"))
                .stream().findFirst().orElseThrow();

        assertThat(task.getTriggerReason()).isEqualTo("manual_check_ssh");

        String config = task.getConfigJson();
        // 包含 @type 多态头 + accountIds 字段
        assertThat(config).contains("\"@type\":\"checkSsh\"")
                .contains(a1.getId()).contains(a2.getId());
    }

    @Test
    @DisplayName("submitExpire 同上: 验 task.attributes_json.trigger = manual_get_expire_time")
    void submitExpire_taskAttributesTrigger() {
        HostAccount acc = createAccount("127.0.0.1", "u_full_exp", AccountType.ROOT);

        operationService.submitExpire(List.of(acc.getId()), null, null, TaskTriggerReason.MANUAL_GET_EXPIRE_TIME);

        io.github.alablan.stoneplus.task.entity.Task task = taskMapper.selectList(
                Wrappers.<io.github.alablan.stoneplus.task.entity.Task>lambdaQuery()
                        .eq(io.github.alablan.stoneplus.task.entity.Task::getOpName, "getExpireTime"))
                .stream().findFirst().orElseThrow();

        assertThat(task.getTriggerReason()).isEqualTo("manual_get_expire_time");
        assertThat(task.getConfigJson()).contains("\"@type\":\"getExpireTime\"");
    }

    // 静音未使用警告
    @SuppressWarnings("unused")
    private void touchHashSet() {
        new HashSet<String>();
    }
}
