<!--
这一段是给你（提 PR 的人）看的提示，GitHub 渲染时会隐藏。
写完请把整段提示删掉，保留正文和勾选项即可。
This guidance is for you, the PR author. GitHub hides it when rendering.
Delete this block when done; keep the sections and the checklist.
-->

## 改了什么，为什么 / What changed and why

<!--
一到三句话说清：这次改动做了什么、解决什么问题。
如果关联 issue，写上 Closes #123 或 Fixes #123。
In one to three bullets: what this change does and why.
Link the issue: Closes #123 / Fixes #123.
-->

## 怎么验证的 / How it was validated

<!--
你实际跑了什么？比如 `mvn test`、`pnpm build`、手工点了哪个页面。
没跑就直说没跑，不要编。
What did you actually run? `mvn test`, `pnpm build`, which screen you clicked.
If you did not run it, say so — do not make it up.
-->

## 提交前确认 / Before you submit

- [ ] `mvn test` 全绿 / `mvn test` passes
- [ ] 没提交任何真实凭据、内网地址、本机路径 / No real credentials, internal addresses or local paths committed
- [ ] 后端接口有变更时，已重跑 `pnpm gen:api` 并提交 `stonePlusWeb/src/api/schema.d.ts` / API changed: regenerated `schema.d.ts` via `pnpm gen:api`
- [ ] 改动涉及的模块，`code-index/` 里的对应文档已同步 / Updated the matching `code-index/` docs

<!--
勾选项是提醒，不是强制。
GitHub 的 PR 模板只有 Markdown 预填能力，没有字段级校验 —— 这几条被勾上不代表真的做了。
真正兜底的是 CI：`mvn test`、集成测试、前端类型检查都会在 PR 页面上跑，
合并前自己看一眼 Checks 是否全绿。

These checkboxes are a reminder, not enforcement.
GitHub PR templates are plain Markdown with no field validation, so a ticked box
proves nothing. CI is the real gate: `mvn test`, integration tests and the
frontend type check all run on the PR — check that Checks are green before merging.
-->
