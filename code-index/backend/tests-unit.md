# 后端测试 — 单元测试

> **代码位置**：`src/test/java/.../unit/` + 根包单测
> **职责**：无 Spring 容器的纯单元测试：命令构建器、解析器、脱敏链、筛选器、编解码工具。  
> **层级**：L1 模块索引 — 路由表见 [`../README.md`](../README.md)（L0）。本文件只记「源码里读不到的东西」：契约、不变量、坑。实现细节看源码。

---

## `src/test/` — 测试

> **分层约定**（按运行重量递增）：
>
> - `unit/` — 纯单测，无 Spring，毫秒级
> - `it/` — Spring + MyBatis + MockMvc IT，秒级，共享 `IntegrationTestBase`
> - `ssh/` — SSH 端到端（3 种模式：in-JVM sshd / sshd-test 容器 / 真实远端主机）
> - `e2e/` — 端到端业务链路
> - `schedule/` — Quartz 调度（unit + IT + E2E 混居）
> - `task/` — task 系统专属
> - `auth/`、`it/auth/`、`it/user/` — 鉴权 + RBAC
> - `host/`、`support/` — host 子包 + 测试基础设施
>
> **集成测试约定** + IntegrationTestBase 字段列表 + @AfterEach TRUNCATE 表 → `support/IntegrationTestBase.java` javadoc。

### 单元测试（`unit/`，无 Spring）

| 文件                                                                                                                                                                 | 作用                                                                                                                                                                                                                                                        |
| ------------------------------------------------------------------------------------------------------------------------------------------------------------------ | --------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------- |
| `unit/CannedCommandsTest.java`                                                                                                                                     | SSH 命令字面量常量正确性                                                                                                                                                                                                                                            |
| `unit/ChageOutputParserTest.java`                                                                                                                                  | `chage -l` 输出 → Instant 解析（含 **`ChineseOutput` 中文 locale 组**：全角冒号 / 「从不」/「10月 08, 2026」/ 年月日 / 标签整行锚定不误命中「在密码过期之前警告的天数」，2026-09-21）                                                                                                                       |
| `unit/CryptoUtilsTest.java`                                                                                                                                        | AES-128-CBC 加解密（含 PKCS5/7 padding）                                                                                                                                                                                                                        |
| `StonePlusStartupBannerTest.java`（根包 `io.github.alablan.stoneplus`，**不在 `unit/` 下** —— 需同包访问包级 `printStartupBanner`；用 `MockEnvironment` + 捕获 `System.out`，不启 Spring） | 启动横幅输出契约：默认 context-path 不产生 `//`（历史 bug）/ 自定义 context-path 拼进所有入口 / 绑具体地址时 Listen 与 URL 同步且去掉"所有网卡" / **安全项默认全开且一句 WARN 都不打**（历史 bug：无条件喊"鉴权已关闭"）/ 安全项关闭才告警且大小写不敏感 / 开关值非法退化为关而不抛异常 / AES key 只打掩码不打明文 / 带参 jdbc URL 折行且参数完整 / 五个分组标题齐全                  |
| `unit/FailureCategoryTest.java`                                                                                                                                    | cause-chain 分类工具；**DNS 解析失败 (`nonexistent.invalid`) 不做 IT**（2026-07-14 决策）——依赖本机 resolver 行为（dev 机 3s 内 SocketTimeout → CONNECT_TIMEOUT，公网 DNS 立即 NXDOMAIN → NETWORK_ERROR），环境不一致跑不出稳定结果；契约靠本测试 `classifyFromThrowableUnknownHost*` 用例（cause-chain + "Unknown host" 关键词匹配，毫秒级无网络依赖）保证，别加新 IT 测这个 |
| `unit/HostDefaultsTest.java`                                                                                                                                       | Host 实体默认值填充                                                                                                                                                                                                                                              |
| `unit/JsonUtilsTest.java`                                                                                                                                          | Jackson 配置正确性                                                                                                                                                                                                                                             |
| `unit/LabelNameUtilsTest.java`                                                                                                                                     | 标签名规范化 (trim + 小写, Locale.ROOT)                                                                                                                                                                                                                           |
| `unit/ProcessMatchCommandBuilderTest.java`                                                                                                                         | ps+grep 命令构建 (防自匹配 + DONE marker + **v2 grep -v 排除链 / 转义 / 单引号**) + **v3 隔位包 (2026-11-13): 性质断言 (命令零连续业务关键词片段) + 自匹配断言 (post-shell argv 编译 × bash 源文本 cmdline 匹配, 两者必须分开建模) + 非 ASCII 走 legacy 形态不回归基线 + v1↔v3 语义等价断言 (语料含阴性行 myappXjar/myXapp, 变异测试验证有牙齿)** + 监听端口: 命令常量 + parseListeningPorts (IPv4/IPv6/去重升序/表头与异常行跳过)                                                                                                                            |
| `unit/ProcessPatternSpecTest.java`                                                                                                                                 | **特征匹配 v2 spec 单测 (2026-09-22, 9 用例)**: 三组特征组装 / cwd 归一化 (去尾 `/` 根目录保留) / matchesCwd 前缀语义 (子目录命中 / 同级目录不命中 / realCwd 缺失不命中)                                                                                                                               |
| `unit/ProcessStartCommandBuilderTest.java`                                                                                                                         | start 命令构建 (setsid / heredoc 双路径); **2026-09-10: 调试启动重定向 + .bashrc 注入 (路径 1 wrapper / 路径 2 脚本首行, 仅一次) + 竞态修复 (自删 `rm -f -- "$0"` 首行, 无外层 trap/rm) + `debugLogPath` 剥尾部斜杠 (0-3 个 + 根目录) — 17 用例**                                                          |
| `unit/ProcessStopCommandBuilderTest.java`                                                                                                                          | **v4 2026-10-26 信号命令构建**: buildTermSignalCommand / buildKillSignalCommand (组信号 PGID==P / 单进程降级 / `|| true` 容错 / **无 bash -lc 包裹**—kill 无环境依赖) + buildCustomStopCommand (heredoc 落地 + .bashrc prelude + cd 部署目录 + **无内联升级无 echo 轨迹—升级在 JVM 侧**; 空白 execStop 抛错; 脚本命令不带 pgid) + `${MAIN_PID}` 替换 + pid null 抛错 |
| `unit/SystemdCommandsTest.java`                                                                                                                                    | systemd 命令构建 (探测永远无 sudo / 变更按账号类型三型) + `parseShowOutput` (Description 含 `=` / MainPID=0→null / not-found 仍解析) + **`mapState` 五分支 + 回归 unit 被删→UNTRACKED 绝不能是 STOPPED** + `isUnitUnmanageable` + `parseListUnits`/`parseListUnitFiles` + 注入防御 (unit 名字符集) |
| `unit/AccountTypeTest.java`                                                                                                                                        | AccountType 枚举 + privilege 排序 + canOperateOn 规则                                                                                                                                                                                                           |
| `unit/ResetExpiryOperationTest.java`                                                                                                                               | resetExpiry op 身份分层 + executor/operator 命名                                                                                                                                                                                                                |
| `unit/SshTaskPipelineConfigTypeMismatchTest.java`                                                                                                                  | Pipeline 入口 config type 早校验                                                                                                                                                                                                                               |
| `unit/AnsiEscapeFilterTest.java`                                                                                                                                   | **WebShell**: ANSI 转义剥离 4 状态机（GROUND/ESC/CSI/OSC），跨帧 + 单字符 ESC + BEL/ST 终止 OSC                                                                                                                                                                            |
| `unit/LineAccumulatorTest.java`                                                                                                                                    | **WebShell**: 切行语义（CRLF 归一 / 跨帧累积 / UTF-8 字符级退格 / Ctrl+C-U 清空当前行 / 控制字节不进命令 / TAB 保留）                                                                                                                                                                     |
| `unit/CommandExtractorTest.java`                                                                                                                                   | **WebShell**: 完整入站管道（ANSI 剥离→切行→脱敏→回调），重点覆盖 sudo -S 跨行密码脱敏 + 密码行不延续 + inline `-p` 密码 + 中文行 + 跨帧退格                                                                                                                                                         |
| `unit/RedactionChainTest.java`                                                                                                                                     | **WebShell**: 脱敏责任链全量应用（核心：sshpass+mysql 双密码命令两个都得抹掉，回归首命中即止 bug）+ idempotent 已脱敏文本无副作用 + 命令骨架保留                                                                                                                                                          |
| `unit/TerminalAuditServiceTruncateTest.java`                                                                                                                       | **WebShell**: 命令截断预算（短命令直存 / ASCII 超预算带后缀 / 中文按字符边界截断 / 超大配置钳到列容量=65535）                                                                                                                                                                                  |


---

## 相关文件

- 路由表：[`README.md`](../README.md)
- 后端测试 — 集成测试：[`tests-it.md`](tests-it.md)
- 后端测试 — 领域与链路测试：[`tests-domain.md`](tests-domain.md)
