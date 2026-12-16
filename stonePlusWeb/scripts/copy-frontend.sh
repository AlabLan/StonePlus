#!/usr/bin/env bash
# ============================================================================
# DEPRECATED 2026-09-08
#
# fatjar 打包已改由 Maven 统一驱动, 一条命令搞定:
#     cd <项目根> && mvn clean package -DskipTests
#
# Maven 在 prepare-package 阶段依次跑:
#     maven-clean-plugin   清 target/classes/static
#     exec-maven-plugin    pnpm install + pnpm build (在 stonePlusWeb/ 下)
#     resources-plugin     dist/ → target/classes/static
# 随后 spring-boot repackage 打进 BOOT-INF/classes.
#
# 配置见 pom.xml 的 <frontend.dir>.
#
# 本脚本不再参与构建. 现在再跑它只会往已被忽略的 src/main/resources/static/
# 里塞文件 (不会进 fatjar), 属于无效操作. 保留仅为需要单独拷产物时的参考.
# ============================================================================
#
# 原用途: 把前端构建产物拷贝到后端 src/main/resources/static/, 供 mvn package 打入 fatjar.
#
# 用法:
#   ./scripts/copy-frontend.sh            # 拷贝 dist/ → ../src/main/resources/static/
#   ./scripts/copy-frontend.sh --clean    # 拷贝前先清空目标目录 (避免遗留旧 chunk)
set -euo pipefail

echo "[DEPRECATED] 本脚本已于 2026-09-08 废弃 — fatjar 打包请用: cd <项目根> && mvn clean package -DskipTests (Maven 自动驱动前端构建)" >&2
echo "[DEPRECATED] 继续拷只会污染 src/main/resources/static/, 不会进 fatjar。" >&2

SCRIPT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
ROOT_DIR="$(cd "$SCRIPT_DIR/.." && pwd)"
BACKEND_STATIC="$ROOT_DIR/../src/main/resources/static"
SRC_DIR="$ROOT_DIR/dist"

CLEAN=0
for arg in "$@"; do
  case "$arg" in
    --clean) CLEAN=1 ;;
    -h|--help) sed -n '2,25p' "$0"; exit 0 ;;
    *) echo "Unknown arg: $arg" >&2; exit 2 ;;
  esac
done

if [[ ! -d "$SRC_DIR" ]]; then
  echo "[ERR] 找不到 $SRC_DIR, 请先 pnpm build" >&2
  exit 1
fi

if [[ ! -d "$BACKEND_STATIC" ]]; then
  mkdir -p "$BACKEND_STATIC"
fi

if [[ "$CLEAN" == "1" ]]; then
  echo "[..] 清空 $BACKEND_STATIC"
  find "$BACKEND_STATIC" -mindepth 1 -delete
fi

echo "[..] 拷贝 $SRC_DIR → $BACKEND_STATIC"
cp -R "$SRC_DIR/." "$BACKEND_STATIC/"

FILE_COUNT=$(find "$BACKEND_STATIC" -type f | wc -l | tr -d ' ')
echo "[OK] 完成, 共 $FILE_COUNT 个文件; 现在 cd .. && mvn package -DskipTests 即可出 fatjar"
