export type MenuArea = 'primary' | 'utility'
export type MenuSection =
  | 'assets'
  | 'services'
  | 'credentials'
  | 'operations'
  | 'tasks'
  | 'files'
  | 'system'

export interface RouteMenuMeta {
  area: MenuArea
  order: number
  icon?: string
  section?: MenuSection
}

declare module 'vue-router' {
  interface RouteMeta {
    title: string
    menu?: RouteMenuMeta
    activeMenu?: string
    breadcrumbParent?: string
    /** 公开路由 — 无需 token 即可访问 (如 /login /register /pending) */
    public?: boolean
    /**
     * 路由级权限点 — 单编码 (SPEC_PERMISSION_SYSTEM §1, 如 'host:view' / 'admin:user:manage').
     * 缺省 = 任何已登录用户; 判定走 auth.hasPermission (无特殊角色特判, 继承链后端已展开).
     */
    requiredPerm?: string
    /** 强制不参与菜单渲染 (如 /login /register — 即使在 DefaultLayout 下也隐藏) */
    hideInMenu?: boolean
  }
}

export {}
