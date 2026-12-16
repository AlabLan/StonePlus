# StonePlus v0.1.0 首发 Release Notes 草稿

> 本文件在 `docs/` 下，**会随仓库入库**（只有 `docs/local/` 下的本地工作稿不入库）。
> 用途：仓库建好后打 tag 发第一个 GitHub Release 时，把下面正文粘进 Release 说明。
> 之后每个版本在 GitHub Releases 上写，或者用 GitHub 自动生成 release notes（基于 tag + PR 标题）。

---

## StonePlus v0.1.0

首个公开版本。

### 新增

- 纯 SSH 的主机运维管理平台：被纳管主机零安装，不装 Agent、不装守护进程
- 进程纳管：按命令行特征 + 工作目录匹配进程，重启换 PID 后自动重绑
- 定时探活：进程消失自动标记，PID 变化自动重绑
- 进程启停、systemd 服务管理
- 文件管理与在线编辑、文件分发（Excel 模板 → 预检 → 打包 → 传输 → 校验 → 原子落位）
- 服务发版与回滚
- 拓扑模型：集群 × 逻辑服务矩阵 + 实例归属 + 业务域
- 用户与 RBAC 权限体系（jCasbin）
- WebShell 交互式终端
- 命令级审计与敏感信息脱敏
- 中英文双语文档、前端 API 类型由后端 OpenAPI 契约派生

### 值得注意的行为变更

- **AES 密钥启动期 fail-fast**：缺密钥 / 长度非 32 位 hex / 含非 hex 字符时后端直接拒绝启动，
  并在日志中给出原因与生成命令（此前要等到第一次加解密才报错，且看不出是"没配密钥"）。
  ⚠️ 升级到本版本前请先确认 `STONE_PLUS_AES_KEY` 已正确设置。
- **AES 密钥来源横幅**：启动时打印密钥来源（`env:` / `default(...)`），便于排查"换机器后密码解不开"。
- `CryptoUtils` 解析密钥前统一 trim，并对非 hex 字符显式报错（此前非法字符会被算成错位字节，
  表现为"能加密、能落库，但以后解不开"）。
- `pom.xml` 补齐开源元数据（url / licenses / developers / scm / issueManagement）。

### 环境变量契约

| 变量 | 说明 |
|---|---|
| `STONE_PLUS_DB_URL` | JDBC URL（prod 无默认值，必须注入） |
| `STONE_PLUS_DB_USER` | 数据库账号（dev 默认 `stone_plus`） |
| `STONE_PLUS_DB_PASSWORD` | 数据库密码（dev 默认 `stone_plus`） |
| `STONE_PLUS_AES_KEY` | AES-128-CBC 密钥，32 位 hex。prod 无默认值，缺则启动失败 |
