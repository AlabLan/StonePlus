#!/usr/bin/env bash
# 带环境变量的 Maven 测试入口: source env 文件 → export → 跑 mvn
#
# 用法:
#   scripts/mvn-test.sh test                # = mvn test
#   scripts/mvn-test.sh verify              # = mvn verify (含 IT)
#   scripts/mvn-test.sh test -Dtest=SomeIT  # 参数原样透传
#   ENV_FILE=env/other.env scripts/mvn-test.sh test   # 换 env 文件
#
# env 文件默认 env/test.local.env (本机实际值, 不入库), 模板见 env/test.env.example.
# 文件不存在就跳过, 用 application-test.yml 的内置默认值.
#
# 前置条件 (JDK 21 / Maven 3.9+ / JAVA_HOME) 见 README, 本脚本不代为探测——
# JAVA_HOME 指到低版本 JDK 时, mvn 会直接报 "class file version 65.0 ... up to 52.0",
# 那就是 JAVA_HOME 没指到 JDK 21, 按报错改即可.
#
# 为什么需要这个脚本: Maven 不认 .env, 但 surefire/failsafe fork 出的 JVM
# 会继承父进程环境变量 —— 所以 source + export 之后, Spring 的 ${STONE_PLUS_*}
# 占位符就能拿到值. 脚本只是把这三行固化, 免得每次手动 export 漏变量.
set -euo pipefail
cd "$(dirname "$0")/.."

ENV_FILE="${ENV_FILE:-env/test.local.env}"
if [[ -f "$ENV_FILE" ]]; then
  set -a
  # shellcheck disable=SC1090
  source "$ENV_FILE"
  set +a
  echo "[mvn-test] 已加载 $ENV_FILE"
else
  echo "[mvn-test] 未找到 $ENV_FILE, 用 yml 默认值" >&2
fi

exec "${MVN:-mvn}" "${1:-test}" "${@:2}"
