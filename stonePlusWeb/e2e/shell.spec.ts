import { expect, test, type Page } from '@playwright/test'

/** 工作台聚合统计 mock — 四块面板共用, host.total=12 / task 进行中=5 (PENDING2+RUNNING3) */
const WORKBENCH_OVERVIEW = {
  code: 0,
  message: 'OK',
  timestamp: Date.now(),
  data: {
    host: {
      total: 12,
      statusDistribution: { UNVERIFIED: 3, VERIFIED: 8, FAILED: 1, DISABLED: 0 },
      // 六项采集资产维度分布 (每项之和 = total=12, 含「未采集」档)
      manufacturerDistribution: { Huawei: 6, Inspur: 3, ZTE: 1, 'Yangtze Computing': 1, UNKNOWN: 1 },
      osVersionDistribution: { 'uos 20': 8, 'centos 7': 2, 'kylin V10': 1, UNKNOWN: 1 },
      archDistribution: { x86_64: 9, aarch64: 2, UNKNOWN: 1 },
      coreBucketDistribution: { LE16: 1, '17_32': 2, '33_48': 4, '49_72': 3, GT72: 1, UNKNOWN: 1 },
      memoryBucketDistribution: { LT100G: 1, '100_200G': 2, '200_320G': 2, '320_450G': 4, GT450G: 2, UNKNOWN: 1 },
      diskBucketDistribution: { LT1T: 1, '1_10T': 2, '10_32T': 3, '32_64T': 3, GT64T: 2, UNKNOWN: 1 },
      createdTrend7d: [
        { day: '2026-08-22', count: 1 },
        { day: '2026-08-23', count: 0 },
        { day: '2026-08-24', count: 2 },
        { day: '2026-08-25', count: 1 },
        { day: '2026-08-26', count: 0 },
        { day: '2026-08-27', count: 3 },
        { day: '2026-08-28', count: 2 }
      ]
    },
    account: {
      total: 30,
      typeDistribution: { ROOT: 5, SUDO_NOPASS: 10, SUDO_PASS: 8, NORMAL: 7 },
      expiringWithin7d: 3,
      checkStats: {
        totalCount: 20,
        successCount: 17,
        failedCount: 3,
        authFailCount: 1,
        networkErrorCount: 0,
        tooManyAuthFailuresCount: 0,
        passwordExpiredCount: 1,
        connectTimeoutCount: 1,
        commandTimeoutCount: 0,
        unknownCount: 0
      },
      expiryBuckets: { expired: 1, within7d: 2, within30d: 4 },
      topAccountsByHost: [
        { name: '10.0.0.1', count: 8 },
        { name: '10.0.0.2', count: 6 }
      ]
    },
    process: {
      total: 15,
      stateDistribution: { DRAFT: 2, READY: 3, ACTIVE: 7, UNTRACKED: 1, STOPPED: 1, FAILED: 1 },
      topByHost: [
        { name: '10.0.0.1', count: 5 },
        { name: '10.0.0.2', count: 4 }
      ],
      topChangeCodes: [
        { name: 'START_MATCH_READY', count: 6 },
        { name: 'PROCESS_DIED', count: 2 }
      ]
    },
    task: {
      total: 120,
      statusDistribution: { PENDING: 2, RUNNING: 3, SUCCESS: 100, PARTIAL: 10, FAILED: 5, CANCELLED: 0, SKIPPED: 0 },
      triggerTypeDistribution: { MANUAL: 90, EVENT: 20, SCHEDULED: 10 },
      opNameDistribution: {
        checkSsh: 50,
        collectHostInfo: 30,
        getExpireTime: 20,
        resetExpiry: 10,
        processStart: 5,
        processStop: 3,
        processRestart: 1,
        processHealthCheck: 1
      },
      trend7d: [
        { day: '2026-08-22', count: 8 },
        { day: '2026-08-23', count: 12 },
        { day: '2026-08-24', count: 10 },
        { day: '2026-08-25', count: 15 },
        { day: '2026-08-26', count: 9 },
        { day: '2026-08-27', count: 11 },
        { day: '2026-08-28', count: 14 }
      ]
    }
  }
}

/** ADMIN 权限点全集 (SPEC_PERMISSION_SYSTEM §1 种子矩阵) — /auth/me mock 必须带, 否则守卫按 requiredPerm 拒绝 */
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

/**
 * 预置已登录会话 (localStorage 持久化 token + mock /auth/me).
 *
 * <p>鉴权守卫落地后 (SPEC_PERMISSION_SYSTEM §6) 所有非 public 路由都要求登录态 —
 * shell 冒烟业务页面前必须先建立会话. 走持久化路径也顺带覆盖
 * main.ts restore() → beforeEach whenReady() 的会话恢复链路.
 */
async function seedAuth(page: Page) {
  await page.addInitScript((user) => {
    localStorage.setItem('stone-plus:auth', JSON.stringify({ token: 'e2e-tok', currentUser: user }))
  }, ADMIN_USER)
  await page.route('**/auth/me', async (route) => {
    await route.fulfill({ json: { code: 0, message: 'OK', timestamp: Date.now(), data: ADMIN_USER } })
  })
}

async function mockApi(page: Page) {
  await seedAuth(page)
  await page.route('**/workbench/overview**', async (route) => {
    await route.fulfill({ json: WORKBENCH_OVERVIEW })
  })
  await page.route('**/host-label/list**', async (route) => {
    await route.fulfill({ json: { code: 0, message: 'OK', timestamp: Date.now(), data: [] } })
  })
  await page.route('**/actuator/health', async (route) => {
    await route.fulfill({ json: { status: 'UP' } })
  })
}

test.beforeEach(async ({ page }) => {
  await mockApi(page)
})

test('renders the workbench and approved navigation under the production base', async ({ page }) => {
  await page.goto('./')

  await expect(page.getByRole('heading', { name: '工作台' })).toBeVisible()
  const sidebar = page.locator('aside')
  await expect(sidebar.getByText('资产管理', { exact: true })).toBeVisible()
  await expect(sidebar.getByText('SSH账号管理', { exact: true })).toBeVisible()
  await expect(sidebar.getByText('运维作业', { exact: true })).toBeVisible()
  await expect(sidebar.getByText('系统信息', { exact: true })).toBeVisible()
  await expect(sidebar.getByText('新建登录账号', { exact: true })).toHaveCount(0)
  // 四块面板 KPI
  await expect(page.getByTestId('host-total')).toContainText('12')
  await expect(page.getByTestId('account-total')).toContainText('30')
  await expect(page.getByTestId('process-pending')).toContainText('4')
  await expect(page.getByTestId('task-active')).toContainText('5')
})

test('uses business breadcrumbs and hides unsafe host label editing', async ({ page }) => {
  await page.route('**/host/host-1', async (route) => {
    await route.fulfill({
      json: {
        code: 0,
        message: 'OK',
        timestamp: Date.now(),
        data: {
          id: 'host-1',
          ip: '10.0.0.1',
          sshPort: 22,
          hostname: 'app-prod-01',
          status: 'VERIFIED',
          createdSource: 'MANUAL',
          createTime: '2026-07-19T03:00:00Z',
          updateTime: '2026-07-19T03:00:00Z'
        }
      }
    })
  })

  await page.goto('./host/detail/host-1')

  await expect(page.getByLabel('breadcrumb')).toContainText('工作台')
  await expect(page.getByLabel('breadcrumb')).toContainText('资产管理')
  await expect(page.getByLabel('breadcrumb')).toContainText('主机资产')
  await expect(page.getByRole('button', { name: '主机信息采集' })).toBeVisible()
  await expect(page.getByRole('button', { name: '更多' })).toBeVisible()
  await expect(page.getByRole('tab', { name: '标签' })).toHaveCount(0)
})

test('keeps developer links inside system information instead of the top bar', async ({ page }) => {
  await page.goto('./about')

  await expect(page.getByRole('heading', { name: '系统信息' })).toBeVisible()
  await expect(page.locator('header')).not.toContainText('API 文档')
  await expect(page.getByText('开发工具', { exact: true })).toBeVisible()
})
