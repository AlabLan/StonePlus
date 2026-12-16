package io.github.alablan.stoneplus.host.service;

import io.github.alablan.stoneplus.common.base.PageQuery;
import io.github.alablan.stoneplus.common.base.PageResult;
import io.github.alablan.stoneplus.common.enums.LabelMatchMode;
import io.github.alablan.stoneplus.host.dto.host.HostFilterOptionsVO;
import io.github.alablan.stoneplus.host.dto.operation.CollectionInfo;
import io.github.alablan.stoneplus.host.entity.CreatedSource;
import io.github.alablan.stoneplus.host.entity.Host;
import io.github.alablan.stoneplus.host.entity.HostStatus;
import io.github.alablan.stoneplus.ssh.core.FailureCategory;
import io.github.alablan.stoneplus.ssh.core.HostIdentity;

import java.util.List;
import java.util.Map;

/**
 * 主机 (机器身份) 服务.
 * <p>
 * 范围: 只负责机器本身 (ip/port/hostname/status 等). 账号管理由 {@code IHostAccountService} 承担.
 * <p>
 * 删除语义: 真删 + 业务层 cascade (删 host 前先删 host_account + host_label_relation).
 *
 * @author Yanglf
 */
public interface IHostService {

    /**
     * 按 ip upsert host 的结果.
     * <p>
     * {@code created=true} 表示本次调用新建了 host, {@code false} 表示命中已有 host.
     * 业务方用此信号决定是否触发后续动作 (如写 importRow.hostCreated / 跳过自动采集).
     */
    record UpsertResult(Host host, boolean created) {}

    /** 创建主机并可选打标签 */
    Host create(Host host, List<String> labelIds);

    /**
     * 按 ip upsert host (返回已有或新建的空壳 host).
     * <p>
     * 用于业务侧"按 ip 自动建 host" 场景 (单条快速建账号 / 批量导入).
     * 命中已有 host 时直接返回, 不修改任何字段.
     * <p>
     * 并发安全: 同时两个请求按同一 ip upsert, DB 唯一键兜底, 一个成功, 一个
     * 抛 {@code HOST_IP_DUPLICATE}. 调用方需要做好捕获.
     *
     * @param ip     主 IP (自然键)
     * @param source 新建 host 时的来源; null 时按 {@link CreatedSource#IMPORT} 处理
     * @return 命中 host 与是否新建标志
     */
    UpsertResult upsertByIp(String ip, CreatedSource source);

    /** 更新主机; labelIds 为 null 不动, 空数组清空 */
    Host update(Host host, List<String> labelIds);

    /** 真删主机, 业务层级联删除 host_account + host_label_relation */
    void delete(String id);

    /** SSH 框架回调: 通过 (ip, user) 找到 host 并真删 */
    void deleteByIdentity(HostIdentity identity);

    /** 通过主键查 (不存在抛 HOST_NOT_FOUND) */
    Host getById(String id);

    /**
     * 按 id 列表批量查 (宽容: 静默忽略已删除 ID, 不抛异常; selectBatchIds).
     * <p>
     * 区别于 {@link #getById} (严格语义). 定时调度路径专用: SPECIFY 部分 ID 已删 →
     * 过滤后跑剩下的, 定时任务重复执行特性不能因数据变化变僵尸.
     */
    List<Host> listByIds(List<String> hostIds);

    /** 通过 IP 查 (自然键) */
    Host getByIp(String ip);

    /** 列出所有启用主机 (status=UNVERIFIED 或 VERIFIED) */
    List<Host> list();

    /**
     * 列出所有"可采集"主机 (UNVERIFIED + VERIFIED + FAILED, 排除 DISABLED).
     * <p>
     * 与 {@link #list()} 的区别: 包含 FAILED — 采集失败不代表不可达 (可能只是账号/
     * 网络瞬态问题), 运维作业选机范围不应排除 FAILED 主机, 否则失败机器永远无法重采.
     * <p>
     * 用于 {@code /host/list/collectable} 运维作业选机 (单台 / 批量).
     */
    List<Host> listAllCollectable();

    /**
     * 列出需要采集的 host (UNVERIFIED + FAILED).
     * <p>
     * includeVerified=true 时再加 VERIFIED.
     * <p>
     * 用于 {@code /host/collect-info/all} 全量采的预估值, 排除 DISABLED.
     *
     * @param includeVerified 是否包含已 VERIFIED 的 host
     */
    List<Host> listAllNeedingCollection(boolean includeVerified);

    /**
     * 将 host 标记为 VERIFIED 并写入采集数据 {@link CollectionInfo}.
     * <p>
     * 状态机语义: {@code UNVERIFIED → VERIFIED} 或 {@code FAILED → VERIFIED} 的
     * 唯一实现入口. 调用方负责保证 {@code info} 已通过
     * {@code host.isInfoComplete()} 判定 (即基础 11 项非空).
     * <ul>
     *   <li>14 个字段原样覆盖写入 (允许 null 覆盖)</li>
     *   <li>设 status = {@link HostStatus#VERIFIED}</li>
     *   <li>{@code note} 为 null → 清空 {@code last_collect_error};
     *       {@code note} 非 null → 写入 (用于 tier2 DMI 部分缺失场景, 提示运维)</li>
     *   <li>host 不存在 → 抛 {@code BusinessException(HOST_NOT_FOUND)}</li>
     * </ul>
     *
     * @param id   host ID
     * @param info 采集结果 (含 14 个解析字段 + lastCollectedAt + lastCollectedByAccountId)
     * @param note 可选的运维提示; null = 清空 last_collect_error, 非 null = 写入该提示
     * @return 操作后的 host 实体
     */
    Host markVerified(String id, CollectionInfo info, String note);

    /**
     * 将 host 标记为 FAILED 并记录失败原因.
     * <p>
     * 状态机语义: 任意非 DISABLED 状态 → {@link HostStatus#FAILED} 的入口.
     * <strong>不修改采集数据字段</strong> (上一次成功的字段保留), 仅写 status +
     * {@code last_collect_error}.
     * <ul>
     *   <li>设 status = {@link HostStatus#FAILED}</li>
     *   <li>设 {@code last_collect_error} = error</li>
     *   <li>不修改 {@link CollectionInfo} 任何字段, 上一次成功采集的结果保持可见</li>
     *   <li>host 不存在 → 抛 {@code BusinessException(HOST_NOT_FOUND)}</li>
     * </ul>
     *
     * @param id    host ID
     * @param error 失败原因 (会写入 {@code last_collect_error}, VARCHAR(512))
     * @param cat   失败分类 (未持久化, 仅日志/监控可见)
     * @return 操作后的 host 实体
     */
    Host markFailed(String id, String error, FailureCategory cat);

    /**
     * 分页查询.
     * <p>
     * labelIds 多选标签筛选, {@code labelMatch} 控制语义: {@link LabelMatchMode#ANY} 并集
     * (历史 OR 行为, null 默认) / {@link LabelMatchMode#ALL} 交集 (同时含全部所选标签, 空集短路).
     * <p>
     * {@code keyword} 模糊匹配 ip / hostname / arch / 发行版 / 版本 (多字段 OR 必须整组包 {@code and()},
     * 否则状态筛选会被 SQL 的 AND 优先级吃掉 —— 详见实现注释).
     * <p>
     * 三个档位参数为空表示不筛; 取值必须是 {@code HostBucketSql} 里的档位 key
     * ({@code LE16} / {@code 100_200G} / {@code 1_10T} / {@code UNKNOWN} 等), 与工作台看板的分档
     * 共用同一份定义。传 {@code UNKNOWN} 即"只看未采集主机"。
     * <p>
     * {@code arch} / {@code osDistribution} / {@code osVersion} 是<b>精确等值</b>筛选 (不是模糊),
     * 取值来自 {@link #filterOptions()}; 发行版与版本两个参数成对使用 (都传才构成"uos 20"这个组合,
     * 只传其中一个也能筛)。空表示不筛 —— 与 {@code keyword} 的模糊匹配是两条并行的入口, 互不替代。
     */
    PageResult<Host> page(PageQuery query, String keyword, List<String> labelIds, HostStatus status,
                          LabelMatchMode labelMatch, String cpuBucket, String memoryBucket, String diskBucket,
                          String arch, String osDistribution, String osVersion);

    /**
     * 列表筛选下拉的候选值 (架构 / 发行版·版本).
     * <p>
     * 取值来自 {@code host} 表自身的 DISTINCT 值 —— 架构与发行版是<b>数据驱动</b>的选项
     * (新来一批别的架构就该出现在下拉里), 不像档位那样是固定常量数组, 所以必须由后端给。
     * 只返回真实采集到的值, {@code NULL} 一律排除。
     */
    HostFilterOptionsVO filterOptions();

    /**
     * 批量取 host → labelIds 映射 (分页/列表组装 VO 用, 避免 N+1).
     * <p>
     * 返回 {@code Map<hostId, List<labelId>>}; 无标签的 host 不出现, 调用方按需兜底.
     */
    Map<String, List<String>> mapLabelIds(List<String> hostIds);

    /**
     * 批量取 hostId → ip 映射 (进程/systemd VO 组装用, 避免 N+1).
     * <p>
     * 轻量投影只查 id+ip 两列; 已删除的 hostId 不出现在映射里, 调用方 get() 得
     * null 按 fail-soft 展示「未知主机」.
     */
    Map<String, String> mapIpsByIds(List<String> hostIds);

    /**
     * 按标签取 host id 列表 (OR 语义, 命中任一标签的主机, 并集去重).
     * <p>
     * 供按标签批量运维 (ops batch) 与定时调度 LABEL 模式解析目标用.
     */
    List<String> listHostIdsByLabelIds(List<String> labelIds);
}