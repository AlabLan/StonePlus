package io.github.alablan.stoneplus.it.process.ssh;

import io.github.alablan.stoneplus.common.exception.BusinessException;
import io.github.alablan.stoneplus.common.response.ResultCode;
import io.github.alablan.stoneplus.host.entity.AccountType;
import io.github.alablan.stoneplus.host.entity.Host;
import io.github.alablan.stoneplus.host.entity.HostAccount;
import io.github.alablan.stoneplus.process.command.ProcessMatchCommandBuilder;
import io.github.alablan.stoneplus.process.dto.PortBinding;
import io.github.alablan.stoneplus.process.dto.ProcessCandidateVO;
import io.github.alablan.stoneplus.process.entity.LastChangeCode;
import io.github.alablan.stoneplus.process.entity.ProcessBusinessState;
import io.github.alablan.stoneplus.process.entity.ProcessEntryMode;
import io.github.alablan.stoneplus.process.entity.ProcessManaged;
import io.github.alablan.stoneplus.process.mapper.ProcessManagedMapper;
import io.github.alablan.stoneplus.process.service.internal.ProcessCandidate;
import io.github.alablan.stoneplus.process.service.internal.ProcessPatternSpec;
import io.github.alablan.stoneplus.process.service.ConfirmBindResult;
import io.github.alablan.stoneplus.process.service.internal.ProcStartTime;
import io.github.alablan.stoneplus.support.CannedCommands;
import io.github.alablan.stoneplus.support.EmbeddedSshdExtension;
import io.github.alablan.stoneplus.support.IntegrationTestBase;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.beans.factory.annotation.Autowired;

import java.time.Instant;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * 进程纳管 SSH 同步操作 IT (in-JVM sshd).
 * <p>
 * 验证:
 * <ul>
 *     <li>test-patterns — 候选=1 / 候选=0 / 候选=N 三种 SSH 输出场景</li>
 *     <li>confirm-bind — READY + 1 候选 → ACTIVE + 进程身份字段填充</li>
 *     <li>confirm-bind — READY + 0/N 候选 → 拒绝 (BIND 候选 ≠ 1)</li>
 *     <li>confirm-bind — 非 READY 状态 → 拒绝</li>
 *     <li>confirm-bind — 重复绑 PID → BIND_REBIND</li>
 *     <li>test-patterns — 父子进程 ppid 解析正确 (UI 提示前置)</li>
 * </ul>
 *
 * <h2>sshd stub 模式</h2>
 * 全部用 {@link CannedCommands} 精确匹配 {@link ProcessMatchCommandBuilder} 输出的命令,
 * 模拟"ps 输出 0/1/N 行 + DONE_MARKER". 走 in-JVM sshd, 不依赖真实 Linux.
 *
 * @author Yanglf
 */
@ExtendWith(EmbeddedSshdExtension.class)
class ProcessManagedSshIT extends IntegrationTestBase {

    @Autowired
    private ProcessManagedMapper processManagedMapper;

    private static final String ONE_CANDIDATE_PS =
            "12345\t0\troot\t/opt/myapp\t10:23\t01:23\tjava -jar myapp.jar\n";
    private static final String TWO_CANDIDATES_PS =
            "12345\t0\troot\t/opt/myapp\t10:23\t01:23\tjava -jar myapp.jar\n" +
            "12400\t12345\troot\t/opt/myapp\t10:23\t01:23\tjava -Xmx2g -jar myapp.jar\n";
    /** 强绑换绑用例: 候选唯一但 PID 与绑定记录不同 (99999 ≠ 12345) */
    private static final String OTHER_CANDIDATE_PS =
            "99999\t0\troot\t/opt/myapp\t10:23\t01:23\tjava -jar myapp.jar\n";

    private static final List<String> TWO_PATTERNS = List.of("java", "-jar");
    private static final ProcessPatternSpec SPEC = ProcessPatternSpec.of(TWO_PATTERNS, null, null);

    // ============== test-patterns ==============

    @Test
    void testPatterns_oneCandidate_returnsList() {
        Host host = createHostWithSshPort("127.0.0.1", EmbeddedSshdExtension.port());
        HostAccount account = createAccount("127.0.0.1", "testuser", AccountType.ROOT);
        ProcessManaged entity = createDraft(host, account);

        stubCommand(TWO_PATTERNS, ONE_CANDIDATE_PS);

        List<ProcessCandidateVO> result = processManagedService.testPatterns(
                entity.getId(), SPEC);

        assertThat(result).hasSize(1);
        ProcessCandidateVO c = result.get(0);
        assertThat(c.pid()).isEqualTo(12345);
        assertThat(c.ppid()).isEqualTo(0);
        assertThat(c.user()).isEqualTo("root");
        assertThat(c.cwd()).isEqualTo("/opt/myapp");
        assertThat(c.startTime()).isEqualTo("10:23");
        assertThat(c.etime()).isEqualTo("01:23");
        assertThat(c.cmdline()).isEqualTo("java -jar myapp.jar");
    }

    @Test
    void testPatterns_oneCandidate_withListeningPorts_filled() {
        Host host = createHostWithSshPort("127.0.0.1", EmbeddedSshdExtension.port());
        HostAccount account = createAccount("127.0.0.1", "testuser", AccountType.ROOT);
        ProcessManaged entity = createDraft(host, account);

        // 完整 stub: ps 匹配 + enrichCwd 批量读 + ss 监听端口 (2026-09-01)
        String ssOut = "State    Recv-Q Send-Q  Local Address:Port  Peer Address:Port  Process\n"
                + "LISTEN   0      128     0.0.0.0:8080          0.0.0.0:*          users:((\"java\",pid=12345,fd=3))\n"
                + "LISTEN   0      128     127.0.0.1:9090        0.0.0.0:*          users:((\"java\",pid=12345,fd=4))\n";
        EmbeddedSshdExtension.commands(CannedCommands.builder()
                .onOk(ProcessMatchCommandBuilder.buildMatchCommand(TWO_PATTERNS),
                        ONE_CANDIDATE_PS + ProcessMatchCommandBuilder.DONE_MARKER + "\n")
                .onOk(ProcessMatchCommandBuilder.buildReadCwdCommand(List.of(12345)),
                        "12345\t/opt/myapp")
                .onOk(ProcessMatchCommandBuilder.buildReadListeningPortsCommand(), ssOut)
                .build());

        List<ProcessCandidateVO> result = processManagedService.testPatterns(
                entity.getId(), SPEC);

        assertThat(result).hasSize(1);
        // 监听端口随候选返回 (仅展示; 升序去重, 2026-09-01 改 PortBinding 后按 ip+port 排序)
        // 0.0.0.0:8080 + 127.0.0.1:9090 → ASCII ip 升序: "0.0.0.0" < "127.0.0.1"
        assertThat(result.get(0).listeningPorts()).containsExactly(
                new PortBinding("0.0.0.0", 8080),
                new PortBinding("127.0.0.1", 9090));
    }

    @Test
    void testPatterns_noCandidate_returnsEmptyList() {
        Host host = createHostWithSshPort("127.0.0.1", EmbeddedSshdExtension.port());
        HostAccount account = createAccount("127.0.0.1", "testuser", AccountType.ROOT);
        ProcessManaged entity = createDraft(host, account);

        stubCommand(TWO_PATTERNS, "");  // 候选=0, 只有 DONE_MARKER (sshd 输出)

        List<ProcessCandidateVO> result = processManagedService.testPatterns(
                entity.getId(), SPEC);

        assertThat(result).isEmpty();
    }

    @Test
    void testPatterns_multipleCandidates_returnsAll() {
        Host host = createHostWithSshPort("127.0.0.1", EmbeddedSshdExtension.port());
        HostAccount account = createAccount("127.0.0.1", "testuser", AccountType.ROOT);
        ProcessManaged entity = createDraft(host, account);

        stubCommand(TWO_PATTERNS, TWO_CANDIDATES_PS);

        List<ProcessCandidateVO> result = processManagedService.testPatterns(
                entity.getId(), SPEC);

        assertThat(result).hasSize(2);
        // 父子关系可识别 (UI 提示前置 — SPEC §3.6)
        assertThat(result.get(0).pid()).isEqualTo(12345);
        assertThat(result.get(0).ppid()).isEqualTo(0);
        assertThat(result.get(1).pid()).isEqualTo(12400);
        assertThat(result.get(1).ppid()).isEqualTo(12345);  // 12400 是 12345 的子进程
    }

    @Test
    void testPatterns_cmdWithSpaces_parsedCorrectly() {
        Host host = createHostWithSshPort("127.0.0.1", EmbeddedSshdExtension.port());
        HostAccount account = createAccount("127.0.0.1", "testuser", AccountType.ROOT);
        ProcessManaged entity = createDraft(host, account);

        // CMD 列含空格 — 唯一自由文本列, 从 ETIME 之后取全部 token 拼接保留空格
        // (真实 GNU ps 空格填充分隔, 不是 tab; CWD 含空格时列会错位, v1 降级取第一段)
        String ps = "7777\t1\troot\t/opt/myapp\t11:00\t02:00\tbash /opt/my app/start.sh\n";
        stubCommand(TWO_PATTERNS, ps);

        List<ProcessCandidateVO> result = processManagedService.testPatterns(
                entity.getId(), SPEC);

        assertThat(result).hasSize(1);
        ProcessCandidateVO c = result.get(0);
        assertThat(c.pid()).isEqualTo(7777);
        assertThat(c.cwd()).isEqualTo("/opt/myapp");
        assertThat(c.cmdline()).isEqualTo("bash /opt/my app/start.sh");  // 空格保留
    }

    // ============== update-match-patterns (独立特征保存接口) ==============

    @Test
    void updateMatchPatterns_uniqueCandidate_savesAndKeepsExecStart() {
        Host host = createHostWithSshPort("127.0.0.1", EmbeddedSshdExtension.port());
        HostAccount account = createAccount("127.0.0.1", "testuser", AccountType.ROOT);
        ProcessManaged entity = createDraft(host, account);
        // 模拟已有启动命令 (PENDING 服务) — 保存特征绝不能清掉它 (回归: 30076 bug)
        entity.setExecStart("java -jar myapp.jar");
        processManagedMapper.updateById(entity);

        stubCommand(TWO_PATTERNS, ONE_CANDIDATE_PS);

        ProcessManaged updated = processManagedService.updateMatchPatterns(
                entity.getId(), SPEC);

        // 只动 match_patterns: execStart / 业务态 / PID 全部不动
        assertThat(updated.getMatchPatternsJson())
                .isEqualTo(io.github.alablan.stoneplus.common.util.JsonUtils.toJson(TWO_PATTERNS));
        assertThat(updated.getExecStart()).isEqualTo("java -jar myapp.jar");
        assertThat(updated.getBusinessState()).isEqualTo(ProcessBusinessState.DRAFT);
        assertThat(updated.getMainPid()).isNull();
        // 审计: last_match_count 记录本次再匹结果
        assertThat(updated.getLastMatchCount()).isEqualTo(1);
    }

    @Test
    void updateMatchPatterns_multiCandidate_savesAndRecordsCount() {
        // v2 (2026-09-22): 保存放开 =1 硬门槛 — 多候选也落库, 只把真实候选数回填 last_match_count;
        // 唯一性守门在消费点 (confirm-bind / 探活 / 启动预匹配)
        Host host = createHostWithSshPort("127.0.0.1", EmbeddedSshdExtension.port());
        HostAccount account = createAccount("127.0.0.1", "testuser", AccountType.ROOT);
        ProcessManaged entity = createDraft(host, account);
        List<String> oldPatterns = List.of("old-pattern");
        entity.setMatchPatternsJson(io.github.alablan.stoneplus.common.util.JsonUtils.toJson(oldPatterns));
        processManagedMapper.updateById(entity);

        stubCommand(TWO_PATTERNS, TWO_CANDIDATES_PS);  // 候选=2

        ProcessManaged updated = processManagedService.updateMatchPatterns(
                entity.getId(), SPEC);

        assertThat(updated.getMatchPatternsJson())
                .isEqualTo(io.github.alablan.stoneplus.common.util.JsonUtils.toJson(TWO_PATTERNS));
        assertThat(updated.getLastMatchCount()).isEqualTo(2);
    }

    @Test
    void updateMatchPatterns_excludeOverlapsInclude_rejected() {
        Host host = createHostWithSshPort("127.0.0.1", EmbeddedSshdExtension.port());
        HostAccount account = createAccount("127.0.0.1", "testuser", AccountType.ROOT);
        ProcessManaged entity = createDraft(host, account);
        List<String> oldPatterns = List.of("old-pattern");
        entity.setMatchPatternsJson(io.github.alablan.stoneplus.common.util.JsonUtils.toJson(oldPatterns));
        processManagedMapper.updateById(entity);

        // 同串既"必须含"又"必须不含" → 恒 0 候选, 结构校验直接拒绝 (纯本地, 不发 SSH)
        ProcessPatternSpec bad = ProcessPatternSpec.of(
                TWO_PATTERNS, List.of("-jar", "XX1"), null);

        assertThatThrownBy(() -> processManagedService.updateMatchPatterns(
                entity.getId(), bad))
                .isInstanceOf(BusinessException.class)
                .extracting(e -> ((BusinessException) e).getResultCode())
                .isEqualTo(ResultCode.PROCESS_MANAGED_PATTERNS_INVALID);

        // DB 保持旧特征
        ProcessManaged after = processManagedService.getById(entity.getId());
        assertThat(after.getMatchPatternsJson())
                .isEqualTo(io.github.alablan.stoneplus.common.util.JsonUtils.toJson(oldPatterns));
    }

    @Test
    void updateMatchPatterns_cwdPatternNotAbsolute_rejected() {
        Host host = createHostWithSshPort("127.0.0.1", EmbeddedSshdExtension.port());
        HostAccount account = createAccount("127.0.0.1", "testuser", AccountType.ROOT);
        ProcessManaged entity = createDraft(host, account);

        ProcessPatternSpec bad = ProcessPatternSpec.of(TWO_PATTERNS, null, "opt/myapp");

        assertThatThrownBy(() -> processManagedService.updateMatchPatterns(
                entity.getId(), bad))
                .isInstanceOf(BusinessException.class)
                .extracting(e -> ((BusinessException) e).getResultCode())
                .isEqualTo(ResultCode.PROCESS_MANAGED_PATTERNS_INVALID);
    }

    @Test
    void updateMatchPatterns_withExcludeAndCwd_savesThreeColumnsAndFiltersByCwd() {
        // v2 三组特征全链路: 排除特征进 grep -v 链 (stub 按完整命令精确匹配);
        // 工作目录特征 → 条件式补读 /proc cwd 并按前缀语义过滤
        Host host = createHostWithSshPort("127.0.0.1", EmbeddedSshdExtension.port());
        HostAccount account = createAccount("127.0.0.1", "testuser", AccountType.ROOT);
        ProcessManaged entity = createDraft(host, account);

        List<String> excludes = List.of("XX1");
        ProcessPatternSpec spec = ProcessPatternSpec.of(TWO_PATTERNS, excludes, "/opt/myapp");
        // grep -v 后只剩 1 行 (XX1 进程已被远端排除); cwd=12345 → /opt/myapp 命中前缀
        EmbeddedSshdExtension.commands(CannedCommands.builder()
                .onOk(ProcessMatchCommandBuilder.buildMatchCommand(TWO_PATTERNS, excludes),
                        ONE_CANDIDATE_PS + ProcessMatchCommandBuilder.DONE_MARKER + "\n")
                .onOk(ProcessMatchCommandBuilder.buildReadCwdCommand(List.of(12345)),
                        "12345\t/opt/myapp")
                .build());

        ProcessManaged updated = processManagedService.updateMatchPatterns(entity.getId(), spec);

        assertThat(updated.getExcludePatternsJson())
                .isEqualTo(io.github.alablan.stoneplus.common.util.JsonUtils.toJson(excludes));
        assertThat(updated.getCwdPattern()).isEqualTo("/opt/myapp");
        assertThat(updated.getLastMatchCount()).isEqualTo(1);
    }

    @Test
    void updateMatchPatterns_cwdUnreadableOrMismatched_excluded() {
        // 口径: realCwd 读不到 (或不在配置目录下) → 不命中, 宁可失明不可误绑
        Host host = createHostWithSshPort("127.0.0.1", EmbeddedSshdExtension.port());
        HostAccount account = createAccount("127.0.0.1", "testuser", AccountType.ROOT);
        ProcessManaged entity = createDraft(host, account);

        ProcessPatternSpec spec = ProcessPatternSpec.of(TWO_PATTERNS, null, "/opt/myapp");
        // 候选 12345 的 cwd 在别处 (前缀不匹配) → 过滤后候选=0, 但保存仍成功 (不拦截)
        EmbeddedSshdExtension.commands(CannedCommands.builder()
                .onOk(ProcessMatchCommandBuilder.buildMatchCommand(TWO_PATTERNS, List.of()),
                        ONE_CANDIDATE_PS + ProcessMatchCommandBuilder.DONE_MARKER + "\n")
                .onOk(ProcessMatchCommandBuilder.buildReadCwdCommand(List.of(12345)),
                        "12345\t/elsewhere/other")
                .build());

        ProcessManaged updated = processManagedService.updateMatchPatterns(entity.getId(), spec);

        assertThat(updated.getLastMatchCount()).isZero();
        assertThat(updated.getCwdPattern()).isEqualTo("/opt/myapp");
    }

    @Test
    void updateMatchPatterns_cwdPrefixSemantic_subdirectoryMatches() {
        // 前缀目录语义: 进程 cwd 位于配置目录之下 (子目录) 也算命中; 平级目录不算
        assertThat(ProcessPatternSpec.matchesCwd("/opt/myapp/sub/dir", "/opt/myapp")).isTrue();
        assertThat(ProcessPatternSpec.matchesCwd("/opt/myapp", "/opt/myapp")).isTrue();
        assertThat(ProcessPatternSpec.matchesCwd("/opt/myapp-x", "/opt/myapp")).isFalse();
        assertThat(ProcessPatternSpec.matchesCwd("/opt/myapp-backup/run", "/opt/myapp")).isFalse();
        // realCwd 读不到 → 不命中 (定稿口径)
        assertThat(ProcessPatternSpec.matchesCwd(null, "/opt/myapp")).isFalse();
        // 尾部斜杠归一化
        assertThat(ProcessPatternSpec.matchesCwd("/opt/myapp/sub", "/opt/myapp/")).isTrue();
    }

    // ============== confirm-bind ==============

    @Test
    void confirmBind_readyWithOneCandidate_bindsPidAndActive() {
        Host host = createHostWithSshPort("127.0.0.1", EmbeddedSshdExtension.port());
        HostAccount account = createAccount("127.0.0.1", "testuser", AccountType.ROOT);
        ProcessManaged entity = createDraft(host, account);

        // 手动设 READY 模拟 start 已成功 (start 链路 v1 后续 PR 实现)
        markBusinessState(entity.getId(), ProcessBusinessState.READY);

        // 完整 stub: ps 匹配 + enrichCwd 批量读 + readProcMeta 三条 /proc 命令 + ss 监听端口
        // (模拟真机权威值; 2026-09-01 起 readProcMeta 会跑 ss -ltnp 采集监听端口)
        stubConfirmBind(TWO_PATTERNS, ONE_CANDIDATE_PS, 12345,
                "/opt/myapp", "java -jar myapp.jar", 1787846656L);

        ProcessManaged bound = processManagedService.confirmBind(entity.getId()).process();

        assertThat(bound.getBusinessState()).isEqualTo(ProcessBusinessState.ACTIVE);
        assertThat(bound.getMainPid()).isEqualTo(12345);
        // 身份字段来自 /proc 权威读取 (readProcMeta): user=ps 列, cwd=readlink, startTime=stat -c %Y
        assertThat(bound.getProcessUser()).isEqualTo("root");
        assertThat(bound.getProcessCwd()).isEqualTo("/opt/myapp");
        assertThat(bound.getProcessStartTime()).isEqualTo(Instant.ofEpochSecond(1787846656L));
        assertThat(bound.getPinnedCmdline()).isEqualTo("java -jar myapp.jar");
        // 监听端口随绑定采集落库 (JSON 数组; 仅展示不参与判定)
        // 2026-09-01 改 PortBinding: 旧 [8080] → [{"ip":"0.0.0.0","port":8080}]
        assertThat(bound.getListeningPortsJson()).isEqualTo("[{\"ip\":\"0.0.0.0\",\"port\":8080}]");
        assertThat(bound.getLastChangeCode()).isEqualTo(LastChangeCode.BIND_FIRST);
        // v3 message 由 buildConfirmBindMessage 统一生成 (READY 态走"已绑定进程"分支)
        assertThat(bound.getLastChangeMessage()).contains("已绑定进程 (PID=12345)").contains("进入运行状态");
        // 首次绑定不算重绑: 不记录重绑时刻/次数
        assertThat(bound.getLastRestartAt()).isNull();
        assertThat(bound.getLastRestartCount()).isEqualTo(0);
        // 强绑 = 非平台启动 → debug_running=null (2026-09-10, 三态语义; 不复燃历史 true)
        assertThat(bound.getDebugRunning()).isNull();
    }

    @Test
    void confirmBind_readyWithZeroCandidates_rejected() {
        Host host = createHostWithSshPort("127.0.0.1", EmbeddedSshdExtension.port());
        HostAccount account = createAccount("127.0.0.1", "testuser", AccountType.ROOT);
        ProcessManaged entity = createDraft(host, account);
        markBusinessState(entity.getId(), ProcessBusinessState.READY);

        stubCommand(TWO_PATTERNS, "");  // 候选=0

        assertThatThrownBy(() -> processManagedService.confirmBind(entity.getId()))
                .isInstanceOf(BusinessException.class)
                .extracting("code").isEqualTo(ResultCode.PROCESS_MANAGED_CONFIRM_BIND_REJECTED.getCode());
    }

    @Test
    void confirmBind_readyWithMultipleCandidates_rejected() {
        Host host = createHostWithSshPort("127.0.0.1", EmbeddedSshdExtension.port());
        HostAccount account = createAccount("127.0.0.1", "testuser", AccountType.ROOT);
        ProcessManaged entity = createDraft(host, account);
        markBusinessState(entity.getId(), ProcessBusinessState.READY);

        stubCommand(TWO_PATTERNS, TWO_CANDIDATES_PS);  // 候选=2

        assertThatThrownBy(() -> processManagedService.confirmBind(entity.getId()))
                .isInstanceOf(BusinessException.class)
                .extracting("code").isEqualTo(ResultCode.PROCESS_MANAGED_CONFIRM_BIND_REJECTED.getCode());
    }

    @Test
    void confirmBind_draftState_withSingleCandidate_bindsToActive() {
        Host host = createHostWithSshPort("127.0.0.1", EmbeddedSshdExtension.port());
        HostAccount account = createAccount("127.0.0.1", "testuser", AccountType.ROOT);
        ProcessManaged entity = createDraft(host, account);
        // 默认 DRAFT — 纳管已运行入口: 特征唯一可直接认领, 不必先进 READY
        stubCommand(TWO_PATTERNS, ONE_CANDIDATE_PS);

        ConfirmBindResult bound = processManagedService.confirmBind(entity.getId());

        assertThat(bound.noop()).isFalse();
        assertThat(bound.process().getBusinessState()).isEqualTo(ProcessBusinessState.ACTIVE);
        assertThat(bound.process().getMainPid()).isEqualTo(12345);
        assertThat(bound.process().getLastChangeCode()).isEqualTo(LastChangeCode.BIND_FIRST);
        assertThat(bound.message()).contains("已绑定进程 (PID=12345)");
    }

    @Test
    void confirmBind_activeSamePid_noop() {
        Host host = createHostWithSshPort("127.0.0.1", EmbeddedSshdExtension.port());
        HostAccount account = createAccount("127.0.0.1", "testuser", AccountType.ROOT);
        ProcessManaged entity = createDraft(host, account);
        // ACTIVE + 特征命中的就是当前追踪进程 → no-op 不落库 (幂等短路)
        markBusinessState(entity.getId(), ProcessBusinessState.ACTIVE);
        ProcessManaged active = processManagedService.getById(entity.getId());
        active.setMainPid(12345);
        processManagedMapper.updateById(active);
        stubCommand(TWO_PATTERNS, ONE_CANDIDATE_PS);  // 候选 PID=12345 == mainPid

        ConfirmBindResult result = processManagedService.confirmBind(entity.getId());

        assertThat(result.noop()).isTrue();
        assertThat(result.process().getBusinessState()).isEqualTo(ProcessBusinessState.ACTIVE);
        assertThat(result.process().getMainPid()).isEqualTo(12345);
        assertThat(result.message()).contains("就是当前正在追踪的进程").contains("无需重新绑定");
    }

    @Test
    void confirmBind_activeDifferentPid_forceRebind() {
        Host host = createHostWithSshPort("127.0.0.1", EmbeddedSshdExtension.port());
        HostAccount account = createAccount("127.0.0.1", "testuser", AccountType.ROOT);
        ProcessManaged entity = createDraft(host, account);
        // ACTIVE + 特征命中不同 PID → 强制改绑 (提前完成探活本会自动做的重绑, 但不计漂移重绑计数)
        markBusinessState(entity.getId(), ProcessBusinessState.ACTIVE);
        ProcessManaged active = processManagedService.getById(entity.getId());
        active.setMainPid(12345);
        processManagedMapper.updateById(active);
        stubCommand(TWO_PATTERNS, OTHER_CANDIDATE_PS);  // 候选 PID=99999 ≠ mainPid

        ConfirmBindResult bound = processManagedService.confirmBind(entity.getId());

        assertThat(bound.noop()).isFalse();
        assertThat(bound.process().getBusinessState()).isEqualTo(ProcessBusinessState.ACTIVE);
        assertThat(bound.process().getMainPid()).isEqualTo(99999);
        assertThat(bound.process().getLastChangeCode()).isEqualTo(LastChangeCode.BIND_REBIND);
        // 强绑 = 从零追踪新进程: 身份重建 (先清后填) + 漂移重绑计数清零
        assertThat(bound.process().getLastRestartAt()).isNull();
        assertThat(bound.process().getLastRestartCount()).isEqualTo(0);
        assertThat(bound.message()).contains("改绑").contains("12345").contains("99999")
                .contains("计数已重置");
    }

    @Test
    void confirmBind_failed_recoverTracking() {
        Host host = createHostWithSshPort("127.0.0.1", EmbeddedSshdExtension.port());
        HostAccount account = createAccount("127.0.0.1", "testuser", AccountType.ROOT);
        ProcessManaged entity = createDraft(host, account);
        // v3 强绑主场景: 追踪彻底乱 (FAILED, main_pid 已清) 但进程实际还在 → 用户强绑兜底恢复
        markBusinessState(entity.getId(), ProcessBusinessState.FAILED);
        stubCommand(TWO_PATTERNS, ONE_CANDIDATE_PS);

        ConfirmBindResult bound = processManagedService.confirmBind(entity.getId());

        assertThat(bound.noop()).isFalse();
        assertThat(bound.process().getBusinessState()).isEqualTo(ProcessBusinessState.ACTIVE);
        assertThat(bound.process().getMainPid()).isEqualTo(12345);
        // main_pid 原为 null (v3 不变量: 非 ACTIVE 已清身份) → BIND_FIRST ("从零追踪"字面语义)
        assertThat(bound.process().getLastChangeCode()).isEqualTo(LastChangeCode.BIND_FIRST);
        assertThat(bound.message()).contains("已绑定进程 (PID=12345)").contains("恢复追踪");
        assertThat(bound.process().getLastRestartAt()).isNull();
        assertThat(bound.process().getLastRestartCount()).isEqualTo(0);
    }

    @Test
    void confirmBind_failed_residualPidDifferentWinner_recoveryMessage() {
        Host host = createHostWithSshPort("127.0.0.1", EmbeddedSshdExtension.port());
        HostAccount account = createAccount("127.0.0.1", "testuser", AccountType.ROOT);
        ProcessManaged entity = createDraft(host, account);
        // 存量残留兜底: FAILED + 残留 PID (V14 回填前旧数据) + 命中不同 PID
        // → 文案走"恢复追踪"分支 (而非"改绑"), 并说明已按新进程重建身份
        markBusinessState(entity.getId(), ProcessBusinessState.ACTIVE);
        ProcessManaged active = processManagedService.getById(entity.getId());
        active.setMainPid(12345);
        processManagedMapper.updateById(active);
        markBusinessState(entity.getId(), ProcessBusinessState.FAILED);
        stubCommand(TWO_PATTERNS, OTHER_CANDIDATE_PS);  // 候选 PID=99999 ≠ 残留 12345

        ConfirmBindResult bound = processManagedService.confirmBind(entity.getId());

        assertThat(bound.noop()).isFalse();
        assertThat(bound.process().getMainPid()).isEqualTo(99999);
        // 残留 PID 非空 → BIND_REBIND
        assertThat(bound.process().getLastChangeCode()).isEqualTo(LastChangeCode.BIND_REBIND);
        assertThat(bound.message()).contains("恢复追踪")
                .contains("原绑定记录为 PID=12345")
                .doesNotContain("改绑追踪目标");
    }

    @Test
    void confirmBind_secondTimeOnReady_resetsRebindCounter() {
        Host host = createHostWithSshPort("127.0.0.1", EmbeddedSshdExtension.port());
        HostAccount account = createAccount("127.0.0.1", "testuser", AccountType.ROOT);
        ProcessManaged entity = createDraft(host, account);
        // 模拟 v2 漂移检测路径: ACTIVE (main_pid=12345) → FAILED (进程意外死) → READY 再次 confirm
        markBusinessState(entity.getId(), ProcessBusinessState.ACTIVE);
        ProcessManaged active = processManagedService.getById(entity.getId());
        active.setMainPid(12345);
        processManagedMapper.updateById(active);
        markBusinessState(entity.getId(), ProcessBusinessState.FAILED);
        markBusinessState(entity.getId(), ProcessBusinessState.READY);
        stubCommand(TWO_PATTERNS, ONE_CANDIDATE_PS);

        ProcessManaged bound = processManagedService.confirmBind(entity.getId()).process();
        assertThat(bound.getBusinessState()).isEqualTo(ProcessBusinessState.ACTIVE);
        // main_pid 原非 null → BIND_REBIND 而非 BIND_FIRST
        assertThat(bound.getLastChangeCode()).isEqualTo(LastChangeCode.BIND_REBIND);
        // READY 态残留 PID: 文案走默认分支 "已绑定进程...进入运行状态" (恢复态列表仅
        // FAILED/STOPPED/UNTRACKED), code 仍 BIND_REBIND (main_pid 原非 null)
        assertThat(bound.getLastChangeMessage()).contains("已绑定进程");
        // v3 不变量: 手动 confirm-bind 是新生命周期起点 → 漂移重绑计数清零
        // (v2 在此 ++ 记录"重绑次数"; v3 语义收敛 — 仅探活自动重绑 BIND_REBIND_DRIFT 才 ++)
        assertThat(bound.getLastRestartAt()).isNull();
        assertThat(bound.getLastRestartCount()).isEqualTo(0);
    }

    // ============== 停止后验证失败落库 (applyStopVerifiedFailed) ==============

    @Test
    void applyStopVerifiedFailed_keepsActive_updatesNewPidAndMessage() {
        Host host = createHostWithSshPort("127.0.0.1", EmbeddedSshdExtension.port());
        HostAccount account = createAccount("127.0.0.1", "testuser", AccountType.ROOT);
        ProcessManaged entity = createDraft(host, account);
        markBusinessState(entity.getId(), ProcessBusinessState.ACTIVE);

        // 候选唯一 (新 PID 8888): 更新 mainPid + 重建身份 (v3 — op 侧带回 winner/meta, 先清后填)
        Instant newStart = Instant.now().minusSeconds(60);
        ProcessCandidate winner = new ProcessCandidate(8888, 1, "testuser", "-", null,
                "00:59", "00:59", "java -jar order.jar");
        ProcessCandidate.Meta meta = new ProcessCandidate.Meta(null, "/opt/app", newStart,
                "java -jar order.jar", List.of());
        ProcessManaged updated = processManagedService.applyStopVerifiedFailed(
                entity.getId(), 1, LastChangeCode.STOP_VERIFY_FAILED,
                "停止命令已执行, 但特征 [java, -jar] 仍匹配到 PID=8888 (原 PID=12345 已死) "
                        + "— 进程可能被 systemctl 或守护进程自动拉起, 停止未生效",
                8888, winner, meta);

        assertThat(updated.getBusinessState()).isEqualTo(ProcessBusinessState.ACTIVE);  // 不标 STOPPED
        assertThat(updated.getMainPid()).isEqualTo(8888);
        assertThat(updated.getLastMatchCount()).isEqualTo(1);
        assertThat(updated.getLastChangeCode()).isEqualTo(LastChangeCode.STOP_VERIFY_FAILED);
        assertThat(updated.getLastChangeMessage()).contains("systemctl").contains("8888").contains("12345");
        // v3: 换绑即重建身份 — processUser 来自 winner, startTime/cmdline/cwd 来自 /proc meta
        assertThat(updated.getProcessUser()).isEqualTo("testuser");
        assertThat(updated.getProcessCwd()).isEqualTo("/opt/app");
        assertThat(updated.getProcessStartTime()).isEqualTo(newStart);
        assertThat(updated.getPinnedCmdline()).isEqualTo("java -jar order.jar");
        // 不是漂移重绑, 不写重启计数
        assertThat(updated.getLastRestartCount()).isEqualTo(0);
        assertThat(updated.getLastRestartAt()).isNull();
    }

    @Test
    void applyStopVerifiedFailed_multiCandidate_keepsOldPid() {
        Host host = createHostWithSshPort("127.0.0.1", EmbeddedSshdExtension.port());
        HostAccount account = createAccount("127.0.0.1", "testuser", AccountType.ROOT);
        ProcessManaged entity = createDraft(host, account);
        markBusinessState(entity.getId(), ProcessBusinessState.ACTIVE);

        // 候选≠1: newPid=null → 保留旧 mainPid, 由探活漂移检测兜底 (PID 未换, 身份同样不动)
        ProcessManaged updated = processManagedService.applyStopVerifiedFailed(
                entity.getId(), 2, LastChangeCode.STOP_VERIFY_FAILED,
                "特征 [java, -jar] 仍匹配到 2 个进程 (原 PID=12345 已死)", null, null, null);

        assertThat(updated.getBusinessState()).isEqualTo(ProcessBusinessState.ACTIVE);
        assertThat(updated.getLastMatchCount()).isEqualTo(2);
        assertThat(updated.getLastChangeCode()).isEqualTo(LastChangeCode.STOP_VERIFY_FAILED);
    }

    // ============== stop 清 PID 落库 (回归防护: NOT_NULL 字段策略坑) ==============

    @Test
    void applyStopResult_clearsMainPidInDb() {
        Host host = createHostWithSshPort("127.0.0.1", EmbeddedSshdExtension.port());
        HostAccount account = createAccount("127.0.0.1", "testuser", AccountType.ROOT);
        ProcessManaged entity = createDraft(host, account);
        markBusinessState(entity.getId(), ProcessBusinessState.ACTIVE);
        ProcessManaged active = processManagedService.getById(entity.getId());
        active.setMainPid(12345);
        processManagedMapper.updateById(active);

        ProcessManaged stopped = processManagedService.applyStopResult(
                entity.getId(), LastChangeCode.STOPPED_BY_USER, "停止成功");

        assertThat(stopped.getBusinessState()).isEqualTo(ProcessBusinessState.STOPPED);
        assertThat(stopped.getMainPid()).isNull();
        // 必须真正写库: mainPid 字段 updateStrategy=ALWAYS (否则 DB 残留旧 PID)
        assertThat(processManagedMapper.selectById(entity.getId()).getMainPid()).isNull();
    }

    // ============== helper ==============

    /**
     * stub sshd 的"特征匹配命令"响应.
     * <p>
     * sshd 收到的命令字符串 = {@link ProcessMatchCommandBuilder#buildMatchCommand} 输出
     * (精确整条字符串 equals), stdout = {@code psOutput + DONE_MARKER}.
     */
    private static void stubCommand(List<String> patterns, String psOutput) {
        String command = ProcessMatchCommandBuilder.buildMatchCommand(patterns);
        String stdout = psOutput + ProcessMatchCommandBuilder.DONE_MARKER + "\n";
        EmbeddedSshdExtension.commands(CannedCommands.builder()
                .onOk(command, stdout)
                .build());
    }

    /**
     * confirm-bind 完整 stub: ps 匹配 + enrichCwd 批量读 cwd + readProcMeta 三条 /proc 命令 +
     * ss 监听端口, 模拟真机的 /proc 权威值 (readlink cwd / cat cmdline / date+etimes start_time)
     * 与监听端口 (ss -ltnp). 必须一次注册 (EmbeddedSshdExtension.commands 是全局覆盖,
     * 分两次会丢 ps 命令).
     */
    private static void stubConfirmBind(List<String> patterns, String psOutput, int pid,
                                        String realCwd, String cmdline, long startEpoch) {
        String ssOut = "State    Recv-Q Send-Q  Local Address:Port  Peer Address:Port  Process\n"
                + "LISTEN   0      128     0.0.0.0:8080          0.0.0.0:*          users:((\"java\",pid="
                + pid + ",fd=3))\n";
        EmbeddedSshdExtension.commands(CannedCommands.builder()
                .onOk(ProcessMatchCommandBuilder.buildMatchCommand(patterns),
                        psOutput + ProcessMatchCommandBuilder.DONE_MARKER + "\n")
                .onOk(ProcessMatchCommandBuilder.buildReadCwdCommand(List.of(pid)),
                        pid + "\t" + realCwd)
                .onOk("readlink /proc/" + pid + "/cwd 2>/dev/null", realCwd)
                .onOk("cat /proc/" + pid + "/cmdline 2>/dev/null | tr '\\0' ' '", cmdline)
                .onOk(ProcStartTime.buildCommand(pid),
                        "NOW=" + (startEpoch + 1000) + " ETIMES=1000")
                .onOk(ProcessMatchCommandBuilder.buildReadListeningPortsCommand(), ssOut)
                .build());
    }

    private ProcessManaged createDraft(Host host, HostAccount account) {
        ProcessManaged entity = new ProcessManaged();
        entity.setHostId(host.getId());
        entity.setAccountId(account.getId());
        entity.setName("myapp");
        entity.setEntryMode(ProcessEntryMode.RUNNING);
        entity.setDeployPath("/opt/myapp");
        entity.setMatchPatternsJson(io.github.alablan.stoneplus.common.util.JsonUtils.toJson(TWO_PATTERNS));
        return processManagedService.create(entity);
    }

    /**
     * 绕过 Service.update 白名单, 用 mapper 强写业务态 (测试用, 模拟 start 链路已成功).
     */
    private void markBusinessState(String id, ProcessBusinessState state) {
        ProcessManaged raw = processManagedService.getById(id);
        raw.setBusinessState(state);
        processManagedMapper.updateById(raw);
    }
}