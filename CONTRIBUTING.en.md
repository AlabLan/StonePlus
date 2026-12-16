# Contributing

Thanks for taking the time to improve StonePlus.

[中文](./CONTRIBUTING.md) | English

## Development Environment

| Dependency | Version | Notes |
|---|---|---|
| JDK | 21 (minimum) | The code uses switch pattern matching such as `case null`, which was only finalised in 21 — 17 won't compile it |
| Maven | 3.9+ | |
| MySQL | ≥ 5.7.8 (8.0 recommended) | Needed for integration tests; the JSON column type requires 5.7.8+. 5.7 is EOL, so use 8.0 in production |
| Node / pnpm | Node ≥ 20 / pnpm 10 | Only needed when building the front end |

> MySQL 5.7 and 8.0 have different default collations (`utf8mb4_general_ci` vs `utf8mb4_0900_ai_ci`). The migration scripts do not specify a collation, so databases created across versions behave differently in case-sensitive comparisons.

## Getting Started

```bash
# Back end (the dev profile has a built-in AES key and local database defaults, so it starts as-is)
mvn spring-boot:run -Dspring-boot.run.profiles=dev

# Front end (separate dev server, port 5173 by default)
cd stonePlusWeb && pnpm install && pnpm dev

# Unit tests only (no MySQL needed)
mvn test

# Full verification (unit + integration tests, needs a local MySQL)
mvn verify
```

## Before You Commit

1. `mvn test` passes (integration tests need MySQL separately; committing with only `mvn test` is fine)
2. If the modules you touched have corresponding docs under `code-index/`, update them too (the repo uses `code-index/` as its code index — run `bash code-index/tools/verify.sh` afterwards to check for drift)
3. If back-end APIs changed, re-run `pnpm gen:api` and commit `stonePlusWeb/src/api/schema.d.ts`
4. Do not commit any real credentials, internal network addresses or machine-specific paths

## Commit Messages

Use conventional commits:

```
feat: add XX feature
fix: fix XX issue
docs: add XX documentation
refactor: refactor XX
test: add XX tests
chore: miscellaneous
```

## Questions

If something is unclear, open an issue to discuss it before making changes. For changes involving design trade-offs — especially fundamental questions such as "should we add an Agent" — explain your motivation before opening a PR.

## Code of Conduct

Please communicate in a way that is friendly to the community and avoid personal attacks.
