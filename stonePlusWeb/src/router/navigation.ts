import type { RouteLocationNormalizedLoaded, RouteRecordRaw } from 'vue-router'
import type { MenuSection } from './meta'

export interface NavigationItem {
  key: string
  title: string
  icon?: string
  path?: string
  order: number
  children?: NavigationItem[]
}

export interface NavigationModel {
  primary: NavigationItem[]
  utility: NavigationItem[]
}

export interface BreadcrumbItem {
  title: string
  path?: string
}

interface SectionMeta {
  key: MenuSection
  title: string
  icon: string
  order: number
}

const MENU_SECTIONS: readonly SectionMeta[] = [
  { key: 'assets', title: '资产管理', icon: 'Monitor', order: 10 },
  { key: 'services', title: '服务管理', icon: 'Cpu', order: 15 },
  { key: 'credentials', title: 'SSH账号管理', icon: 'Key', order: 20 },
  { key: 'files', title: '文件管理', icon: 'FolderOpened', order: 7 },
  { key: 'operations', title: '运维作业', icon: 'Operation', order: 30 },
  { key: 'tasks', title: '任务中心', icon: 'Document', order: 40 },
  { key: 'system', title: '系统管理', icon: 'Setting', order: 50 }
]

function appRoutes(routes: readonly RouteRecordRaw[]): RouteRecordRaw[] {
  return routes.find((route) => route.path === '/')?.children ?? []
}

function absolutePath(path: string): string {
  if (!path) return '/'
  return path.startsWith('/') ? path : `/${path}`
}

/**
 * 菜单可见性判定 — 与 {@link decideRoute} 权限点语义一致 (无特殊角色特判 / 缺省 false).
 * <p>空 / undefined requiredPerm 视为不限制, 返回 true.
 */
export function hasMenuAccess(
  requiredPerm: string | undefined,
  permissions: readonly string[] | null | undefined
): boolean {
  if (!requiredPerm) return true
  if (!permissions) return false
  return permissions.includes(requiredPerm)
}

function menuItem(route: RouteRecordRaw): NavigationItem {
  const menu = route.meta?.menu
  return {
    key: absolutePath(route.path),
    title: route.meta?.title ?? String(route.name ?? route.path),
    icon: menu?.icon,
    path: absolutePath(route.path),
    order: menu?.order ?? 0
  }
}

function sectionItem(section: SectionMeta, routes: readonly RouteRecordRaw[]): NavigationItem | null {
  const children = routes
    .filter((route) => route.meta?.menu?.section === section.key)
    .map(menuItem)
    .sort((left, right) => left.order - right.order)

  if (!children.length) return null

  return {
    key: `section:${section.key}`,
    title: section.title,
    icon: section.icon,
    order: section.order,
    children
  }
}

/**
 * 由路由元数据派生主 / 辅助菜单.
 *
 * @param routes 全量路由配置
 * @param options.permissions 当前用户权限点集合 (null/undefined = 未登录). 影响菜单的 {@code requiredPerm} 过滤.
 */
export function buildNavigation(
  routes: readonly RouteRecordRaw[],
  options: { permissions?: readonly string[] | null } = {}
): NavigationModel {
  const { permissions = null } = options
  // 1. meta.menu 路由 → 过滤掉 hideInMenu / 未通过权限点的
  const visibleRoutes = appRoutes(routes).filter((route) => {
    if (!route.meta?.menu) return false
    if (route.meta.hideInMenu) return false
    return hasMenuAccess(route.meta.requiredPerm, permissions)
  })

  const primaryStandalone = visibleRoutes
    .filter((route) => route.meta?.menu?.area === 'primary' && !route.meta.menu.section)
    .map(menuItem)
  const primarySections = MENU_SECTIONS.map((section) => sectionItem(section, visibleRoutes)).filter(
    (item): item is NavigationItem => item !== null
  )
  const utility = visibleRoutes
    .filter((route) => route.meta?.menu?.area === 'utility')
    .map(menuItem)
    .sort((left, right) => left.order - right.order)

  return {
    primary: [...primaryStandalone, ...primarySections].sort((left, right) => left.order - right.order),
    utility
  }
}

function routeByPath(routes: readonly RouteRecordRaw[], path: string): RouteRecordRaw | undefined {
  return appRoutes(routes).find((route) => absolutePath(route.path) === path)
}

function sectionBreadcrumb(route: RouteRecordRaw | undefined): BreadcrumbItem[] {
  const sectionKey = route?.meta?.menu?.section
  if (!sectionKey) return []
  const section = MENU_SECTIONS.find((item) => item.key === sectionKey)
  return section ? [{ title: section.title }] : []
}

export function buildBreadcrumbs(
  route: RouteLocationNormalizedLoaded,
  routes: readonly RouteRecordRaw[]
): BreadcrumbItem[] {
  const home: BreadcrumbItem = { title: '工作台', path: '/' }
  if (route.path === '/') return [{ title: home.title }]

  const parentPath = route.meta.breadcrumbParent
  const parentRoute = parentPath ? routeByPath(routes, parentPath) : undefined
  const currentRoute = routeByPath(routes, route.path)
  const menuRoute = parentRoute ?? currentRoute
  const section = sectionBreadcrumb(menuRoute)
  const parent = parentRoute ? [{ title: parentRoute.meta?.title ?? '', path: parentPath }] : []
  const current = [{ title: route.meta.title }]

  return [home, ...section, ...parent, ...current]
}

export function resolveActiveMenu(route: RouteLocationNormalizedLoaded): string {
  return route.meta.activeMenu ?? route.path
}