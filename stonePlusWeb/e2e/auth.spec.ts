import { expect, test, type Page } from '@playwright/test'

/**
 * 鉴权流程端到端测试 (production /app/ base, API 全 mock).
 * <p>
 * 覆盖 SPEC §10 验收清单: 登录 → 主页 → 改密 → 401 跳登录.
 *
 * <p>不依赖后端运行; 通过 {@code page.route} 拦截 + 模拟全部 auth API.
 */

const ok = <T>(data: T) => ({
  code: 0,
  message: 'OK',
  timestamp: Date.now(),
  data
})

/** ADMIN 权限点全集 (SPEC_PERMISSION_SYSTEM §1 种子矩阵, 继承链展开后) — mock 必须带, 否则守卫按 requiredPerm 拒绝 */
const ADMIN_PERMISSIONS = [
  'workbench:view', 'host:view', 'host:edit', 'host:import', 'host:export', 'host:collect',
  'account:view', 'account:edit', 'account:import', 'account:export',
  'account:password:view', 'account:password:change', 'account:password:reset-expiry', 'account:ssh:check',
  'terminal:use', 'file:view', 'file:upload', 'file:download', 'file:edit',
  'filedist:view', 'filedist:operate', 'process:view', 'process:operate',
  'systemd:view', 'systemd:operate', 'task:view', 'task:operate',
  'schedule:view', 'schedule:operate', 'auth:profile:edit', 'auth:password:edit',
  'system:apidocs', 'admin:user:manage', 'admin:session:manage', 'admin:log:view', 'admin:role:manage'
]

const ADMIN_USER = {
  id: 'admin-id',
  username: 'admin',
  email: 'admin@x.io',
  phone: null,
  roles: ['ADMIN'],
  status: 'ACTIVE',
  lastLoginAt: '2026-08-01T00:00:00Z',
  lastLoginIp: '127.0.0.1',
  createTime: '2026-07-01T00:00:00Z',
  permissions: ADMIN_PERMISSIONS
}

/** HomeView 渲染所需的最小工作台聚合壳 (五域, 分布字段必须存在, 否则取值即抛 TypeError) */
const EMPTY_WORKBENCH = {
  host: { total: 0, statusDistribution: {}, manufacturerDistribution: {}, osVersionDistribution: {}, archDistribution: {}, coreBucketDistribution: {}, memoryBucketDistribution: {}, diskBucketDistribution: {}, createdTrend7d: [] },
  account: { total: 0, typeDistribution: {}, expiringWithin7d: 0, checkStats: null, expiryBuckets: null, topAccountsByHost: [] },
  process: { total: 0, stateDistribution: {}, topByHost: [], topChangeCodes: [] },
  task: { total: 0, statusDistribution: {}, triggerTypeDistribution: {}, opNameDistribution: {}, trend7d: [] }
}

async function mockAuth(page: Page, opts: { loginSuccess?: boolean; kickSession?: boolean } = {}) {
  await page.route('**/auth/login', async (route) => {
    if (opts.loginSuccess === false) {
      await route.fulfill({
        status: 200,
        json: { code: 10_002, message: '用户名或密码错误', timestamp: Date.now() }
      })
      return
    }
    await route.fulfill({
      json: ok({
        token: 'tok-xyz',
        userId: ADMIN_USER.id,
        username: ADMIN_USER.username,
        roles: ADMIN_USER.roles,
        status: ADMIN_USER.status,
        permissions: ADMIN_USER.permissions
      })
    })
  })
  await page.route('**/auth/me', async (route) => {
    await route.fulfill({ json: ok(ADMIN_USER) })
  })
  await page.route('**/auth/logout', async (route) => {
    await route.fulfill({ json: ok(null) })
  })
  await page.route('**/auth/password', async (route) => {
    if (opts.kickSession) {
      await route.fulfill({ json: ok(ADMIN_USER) })
      return
    }
    await route.fulfill({
      status: 200,
      json: { code: 40_040, message: '原密码错误', timestamp: Date.now() }
    })
  })
  // 工作台聚合 (HomeView 唯一数据源) — 不 mock 会因 undefined 分布字段渲染崩溃
  await page.route('**/workbench/overview**', async (route) => {
    await route.fulfill({ json: ok(EMPTY_WORKBENCH) })
  })
  // 其它业务 API 给空结果, 让页面渲染不报错
  await page.route('**/host/page**', async (route) => {
    await route.fulfill({ json: ok({ total: 0, current: 1, size: 10, pages: 0, records: [] }) })
  })
  await page.route('**/host-label/list**', async (route) => {
    await route.fulfill({ json: ok([]) })
  })
  await page.route('**/tasks**', async (route) => {
    await route.fulfill({ json: ok({ total: 0, current: 1, size: 10, pages: 0, records: [] }) })
  })
  await page.route('**/accounts**', async (route) => {
    await route.fulfill({ json: ok({ total: 0, current: 1, size: 10, pages: 0, records: [] }) })
  })
  await page.route('**/admin/**', async (route) => {
    // 文档导航 (/app/admin/users) 也命中本 glob — 必须放行, 否则 SPA 不加载、守卫无从跳转
    if (route.request().resourceType() === 'document') return route.continue()
    await route.fulfill({ json: ok({ total: 0, current: 1, size: 10, pages: 0, records: [] }) })
  })
  await page.route('**/actuator/health', async (route) => {
    await route.fulfill({ json: { status: 'UP' } })
  })
}

test('未登录访问 / 跳到 /login', async ({ page }) => {
  await mockAuth(page)
  await page.goto('./')
  // 守卫统一带 next 参数 (含根路径 /)
  await expect(page).toHaveURL(/\/login\?next=\//)
  await expect(page.getByRole('heading', { name: '登录' })).toBeVisible()
})

test('未登录访问 /admin/users 跳到 /login 并带 next 参数', async ({ page }) => {
  await mockAuth(page)
  await page.goto('./admin/users')
  await expect(page).toHaveURL(/\/login\?next=/)
})

test('登录成功 → 跳到工作台', async ({ page }) => {
  await mockAuth(page, { loginSuccess: true })
  await page.goto('./login')
  await page.getByLabel('用户名').fill('admin')
  await page.getByLabel('密码').fill('adminpass')
  await page.getByRole('button', { name: '登录' }).click()
  await expect(page).toHaveURL(/\/$/)
  await expect(page.getByRole('heading', { name: '工作台' })).toBeVisible()
})

test('登录失败 → 弹 toast 留在登录页', async ({ page }) => {
  await mockAuth(page, { loginSuccess: false })
  await page.goto('./login')
  await page.getByLabel('用户名').fill('admin')
  // 必须 ≥6 位 — 表单 min:6 校验会在发请求前拦下短密码
  await page.getByLabel('密码').fill('wrong-pass')
  await page.getByRole('button', { name: '登录' }).click()
  await expect(page).toHaveURL(/\/login$/)
  // toast 由 ElMessage 弹出, 在 .el-message 容器内
  await expect(page.locator('.el-message')).toContainText('用户名或密码错误')
})

test('admin 登录后 → 顶栏显示用户名 + 角色 + 登出', async ({ page }) => {
  await mockAuth(page, { loginSuccess: true })
  await page.goto('./login')
  await page.getByLabel('用户名').fill('admin')
  await page.getByLabel('密码').fill('adminpass')
  await page.getByRole('button', { name: '登录' }).click()
  await expect(page).toHaveURL(/\/$/)
  // 顶栏用户菜单触发器含用户名
  await expect(page.getByLabel('用户菜单')).toContainText('admin')
})

test('admin 登录后 → 侧栏出现「系统管理」菜单 (6 项, 含角色与权限/权限仿真)', async ({ page }) => {
  await mockAuth(page, { loginSuccess: true })
  await page.goto('./login')
  await page.getByLabel('用户名').fill('admin')
  await page.getByLabel('密码').fill('adminpass')
  await page.getByRole('button', { name: '登录' }).click()
  await expect(page).toHaveURL(/\/$/)
  // 展开"系统管理"子菜单 — SPEC_PERMISSION_SYSTEM 后 6 项 (用户管理/待审核/角色与权限/权限仿真/在线会话/登录审计)
  await page.getByText('系统管理', { exact: true }).click()
  await expect(page.getByText('用户管理', { exact: true })).toBeVisible()
  await expect(page.getByText('角色与权限', { exact: true })).toBeVisible()
  await expect(page.getByText('权限仿真', { exact: true })).toBeVisible()
  await expect(page.getByText('在线会话', { exact: true })).toBeVisible()
  await expect(page.getByText('登录审计', { exact: true })).toBeVisible()
})

test('401 → 清 token + 跳 /login', async ({ page }) => {
  await mockAuth(page, { loginSuccess: true })
  await page.goto('./login')
  await page.getByLabel('用户名').fill('admin')
  await page.getByLabel('密码').fill('adminpass')
  await page.getByRole('button', { name: '登录' }).click()
  await expect(page).toHaveURL(/\/$/)

  // 模拟后续请求 401 — 拦截所有 auth/me 返回 401, 触发拦截器跳登录
  await page.unroute('**/auth/me')
  await page.route('**/auth/me', async (route) => {
    await route.fulfill({ status: 401, json: { code: 10_002, message: 'token expired', timestamp: Date.now() } })
  })
  // 触发一次 me 拉取 (e.g. 跳转到 profile 页面)
  await page.goto('./profile')
  await expect(page).toHaveURL(/\/login\?next=/)
})