# 贡献指南

感谢你愿意花时间改进 StonePlus。

[English](./CONTRIBUTING.en.md) | 中文

## 开发环境

| 依赖 | 版本 | 说明 |
|---|---|---|
| JDK | 21（最低） | 代码用了 `case null` 这类 switch 模式匹配，21 才正式，17 编不过 |
| Maven | 3.9+ | |
| MySQL | ≥ 5.7.8（建议 8.0） | 集成测试需要；JSON 列类型要 5.7.8+。5.7 已 EOL，生产建议 8.0 |
| Node / pnpm | Node ≥ 20 / pnpm 10 | 只在构建前端时需要 |

> MySQL 5.7 与 8.0 的默认 collation 不同（`utf8mb4_general_ci` vs `utf8mb4_0900_ai_ci`），迁移脚本不指定 collation，跨版本建出来的库在大小写比较上行为有差异。

## 跑起来

```bash
# 后端（dev profile 带内置 AES key 与本地数据库默认值，可直接起）
mvn spring-boot:run -Dspring-boot.run.profiles=dev

# 前端（独立 dev server，默认 5173）
cd stonePlusWeb && pnpm install && pnpm dev

# 只跑单元测试（不需要 MySQL）
mvn test

# 全量验证（单元测试 + 集成测试，需要本地 MySQL）
mvn verify
```

## 提交前请确认

1. `mvn test` 全绿（集成测试另需 MySQL，可只跑 `mvn test` 提交）
2. 改动涉及的模块，如果 `code-index/` 里有对应文档，同步更新（仓库用 `code-index/` 作为代码索引，改完跑 `bash code-index/tools/verify.sh` 检查是否脱节）
3. 后端接口有变更时，重跑 `pnpm gen:api` 并提交 `stonePlusWeb/src/api/schema.d.ts`
4. 不要提交任何真实凭据、内网地址、本机路径

## 提交信息

用 conventional commits：

```
feat: 新增 XX 功能
fix: 修复 XX 问题
docs: 补充 XX 文档
refactor: 重构 XX
test: 补 XX 测试
chore: 杂项
```

## 提问

不确定的地方先开 issue 讨论，别直接改。涉及设计取舍（尤其是"要不要加一个 Agent"这类根本性问题）的改动，请先说明动机再提 PR。

## 行为准则

请以对社区友善的方式交流，不进行人身攻击。
