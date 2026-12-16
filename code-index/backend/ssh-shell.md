# SSH 非交互命令会话 — `ssh/shell/`

> **代码位置**：`io.github.alablan.stoneplus.ssh.shell`
> **职责**：MINA SSHD 驱动的非交互命令会话（与 `terminal/` 的交互式 WebShell 是两套入口，别混了）。  
> **层级**：L1 模块索引 — 路由表见 [`../README.md`](../README.md)（L0）。本文件只记「源码里读不到的东西」：契约、不变量、坑。实现细节看源码。

---

### `ssh/shell/` — 交互式 Shell 子包（与 `ssh.core` 平级）

> **硬约束**：与 `ssh.core` 一致——**不可依赖任何业务包**（`host.*` / `user.*` / `terminal.*`）；授权 / 审计 / 配额等横向能力一律由上层 `terminal` 包通过 `OutputSink` / `SessionClosedListener` 回调注入，本包对审计**完全无感知**。  
> **语义正交**：`ssh.core` 是**请求-响应**（一次 `exec()` 拿回完整结果，面向批处理），本包是**双向字节流**（无"结束"概念，面向长会话）；如让 `ShellSession extends SshConnection` 会导致 `upload/download/portForward` 等十余方法被迫 `UnsupportedOperationException`，典型里氏替换违反+接口污染——故**平级不继承**。仅共用 `HostIdentity` / `SshException` / `CredentialProvider` 这几个与语义无关的基础设施。

| 文件                                     | 作用                                                                                                                                                                                                                                                                                                                                                                                                 |
| -------------------------------------- | -------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------- |
| `ssh/shell/ShellSession.java`          | **交互式 Shell 接口**（Adapter）：`id()` / `identity()` / `state()` / `start()` / `write(byte[], off, len)`（必须原始字节，UTF-8 永不在服务端被拆坏）/ `resize(cols, lines)`（缓存：浏览器常在 ACTIVE 之前就上报窗口尺寸）/ `onOutput(OutputSink)` / `onClosed(SessionClosedListener)` / `close(CloseReason)`（幂等，并发关闭靠 CAS 收口）                                                                                                                  |
| `ssh/shell/ShellState.java`            | **5 态状态机**（NEW / CONNECTING / ACTIVE / CLOSING / CLOSED），CAS 驱动——WS 关闭与 idle reaper 并发触发 `close()` 必须幂等                                                                                                                                                                                                                                                                                            |
| `ssh/shell/CloseReason.java`           | 结束原因枚举（直接落 `terminal_session.end_reason` 列）：CLIENT_CLOSE / IDLE_TIMEOUT / MAX_LIFETIME / REMOTE_EOF / CONNECT_FAILED / IO_ERROR / SERVER_SHUTDOWN / BACKPRESSURE；`isAbnormal()` 排除前两个，给审计列表高亮异常结束用                                                                                                                                                                                                 |
| `ssh/shell/PtyConfig.java`             | PTY 参数 record（term / columns / lines），容错构造：非法值回退默认（xterm-256color / 120 / 32）—— 列数错最多显示错位，不该让会话建立失败                                                                                                                                                                                                                                                                                                |
| `ssh/shell/OutputSink.java`            | `@FunctionalInterface` 出站数据消费者回调（带 offset/length，避免 Arrays.copyOfRange；实现不持引用——chunk 数组可能复用）；背压由实现方自己控制阻塞上限                                                                                                                                                                                                                                                                                        |
| `ssh/shell/SessionClosedListener.java` | `@FunctionalInterface` 关闭回调（reason + durationMs）；由状态机 CAS 保证**有且仅有一次回调**（审计落库闭环的关键）                                                                                                                                                                                                                                                                                                                |
| `ssh/shell/MinaShellSession.java`      | **Apache MINA SSHD 实现**：选 MINA 而非 JSch——PTY 一等公民（`setPtyType/Columns/Lines` 在 `open()` 前声明）/ 有 `sendWindowChange` / `sendSignal(UnixSignal)`（Ctrl+C 语义化）/ 算法现代（OpenSSH 7+ 不需手写 kex 白名单）/ 免读线程（`channel.setOut/setErr(OutputStream)` 让 MINA IO 线程泵进回调）；`state` 用 `AtomicReference<ShellState>` + CAS；resize 缓存（pendingColumns/pendingLines，浏览器常在 ACTIVE 前上报）；**不拥有 `SshClient`**（那是进程级单例，关闭会波及所有会话） |
| `ssh/shell/ShellSessionFactory.java`   | **Factory**（`@Component @ConditionalOnProperty(terminal.enabled, matchIfMissing=true)`）：取凭据（`CredentialProvider`，**不写入任何实例字段、不缓存明文密码**——`connectAndAuth` 调用期间局部变量，栈上现查现解密，避免 heap dump 泄漏）→ 建连 → 密码认证 → 装配 `MinaShellSession`；**认证失败必须显式 `quietlyClose` 半开 session**（半认证态连接不会自动回收，并发开终端时迅速堆积）                                                                                                      |
| `ssh/shell/package-info.java`          | 包级 javadoc（重申"平级且互不依赖"约束 + 线程模型 + 包约束）                                                                                                                                                                                                                                                                                                                                                             |


---

## 相关文件

- 路由表：[`README.md`](../README.md)
- SSH 框架核心：[`ssh-core.md`](ssh-core.md)
- WebShell 交互式终端：[`terminal.md`](terminal.md)
