package io.github.alablan.stoneplus.process.service.impl;

import io.github.alablan.stoneplus.common.exception.BusinessException;
import io.github.alablan.stoneplus.common.response.ResultCode;
import io.github.alablan.stoneplus.host.mapper.HostAccountMapper;
import io.github.alablan.stoneplus.host.mapper.HostMapper;
import io.github.alablan.stoneplus.host.service.HostCredentialService;
import io.github.alablan.stoneplus.process.dto.ProcessDetailSnapshot;
import io.github.alablan.stoneplus.process.dto.ProcessDetailSnapshot.EnvBlock;
import io.github.alablan.stoneplus.process.dto.ProcessDetailSnapshot.EnvVar;
import io.github.alablan.stoneplus.process.dto.ProcessExtraInfoVO;
import io.github.alablan.stoneplus.process.entity.ProcessBusinessState;
import io.github.alablan.stoneplus.process.entity.ProcessExtraInfo;
import io.github.alablan.stoneplus.process.entity.ProcessManaged;
import io.github.alablan.stoneplus.process.mapper.ProcessExtraInfoMapper;
import io.github.alablan.stoneplus.process.mapper.ProcessManagedMapper;
import io.github.alablan.stoneplus.process.service.internal.ProcessDetailCollector;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.within;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * {@link ProcessExtraInfoServiceImpl} 单测 — upsert 幂等 / 体积保险丝 / 损坏 JSON 容忍.
 * 全部 mock mapper, 不连 DB 不连 SSH.
 *
 * @author Yanglf
 */
class ProcessExtraInfoServiceImplTest {

    private static final String PID_ROW = "p1";

    private final ProcessExtraInfoMapper extraInfoMapper = mock(ProcessExtraInfoMapper.class);
    private final ProcessManagedMapper processMapper = mock(ProcessManagedMapper.class);
    private final HostMapper hostMapper = mock(HostMapper.class);
    private final HostAccountMapper hostAccountMapper = mock(HostAccountMapper.class);
    private final HostCredentialService credentialService = mock(HostCredentialService.class);
    private final ProcessDetailCollector collector = mock(ProcessDetailCollector.class);

    private final ProcessExtraInfoServiceImpl service = new ProcessExtraInfoServiceImpl(
            extraInfoMapper, processMapper, hostMapper, hostAccountMapper,
            credentialService, collector);

    // ============== applyCollected: upsert 路径 ==============

    @Test
    void applyCollected_firstTime_inserts() {
        when(extraInfoMapper.selectByProcessId(PID_ROW)).thenReturn(null);
        ProcessDetailSnapshot raw = rawSnapshot(1000L, 500L, Instant.now());

        ProcessExtraInfoVO vo = service.applyCollected(PID_ROW, raw);

        ArgumentCaptor<ProcessExtraInfo> captor = ArgumentCaptor.forClass(ProcessExtraInfo.class);
        verify(extraInfoMapper).insert(captor.capture());
        verify(extraInfoMapper, never()).updateById(any(ProcessExtraInfo.class));
        assertThat(captor.getValue().getProcessId()).isEqualTo(PID_ROW);
        assertThat(captor.getValue().getExtraInfoJson()).contains("\"pid\":1234");
        assertThat(vo.processId()).isEqualTo(PID_ROW);
        assertThat(vo.diff().intervalSec()).isNull();   // 首次采集无差分
        assertThat(vo.diff().rateValid()).isFalse();
    }

    @Test
    void applyCollected_existingRow_updatesNotInserts() {
        ProcessExtraInfo existing = new ProcessExtraInfo();
        existing.setId("row1");
        existing.setProcessId(PID_ROW);
        existing.setExtraInfoJson(storedJson(1000L, 500L, "2026-11-28T10:00:00Z"));
        existing.setCollectedAt(Instant.parse("2026-11-28T10:00:00Z"));
        existing.setVersion(3);
        when(extraInfoMapper.selectByProcessId(PID_ROW)).thenReturn(existing);
        // 采集间隔 30s: Δtick = 450 → rate = 450/(100*30)*100 = 15%
        ProcessDetailSnapshot raw = rawSnapshot(1300L, 650L, Instant.parse("2026-11-28T10:00:30Z"));

        ProcessExtraInfoVO vo = service.applyCollected(PID_ROW, raw);

        verify(extraInfoMapper, never()).insert(any(ProcessExtraInfo.class));
        ArgumentCaptor<ProcessExtraInfo> captor = ArgumentCaptor.forClass(ProcessExtraInfo.class);
        verify(extraInfoMapper).updateById(captor.capture());
        assertThat(captor.getValue().getVersion()).isEqualTo(3);  // 乐观锁: 行随查带 version (硬规则)
        assertThat(vo.diff().intervalSec()).isEqualTo(30L);
        assertThat(vo.process().cpuPercent()).isCloseTo(15.0, within(0.001));
    }

    @Test
    void applyCollected_corruptedPrevJson_treatedAsFirst() {
        ProcessExtraInfo existing = new ProcessExtraInfo();
        existing.setId("row1");
        existing.setProcessId(PID_ROW);
        existing.setExtraInfoJson("not-a-json{{{");
        existing.setCollectedAt(Instant.parse("2026-11-28T10:00:00Z"));
        when(extraInfoMapper.selectByProcessId(PID_ROW)).thenReturn(existing);
        ProcessDetailSnapshot raw = rawSnapshot(1300L, 650L, Instant.parse("2026-11-28T10:00:30Z"));

        ProcessExtraInfoVO vo = service.applyCollected(PID_ROW, raw);

        // 损坏 JSON → 视为首次 (不产出差分 rate, 不误算)
        assertThat(vo.diff().intervalSec()).isNull();
        assertThat(vo.process().cpuPercent()).isNull();
        verify(extraInfoMapper).updateById(any(ProcessExtraInfo.class));
    }

    @Test
    void applyCollected_oversizeEnv_shrunkUnderCap() {
        // 层 2 保险丝: env 总量超 256KB → 尾部对半丢弃 + truncated=true, JSON 落在限内
        when(extraInfoMapper.selectByProcessId(PID_ROW)).thenReturn(null);
        List<EnvVar> vars = new ArrayList<>();
        for (int i = 0; i < 150; i++) {
            vars.add(new EnvVar("VAR_" + i, "v".repeat(2000), false, false));
        }
        ProcessDetailSnapshot raw = new ProcessDetailSnapshot(Instant.now(), 1234,
                null, null, new EnvBlock(150, false, vars), null);

        service.applyCollected(PID_ROW, raw);

        ArgumentCaptor<ProcessExtraInfo> captor = ArgumentCaptor.forClass(ProcessExtraInfo.class);
        verify(extraInfoMapper).insert(captor.capture());
        assertThat(captor.getValue().getExtraInfoJson().length())
                .isLessThanOrEqualTo(ProcessExtraInfoServiceImpl.MAX_JSON_CHARS);
        assertThat(captor.getValue().getExtraInfoJson()).contains("\"truncated\":true");
    }

    // ============== getByProcessId ==============

    @Test
    void getByProcessId_noneStored_returnsNull() {
        when(extraInfoMapper.selectByProcessId(PID_ROW)).thenReturn(null);
        assertThat(service.getByProcessId(PID_ROW)).isNull();
    }

    @Test
    void getByProcessId_parsesStoredJson() {
        ProcessExtraInfo row = new ProcessExtraInfo();
        row.setId("row1");
        row.setProcessId(PID_ROW);
        row.setExtraInfoJson(storedJson(1000L, 500L, "2026-11-28T10:00:00Z"));
        row.setCollectedAt(Instant.parse("2026-11-28T10:00:00Z"));
        when(extraInfoMapper.selectByProcessId(PID_ROW)).thenReturn(row);

        ProcessExtraInfoVO vo = service.getByProcessId(PID_ROW);

        assertThat(vo).isNotNull();
        assertThat(vo.pid()).isEqualTo(1234);
        assertThat(vo.collectedAt()).isEqualTo(Instant.parse("2026-11-28T10:00:00Z"));
    }

    // ============== collectNow: 业务防御 (同步入口, SSH 部分不在此测) ==============

    @Test
    void collectNow_processNotFound_throws() {
        when(processMapper.selectById(PID_ROW)).thenReturn(null);
        assertThatThrownBy(() -> service.collectNow(PID_ROW))
                .isInstanceOfSatisfying(BusinessException.class,
                        e -> assertThat(e.getCode()).isEqualTo(ResultCode.PROCESS_MANAGED_NOT_FOUND.getCode()));
    }

    @Test
    void collectNow_notActive_throws() {
        ProcessManaged pm = new ProcessManaged();
        pm.setId(PID_ROW);
        pm.setBusinessState(ProcessBusinessState.DRAFT);
        pm.setMainPid(null);
        when(processMapper.selectById(PID_ROW)).thenReturn(pm);
        assertThatThrownBy(() -> service.collectNow(PID_ROW))
                .isInstanceOfSatisfying(BusinessException.class,
                        e -> assertThat(e.getCode())
                                .isEqualTo(ResultCode.PROCESS_DETAIL_COLLECT_NOT_ACTIVE.getCode()));
    }

    // ============== deleteByProcessIds ==============

    @Test
    void deleteByProcessIds_empty_noop() {
        service.deleteByProcessIds(List.of());
        service.deleteByProcessIds(null);
        verify(extraInfoMapper, never()).delete(any(com.baomidou.mybatisplus.core.conditions.Wrapper.class));
    }

    // ============== 构造辅助 ==============

    private static ProcessDetailSnapshot rawSnapshot(long utime, long stime, Instant at) {
        ProcessDetailSnapshot.ProcessBlock proc = new ProcessDetailSnapshot.ProcessBlock(
                "S", 48, null, null, null, null, null, 0, 0, utime, stime,
                null, null, null, null, null, null, null, null, null, null, null, null);
        // host 带 clkTck=100 — 进程 CPU 差分的分母 (本轮缺失会退上轮, 两轮都缺则不产出 rate)
        ProcessDetailSnapshot.HostBlock host = new ProcessDetailSnapshot.HostBlock(
                null, null, null, null, 100, null, null,
                null, null, null, null, null, null, null, null, null, null, null);
        return new ProcessDetailSnapshot(at, 1234, proc, host,
                new EnvBlock(0, false, List.of()), null);
    }

    /** 上一轮快照的落库 JSON 形态 (采集侧已带差分字段的结构, 此处简化只留差分分母) */
    private static String storedJson(long utime, long stime, String collectedAt) {
        return """
                {"collectedAt":"%s","pid":1234,
                 "process":{"state":"S","threads":48,"utimeTicks":%d,"stimeTicks":%d},
                 "env":{"count":0,"truncated":false,"vars":[]}}
                """.formatted(collectedAt, utime, stime);
    }
}
