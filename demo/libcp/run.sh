#!/usr/bin/env bash
# 以 lib 分离形态启动演示服务（等价 README 里的 java -cp 命令）。
# 主 jar 名随 pom <version> 变（target/demo-libcp-<version>.jar），默认自动选 mtime 最新一个；
# lib/ 为当前构建的依赖（stripVersion，文件名不带版本号，跨发版稳定）。
# 可用 JAR=/path/to/xxx.jar 指定，其余参数透传（如 --server.port=8080）。
set -euo pipefail
DIR="$(cd "$(dirname "$0")" && pwd)"
JAR="${JAR:-$(ls -t "$DIR"/target/demo-libcp-*.jar 2>/dev/null | head -1)}"
[ -n "$JAR" ] || { echo "未找到 target/demo-libcp-*.jar，请先执行 mvn package" >&2; exit 1; }
echo "jar: $JAR"
exec java -cp "$JAR:$DIR/target/lib/*" io.github.alablan.stoneplus.demo.libcp.LibCpDemoApplication "$@"
