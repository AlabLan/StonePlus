package io.github.alablan.stoneplus.host.service.impl;

import io.github.alablan.stoneplus.common.base.PageQuery;
import io.github.alablan.stoneplus.common.base.PageResult;
import io.github.alablan.stoneplus.common.enums.LabelMatchMode;
import io.github.alablan.stoneplus.common.exception.BusinessException;
import io.github.alablan.stoneplus.common.response.ResultCode;
import io.github.alablan.stoneplus.host.dto.host.HostFilterOptionsVO;
import io.github.alablan.stoneplus.host.dto.operation.CollectionInfo;
import io.github.alablan.stoneplus.host.entity.CreatedSource;
import io.github.alablan.stoneplus.host.entity.Host;
import io.github.alablan.stoneplus.host.entity.HostLabelRelation;
import io.github.alablan.stoneplus.host.entity.HostStatus;
import io.github.alablan.stoneplus.host.mapper.AccountLabelRelationMapper;
import io.github.alablan.stoneplus.host.mapper.HostAccountMapper;
import io.github.alablan.stoneplus.host.mapper.HostBucketSql;
import io.github.alablan.stoneplus.host.mapper.HostLabelRelationMapper;
import io.github.alablan.stoneplus.host.mapper.HostMapper;
import io.github.alablan.stoneplus.host.service.HostDefaults;
import io.github.alablan.stoneplus.host.service.IHostService;
import io.github.alablan.stoneplus.process.service.IProcessManagedService;
import io.github.alablan.stoneplus.ssh.core.FailureCategory;
import io.github.alablan.stoneplus.ssh.core.HostIdentity;
import io.github.alablan.stoneplus.systemd.service.ISystemdService;
import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.baomidou.mybatisplus.extension.service.impl.ServiceImpl;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;

/**
 * 主机服务实现.
 * <p>
 * 真删 + 业务层级联:
 * <ol>
 *     <li>{@link #delete(String)} 在事务内: 先删 host_account → 再删 host_label_relation → 再删 host</li>
 *     <li>{@link #deleteByIdentity(HostIdentity)} SSH 框架回调入口, 通过 (ip, username) 反查 host.id 再级联</li>
 * </ol>
 *
 * @author Yanglf
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class HostServiceImpl extends ServiceImpl<HostMapper, Host> implements IHostService {

    private final HostLabelRelationMapper labelRelationMapper;
    private final HostAccountMapper accountMapper;
    private final AccountLabelRelationMapper accountLabelRelationMapper;
    private final IProcessManagedService processManagedService;
    private final ISystemdService systemdService;

    @Override
    @Transactional(rollbackFor = Exception.class)
    public Host create(Host host, List<String> labelIds) {
        // 唯一性: ip 在 service 层校验, DB 唯一键兜底
        if (baseMapper.selectByIp(host.getIp()) != null) {
            throw new BusinessException(ResultCode.HOST_IP_DUPLICATE);
        }
        // 兜底所有渠道共用的默认值 (sshPort=22, osType=UNKNOWN, status=UNVERIFIED, createdSource=MANUAL).
        // 不依赖 DB 列默认值, 保证 in-memory 实体与持久化状态一致.
        HostDefaults.apply(host, CreatedSource.MANUAL);
        save(host);
        if (labelIds != null && !labelIds.isEmpty()) {
            assignLabels(host.getId(), labelIds);
        }
        return host;
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public UpsertResult upsertByIp(String ip, CreatedSource source) {
        Host existing = baseMapper.selectByIp(ip);
        if (existing != null) {
            return new UpsertResult(existing, false);
        }
        Host draft = new Host();
        draft.setIp(ip);
        // description 不预设, 等用户后续手动编辑时填; 字段语义留给业务方
        HostDefaults.apply(draft, source != null ? source : CreatedSource.IMPORT);
        save(draft);
        return new UpsertResult(draft, true);
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public Host update(Host host, List<String> labelIds) {
        // 加载当前 DB 状态, 用于:
        // 1. 同步 version 到入参 entity: Controller 用 new Host() 拿不到 DB 当前 version,
        //    字段默认值 1 永远不变, 不同步会触发 OptimisticLockerInnerInterceptor 误判 (二次更新 0 行 → 500)
        // 2. 业务校验的"对比基准" (status 状态机 / 字段守卫可基于此扩展)
        Host existing = getById(host.getId());
        // 同步 version 让 MyBatis-Plus 乐观锁生效
        host.setVersion(existing.getVersion());
        updateById(host);
        if (labelIds != null) {
            labelRelationMapper.deleteByHostId(host.getId());
            if (!labelIds.isEmpty()) {
                assignLabels(host.getId(), labelIds);
            }
        }
        return host;
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public void delete(String id) {
        Host host = getById(id);
        // 业务层级联 (无 FK, 由事务保证一致性)
        // 1. 先取该机器账号 id 列表, 用于清账号标签关联 (账号本身即将被删)
        List<String> accountIds = accountMapper.selectByHostId(id).stream()
                .map(a -> a.getId())
                .toList();
        // 2. 删该机器所有账号 + 账号的标签关联
        accountMapper.deleteByHostId(id);
        if (!accountIds.isEmpty()) {
            accountLabelRelationMapper.deleteByAccountIds(accountIds);
        }
        // 3. 删该机器的标签关联
        labelRelationMapper.deleteByHostId(id);
        // 4. 删该机器的进程纳管 (远端机器不存在, 纳管记录无意义保留)
        processManagedService.deleteByHostId(id);
        // 5. 删该机器的 systemd 服务纳管 (同上语义)
        systemdService.deleteByHostId(id);
        // 6. 删 host 本身
        removeById(id);
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public void deleteByIdentity(HostIdentity identity) {
        // 通过 (ip, username) 反查 host.id - 优先走 account 表 (SSH 框架唯一接触点是账号)
        var account = accountMapper.selectByIpAndUsername(identity.ip(), identity.user());
        if (account != null) {
            delete(account.getHostId());
        }
    }

    @Override
    public Host getById(String id) {
        Host host = getOne(new LambdaQueryWrapper<Host>().eq(Host::getId, id));
        if (host == null) throw new BusinessException(ResultCode.HOST_NOT_FOUND);
        return host;
    }

    @Override
    public Host getByIp(String ip) {
        Host host = baseMapper.selectByIp(ip);
        if (host == null) throw new BusinessException(ResultCode.HOST_NOT_FOUND);
        return host;
    }

    @Override
    public List<Host> listByIds(List<String> hostIds) {
        if (hostIds == null || hostIds.isEmpty()) {
            return List.of();
        }
        return baseMapper.selectBatchIds(hostIds);
    }

    @Override
    public List<Host> list() {
        // "启用主机" = 未禁用, 即 UNVERIFIED 或 VERIFIED (排除 DISABLED, FAILED 不算可用)
        return list(new LambdaQueryWrapper<Host>().in(Host::getStatus, HostStatus.UNVERIFIED, HostStatus.VERIFIED));
    }

    @Override
    public List<Host> listAllCollectable() {
        // 可采集 = 未禁用且非 DISABLED, 即 UNVERIFIED + VERIFIED + FAILED
        // FAILED 机器可重采 (采集失败可能是账号/网络瞬态, 不应排除在运维作业选机外)
        return list(new LambdaQueryWrapper<Host>()
                .in(Host::getStatus, HostStatus.UNVERIFIED, HostStatus.VERIFIED, HostStatus.FAILED)
                .ne(Host::getStatus, HostStatus.DISABLED));
    }

    @Override
    public List<Host> listAllNeedingCollection(boolean includeVerified) {
        // 全量采: UNVERIFIED + FAILED, includeVerified 时再加 VERIFIED (排除 DISABLED)
        LambdaQueryWrapper<Host> wrapper = new LambdaQueryWrapper<>();
        if (includeVerified) {
            wrapper.in(Host::getStatus, HostStatus.UNVERIFIED, HostStatus.VERIFIED, HostStatus.FAILED);
        } else {
            wrapper.in(Host::getStatus, HostStatus.UNVERIFIED, HostStatus.FAILED);
        }
        wrapper.ne(Host::getStatus, HostStatus.DISABLED);
        return list(wrapper);
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public Host markVerified(String id, CollectionInfo info, String note) {
        Host existing = getById(id);
        // 14 字段原样覆盖写入 (info 已通过 isInfoComplete 判定, 基础 11 项非空).
        // 这里不二次校验完整性 — 调用方 (ResultHandler) 已保证.
        existing.setHostname(info.hostname());
        existing.setOsDistribution(info.osDistribution());
        existing.setOsVersion(info.osVersion());
        existing.setKernelVersion(info.kernelVersion());
        existing.setArch(info.arch());
        existing.setCpuModel(info.cpuModel());
        existing.setCpuPhysicalCores(info.cpuPhysicalCores());
        existing.setCpuLogicalCores(info.cpuLogicalCores());
        existing.setMemoryTotalMb(info.memoryTotalMb());
        existing.setDiskTotalGb(info.diskTotalGb());
        existing.setHypervisorType(info.hypervisorType());
        existing.setManufacturer(info.manufacturer());
        existing.setProductName(info.productName());
        existing.setSerialNumber(info.serialNumber());
        existing.setLastCollectedAt(info.lastCollectedAt());
        existing.setLastCollectedByAccountId(info.lastCollectedByAccountId());
        existing.setStatus(HostStatus.VERIFIED);
        // note == null → 清空; note != null → 写入 (e.g. tier2 DMI 部分缺失提示)
        existing.setLastCollectError(note);
        updateById(existing);
        return existing;
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public Host markFailed(String id, String error, FailureCategory cat) {
        Host existing = getById(id);
        existing.setStatus(HostStatus.FAILED);
        existing.setLastCollectError(error);
        // FailureCategory 不持久化 (DB 无对应列), 仅日志留痕
        log.warn("[host] markFailed: id={} cat={} error={}", id, cat, error);
        updateById(existing);
        return existing;
    }

    @Override
    public PageResult<Host> page(PageQuery query, String keyword, List<String> labelIds, HostStatus status,
                                 LabelMatchMode labelMatch, String cpuBucket, String memoryBucket, String diskBucket,
                                 String arch, String osDistribution, String osVersion) {
        LambdaQueryWrapper<Host> wrapper = new LambdaQueryWrapper<>();
        if (keyword != null && !keyword.isBlank()) {
            // ⚠️ 多字段 OR **必须**用 and() 包住 (2026-09-21 实测)。
            // MP 只给整段加一层外层括号, 不包时生成:
            //   (ip LIKE ? OR hostname LIKE ? AND status = ?)
            // SQL 里 AND 优先级高于 OR ⇒ 实际等价于
            //   ip LIKE ? OR (hostname LIKE ? AND status = ?)
            // 于是"关键字 + 状态"同时使用时, 状态筛选对**第一个字段命中**的行完全失效
            // (total 走同一 where, 分页计数同样错)。包上 and() 后生成
            //   ((ip LIKE ? OR ...) AND status = ?)
            // 语义才正确 —— 全仓其余 6 处多字段 OR 都已是这个写法, 本处是唯一漏网的。
            wrapper.and(w -> w.like(Host::getIp, keyword)
                    .or().like(Host::getHostname, keyword)
                    .or().like(Host::getArch, keyword)
                    .or().like(Host::getOsDistribution, keyword)
                    .or().like(Host::getOsVersion, keyword));
        }
        if (status != null) wrapper.eq(Host::getStatus, status);
        // 架构 / 发行版 / 版本: 精确等值 (下拉里选的是库里真实存在的取值), 与 keyword 的模糊匹配是
        // 两条并行入口 —— 前者回答"只看 kylin V10", 后者回答"随手搜一下"。均走预编译参数
        if (arch != null && !arch.isBlank()) {
            wrapper.eq(Host::getArch, arch.trim());
        }
        if (osDistribution != null && !osDistribution.isBlank()) {
            wrapper.eq(Host::getOsDistribution, osDistribution.trim());
        }
        if (osVersion != null && !osVersion.isBlank()) {
            wrapper.eq(Host::getOsVersion, osVersion.trim());
        }
        // 配置档位筛选: CASE 表达式与工作台分桶共用同一份 (HostBucketSql), 边界值只有一处真相;
        // 未采集主机的采集列为 NULL, 落在 'UNKNOWN' 档, 选它即"只看未采集"
        applyBucket(wrapper, HostBucketSql.CPU_BUCKET_CASE, cpuBucket);
        applyBucket(wrapper, HostBucketSql.MEMORY_BUCKET_CASE, memoryBucket);
        applyBucket(wrapper, HostBucketSql.DISK_BUCKET_CASE, diskBucket);
        wrapper.orderByDesc(Host::getUpdateTime);

        // 标签筛选: 每标签一次关联表点查 (走 idx_label_id) → 取 host_id 集合再 in;
        // labelMatch: ANY = 并集 (历史 OR 语义, 默认) / ALL = 交集 (任一标签空集即短路空页);
        // 含不存在标签 → 空集 (宽容空页, 不抛异常)
        if (labelIds != null && !labelIds.isEmpty()) {
            LabelMatchMode mode = labelMatch == null ? LabelMatchMode.ANY : labelMatch;
            Set<String> matched = null;
            for (String labelId : labelIds) {
                Set<String> ids = new HashSet<>(labelRelationMapper.selectHostIdsByLabelId(labelId));
                if (matched == null) {
                    matched = ids;
                } else if (mode == LabelMatchMode.ALL) {
                    matched.retainAll(ids);
                } else {
                    matched.addAll(ids);
                }
                if (mode == LabelMatchMode.ALL && matched.isEmpty()) {
                    return PageResult.empty();
                }
            }
            if (matched == null || matched.isEmpty()) {
                return PageResult.empty();
            }
            wrapper.in(Host::getId, matched);
        }
        Page<Host> page = page(query.toMybatisPage(), wrapper);
        return PageResult.of(page);
    }

    @Override
    public HostFilterOptionsVO filterOptions() {
        // 两列直出而不是拼串: 前端筛选用的是 (distribution, version) 两个精确值走 eq,
        // 拼成 "uos 20" 再拆回来既没必要也不安全 (任一列自带空格就会拆错)。
        // 数据源是 DISTINCT 自身取值 —— 架构/发行版是数据驱动的选项, 不能硬编码成枚举。
        List<HostFilterOptionsVO.OsVersion> osVersions = baseMapper.listOsVersionOptions().stream()
                .map(o -> new HostFilterOptionsVO.OsVersion(o.distribution(), o.version()))
                .toList();
        return new HostFilterOptionsVO(baseMapper.listArchOptions(), osVersions);
    }

    /**
     * 追加一个资产档位筛选条件 ({@code CASE ... END = <档位 key>})。
     * <p>
     * 档位 key 走 MyBatis-Plus 的 {@code {0}} 预编译占位而不是字符串拼接 —— 非法 key 只会命中空集,
     * 不构成注入面。key 为空 (未选) 时整条条件不追加。
     *
     * @param bucketCase {@link HostBucketSql} 里的 CASE 表达式 (与工作台分桶共用)
     * @param bucketKey  档位标识 (如 {@code 17_32} / {@code 100_200G} / {@code UNKNOWN}), 空则不加条件
     */
    private static void applyBucket(LambdaQueryWrapper<Host> wrapper, String bucketCase, String bucketKey) {
        if (bucketKey == null || bucketKey.isBlank()) return;
        wrapper.apply(bucketCase + " = {0}", bucketKey.trim());
    }

    @Override
    public Map<String, List<String>> mapLabelIds(List<String> hostIds) {
        if (hostIds == null || hostIds.isEmpty()) return Map.of();
        // 批量查询避免 N+1: 一次 IN 查询 + 内存分组 (host_id -> label_id 列表)
        Map<String, List<String>> result = new HashMap<>();
        for (HostLabelRelation r : labelRelationMapper.selectByHostIds(hostIds)) {
            result.computeIfAbsent(r.getHostId(), k -> new ArrayList<>()).add(r.getLabelId());
        }
        return result;
    }

    @Override
    public Map<String, String> mapIpsByIds(List<String> hostIds) {
        if (hostIds == null || hostIds.isEmpty()) return Map.of();
        // 轻量投影 (id+ip) + 一次 IN; 已删主机不在结果里 = 调用方 fail-soft
        return list(new LambdaQueryWrapper<Host>()
                .select(Host::getId, Host::getIp)
                .in(Host::getId, hostIds)).stream()
                .collect(Collectors.toMap(Host::getId, Host::getIp));
    }

    @Override
    public List<String> listHostIdsByLabelIds(List<String> labelIds) {
        if (labelIds == null || labelIds.isEmpty()) return List.of();
        return labelIds.stream()
                .flatMap(labelId -> labelRelationMapper.selectHostIdsByLabelId(labelId).stream())
                .distinct()
                .toList();
    }

    // ============== 私有方法 ==============

    private void assignLabels(String hostId, List<String> labelIds) {
        Instant now = Instant.now();
        List<HostLabelRelation> list = labelIds.stream()
                .distinct()
                .map(lid -> {
                    HostLabelRelation r = new HostLabelRelation();
                    r.setHostId(hostId);
                    r.setLabelId(lid);
                    r.setCreateTime(now);
                    return r;
                })
                .toList();
        labelRelationMapper.batchInsert(list);
    }
}