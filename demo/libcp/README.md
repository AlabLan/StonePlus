# demo-libcp —— 发版/回滚/服务集重启验证用最小服务（lib 分离形态）

与 `demo-fatjar` 行为完全一致（随机端口 + `GET /ok` 返回 `ok`），
区别是**依赖不打进主 jar**：主 jar 与 `lib/` 目录分离，用 `java -cp` 启动。

## 构建

```bash
# 需要 JDK 21 + Maven 3.9+（JAVA_HOME 指向你的 JDK 21）
mvn -f demo/libcp/pom.xml clean package -DskipTests
```

产物：

- `target/demo-libcp-<version>.jar`（当前 `demo-libcp-1.0.0.jar`）—— 只有本工程
  class 的普通 jar（**未** repackage）。**文件名随 pom `<version>` 变**，发版工具
  可按 `demo-libcp-*.jar` pattern 匹配 / 备份多版本产物。
- `target/lib/*.jar` —— 全部运行期依赖（`maven-dependency-plugin:copy-dependencies`，
  `stripVersion=true`：文件名不带版本号，跨发版稳定；想让 lib 也带版本号删掉该行即可）。

## 启动

```bash
java -cp "target/demo-libcp-1.0.0.jar:target/lib/*" io.github.alablan.stoneplus.demo.libcp.LibCpDemoApplication
# 或者用脚本（自动选 target 下 mtime 最新的主 jar；JAR=xxx.jar 可指定）
./run.sh
```

> mac/Linux classpath 分隔符是 `:`，Windows 是 `;`；
> `lib/*` 由 JVM 自己展开，整段参数要带引号，防止 shell 抢先展开。
> 注意主 jar 带版本号 ⇒ **每次发版 classpath 里的主 jar 路径要跟着版本号变**
> （发版工具拼启动命令时需替换版本段）。

## 验证

启动日志里有一行固定格式（`grep DEMO-READY` 即可拿到端口）：

```
DEMO-READY service=demo-libcp port=57433 health=/ok
```

```bash
curl http://127.0.0.1:<port>/ok   # -> ok
```

## 形态说明（发版工具视角）

- 业务代码升级 / 回滚 = 按版本号替换主 jar（`demo-libcp-<version>.jar`），`lib/` 不变；
  旧版本主 jar 就是天然备份，可按 `demo-libcp-*.jar` pattern 匹配。
- 依赖升级 = `lib/` 整目录一起换。
- 与 fatjar 形态的差异正是发版工具需要兼容的两种制品形态。
