# 工作台聚合与跨包常量 — `workbench/` + `support/`

> **代码位置**：`io.github.alablan.stoneplus.workbench` / `.support`
> **职责**：工作台五域一次性聚合统计；`support/` 是跨包共享常量与远端失败关键词判定。  
> **层级**：L1 模块索引 — 路由表见 [`../README.md`](../README.md)（L0）。本文件只记「源码里读不到的东西」：契约、不变量、坑。实现细节看源码。

---

## `support/` — 跨包共享常量与判定

> 原索引只在包结构树里带过 `support/`，没有独立章节；这里补齐（源码：`io.github.alablan.stoneplus.support`）。

| 文件 | 作用 |
| --- | --- |
| `support/CannedCommands.java` | **in-JVM SSH 服务器的「罐头命令」工厂**（测试用，284 行）。把预设命令映射到 `(stdout, stderr, exitCode, sleepMs, disconnectMidway)`，让 Apache MINA sshd 立刻或延迟返回，JSch 客户端拿到与真实服务器一致的 SSH 协议响应。测试专用，**不参与生产链路**。 |
| `support/ItemTableConstants.java` | 跨包共享的 item 表列名常量（24 行）。`COMMAND_LOG = "command_log"` —— 4 个 op_item 表共用的 JSON 大字段列名。**Lambda 排除字面量在 4 个 Controller 6 处重复，易拼写漂移（`commandLog` / `command_log ` 多空格），故集中到此处**。刻意**不覆盖** `@TableField("command_log")` 注解（MyBatis-Plus 启动期反射读，改引用要重启 + 验证映射，收益小风险大）。 |
| `support/RemoteFailureKeywords.java` | 远端命令 stderr 的失败关键词判定（跨包共享，单一真相源）。集中多类语义，**各保留独立入口而不合并**：① `isSudoAuthFailure` — 登录已成功但 sudo 认证失败（密码错 / 要求其它认证方式）→ 直接归 AUTH_FAIL / 30_126，不再浪费降级链；② `isNotInSudoers` / `isRequireTty` / `isPasswordRequired` — sudo 其它三类拒绝消息，把用户引向正确的自救方向；③ `isChpasswdPolicyRejection` / `isChpasswdFailure` — chpasswd 被主机侧 PAM 密码策略拒绝，用于失败文案分派（要点明「主机策略比平台下限更严」）；④ `isChpasswdStdinMisaligned`（2026-12-04）— chpasswd 把「sudo 密码行」当输入行（`missing new password`）= sudo 实际免密没消费 stdin 首行，是「登记 SUDO_PASS 但远端实际 NOPASSWD」的铁证，供 changePassword / resetExpiry 的 sudo 喂法翻转重试判定。**只匹配英文关键词是刻意为之**：这些文案随远端 locale 本地化，主防线是命令层 `LC_ALL=C` 前缀。 |

### 工作台聚合 `workbench/` (五域总体统计)

> **核心设计**: 单一接口 `GET /workbench/overview` 返回首页五块面板 (主机 / SSH账号 / 进程纳管 / systemd 纳管 / 任务) 全部总体统计 — 一次请求整页渲染, 不拆多接口. 各域只回「总量 + 分布 map」, **KPI 归类由前端从分布中取** (如服务 KPI: 运行中=ACTIVE/RUNNING / 待处理=READY+UNTRACKED / 异常=FAILED; DRAFT+STOPPED 由环形图兜底).
>
> **不变量: 临期分桶四桶 + 快照可信度 (2026-11-20, D9)**。账号域 `ExpiryBucket` 为 **expired / stale / within7d / within30d 四桶互斥**: `stale` = 快照已过期但**不可信** (`last_check_category='AUTH_FAIL'` 或最近一条 EXPIRE_QUERY 历史 `result='FAILED'`), 对应列表页 D9「疑似过期(快照陈旧)」—— 密码被外部改后旧密码查不到新日期, 快照停在旧值, 到点会假报「已过期」。判定口径必须与前端 `utils/accountRisk.ts#isSnapshotUnreliable` 一致: **PASSWORD_EXPIRED 不算 stale**(主机实测真实过期)。`expiringWithin7d` KPI = `expired + within7d`, **不含 stale**。**SQL 坑**: `last_check_category` 为 NULL 时 `NULL = 'AUTH_FAIL'` 得 NULL 非 FALSE, `NOT(NULL)` 让 expired 桶漏算 → 必须 `COALESCE(col,'')='AUTH_FAIL'`。`WorkbenchOverviewIT.overview_expiryStaleBucket` 用 5 个账号锁四桶 + KPI 口径。生产每日 07:11 全量 getExpireTime 调度(V34)让查询失败信号保鲜。

| 文件                                                | 作用                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                   |
| ------------------------------------------------- | ------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------ |
| `workbench/controller/WorkbenchController.java`   | `/workbench/overview` 类级 `@RequiresPermission("workbench:view")`（2026-11-03 CASBIN 收口换芯）                                                                                                                                                                                                                                                                                                                                                                                                                                                                  |
| `workbench/service/IWorkbenchService.java` + impl | 组装五域: host (状态分布 + **六项采集资产维度分布** (厂商/发行版·版本/架构/核数桶/内存桶/磁盘桶) + 近 7 天新增趋势) + account (类型分布 + 临期分桶 + 检测快照 (复用 getCheckStats) + 账号密度 Top) + process (6 态分布 + 按主机 Top + 变更原因 Top) + **systemd (7 态分布 + 按主机 Top + 变更原因 Top, 与 process 段对称)** + task (状态/触发类型/作业类型分布 + 近 7 天趋势); 近 7 天按 UTC 补零保证 7 元素                                                                                                                                                                                                                                      |
| `workbench/dto/WorkbenchOverviewVO.java`          | 五段 record: `HostSection` (total + statusDistribution + **manufacturerDistribution / osVersionDistribution / archDistribution / coreBucketDistribution / memoryBucketDistribution / diskBucketDistribution** + createdTrend7d) / `AccountSection` (含 `ExpiryBucket`: expired/**stale**/within7d/within30d 四桶 + 并列的 `expiringWithin7d` 计数 = expired+within7d 不含 stale, 见上方 D9 不变量) / `ProcessSection` / **`SystemdSection` (total + stateDistribution 7 态 + topByHost + topChangeCodes)** / `TaskSection` + 顶层 `DayCount` / `NameCount`; 分布 key 为枚举 name (或采集原值 / ASCII 档位标识, 与 HTTP 出入参一致) |

**聚合 SQL** (各 Mapper 注解 `@Select`): `HostMapper.countGroupByStatus/countGroupByManufacturer/countGroupByOsVersion/countGroupByArch/countCoreBuckets/countMemoryBuckets/countDiskBuckets/countCreatedByDay` + `HostAccountMapper.countGroupByType/countExpiryBuckets/countTopByHostIp` + `ProcessManagedMapper.countGroupByState/countTopByHostIp/countTopChangeCodes` + **`SystemdServiceMapper.countGroupByState/countTopByHostIp/countTopChangeCodes` (镜像 process 段三个聚合)** + `TaskMapper.countGroupByStatus/countGroupByTriggerType/countGroupByOpName/countByDay`. 时间参数统一 "yyyy-MM-dd HH:mm:ss" UTC 字符串 (同 `aggregateCheckStats` 时区约定); 各 Mapper 的 `KeyCount/DayCount` 嵌套 record 无公共父类, Service 入口用泛型投影统一转内部 `Kc/Dc` 避免重载擦除冲突.

**主机采集维度分布的三条铁律** (改这几条 SQL 前必读):

1. **必须 `IFNULL(col,'UNKNOWN')`** — 未采集主机 (status=FAILED) 采集列全为 NULL, 而 MySQL 把 NULL 归为一组 ⇒ `key=null` 会直通 Service 的 `map.put(null,c)`, Jackson 序列化 Map 的 null key 不安全. 且"未采集"本身是**一档真实数据** (少了它分布之和 ≠ total)。
2. **分桶边界取在实测值空隙里, 不取标称值** — 采集值普遍偏离标称: `free -m` 的 MemTotal 恒为标称的 97.6%~~98.2% (64G→64265MB), 磁盘"标称 TB"是 10¹² 字节折 GiB 只有 93% (8TB 盘→74507600GB)。边界若取 65536/8192 会把 64G / 8T 的机器错分进下一档。档位由生产值域实测定: 核数 `≤16/17_32/33_48/49_72/GT72` (实测值域 16~~128, **没有小规格机**)、内存 `LT100G/100_200G/200_320G/320_450G/GT450G`、磁盘 `LT1T/1_10T/10_32T/32_64T/GT64T`。
3. **桶图顺序由前端固定数组决定** — MySQL `GROUP BY` 不保证顺序, 且按数量排序会打散"规格由小到大"的梯度 (那是这三张图唯一的阅读价值); 后端只保证 key 与 `constants/enums.ts` 的档位标识逐字一致 (`enums.test.ts` 逐字锁定这条接缝)。


---

## 相关文件

- 路由表：[`README.md`](../README.md)
- 平台基础（common / config / support）：[`platform.md`](platform.md)
- 主机资产域：[`host-asset.md`](host-asset.md)
- SSH 框架核心：[`ssh-core.md`](ssh-core.md)
