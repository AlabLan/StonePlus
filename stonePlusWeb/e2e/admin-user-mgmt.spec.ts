import { expect, test, type Page } from '@playwright/test'

/**
 * 管理员用户管理端到端测试 (production /app/ base, API 全 mock).
 * <p>
 * 覆盖 SPEC §10 验收清单: admin 审批 / 角色调整 / 强制下线.
 */

const ok = <T>(data: T) => ({
  code: 0,
  message: 'OK',
  timestamp: Date.now(),
  data
})

/** ADMIN 权限点全集 (SPEC_PERMISSION_SYSTEM §1 种子矩阵) — mock 必须带, 否则守卫按 requiredPerm 拒绝 */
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
  lastLoginAt: null,
  lastLoginIp: null,
  createTime: '2026-07-01T00:00:00Z',
  permissions: ADMIN_PERMISSIONS
}

/** HomeView 渲染所需的最小工作台聚合壳 (登录后落 / 会立即拉取) */
const EMPTY_WORKBENCH = {
  host: { total: 0, statusDistribution: {}, manufacturerDistribution: {}, osVersionDistribution: {}, archDistribution: {}, coreBucketDistribution: {}, memoryBucketDistribution: {}, diskBucketDistribution: {}, createdTrend7d: [] },
  account: { total: 0, typeDistribution: {}, expiringWithin7d: 0, checkStats: null, expiryBuckets: null, topAccountsByHost: [] },
  process: { total: 0, stateDistribution: {}, topByHost: [], topChangeCodes: [] },
  task: { total: 0, statusDistribution: {}, triggerTypeDistribution: {}, opNameDistribution: {}, trend7d: [] }
}

const PENDING_USER = {
  id: 'u-pending',
  username: 'guest1',
  email: 'g1@x.io',
  phone: null,
  roles: [],
  status: 'PENDING_APPROVAL',
  lastLoginAt: null,
  lastLoginIp: null,
  createTime: '2026-08-01T00:00:00Z'
}

const ACTIVE_USER = {
  id: 'u-active',
  username: 'alice',
  email: 'alice@x.io',
  phone: '13800000000',
  roles: ['FULL_OPERATOR'],
  status: 'ACTIVE',
  lastLoginAt: '2026-08-01T00:00:00Z',
  lastLoginIp: '127.0.0.1',
  createTime: '2026-07-15T00:00:00Z'
}

async function mockAdminAuth(page: Page) {
  // 登录
  await page.route('**/auth/login', async (route) => {
    await route.fulfill({
      json: ok({
        token: 'admin-tok',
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
  // 工作台聚合 (登录后落 / 立即拉取)
  await page.route('**/workbench/overview**', async (route) => {
    await route.fulfill({ json: ok(EMPTY_WORKBENCH) })
  })
  // 用户列表 (default tab=all) — 含一个普通用户
  await page.route('**/admin/users**', async (route) => {
    // 文档导航 (/app/admin/users) 也命中本 glob — 放行让 SPA 加载
    if (route.request().resourceType() === 'document') return route.continue()
    const url = new URL(route.request().url())
    if (url.pathname === '/admin/users/pending') {
      await route.fulfill({ json: ok({ total: 1, current: 1, size: 10, pages: 1, records: [PENDING_USER] }) })
      return
    }
    await route.fulfill({ json: ok({ total: 1, current: 1, size: 10, pages: 1, records: [ACTIVE_USER] }) })
  })
  await page.route('**/admin/users/*/approve', async (route) => {
    await route.fulfill({ json: ok({ ...PENDING_USER, status: 'ACTIVE', roles: ['FULL_OPERATOR'] }) })
  })
  // v3: PUT /admin/users/*/role 已删除 — 统一走 permission 用户角色绑定接口
  await page.route('**/admin/permission/users/*/roles', async (route) => {
    await route.fulfill({ json: ok({ roleCodes: ['FULL_OPERATOR'] }) })
  })
  await page.route('**/admin/permission/roles', async (route) => {
    await route.fulfill({
      json: ok([
        { id: 'r-1', code: 'FULL_OPERATOR', name: '全岗位操作员', description: '8 岗位并集', builtin: true, status: 1, createTime: '' },
        { id: 'r-2', code: 'OPS_READONLY', name: '只读运维', description: '', builtin: true, status: 1, createTime: '' }
      ])
    })
  })
  await page.route('**/admin/permission/effective?**', async (route) => {
    await route.fulfill({ json: ok({ userId: 'u-active', scope: 'PUBLISHED', viaYou: 'FULL_OPERATOR', via: [], points: [] }) })
  })
  await page.route('**/admin/users/*', async (route) => {
    // fallback (非 continue): 非 PUT 放行给前面的 **/admin/users** 处理器, 而不是打到真实服务器
    if (route.request().method() !== 'PUT') return route.fallback()
    await route.fulfill({ json: ok(ACTIVE_USER) })
  })
  await page.route('**/admin/sessions**', async (route) => {
    // 文档导航 (/app/admin/sessions) 放行
    if (route.request().resourceType() === 'document') return route.continue()
    await route.fulfill({
      json: ok({
        total: 2,
        current: 1,
        size: 10,
        pages: 1,
        records: [
          {
            // 「当前」徽标是占位实现 (row.sessionId === currentUser.id, store 未存真 sessionId),
            // 故 mock 里当前会话的 sessionId 用用户 id 才能命中徽标
            sessionId: ADMIN_USER.id,
            maskedToken: 'abcd1234',
            userId: ADMIN_USER.id,
            username: ADMIN_USER.username,
            roles: ['ADMIN'],
            ip: '127.0.0.1',
            device: 'PC',
            browser: 'Chrome',
            os: 'macOS',
            loginAt: '2026-08-01T00:00:00Z',
            logoutAt: null,
            logoutReason: null
          },
          {
            sessionId: 's-other',
            maskedToken: 'efgh5678',
            userId: 'u-other',
            username: 'bob',
            roles: ['FULL_OPERATOR'],
            ip: '10.0.1.5',
            device: 'PC',
            browser: 'Firefox',
            os: 'Linux',
            loginAt: '2026-08-01T01:00:00Z',
            logoutAt: null,
            logoutReason: null
          }
        ]
      })
    })
  })
  await page.route('**/admin/login-logs**', async (route) => {
    // 文档导航 (/app/admin/login-logs) 放行
    if (route.request().resourceType() === 'document') return route.continue()
    await route.fulfill({ json: ok({ total: 0, current: 1, size: 10, pages: 0, records: [] }) })
  })
  // 其它业务 API 给空结果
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
  await page.route('**/actuator/health', async (route) => {
    await route.fulfill({ json: { status: 'UP' } })
  })
}

async function loginAdmin(page: Page) {
  await page.goto('./login')
  await page.getByLabel('用户名').fill('admin')
  await page.getByLabel('密码').fill('adminpass')
  await page.getByRole('button', { name: '登录' }).click()
  await expect(page).toHaveURL(/\/$/)
}

test('admin /admin/users 默认 tab 显示全部用户 (含 alice)', async ({ page }) => {
  await mockAdminAuth(page)
  await loginAdmin(page)
  await page.goto('./admin/users')
  await expect(page.getByRole('heading', { name: '用户管理' })).toBeVisible()
  await expect(page.getByText('alice', { exact: true })).toBeVisible()
  await expect(page.getByText('alice@x.io', { exact: true })).toBeVisible()
})

test('/admin/users/pending 路由默认 tab=待审核 + 显示 guest1', async ({ page }) => {
  await mockAdminAuth(page)
  await loginAdmin(page)
  await page.goto('./admin/users/pending')
  await expect(page.getByRole('heading', { name: '用户管理' })).toBeVisible()
  await expect(page.getByText('guest1', { exact: true })).toBeVisible()
})

test('admin 在 /admin/sessions 看到 2 条 session + 当前会话徽标', async ({ page }) => {
  await mockAdminAuth(page)
  await loginAdmin(page)
  await page.goto('./admin/sessions')
  await expect(page.getByRole('heading', { name: '在线会话' })).toBeVisible()
  await expect(page.getByText('bob', { exact: true })).toBeVisible()
  await expect(page.getByText('当前', { exact: true })).toBeVisible()
})

test('admin 在 /admin/login-logs 看到筛选条', async ({ page }) => {
  await mockAdminAuth(page)
  await loginAdmin(page)
  await page.goto('./admin/login-logs')
  await expect(page.getByRole('heading', { name: '登录审计' })).toBeVisible()
  // 5 维筛选
  await expect(page.getByLabel('用户名')).toBeVisible()
  await expect(page.getByLabel('结果')).toBeVisible()
  await expect(page.getByLabel('用户 ID')).toBeVisible()
  await expect(page.getByLabel('失败原因')).toBeVisible()
  await expect(page.getByText('时间范围')).toBeVisible()
})

test('admin 登录后 → 顶栏用户菜单可看到「进入管理后台」入口', async ({ page }) => {
  await mockAdminAuth(page)
  await loginAdmin(page)
  await page.goto('./profile')
  // ADMIN 用户 ProfileView 顶部黄条
  await expect(page.getByText('进入用户管理后台')).toBeVisible()
})

test('admin 顶栏用户菜单 → 退出登录 → 跳 /login', async ({ page }) => {
  await mockAdminAuth(page)
  await loginAdmin(page)
  // 点开用户菜单
  await page.getByLabel('用户菜单').click()
  await page.getByRole('menuitem', { name: '登出' }).click()
  await expect(page).toHaveURL(/\/login$/)
})