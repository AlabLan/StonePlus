import { describe, expect, it } from 'vitest'
import type { RouteLocationNormalizedLoaded } from 'vue-router'
import { routes } from './routes'
import {
  buildNavigation,
  buildBreadcrumbs,
  resolveActiveMenu,
  hasMenuAccess
} from './navigation'

function routeAt(path: string, meta: RouteLocationNormalizedLoaded['meta']): RouteLocationNormalizedLoaded {
  return { path, meta } as RouteLocationNormalizedLoaded
}

/**
 * 权限集样本 — 对齐 SPEC_PERMISSION_SYSTEM §1 种子矩阵 (继承链已展开).
 * USER: 除 account:export / account:password:*(view,change) / admin:* / system:apidocs 外全部.
 */
const USER_PERMS = [
  'workbench:view',
  'host:view',
  'host:edit',
  'host:import',
  'host:export',
  'host:collect',
  'account:view',
  'account:edit',
  'account:import',
  'account:password:reset-expiry',
  'account:ssh:check',
  'terminal:use',
  'file:view',
  'file:upload',
  'file:download',
  'file:edit',
  'filedist:view',
  'filedist:operate',
  'process:view',
  'process:operate',
  'systemd:view',
  'systemd:operate',
  'release:view',
  'release:operate',
  'restart:view',
  'restart:operate',
  'task:view',
  'task:operate',
  'schedule:view',
  'schedule:operate',
  'auth:profile:edit',
  'auth:password:edit'
]

const POWER_USER_PERMS = [
  ...USER_PERMS,
  'account:export',
  'account:password:view',
  'account:password:change',
  'system:apidocs'
]

const ADMIN_PERMS = [
  ...POWER_USER_PERMS,
  'admin:user:manage',
  'admin:session:manage',
  'admin:log:view',
  'admin:role:manage'
]

describe('navigation — 菜单结构 (ADMIN 全权限)', () => {
  it('builds the approved enterprise menu from route metadata', () => {
    const navigation = buildNavigation(routes, { permissions: ADMIN_PERMS })

    expect(navigation.primary.map((item) => item.title)).toEqual([
      '工作台',
      '远程终端',
      '文件管理',
      '资产管理',
      '服务管理',
      'SSH账号管理',
      '运维作业',
      '任务中心',
      '系统管理'
    ])
    expect(navigation.primary[3]?.children?.map((item) => item.title)).toEqual([
      '主机资产',
      '资产标签管理'
    ])
    expect(navigation.primary[4]?.children?.map((item) => item.title)).toEqual([
      '通用服务',
      'systemd 服务',
      '发版管理',
      '服务集重启',
      '服务标签管理',
      '服务引用账号'
    ])
    expect(navigation.primary[5]?.children?.map((item) => item.title)).toEqual([
      'SSH账号清单',
      'SSH密码查询',
      'SSH账号导入',
      '临期账号',
      '账号标签管理'
    ])
    expect(navigation.primary[8]?.children?.map((item) => item.title)).toEqual([
      '用户管理',
      '待审核用户',
      '角色与权限',
      '权限仿真',
      '在线会话',
      '登录审计'
    ])
    expect(navigation.primary[5]?.children?.some((item) => item.title === '新建 SSH账号')).toBe(false)
    expect(navigation.utility.map((item) => item.title)).toEqual(['系统信息', 'API 文档'])
  })

  it('uses the list route as active menu for a detail route', () => {
    const route = routeAt('/host/detail/host-1', {
      title: '主机详情',
      activeMenu: '/host/list',
      breadcrumbParent: '/host/list'
    })

    expect(resolveActiveMenu(route)).toBe('/host/list')
  })

  it('builds a business breadcrumb without duplicating workbench', () => {
    const detailRoute = routeAt('/host/detail/host-1', {
      title: '主机详情',
      activeMenu: '/host/list',
      breadcrumbParent: '/host/list'
    })
    const homeRoute = routeAt('/', { title: '工作台' })

    expect(buildBreadcrumbs(detailRoute, routes).map((item) => item.title)).toEqual([
      '工作台',
      '资产管理',
      '主机资产',
      '主机详情'
    ])
    expect(buildBreadcrumbs(homeRoute, routes).map((item) => item.title)).toEqual(['工作台'])
  })
})

describe('hasMenuAccess — 权限点判定', () => {
  it('无 requiredPerm → 放行', () => {
    expect(hasMenuAccess(undefined, null)).toBe(true)
    expect(hasMenuAccess(undefined, ['host:view'])).toBe(true)
  })

  it('未登录 (permissions=null) → 拒绝 (有 requiredPerm 时)', () => {
    expect(hasMenuAccess('host:view', null)).toBe(false)
    expect(hasMenuAccess('host:view', undefined)).toBe(false)
  })

  it('持有该权限点 → 通过; 未持有 → 拒绝 (无特殊角色特判)', () => {
    expect(hasMenuAccess('admin:user:manage', ADMIN_PERMS)).toBe(true)
    expect(hasMenuAccess('admin:user:manage', USER_PERMS)).toBe(false)
    expect(hasMenuAccess('host:view', USER_PERMS)).toBe(true)
  })
})

describe('navigation — 服务台账 (topology) 菜单', () => {
  /** SPEC_SERVICE_TOPOLOGY 种子: OPS_READONLY +view / SERVICE_OPERATOR、FULL_OPERATOR view+operate */
  const TOPO_VIEW_PERMS = [...USER_PERMS, 'topology:view']
  const TOPO_OPERATE_PERMS = [...TOPO_VIEW_PERMS, 'topology:operate']

  it('topology:view → 服务管理 children 含「服务台账」(order 5 排首位 — 服务全量录入后的日常主入口); 目录页与详情/批量页不进菜单 (低频不进菜单)', () => {
    const navigation = buildNavigation(routes, { permissions: TOPO_VIEW_PERMS })
    const servicesSection = navigation.primary.find((item) => item.key === 'section:services')
    expect(servicesSection?.children?.map((c) => c.title)).toEqual([
      '服务台账',
      '通用服务',
      'systemd 服务',
      '发版管理',
      '服务集重启',
      '服务标签管理',
      '服务引用账号'
    ])
    const titles = servicesSection?.children?.map((c) => c.title) ?? []
    expect(titles).not.toContain('集群与服务集管理') // hideInMenu, 从台账页头进入
    expect(titles).not.toContain('集群详情')
    expect(titles).not.toContain('服务集详情')
    expect(titles).not.toContain('发布单元')
    expect(titles).not.toContain('批量加入')
  })

  it('topology:view 缺失 → 服务管理 children 不含「服务台账」 (对齐既有 USER 断言)', () => {
    const navigation = buildNavigation(routes, { permissions: TOPO_OPERATE_PERMS.filter((p) => p !== 'topology:view') })
    const servicesSection = navigation.primary.find((item) => item.key === 'section:services')
    expect(servicesSection?.children?.some((c) => c.title === '服务台账')).toBe(false)
  })
})

describe('navigation — 发版管理 (release) 菜单', () => {
  /** SPEC_RELEASE_ROLLBACK 种子: OPS_READONLY +view / SERVICE_OPERATOR·FULL_OPERATOR view+operate */
  const RELEASE_VIEW_PERMS = [...USER_PERMS]
  const RELEASE_OPERATE_PERMS = [...RELEASE_VIEW_PERMS, 'release:operate']

  it('release:view → 服务管理 children 含「发版管理」 (实体清单之后、服务集重启之前, order 20); 向导与详情页不进菜单', () => {
    const navigation = buildNavigation(routes, { permissions: RELEASE_OPERATE_PERMS })
    const servicesSection = navigation.primary.find((item) => item.key === 'section:services')
    expect(servicesSection?.children?.map((c) => c.title)).toEqual([
      '通用服务',
      'systemd 服务',
      '发版管理',
      '服务集重启',
      '服务标签管理',
      '服务引用账号'
    ])
    const titles = servicesSection?.children?.map((c) => c.title) ?? []
    expect(titles).not.toContain('新建发布单') // hideInMenu, 从列表页头「新建发布」进入
    expect(titles).not.toContain('发布单详情')
  })

  it('release:view 缺失 → 服务管理 children 不含「发版管理」', () => {
    const navigation = buildNavigation(routes, { permissions: RELEASE_VIEW_PERMS.filter((p) => !p.startsWith('release:')) })
    const servicesSection = navigation.primary.find((item) => item.key === 'section:services')
    expect(servicesSection?.children?.some((c) => c.title === '发版管理')).toBe(false)
  })
})

describe('navigation — 服务集重启 (restart) 菜单', () => {
  /** SPEC_RESTART 种子: OPS_READONLY +view / SERVICE_OPERATOR·FULL_OPERATOR view+operate */
  const RESTART_VIEW_PERMS = [...USER_PERMS]
  const RESTART_OPERATE_PERMS = [...RESTART_VIEW_PERMS, 'restart:operate']

  it('restart:view → 服务管理 children 含「服务集重启」 (发版管理之后, order 25); 向导与详情页不进菜单', () => {
    const navigation = buildNavigation(routes, { permissions: RESTART_OPERATE_PERMS })
    const servicesSection = navigation.primary.find((item) => item.key === 'section:services')
    const titles = servicesSection?.children?.map((c) => c.title) ?? []
    expect(titles).toContain('服务集重启')
    expect(titles).not.toContain('新建重启单') // hideInMenu, 从列表页头「新建重启」进入
    expect(titles).not.toContain('重启单详情')
  })

  it('restart:view 缺失 → 服务管理 children 不含「服务集重启」', () => {
    const navigation = buildNavigation(routes, { permissions: RESTART_VIEW_PERMS.filter((p) => !p.startsWith('restart:')) })
    const servicesSection = navigation.primary.find((item) => item.key === 'section:services')
    expect(servicesSection?.children?.some((c) => c.title === '服务集重启')).toBe(false)
  })
})

describe('navigation — 权限过滤', () => {
  it('permissions=null (未登录) → 只剩"系统信息" (唯一无 requiredPerm 的菜单项)', () => {
    const navigation = buildNavigation(routes, { permissions: null })
    expect(navigation.primary).toEqual([])
    expect(navigation.utility.map((item) => item.title)).toEqual(['系统信息'])
  })

  it('USER 权限 → system section 不显示 (无任何 admin:* / system:apidocs)', () => {
    const navigation = buildNavigation(routes, { permissions: USER_PERMS })
    const systemSection = navigation.primary.find((item) => item.key === 'section:system')
    expect(systemSection).toBeUndefined()
    expect(navigation.utility.map((item) => item.title)).toEqual(['系统信息'])
  })

  it('ADMIN 权限 → system section 显示, 含用户管理 / 待审核 / 角色与权限 / 在线会话 / 登录审计', () => {
    const navigation = buildNavigation(routes, { permissions: ADMIN_PERMS })
    const systemSection = navigation.primary.find((item) => item.key === 'section:system')
    expect(systemSection).toBeDefined()
    expect(systemSection?.children?.map((c) => c.title)).toEqual([
      '用户管理',
      '待审核用户',
      '角色与权限',
      '权限仿真',
      '在线会话',
      '登录审计'
    ])
  })

  it('ADMIN 权限 → 运维作业 children 含 SSH账号密码修改 (order 45, 密码延期与定时调度之间; SPEC_CHANGE_PASSWORD E1)', () => {
    const navigation = buildNavigation(routes, { permissions: ADMIN_PERMS })
    const opSection = navigation.primary.find((item) => item.key === 'section:operations')
    expect(opSection?.children?.map((c) => c.title)).toEqual([
      '主机信息采集',
      'SSH账号登录校验',
      'SSH账号过期时间查询',
      'SSH账号密码延期',
      'SSH账号密码修改',
      '定时调度'
    ])
  })

  it('USER 权限 → 运维作业不含批量改密 / 凭据组不含密码查询 (POWER_USER 专属点)', () => {
    const navigation = buildNavigation(routes, { permissions: USER_PERMS })
    const opSection = navigation.primary.find((item) => item.key === 'section:operations')
    expect(opSection?.children?.map((c) => c.title)).not.toContain('SSH账号密码修改')
    const credentialsSection = navigation.primary.find((item) => item.key === 'section:credentials')
    expect(credentialsSection?.children?.map((c) => c.title)).not.toContain('SSH密码查询')
  })

  it('POWER_USER 权限 → SSH密码查询 / 密码修改 / API 文档 可见, system section 仍不显示', () => {
    const navigation = buildNavigation(routes, { permissions: POWER_USER_PERMS })
    const credentialsSection = navigation.primary.find((item) => item.key === 'section:credentials')
    expect(credentialsSection?.children?.map((c) => c.title)).toContain('SSH密码查询')
    const opSection = navigation.primary.find((item) => item.key === 'section:operations')
    expect(opSection?.children?.map((c) => c.title)).toContain('SSH账号密码修改')
    expect(navigation.utility.map((item) => item.title)).toEqual(['系统信息', 'API 文档'])
    expect(navigation.primary.find((item) => item.key === 'section:system')).toBeUndefined()
  })

  it('USER 权限 → 「文件管理」分组 (order 7) 紧随远程终端、位于资产管理之前, 组含文件浏览+文件分发', () => {
    const userNav = buildNavigation(routes, { permissions: USER_PERMS })
    const titles = userNav.primary.map((item) => item.title)
    expect(titles).toContain('远程终端')
    const filesSection = userNav.primary.find((item) => item.key === 'section:files')
    expect(filesSection?.title).toBe('文件管理')
    expect(titles.indexOf('文件管理')).toBe(titles.indexOf('远程终端') + 1)
    expect(titles.indexOf('文件管理')).toBe(titles.indexOf('资产管理') - 1)
    expect(filesSection?.children?.map((c) => c.title)).toEqual(['文件浏览', '文件分发'])
  })

  it('GUEST 权限 (空集) → 主菜单全空, utility 只剩系统信息', () => {
    const navigation = buildNavigation(routes, { permissions: [] })
    expect(navigation.primary).toEqual([])
    expect(navigation.utility.map((item) => item.title)).toEqual(['系统信息'])
  })
})
