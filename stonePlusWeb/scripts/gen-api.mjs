#!/usr/bin/env node
/**
 * gen:api — 带鉴权地从运行中的后端重生成 src/api/schema.d.ts.
 *
 * <p>/v3/api-docs 已收紧为 system:apidocs 权限点 (SPEC_PERMISSION_SYSTEM D14),
 * openapi-typescript 7.x 也移除了 CLI --headers, 故两段式:
 *   1. 用初始 ADMIN 凭据登录拿 token (logs/.admin-password, 或 env STONE_PLUS_ADMIN_PASSWORD)
 *   2. Bearer 下载 /v3/api-docs 到临时文件
 *   3. openapi-typescript 对本地文件生成
 *
 * 用法: pnpm gen:api  (后端必须先以 dev profile 起在 :8080)
 */
import { spawnSync } from 'node:child_process'
import { readFileSync, writeFileSync, mkdtempSync, rmSync } from 'node:fs'
import { tmpdir } from 'node:os'
import { dirname, join } from 'node:path'
import { fileURLToPath } from 'node:url'

const BASE_URL = process.env.STONE_PLUS_API_BASE ?? 'http://localhost:8080'
const webRoot = dirname(fileURLToPath(import.meta.url)) + '/..'
const outFile = join(webRoot, 'src/api/schema.d.ts')

function resolveAdminPassword() {
  if (process.env.STONE_PLUS_ADMIN_PASSWORD) return process.env.STONE_PLUS_ADMIN_PASSWORD
  // logs/.admin-password = "admin:<password>" (初始 ADMIN 种子凭据)
  const secretFile = join(webRoot, '../logs/.admin-password')
  const raw = readFileSync(secretFile, 'utf8').trim()
  const idx = raw.indexOf(':')
  if (idx < 0) throw new Error(`${secretFile} 格式非法 (期望 "admin:<password>")`)
  return raw.slice(idx + 1)
}

async function login(password) {
  const resp = await fetch(`${BASE_URL}/auth/login`, {
    method: 'POST',
    headers: { 'Content-Type': 'application/json' },
    body: JSON.stringify({ username: 'admin', password })
  })
  if (!resp.ok) throw new Error(`登录失败: HTTP ${resp.status} (后端是 dev profile 且在 :8080?)`)
  const body = await resp.json()
  const token = body?.data?.token
  if (!token) throw new Error(`登录响应无 token: ${JSON.stringify(body).slice(0, 200)}`)
  return token
}

async function fetchApiDocs(token) {
  const resp = await fetch(`${BASE_URL}/v3/api-docs`, {
    headers: { Authorization: `Bearer ${token}` }
  })
  if (!resp.ok) {
    throw new Error(
      `拉取 /v3/api-docs 失败: HTTP ${resp.status} (D14 起需 system:apidocs 权限, 确认凭据是 ADMIN/POWER_USER)`
    )
  }
  return resp.text()
}

const tmp = mkdtempSync(join(tmpdir(), 'stone-plus-genapi-'))
const specFile = join(tmp, 'api-docs.json')
try {
  const token = await login(resolveAdminPassword())
  writeFileSync(specFile, await fetchApiDocs(token), 'utf8')

  const cli = join(webRoot, 'node_modules/openapi-typescript/bin/cli.js')
  const result = spawnSync(process.execPath, [cli, specFile, '-o', outFile], {
    cwd: webRoot,
    stdio: 'inherit'
  })
  if (result.status !== 0) process.exit(result.status ?? 1)
  console.log(`[gen:api] 已重生成 ${outFile}`)
} finally {
  rmSync(tmp, { recursive: true, force: true })
}
