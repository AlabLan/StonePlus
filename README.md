# StonePlus

![License](https://img.shields.io/badge/license-Apache%202.0-blue) &nbsp; ![Java](https://img.shields.io/badge/java-21-orange) &nbsp; ![Spring Boot](https://img.shields.io/badge/spring--boot-3.5.0-green) &nbsp; ![Vue](https://img.shields.io/badge/vue-3.5-42b883) &nbsp; ![Tests](https://img.shields.io/badge/tests-1256%20passing-brightgreen)

> **用 SSH 管住你所有 Linux 机器上的进程，不在被纳管主机上装任何东西。**
> 网页点一下就能探活、启停、发版、回滚。

[English](./README.en.md) | 中文

---

## 你现在大概是这样管进程的

- 进程挂了，一台台 `ssh` 上去 `ps` 找 PID、`kill`、重启
- 发版是 `scp` 传 jar、手工换文件、赌它能起来
- 想知道这批服务是死是活，只能一台台看
- 想查「昨天谁动过这台机器」，翻聊天记录

## 它替你把这几件事做了

**纳管一个进程，不用记 PID。** 你只告诉它「这个进程长什么样」——命令行特征加工作目录，
平台自己去远端找。进程重启换了 PID、机器重启了、jar 被替换了，它照样认得出来。

<div align="center">
<img src="./docs/assets/process-matching.svg" alt="StonePlus 进程纳管：认进程，不认 PID" width="800">
</div>

**被纳管主机上什么都不用装**，能 SSH 登录就行：不装 Agent、不装守护进程、不改目标机器配置，
防火墙只开 22 端口。

**它经过生产验证。** 功能与数据模型直接沿用一套真实运行过的运维平台。

## 它怎么找到你的进程

你现在找进程，多半是 `ps -ef | grep order-service | grep -v grep`，再照着 PID 去 `kill`。
它做的事一样，只是把那串命令搬到了网页上：**你只填「特征」，平台自己去目标机上跑 ps+grep，把找到的进程认下来**。

| 特征 | 你填什么 | 等价于你手敲的 |
|---|---|---|
| 命令行特征（必填，可填多条） | 命令行里**必须同时出现**的片段 | `ps -ef \| grep 片段A \| grep 片段B` |
| 排除特征（可选，可填多条） | 出现就当不是它 | `\| grep -v 片段` |
| 工作目录（可选） | 进程工作目录的路径前缀 | 你再 `ls -l /proc/<pid>/cwd` 人工确认的那一步 |

几个常见场景：

- 跑着 `java -jar /opt/app/order-service.jar` → 命令行特征填 `/opt/app/order-service.jar`
- 同一份 jar 跑了两份（8080 和 8081）→ 命令行特征填 `order-service.jar`，再把工作目录填 `/opt/app/order8081`，两个实例各管各的
- 你平时写的 `grep -v grep` 不用填：平台跑 ps 时自带防自匹配，`ps` 输出里不会出现平台自己的探测进程

<div align="center">
<img src="./docs/assets/process-feature-matching.svg" alt="StonePlus 进程特征匹配：手敲的 ps | grep 变成三行特征" width="800">
</div>

再高级一点的用法：

- **实时试匹配**：填完特征可以立刻试跑一次，直接看命中几个候选；候选唯一就一键绑定，不唯一就列出候选（PID / 运行用户 / 工作目录 / 完整命令行 / 监听端口）让你挑一个。
- **绑定后不用再管 PID**：绑定时会记下进程的用户、工作目录、启动时间和完整命令行作为身份。进程没了会被自动标红；进程重启换了 PID，会按同一套特征自动重绑回去。
- **匹配是整行子串匹配，不是正则**：`myapp.jar` 里的 `.` 只当普通字符（平台会自动转义），不会出现「正则太宽把别的进程也捞进来」的事。

## 界面预览

<div align="center">
<img src="./docs/assets/workbench-tm.png" alt="StonePlus 工作台" width="800">
</div>
<p align="center"><b>工作台</b> —— 总览所有纳管的资源。</p>


<div align="center">
<img src="./docs/assets/process-list-tm.png" alt="StonePlus 通用服务列表" width="800">
</div>
<p align="center"><b>通用服务</b> —— 所有纳管的服务一屏可见，状态、探活、启停都在表格里直接操作。</p>


<div align="center">
<img src="./docs/assets/process-detail-tm.png" alt="StonePlus 通用服务详情" width="800">
</div>
<p align="center"><b>服务详情</b> —— 一个服务认什么进程、跑在哪台机器、当前什么状态，集中在一页。</p>


<div align="center">
<img src="./docs/assets/process-identity-tm.png" alt="StonePlus 进程身份" width="800">
</div>
<p align="center"><b>进程身份卡</b> —— 认进程不认 PID 的底层证据：进程用户、工作目录、启动时间、完整命令行。下方展开的是采集来的进程画像 / 主机画像 / 环境变量。</p>

<details><summary>展开：进程扩展信息</summary>

<div align="center">
<img src="./docs/assets/process-extra-info-tm.png" alt="StonePlus 进程扩展信息" width="800">
</div>
<p align="center"><b>扩展信息卡：进程画像 / 主机画像 / 环境变量</b></p>

</details>


<div align="center">
<img src="./docs/assets/feature-matching-test-tm.png" alt="StonePlus 实时测试命中唯一进程" width="800">
</div>
<p align="center"><b>特征匹配</b> —— 填特征、实时试匹配、认进程不认 PID；候选不唯一时列出来让你挑。</p>


<div align="center">
<img src="./docs/assets/systemd-list-tm.png" alt="StonePlus systemd 服务" width="800">
</div>
<p align="center"><b>systemd 服务</b> —— 纳管已有的 systemd 单元，启停、看状态、定时重启，和通用服务一套用法。</p>


<div align="center">
<img src="./docs/assets/topology-service-view-tm.png" alt="StonePlus 服务台账·服务集视角" width="800">
</div>
<p align="center"><b>服务集视角</b>（默认入口）—— 集群 × 服务集矩阵，一眼看清哪套集群上跑着哪些服务。下方展开集群视角与发布单元下钻。</p>

<details><summary>展开：台账的集群视角与发布单元</summary>

<div align="center">
<img src="./docs/assets/topology-cluster-view-tm.png" alt="StonePlus 服务台账·集群视角" width="800">
</div>
<p align="center"><b>集群视角</b></p>

<div align="center">
<img src="./docs/assets/topology-cell-tm.png" alt="StonePlus 服务台账·发布单元" width="800">
</div>
<p align="center"><b>发布单元下钻</b></p>

</details>


<div align="center">
<img src="./docs/assets/release-list-tm.png" alt="StonePlus 发版列表" width="800">
</div>
<p align="center"><b>发版列表</b> —— 四步向导：选制品、定范围、落位与预演、按发布单元冻结执行。下方展开发布单详情（每批进度与行状态）。</p>

<details><summary>展开：发版详情</summary>

<div align="center">
<img src="./docs/assets/release-detail-tm.png" alt="StonePlus 发版详情" width="800">
</div>
<p align="center"><b>发版详情</b></p>

</details>


<div align="center">
<img src="./docs/assets/restart-list-tm.png" alt="StonePlus 服务重启" width="800">
</div>
<p align="center"><b>重启界面</b> —— 按服务集滚动重启：定范围、按发布单元冻结执行。</p>

## 还能顺手做这些

| 它能替你做的 | 说明 |
|---|---|
| 进程启停 | 网页点一下，不用 ssh 上去敲命令 |
| 批量操作 | 一次选中 N 个进程同时启停 |
| 文件分发 | Excel 填好机器和路径一键分发，带 MD5 校验和自动备份 |
| 发版与回滚 | 传制品、选范围、滚动发布，出问题一键回滚 |
| 服务台账 | 集群 × 服务矩阵，哪台机器跑哪个服务一目了然 |
| systemd 管理 | 纳管已有的 systemd 服务，启停、看状态、定时重启 |
| 浏览器终端 | 网页里直接开 SSH，命令留审计，敏感输出自动脱敏 |
| 账号治理 | 密码到期提醒、延期、批量改密 |
| 权限与审计 | 12 个角色 × 43 个权限点，谁干了什么查得到 |

## 和 Portainer / Supervisor / pm2 怎么选

| | StonePlus | Portainer CE | Supervisor | pm2 |
|---|---|---|---|---|
| 管什么 | 任意二进制进程 | Docker 容器 | 自己注册的子进程 | Node.js 进程 |
| 跨主机 | ✅ 原生 | ❌ CE 限本机 | ❌ 本机 | ❌ 本机 |
| 怎么接入 | ✅ 纯 SSH，零 Agent | 要 Docker + Agent 容器 | 要装 supervisord | 要装 pm2 daemon |
| Web 界面 | ✅ 自带 | ✅ 自带 | 需第三方 | 需第三方 |
| 权限 | ✅ 12 角色 × 43 权限点 | 粗粒度，团队级要买 Business | 无 | 无 |
| 文件分发 | ✅ | ❌ | ❌ | ❌ |
| 发版回滚 | ✅ | ❌ | ❌ | ❌ |

- 应用已经全部容器化 → **Portainer CE**
- 只管一台机器上的几个后台脚本 → **Supervisor**
- 技术栈全是 Node.js → **pm2**
- 存量机器、没容器化、技术栈混着跑 → **StonePlus**

一句话：StonePlus 不是用来替代 Portainer 的，是用来替代「ssh 敲命令 + scp 传文件」那套手工流程的。

## 跑起来

需要 JDK 21、Maven 3.9+、MySQL ≥ 5.7.8（建议 8.0）。请自行确保 `mvn` 可用且 `JAVA_HOME` 指向 JDK 21——脚本与构建不做路径兜底，配错了让 Maven 报原始错误更易定位。

```bash
# 完整版（带 Web 控制台），需要 Node ≥ 20 和 pnpm
mvn clean package -DskipTests

# 或者只出后端，不装 Node / pnpm 也能构建
mvn clean package -DskipTests -Pskip-frontend

# 建一个空库（表结构自动迁移），注入环境变量后启动
export STONE_PLUS_DB_URL="jdbc:mysql://127.0.0.1:3306/stone_plus?useSSL=false&allowPublicKeyRetrieval=true"
export STONE_PLUS_DB_USER="your_user"
export STONE_PLUS_DB_PASSWORD="your_password"
export STONE_PLUS_AES_KEY="<你在下面生成并存好的那把密钥>"
java -jar target/stone-plus.jar --spring.profiles.active=prod
```

**AES 密钥只生成一次，之后一直用同一把。** 首次部署时生成一次，然后立刻抄进密码管理器或配置中心：

```bash
openssl rand -hex 16     # 输出是 32 位 hex，把它当成密码保管，不要每次启动都重新生成
```

### 跑测试

测试需要一个 MySQL 实例。复制模板并填自己的连接信息（该文件不入库）：

```bash
cp env/test.env.example env/test.local.env
$EDITOR env/test.local.env
```

然后用 `scripts/mvn-test.sh` 跑——它会读取 `env/test.local.env` 并把里面的变量导出给测试进程：

```bash
scripts/mvn-test.sh test        # 单元测试
scripts/mvn-test.sh verify      # 单元测试 + 集成测试（需 MySQL）
```

不想用脚本的话，手动导出同样有效：

```bash
set -a; source env/test.local.env; set +a
mvn test
```

打开 `http://127.0.0.1:8080`，第一次登录用超管账号：

- **首次启动会自动创建超管 `admin`**，随机密码写在 `logs/.admin-password`（只在第一次生成，登录后请立刻改掉）。
- 用超管进「用户管理」→ 审批注册申请，审批时**必须给申请人选角色**（不选 = 零权限账号；`ADMIN` 不能通过审批授予）。
- 新注册的用户默认是「待审核」：能登录，但一个权限都没有，直到被审批放行为 `ACTIVE` 并授予角色。

> `STONE_PLUS_AES_KEY` 用来加密存放主机密码，**一旦有数据加密过就再也不能换**：
> 换了密钥 → 库里所有主机密码密文当场作废（解不开，只能重新采集）；
> 密钥丢了 → 存量密码永远解不开；密钥泄露 → 等于所有主机密码泄露。
> 所以它要么放在密码管理器里单独备份一份，要么只写在一处（部署时写进 `conf/prod.env` 这类**不入库**的配置文件）。
> 没设它后端会**直接启动失败**（不是等第一次存密码才报错），日志里会写清原因和生成命令。

## 技术栈

Spring Boot 3.5 + JDK 21 后端，Vue 3.5 + Element Plus 前端，MySQL ≥ 5.7.8 存储，jCasbin 做权限，
Apache MINA SSHD + JSch 走 SSH，Quartz 做定时调度。后端 1256 个单元测试用例（另有 80 个集成测试类需 `mvn verify` + MySQL），前端 80 个单元测试文件（另有 4 个 Playwright 端到端用例文件）。

## 文档

- [`code-index/`](./code-index/README.md) —— 中文代码索引，按模块分层（backend / frontend / crosscutting）
- [`AGENTS.md`](./AGENTS.md) —— 构建与运行约定
- [`demo/fatjar/`](./demo/fatjar/)、[`demo/libcp/`](./demo/libcp/) —— 拿来试发版 / 回滚 / 重启的最小靶子服务
- [`CONTRIBUTING.md`](./CONTRIBUTING.md) —— 想改代码的话从这里开始
- [`SECURITY.md`](./SECURITY.md) —— 发现漏洞请私下报告，别开公开 issue
- [Releases](https://github.com/AlabLan/StonePlus/releases) —— 版本变更记录

## 许可

[Apache License 2.0](./LICENSE)

帮上忙的话，点个 ⭐ Star、提 Issue 或 PR 都很欢迎。
