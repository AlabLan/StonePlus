#!/usr/bin/env bash
# 启动 fatjar 形态演示服务。
# 产物名随 pom <version> 变（target/demo-fatjar-<version>.jar），
# 默认自动选 target 下 mtime 最新的 demo-fatjar-*.jar（*.jar.original 不会命中）；
# 可用 JAR=/path/to/xxx.jar 指定，其余参数透传给 java（如 --server.port=8080）。
set -euo pipefail
DIR="$(cd "$(dirname "$0")" && pwd)"
JAR="${JAR:-$(ls -t "$DIR"/target/demo-fatjar-*.jar 2>/dev/null | head -1)}"
[ -n "$JAR" ] || { echo "未找到 target/demo-fatjar-*.jar，请先执行 mvn package" >&2; exit 1; }
echo "jar: $JAR"
exec java -jar "$JAR" "$@"
