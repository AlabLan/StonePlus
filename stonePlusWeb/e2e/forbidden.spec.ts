import { expect, test, type Page } from '@playwright/test'

/**
 * 403 喊出端到端测试 (SPEC_PERMISSION_SYSTEM v3 优化波次 E 任务).
 * <p>
 * 修复"点了没反应": 无任何角色绑定的用户被后端 403 拒绝时, 请求层默认弹出
 * ElMessage.error — 优先透传后端两版文案 (roles 空 = 联系管理员审批/分配角色;
 * 非空 = 当前角色暂未包含此功能); 无文案时 fallback「暂时无法访问此功能，如需使用请联系管理员」。
 */

const ok = <T>(data: T) => ({
  code: 0,
  message: 'OK',
  timestamp: Date.now(),
  data
})

/** HomeView 渲染所需的最小工作台聚合壳 */
const EMPTY_WORKBENCH = {
  host: { total: 0, statusDistribution: {}, manufacturerDistribution: {}, osVersionDistribution: {}, archDistribution: {}, coreBucketDistribution: {}, memoryBucketDistribution: {}, diskBucketDistribution: {}, createdTrend7d: [] },
  account: { total: 0, typeDistribution: {}, expiringWithin7d: 0, checkStats: null, expiryBuckets: null, topAccountsByHost: [] },
  process: { total: 0, stateDistribution: {}, topByHost: [], topChangeCodes: [] },
  task: { total: 0, statusDistribution: {}, triggerTypeDistribution: {}, opNameDistribution: {}, trend7d: [] }
}

/** 零角色绑定但 ACTIVE 的用户 — 仅持 workbench:view + task:view 以便导航到 /task */
const NOROLE_USER = {
  id: 'u-norole',
  username: 'norole',
  email: null,
  phone: null,
  roles: [],
  status: 'ACTIVE',
  lastLoginAt: null,
  lastLoginIp: null,
  createTime: '2026-08-01T00:00:00Z',
  permissions: ['workbench:view', 'task:view']
}

const FORBIDDEN_NO_ROLES_MESSAGE = '您当前未绑定任何角色, 请联系管理员审批/分配角色后重试'

async function mockNoRoleAuth(page: Page) {
  await page.route('**/auth/login', async (route) => {
    await route.fulfill({
      json: ok({
        token: 'norole-tok',
        userId: NOROLE_USER.id,
        username: NOROLE_USER.username,
        roles: NOROLE_USER.roles,
        status: NOROLE_USER.status,
        permissions: NOROLE_USER.permissions
      })
    })
  })
  await page.route('**/auth/me', async (route) => {
    await route.fulfill({ json: ok(NOROLE_USER) })
  })
  await page.route('**/workbench/overview**', async (route) => {
    await route.fulfill({ json: ok(EMPTY_WORKBENCH) })
  })
  // 任务 API 被后端凭权限拦截 — HTTP 403 + 业务码 10003 + roles 空文案
  await page.route('**/tasks**', async (route) => {
    await route.fulfill({
      status: 403,
      json: {
        code: 10_003,
        message: FORBIDDEN_NO_ROLES_MESSAGE,
        timestamp: Date.now(),
        data: { roles: [] }
      }
    })
  })
  await page.route('**/host-label/list**', async (route) => {
    await route.fulfill({ json: ok([]) })
  })
  await page.route('**/actuator/health', async (route) => {
    await route.fulfill({ json: { status: 'UP' } })
  })
}

async function loginNoRole(page: Page) {
  await page.goto('./login')
  await page.getByLabel('用户名').fill('norole')
  await page.getByLabel('密码').fill('password123')
  await page.getByRole('button', { name: '登录' }).click()
  await expect(page).toHaveURL(/\/$/)
}

test('无权用户触发被 403 拒绝的加载 → 请求层弹出后端「无权限」文案 (不再点了没反应)', async ({ page }) => {
  await mockNoRoleAuth(page)
  await loginNoRole(page)
  await page.goto('./task')
  // 请求层默认 ElMessage.error — 透传后端 roles 空数组文案
  const toast = page.locator('.el-message', { hasText: FORBIDDEN_NO_ROLES_MESSAGE })
  await expect(toast).toBeVisible()
})
