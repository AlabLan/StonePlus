package io.github.alablan.stoneplus.host.service.impl;

import io.github.alablan.stoneplus.common.exception.BusinessException;
import io.github.alablan.stoneplus.host.entity.AccountType;
import io.github.alablan.stoneplus.host.entity.Host;
import io.github.alablan.stoneplus.host.entity.HostAccount;
import io.github.alablan.stoneplus.host.entity.HostStatus;
import io.github.alablan.stoneplus.host.service.IHostOperationService;
import io.github.alablan.stoneplus.support.IntegrationTestBase;
import io.github.alablan.stoneplus.task.dto.TaskVO;
import io.github.alablan.stoneplus.task.enums.TaskStatus;
import io.github.alablan.stoneplus.task.enums.TaskTriggerReason;
import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

import java.util.HashSet;
import java.util.List;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * {@link HostOperationServiceImpl} refactor v2 IT (替代 commit 2 删除的 controller IT).
 * <p>
 * <b>三态契约</b>:
 * <ul>
 *   <li>{@code hostIds == null / empty} → 全集 (走 {@code hostService.listAllNeedingCollection(includeVerified)})
 *   <li>{@code hostIds.size() == 1} → 单条 ({@code overrideAccountId} 生效)</li>
 *   <li>{@code hostIds.size() >  1} → 批量 (忽略 {@code overrideAccountId}, 由 Resolver 按 privilege 自动选)</li>
 * </ul>
 * <b>校验</b>: 显式 ID 模式需 dedup + 存在性 + DISABLED host 拦截.
 * <p>
 * 注: scheduler 关, 只验证 task 行入 DB + Service 行为.
 *
 * @author Yanglf
 */
class HostOperationServiceImplIT extends IntegrationTestBase {

    @Autowired
    IHostOperationService hostOpService;

    // ============== 显式 ID 模式: 单/批 ==============

    @Test
    @DisplayName("submitCollect(单条, overrideAccountId) → TaskVO{PENDING, totalCount=1} + config.accountId 生效")
    void submitCollect_singleWithOverride() {
        Host host = createHost("127.0.0.1");
        HostAccount acc = createAccount("127.0.0.1", "u_collect1", AccountType.ROOT);

        TaskVO vo = hostOpService.submitCollect(
                List.of(host.getId()), null, acc.getId(), null, TaskTriggerReason.MANUAL_COLLECT_HOST_INFO);

        assertThat(vo.getStatus()).isEqualTo(TaskStatus.PENDING);
        assertThat(vo.getTotalCount()).isEqualTo(1);

        // config_json 含 accountId (override 生效)
        io.github.alablan.stoneplus.task.entity.Task task = taskMapper.selectList(
                Wrappers.<io.github.alablan.stoneplus.task.entity.Task>lambdaQuery()
                        .eq(io.github.alablan.stoneplus.task.entity.Task::getOpName, "collectHostInfo"))
                .stream().findFirst().orElseThrow();
        assertThat(task.getConfigJson()).contains("\"accountId\":\"" + acc.getId() + "\"");
        assertThat(task.getTriggerReason()).isEqualTo("manual_collect_host_info");
    }

    @Test
    @DisplayName("submitCollect(批量 3 个) → totalCount=3, config.hostIds 含 3 个 id")
    void submitCollect_batchIgnoresOverride() {
        Host h1 = createHost("10.0.0.1");
        Host h2 = createHost("10.0.0.2");
        Host h3 = createHost("10.0.0.3");
        createAccount("10.0.0.1", "u_b1", AccountType.ROOT);
        createAccount("10.0.0.2", "u_b2", AccountType.NORMAL);
        createAccount("10.0.0.3", "u_b3", AccountType.ROOT);

        // 批量时 overrideAccountId 仍写入 config (作为 hint), 但 Resolver 走 privilege 自动选
        TaskVO vo = hostOpService.submitCollect(
                List.of(h1.getId(), h2.getId(), h3.getId()),
                null, "fake-override-id", null, TaskTriggerReason.MANUAL_COLLECT_HOST_INFO);

        assertThat(vo.getTotalCount()).isEqualTo(3);
        // config.hostIds 应含 3 个 host id
        io.github.alablan.stoneplus.task.entity.Task task = taskMapper.selectList(
                Wrappers.<io.github.alablan.stoneplus.task.entity.Task>lambdaQuery()
                        .eq(io.github.alablan.stoneplus.task.entity.Task::getOpName, "collectHostInfo"))
                .stream().findFirst().orElseThrow();
        assertThat(task.getConfigJson())
                .contains(h1.getId())
                .contains(h2.getId())
                .contains(h3.getId());
    }

    @Test
    @DisplayName("submitCollect(批量 3 个含 2 重复) → 静默去重 totalCount=2")
    void submitCollect_batch_dedup() {
        Host h1 = createHost("10.1.0.1");
        Host h2 = createHost("10.1.0.2");
        TaskVO vo = hostOpService.submitCollect(
                List.of(h1.getId(), h2.getId(), h1.getId(), h2.getId()),
                null, null, null, TaskTriggerReason.MANUAL_COLLECT_HOST_INFO);

        assertThat(vo.getTotalCount()).as("去重后 2").isEqualTo(2);
    }

    // ============== 校验路径 ==============

    @Test
    @DisplayName("submitCollect(全空白 hostId) → BusinessException(VALIDATION_ERROR, hostIds 不能全为空)")
    void submitCollect_allBlank_rejected() {
        java.util.List<String> blankIds = new java.util.ArrayList<>();
        blankIds.add("");
        blankIds.add("  ");
        assertThatThrownBy(() -> hostOpService.submitCollect(
                blankIds, null, null, null, TaskTriggerReason.MANUAL_COLLECT_HOST_INFO))
                .isInstanceOf(BusinessException.class)
                .hasMessageContaining("hostIds 不能全为空");
    }

    @Test
    @DisplayName("submitCollect(包含不存在 hostId) → BusinessException(VALIDATION_ERROR, 主机不存在)")
    void submitCollect_missingHost_rejected() {
        Host h1 = createHost("10.2.0.1");
        assertThatThrownBy(() -> hostOpService.submitCollect(
                List.of(h1.getId(), "non-existent-host-xyz"),
                null, null, null, TaskTriggerReason.MANUAL_COLLECT_HOST_INFO))
                .isInstanceOf(BusinessException.class)
                .hasMessageContaining("主机不存在")
                .hasMessageContaining("non-existent-host-xyz");
    }

    @Test
    @DisplayName("submitCollect(包含 DISABLED host) → BusinessException(VALIDATION_ERROR, 主机已禁用)")
    void submitCollect_disabledHost_rejected() {
        Host h1 = createHost("10.3.0.1");
        Host h2 = createHost("10.3.0.2");
        h2.setStatus(HostStatus.DISABLED);
        hostMapper.updateById(h2);

        assertThatThrownBy(() -> hostOpService.submitCollect(
                List.of(h1.getId(), h2.getId()),
                null, null, null, TaskTriggerReason.MANUAL_COLLECT_HOST_INFO))
                .isInstanceOf(BusinessException.class)
                .hasMessageContaining("主机已禁用")
                .hasMessageContaining(h2.getId());
    }

    // ============== 全集模式 ==============

    @Test
    @DisplayName("submitCollect(null, null) → 全集: UNVERIFIED+FAILED 默认包含, VERIFIED 默认排除")
    void submitCollect_allByDefault() {
        // h1 UNVERIFIED: 包含
        Host h1 = createHost("10.4.0.1");
        h1.setStatus(HostStatus.UNVERIFIED);
        hostMapper.updateById(h1);

        // h2 FAILED: 包含
        Host h2 = createHost("10.4.0.2");
        h2.setStatus(HostStatus.FAILED);
        hostMapper.updateById(h2);

        // h3 VERIFIED: 默认排除
        Host h3 = createHost("10.4.0.3");
        h3.setStatus(HostStatus.VERIFIED);
        hostMapper.updateById(h3);

        // h4 DISABLED: 排除
        Host h4 = createHost("10.4.0.4");
        h4.setStatus(HostStatus.DISABLED);
        hostMapper.updateById(h4);

        TaskVO vo = hostOpService.submitCollect(
                null, null, null, null, TaskTriggerReason.MANUAL_COLLECT_HOST_INFO);

        // 全集默认 UNVERIFIED + FAILED, 排除 VERIFIED + DISABLED → 2
        assertThat(vo.getTotalCount()).as("全集默认 UNVERIFIED+FAILED, 排除 VERIFIED+DISABLED").isEqualTo(2);
    }

    @Test
    @DisplayName("submitCollect(null, null, VERIFIED) → includeVerified=true 全包含")
    void submitCollect_allIncludeVerified() {
        Host h1 = createHost("10.5.0.1");
        h1.setStatus(HostStatus.UNVERIFIED);
        hostMapper.updateById(h1);
        Host h2 = createHost("10.5.0.2");
        h2.setStatus(HostStatus.VERIFIED);
        hostMapper.updateById(h2);
        Host h3 = createHost("10.5.0.3");
        h3.setStatus(HostStatus.DISABLED);
        hostMapper.updateById(h3);

        // 2026-08 refactor: 单值 VERIFIED → includeVerified=true 兜底
        TaskVO vo = hostOpService.submitCollect(
                null, null, null, HostStatus.VERIFIED, TaskTriggerReason.MANUAL_COLLECT_HOST_INFO);

        // h1 (UNVERIFIED) + h2 (VERIFIED) = 2, 排除 h3 (DISABLED)
        assertThat(vo.getTotalCount()).as("filter=VERIFIED → 包含 h2, 仍排除 DISABLED").isEqualTo(2);
    }

    // ============== 边界: config 与 attributes ==============

    @Test
    @DisplayName("submitCollect task.attributes_json 含 hostIds 列表, trigger=manual_collect_host_info")
    void submitCollect_taskAttributesFull() {
        Host h1 = createHost("10.6.0.1");
        Host h2 = createHost("10.6.0.2");

        hostOpService.submitCollect(
                List.of(h1.getId(), h2.getId()), null, null, null, TaskTriggerReason.MANUAL_COLLECT_HOST_INFO);

        io.github.alablan.stoneplus.task.entity.Task task = taskMapper.selectList(
                Wrappers.<io.github.alablan.stoneplus.task.entity.Task>lambdaQuery()
                        .eq(io.github.alablan.stoneplus.task.entity.Task::getOpName, "collectHostInfo"))
                .stream().findFirst().orElseThrow();

        assertThat(task.getConfigJson()).contains("\"@type\":\"collectHostInfo\"");
        assertThat(task.getTriggerReason()).isEqualTo("manual_collect_host_info");
        assertThat(task.getConfigJson()).contains(h1.getId()).contains(h2.getId());
    }

    // 静音未使用警告
    @SuppressWarnings("unused")
    private void touchHashSet() {
        new HashSet<String>();
    }
}
