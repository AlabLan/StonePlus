# demo-fatjar —— 发版/回滚/服务集重启验证用最小服务（fatjar 形态）

给发版管理、回滚、服务集重启验证当"靶子"用的最小 Spring Boot 服务：
启动后随机监听端口，`GET /ok` 返回 `ok`。

## 构建

```bash
# 需要 JDK 21 + Maven 3.9+（JAVA_HOME 指向你的 JDK 21）
mvn -f demo/fatjar/pom.xml clean package -DskipTests
```

产物：`target/demo-fatjar-<version>.jar`（当前 `demo-fatjar-1.0.0.jar`）——
spring-boot repackage 过的可执行 fatjar，依赖全部内嵌，单文件分发。
**文件名随 pom `<version>` 变**：发版工具可用 `demo-fatjar-*.jar` 这类 pattern
匹配 / 备份多版本产物（同目录的 `*.jar.original` 是 repackage 前的原始 jar，写 pattern 时注意区分）。

## 启动

```bash
java -jar target/demo-fatjar-1.0.0.jar
# 固定端口（可选）
java -jar target/demo-fatjar-1.0.0.jar --server.port=8080
# 或者用脚本（自动选 target 下 mtime 最新的 demo-fatjar-*.jar；JAR=xxx.jar 可指定）
./run.sh
```

## 验证

启动日志里有一行固定格式（`grep DEMO-READY` 即可拿到端口）：

```
DEMO-READY service=demo-fatjar port=57432 health=/ok
```

```bash
curl http://127.0.0.1:<port>/ok   # -> ok
```

## 形态说明（发版工具视角）

- 升级 / 回滚 = 整体替换单个带版本号的 jar；旧版本 jar 就是天然的备份文件，
  可按 `demo-fatjar-*.jar` pattern 匹配清理 / 回滚。
