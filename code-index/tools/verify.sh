#!/usr/bin/env bash
# StonePlus code-index 一致性自检
# 用法：bash code-index/tools/verify.sh
# 退出码 0 = 全部通过；1 = 有问题

set -uo pipefail

CI_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
README="$CI_DIR/README.md"
MAX_KB=60
fail=0

echo "=== code-index 自检 ==="
echo "目录: $CI_DIR"
echo

# ---------------------------------------------------------------- 1. L1/L2 文件是否都在路由表里
echo "[1/5] 检查每个索引文件都被 README 路由表收录 ..."
missing_in_readme=0
for f in "$CI_DIR"/backend/*.md "$CI_DIR"/frontend/*.md "$CI_DIR"/crosscutting/*.md; do
  [ -e "$f" ] || continue
  base="$(basename "$f")"
  if ! grep -q "$base" "$README"; then
    echo "    ✗ 未在 README 中收录: ${f#$CI_DIR/}"
    missing_in_readme=$((missing_in_readme + 1))
  fi
done
if [ "$missing_in_readme" -eq 0 ]; then
  echo "    ✓ 全部已收录"
else
  fail=1
fi
echo

# ---------------------------------------------------------------- 2. 死链检查
echo "[2/5] 检查 markdown 链接是否指向存在的文件 ..."
dead=0
while IFS= read -r src; do
  dir="$(dirname "$src")"
  # 取出 ](target) 形式的目标
  grep -o '](\([^)]*\))' "$src" 2>/dev/null | sed 's/^](//; s/)$//' | while IFS= read -r target; do
    case "$target" in
      http://*|https://*|mailto:*|'#'*|'') continue ;;
    esac
    # 去掉锚点
    target="${target%%#*}"
    [ -z "$target" ] && continue
    if [ ! -e "$dir/$target" ]; then
      echo "    ✗ 死链: ${src#$CI_DIR/} -> $target"
      echo "$target" >> "$CI_DIR/tools/.dead.$$"
    fi
  done
done < <(find "$CI_DIR" -name '*.md' -not -path "$CI_DIR/tools/*")
if [ -f "$CI_DIR/tools/.dead.$$" ]; then
  dead=$(wc -l < "$CI_DIR/tools/.dead.$$" | tr -d ' ')
  rm -f "$CI_DIR/tools/.dead.$$"
fi
if [ "${dead:-0}" -eq 0 ]; then
  echo "    ✓ 无死链"
else
  echo "    ✗ $dead 条死链"
  fail=1
fi
echo

# ---------------------------------------------------------------- 3. 体量检查
echo "[3/5] 体量分布（阈值 ${MAX_KB} KB） ..."
oversized=0
while IFS= read -r f; do
  kb=$(( $(wc -c < "$f") / 1024 ))
  if [ "$kb" -gt "$MAX_KB" ]; then
    echo "    ⚠ 超过 ${MAX_KB}KB: ${f#$CI_DIR/} (${kb} KB)"
    oversized=$((oversized + 1))
  fi
done < <(find "$CI_DIR" -name '*.md' -not -path "$CI_DIR/tools/*")
if [ "$oversized" -eq 0 ]; then
  echo "    ✓ 无超限文件"
else
  echo "    ⚠ $oversized 个文件超限（考虑再拆）"
fi
echo
echo "    文件数与体量:"
find "$CI_DIR" -name '*.md' -not -path "$CI_DIR/tools/*" | while IFS= read -r f; do
  printf "      %-52s %5d KB\n" "${f#$CI_DIR/}" "$(( $(wc -c < "$f") / 1024 ))"
done
echo

# ---------------------------------------------------------------- 4. 覆盖率检查
echo "[4/5] 检查顶层代码包是否都有归属的索引文件 ..."
pkg_missing=0
for d in "$CI_DIR"/../src/main/java/io/github/alablan/stoneplus/*/; do
  [ -d "$d" ] || continue
  pkg="$(basename "$d")"
  found=0
  for f in "$CI_DIR"/backend/*.md; do
    grep -q "\`$pkg/\`" "$f" && found=1 && break
  done
  if [ "$found" -eq 0 ]; then
    echo "    ✗ 后端包未归属任何索引文件: $pkg/"
    pkg_missing=$((pkg_missing + 1))
  fi
done
for d in "$CI_DIR"/../stonePlusWeb/src/*/; do
  [ -d "$d" ] || continue
  pkg="$(basename "$d")"
  [ "$pkg" = "test" ] && continue
  found=0
  for f in "$CI_DIR"/frontend/*.md; do
    # 前端目录名以单词形式出现即算覆盖（styles/ 这类纯样式目录不含反引号包名）
    grep -qw "$pkg" "$f" && found=1 && break
  done
  if [ "$found" -eq 0 ]; then
    echo "    ✗ 前端目录未归属任何索引文件: $pkg/"
    pkg_missing=$((pkg_missing + 1))
  fi
done
if [ "$pkg_missing" -eq 0 ]; then
  echo "    ✓ 全部代码包均有归属"
else
  fail=1
fi
echo

# ---------------------------------------------------------------- 5. 根目录入口文件（AGENTS.md 主 / CLAUDE.md 壳）
echo "[5/5] 检查根目录入口文件（AGENTS.md 主 / CLAUDE.md 壳）..."
AGENTS_MD="$CI_DIR/../AGENTS.md"
CLAUDE_MD="$CI_DIR/../CLAUDE.md"
entry_fail=0

if [ ! -f "$AGENTS_MD" ] || [ ! -f "$CLAUDE_MD" ]; then
  echo "    ✗ 缺少入口文件（AGENTS.md / CLAUDE.md）"
  entry_fail=1
else
  # 5a. CLAUDE.md 必须是指向 AGENTS.md 的主从式壳
  if grep -q 'AGENTS.md' "$CLAUDE_MD" && grep -q '唯一真相源' "$CLAUDE_MD"; then
    c_lines=$(wc -l < "$CLAUDE_MD" | tr -d ' ')
    a_lines=$(wc -l < "$AGENTS_MD" | tr -d ' ')
    if [ "$c_lines" -lt "$a_lines" ]; then
      echo "    ✓ CLAUDE.md 为壳 ($c_lines 行 < AGENTS.md $a_lines 行)，指向 AGENTS.md"
    else
      echo "    ✗ CLAUDE.md ($c_lines 行) 不得长于 AGENTS.md ($a_lines 行)——正文只在 AGENTS.md"
      entry_fail=1
    fi
  else
    echo "    ✗ CLAUDE.md 未指向 AGENTS.md（应声明其为唯一真相源）"
    entry_fail=1
  fi

  # 5b. 两个入口文件的 Agent-Specific Notes 条目必须符合固定格式
  for f in "$AGENTS_MD" "$CLAUDE_MD"; do
    in_notes=0
    bad=0
    while IFS= read -r line; do
      case "$line" in
        *'Agent-Specific Notes'*) in_notes=1; continue ;;
      esac
      if [ "$in_notes" -eq 1 ]; then
        case "$line" in
          '## '*) in_notes=0 ;;
          '- '*)
            printf '%s\n' "$line" | grep -qE '^- \*\*\[[^]]+\]\*\*' || {
              echo "    ✗ ${f##*/} 专属条目格式不符（须为 - **[工具名]** …）: $line"
              bad=$((bad + 1))
            }
            ;;
        esac
      fi
    done < "$f"
    [ "$bad" -gt 0 ] && entry_fail=1
  done
  [ "$entry_fail" -eq 0 ] && echo "    ✓ 专属条目格式全部合规"

  # 5c. 入口文件 markdown 链接死链检查（相对仓库根）
  dead=0
  while IFS= read -r target; do
    case "$target" in
      http://*|https://*|mailto:*|'#'*|'') continue ;;
    esac
    target="${target%%#*}"
    [ -z "$target" ] && continue
    if [ ! -e "$CI_DIR/../$target" ]; then
      echo "    ✗ 入口死链: $target"
      dead=$((dead + 1))
    fi
  done < <(grep -ho '](\([^)]*\))' "$AGENTS_MD" "$CLAUDE_MD" 2>/dev/null | sed 's/^](//; s/)$//')
  if [ "$dead" -eq 0 ]; then
    echo "    ✓ 入口文件无死链"
  else
    entry_fail=1
  fi
fi
if [ "$entry_fail" -ne 0 ]; then
  fail=1
fi
echo

echo "=== 结果 ==="
if [ "$fail" -eq 0 ]; then
  echo "✓ 全部通过"
else
  echo "✗ 存在问题，请修复后重跑"
fi
exit "$fail"
