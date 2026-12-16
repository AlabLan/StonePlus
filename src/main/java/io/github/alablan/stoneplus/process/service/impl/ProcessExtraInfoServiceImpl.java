package io.github.alablan.stoneplus.process.service.impl;

import io.github.alablan.stoneplus.common.exception.BusinessException;
import io.github.alablan.stoneplus.common.response.ResultCode;
import io.github.alablan.stoneplus.common.util.JsonUtils;
import io.github.alablan.stoneplus.host.entity.Host;
import io.github.alablan.stoneplus.host.entity.HostAccount;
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
import io.github.alablan.stoneplus.process.service.IProcessExtraInfoService;
import io.github.alablan.stoneplus.process.service.internal.EnvRedactor;
import io.github.alablan.stoneplus.process.service.internal.ProcessDetailCollector;
import io.github.alablan.stoneplus.ssh.core.HostIdentity;
import io.github.alablan.stoneplus.ssh.core.JschSshConnection;
import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.util.List;

/**
 * 进程扩展信息服务实现.
 * <p>
 * 同步采集链路 ({@link #collectNow}) 镜像 {@code ProcessHealthChecker.probe(ProcessManaged)}
 * 的自建连接模式: host/account 校验 + AES 解密 + JschSshConnection try-with-resources;
 * 落库链路 ({@link #applyCollected}) 镜像探活 ResultHandler 的 apply* 模式, 但
 * <strong>不触碰 process_managed</strong> — 只写 process_extra_info.
 * <p>
 * upsert 语义: 按 uk_process_id 查改插, 并发首插撞 uk 视为"别人刚建好"复用
 * (ProcessLabelServiceImpl.findOrCreateByName 同款); update 走乐观锁
 * (行随查加载 version, 满足硬规则).
 *
 * @author Yanglf
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class ProcessExtraInfoServiceImpl implements IProcessExtraInfoService {

    /** 整 JSON 体积保险丝 (字符, ≈256KB) — 层 2, 防环境变量 UTF-8 放大击穿 mediumtext 余量 */
    static final int MAX_JSON_CHARS = 262_144;

    private final ProcessExtraInfoMapper extraInfoMapper;
    private final ProcessManagedMapper processMapper;
    private final HostMapper hostMapper;
    private final HostAccountMapper hostAccountMapper;
    private final HostCredentialService credentialService;
    private final ProcessDetailCollector collector;

    // ============== 同步采集入口 ==============

    @Override
    public ProcessExtraInfoVO collectNow(String processId) {
        ProcessManaged pm = processMapper.selectById(processId);
        if (pm == null) {
            throw new BusinessException(ResultCode.PROCESS_MANAGED_NOT_FOUND);
        }
        if (pm.getBusinessState() != ProcessBusinessState.ACTIVE || pm.getMainPid() == null
                || pm.getMainPid() <= 0) {
            throw new BusinessException(ResultCode.PROCESS_DETAIL_COLLECT_NOT_ACTIVE);
        }

        Host host = hostMapper.selectById(pm.getHostId());
        if (host == null) {
            throw new BusinessException(ResultCode.HOST_NOT_FOUND);
        }
        HostAccount account = hostAccountMapper.selectById(pm.getAccountId());
        if (account == null) {
            throw new BusinessException(ResultCode.HOST_ACCOUNT_NOT_FOUND);
        }
        if (!account.getHostId().equals(pm.getHostId())) {
            throw new BusinessException(ResultCode.PROCESS_MANAGED_ACCOUNT_NOT_BELONG);
        }
        Integer sshPort = host.getSshPort() != null ? host.getSshPort() : 22;
        HostIdentity identity = new HostIdentity(account.getIp(), account.getUsername(), sshPort);
        String password = credentialService.getDecryptedPassword(account.getIp(), account.getUsername());
        if (password == null) {
            throw new BusinessException(ResultCode.PASSWORD_DECRYPT_FAILED,
                    "无法解密账号密码: " + account.getUsername());
        }

        try (JschSshConnection conn = new JschSshConnection(identity, password)) {
            ProcessDetailSnapshot raw = collector.collect(conn, pm.getMainPid(), pm.getDeployPath());
            if (raw == null) {
                throw new BusinessException(ResultCode.HOST_EXEC_FAILED,
                        "扩展信息采集失败: 全部 /proc 读取均无输出 (进程已退出?)");
            }
            return applyCollected(processId, raw);
        } catch (BusinessException e) {
            throw e;
        } catch (Exception e) {
            log.error("[collectNow] SSH 异常: identity={} processId={}", identity, processId, e);
            throw new BusinessException(ResultCode.HOST_EXEC_FAILED,
                    "扩展信息采集 SSH 异常: " + e.getMessage());
        }
    }

    // ============== 落库 (op ResultHandler 共用) ==============

    @Override
    @Transactional
    public ProcessExtraInfoVO applyCollected(String processId, ProcessDetailSnapshot raw) {
        ProcessDetailSnapshot prev = loadSnapshot(processId);
        ProcessDetailSnapshot derived = ProcessDetailCollector.computeDerived(raw, prev);
        save(processId, derived);
        return ProcessExtraInfoVO.of(processId, derived);
    }

    @Override
    public ProcessExtraInfoVO getByProcessId(String processId) {
        ProcessDetailSnapshot s = loadSnapshot(processId);
        return ProcessExtraInfoVO.of(processId, s);
    }

    // ============== 级联清理 ==============

    @Override
    @Transactional
    public void deleteByProcessIds(List<String> processIds) {
        if (processIds == null || processIds.isEmpty()) return;
        extraInfoMapper.delete(new LambdaQueryWrapper<ProcessExtraInfo>()
                .in(ProcessExtraInfo::getProcessId, processIds));
    }

    // ============== 内部 ==============

    /** 读存量快照 (JSON 损坏 → null, fail-soft; collectedAt 以冗余列为准) */
    private ProcessDetailSnapshot loadSnapshot(String processId) {
        ProcessExtraInfo row = extraInfoMapper.selectByProcessId(processId);
        if (row == null) return null;
        ProcessDetailSnapshot s = JsonUtils.fromJson(row.getExtraInfoJson(),
                ProcessDetailSnapshot.class);
        if (s == null) {
            log.warn("[extraInfo] 快照 JSON 损坏, 视为首次采集: processId={}", processId);
            return null;
        }
        if (s.collectedAt() == null && row.getCollectedAt() != null) {
            s = new ProcessDetailSnapshot(row.getCollectedAt(), s.pid(), s.process(),
                    s.host(), s.env(), s.diff());
        }
        return s;
    }

    /** upsert: uk_process_id 查改插, 并发首插撞 uk 复用; update 走乐观锁 (行随查带 version) */
    private void save(String processId, ProcessDetailSnapshot snapshot) {
        String json = serializeWithCap(snapshot);
        Instant at = snapshot.collectedAt();
        ProcessExtraInfo row = extraInfoMapper.selectByProcessId(processId);
        if (row == null) {
            ProcessExtraInfo insert = new ProcessExtraInfo();
            insert.setProcessId(processId);
            insert.setExtraInfoJson(json);
            insert.setCollectedAt(at);
            try {
                extraInfoMapper.insert(insert);
                return;
            } catch (DuplicateKeyException e) {
                // 并发首插撞 uk = 别人刚建好 → 复用其行转更新
                row = extraInfoMapper.selectByProcessId(processId);
                if (row == null) throw e;
            }
        }
        row.setExtraInfoJson(json);
        row.setCollectedAt(at);
        extraInfoMapper.updateById(row);
    }

    /**
     * 序列化 + 层 2 体积保险丝 — 整 JSON 超限从 env 尾部对半丢弃重序列化
     * (truncated=true 提示不全); 8 轮后仍超限做终极截断 (理论不可达: env 全弃后
     * 快照骨架仅数 KB).
     */
    private String serializeWithCap(ProcessDetailSnapshot snapshot) {
        String json = JsonUtils.toJson(snapshot);
        if (json == null) return "{}";
        int guard = 0;
        while (json.length() > MAX_JSON_CHARS
                && snapshot.env() != null
                && snapshot.env().vars() != null
                && snapshot.env().vars().size() > 1
                && guard++ < 8) {
            List<EnvVar> keep = snapshot.env().vars()
                    .subList(0, snapshot.env().vars().size() / 2);
            snapshot = new ProcessDetailSnapshot(snapshot.collectedAt(), snapshot.pid(),
                    snapshot.process(), snapshot.host(),
                    new EnvBlock(snapshot.env().count(), true, List.copyOf(keep)),
                    snapshot.diff());
            json = JsonUtils.toJson(snapshot);
        }
        if (json.length() > MAX_JSON_CHARS) {
            json = json.substring(0, MAX_JSON_CHARS);
        }
        return json;
    }
}
