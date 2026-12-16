import type { RouteRecordRaw } from 'vue-router'

/**
 * 路由总表。Layout 在父路由挂载，子路由在 main 区渲染。
 *
 * 所有 path 都不含 /app/ 前缀，由 createWebHistory 的 base 处理。
 * 菜单、激活项和面包屑父级统一由 meta 描述，DefaultLayout 不维护第二份路由配置。
 *
 * 鉴权相关字段 (SPEC_PERMISSION_SYSTEM §6, 2026-11-03 requiredRoles → requiredPerm 改造):
 * <ul>
 *   <li>{@code meta.public} — 公开路由, 无需 token (/login /register /pending)</li>
 *   <li>{@code meta.requiredPerm} — 路由级权限点, 单编码 (§1 目录); 缺省 = 任何已登录用户</li>
 *   <li>{@code meta.hideInMenu} — 强制不参与菜单渲染</li>
 * </ul>
 */
export const routes: RouteRecordRaw[] = [
  // ============ 鉴权 — 顶级平铺路由 (不入 DefaultLayout) ============
  {
    path: '/login',
    name: 'login',
    component: () => import('@/views/auth/LoginView.vue'),
    meta: {
      title: '登录',
      public: true,
      hideInMenu: true
    }
  },
  {
    path: '/register',
    name: 'register',
    component: () => import('@/views/auth/RegisterView.vue'),
    meta: {
      title: '注册',
      public: true,
      hideInMenu: true
    }
  },
  {
    path: '/pending',
    name: 'pending-approval',
    component: () => import('@/views/auth/PendingApprovalView.vue'),
    meta: {
      title: '等待审核',
      public: true,
      hideInMenu: true
    }
  },
  // ============ DefaultLayout 包裹的业务路由 ============
  {
    path: '/',
    component: () => import('@/layouts/DefaultLayout.vue'),
    children: [
      {
        path: '',
        name: 'home',
        component: () => import('@/views/HomeView.vue'),
        meta: {
          title: '工作台',
          menu: { area: 'primary', order: 0, icon: 'Odometer' },
          requiredPerm: 'workbench:view'
        }
      },
      // ============ 资产管理 ============
      {
        path: 'host/list',
        name: 'host-list',
        component: () => import('@/views/host/HostListView.vue'),
        meta: {
          title: '主机资产',
          menu: { area: 'primary', section: 'assets', order: 10 },
          requiredPerm: 'host:view'
        }
      },
      {
        path: 'host/detail/:id',
        name: 'host-detail',
        component: () => import('@/views/host/HostDetailView.vue'),
        meta: {
          title: '主机详情',
          activeMenu: '/host/list',
          breadcrumbParent: '/host/list',
          requiredPerm: 'host:view'
        },
        props: true
      },
      {
        path: 'terminal',
        name: 'terminal',
        component: () => import('@/views/terminal/TerminalView.vue'),
        meta: {
          title: '远程终端',
          // 一级菜单 (工作台之后): 多标签会话中心, 支持多主机同时开终端
          menu: { area: 'primary', order: 5, icon: 'Connection' },
          // 后端 WS 握手按 terminal:use 判定 (AuthHandshakeInterceptor) — 路由级 + 菜单级对齐
          requiredPerm: 'terminal:use'
        }
      },
      // ============ 文件管理组 (V13 浏览 + V22 分发, 2026-10-16 升为二级菜单组) ============
      {
        path: 'files',
        name: 'file-manager',
        component: () => import('@/views/file/FileManagerView.vue'),
        meta: {
          title: '文件浏览',
          menu: { area: 'primary', section: 'files', order: 10 },
          requiredPerm: 'file:view'
        }
      },
      // 文件分发 (SPEC_FILE_DISTRIBUTION): Excel 编排的批量传输, 一页流 详情页含草稿/预检/执行/结果
      {
        path: 'file-dist',
        name: 'file-dist-list',
        component: () => import('@/views/file-dist/FileDistListView.vue'),
        meta: {
          title: '文件分发',
          menu: { area: 'primary', section: 'files', order: 20 },
          requiredPerm: 'filedist:view'
        }
      },
      {
        path: 'file-dist/help',
        name: 'file-dist-help',
        component: () => import('@/views/file-dist/FileDistHelpView.vue'),
        meta: {
          title: '文件分发帮助',
          activeMenu: '/file-dist',
          breadcrumbParent: '/file-dist',
          hideInMenu: true,
          requiredPerm: 'filedist:view'
        }
      },
      {
        path: 'file-dist/:taskId',
        name: 'file-dist-detail',
        component: () => import('@/views/file-dist/FileDistDetailView.vue'),
        meta: {
          title: '分发任务详情',
          activeMenu: '/file-dist',
          breadcrumbParent: '/file-dist',
          requiredPerm: 'filedist:view'
        },
        props: true
      },
      {
        path: 'host-label',
        name: 'host-label',
        component: () => import('@/views/host/HostLabelView.vue'),
        meta: {
          title: '资产标签管理',
          menu: { area: 'primary', section: 'assets', order: 20 },
          requiredPerm: 'host:view'
        }
      },
      // ============ 服务管理 (原进程纳管, 升级为一级菜单, SPEC_PROCESS_MANAGEMENT) ============
      {
        path: 'process/list',
        name: 'process-list',
        component: () => import('@/views/process/ProcessListView.vue'),
        meta: {
          title: '通用服务',
          menu: { area: 'primary', section: 'services', order: 10 },
          requiredPerm: 'process:view'
        }
      },
      {
        path: 'process/create',
        name: 'process-create',
        component: () => import('@/views/process/ProcessCreateView.vue'),
        meta: {
          title: '纳管通用服务',
          activeMenu: '/process/list',
          breadcrumbParent: '/process/list',
          requiredPerm: 'process:operate'
        }
      },
      // 服务批量导入 (V21, 一期建草稿): 从服务列表页头「导入服务」进入, 不进菜单
      {
        path: 'process/import',
        name: 'process-import',
        component: () => import('@/views/process/ProcessImportView.vue'),
        meta: {
          title: '服务导入',
          activeMenu: '/process/list',
          breadcrumbParent: '/process/list',
          requiredPerm: 'process:operate'
        }
      },
      {
        path: 'process/detail/:id',
        name: 'process-detail',
        component: () => import('@/views/process/ProcessDetailView.vue'),
        meta: {
          title: '通用服务详情',
          activeMenu: '/process/list',
          breadcrumbParent: '/process/list',
          requiredPerm: 'process:view'
        },
        props: true
      },
      // 特征匹配向导 (v2, 2026-09-22): 三组特征分步编辑, 从详情页「特征匹配」进入, 不进菜单
      {
        path: 'process/:id/patterns',
        name: 'process-pattern-wizard',
        component: () => import('@/views/process/ProcessPatternWizardView.vue'),
        meta: {
          title: '特征匹配',
          activeMenu: '/process/list',
          breadcrumbParent: '/process/detail/:id',
          requiredPerm: 'process:operate'
        }
      },
      // ============ systemd 服务纳管 (V10, 与进程纳管平行 — 权威真相源) ============
      {
        path: 'systemd/list',
        name: 'systemd-list',
        component: () => import('@/views/systemd/SystemdListView.vue'),
        meta: {
          title: 'systemd 服务',
          menu: { area: 'primary', section: 'services', order: 15 },
          requiredPerm: 'systemd:view'
        }
      },
      {
        path: 'systemd/create',
        name: 'systemd-create',
        component: () => import('@/views/systemd/SystemdCreateView.vue'),
        meta: {
          title: '纳管 systemd 服务',
          activeMenu: '/systemd/list',
          breadcrumbParent: '/systemd/list',
          requiredPerm: 'systemd:operate'
        }
      },
      {
        path: 'systemd/detail/:id',
        name: 'systemd-detail',
        component: () => import('@/views/systemd/SystemdDetailView.vue'),
        meta: {
          title: 'systemd 服务详情',
          activeMenu: '/systemd/list',
          breadcrumbParent: '/systemd/list',
          requiredPerm: 'systemd:view'
        },
        props: true
      },
      {
        path: 'process-label',
        name: 'process-label',
        component: () => import('@/views/process/ProcessLabelView.vue'),
        meta: {
          title: '服务标签管理',
          menu: { area: 'primary', section: 'services', order: 30 },
          requiredPerm: 'process:view'
        }
      },
      // ============ 服务台账 (SPEC_SERVICE_TOPOLOGY): 矩阵总览, 服务管理 section 唯一菜单入口 ============
      // order 5 排 section 首位 (2026-11-10): 服务全量录入后台账是日常主入口, 前置于通用服务
      {
        path: 'topo',
        name: 'topo-overview',
        component: () => import('@/views/topo/TopologyOverviewView.vue'),
        meta: {
          title: '服务台账',
          menu: { area: 'primary', section: 'services', order: 5 },
          requiredPerm: 'topology:view'
        }
      },
      // 集群详情: 集群概况 + 该集群的服务集卡片 (矩阵行头 / 目录计数点击进入, 不进菜单)
      {
        path: 'topo/clusters/:clusterId',
        name: 'topo-cluster-drill',
        component: () => import('@/views/topo/TopologyClusterDrillView.vue'),
        meta: {
          title: '集群详情',
          activeMenu: '/topo',
          breadcrumbParent: '/topo',
          requiredPerm: 'topology:view'
        },
        props: true
      },
      // 服务集详情: 服务集概况 + 按集群分组的实例 (矩阵行头 / 目录计数点击进入, 不进菜单)
      {
        path: 'topo/services/:serviceId',
        name: 'topo-service-drill',
        component: () => import('@/views/topo/TopologyServiceDrillView.vue'),
        meta: {
          title: '服务集详情',
          activeMenu: '/topo',
          breadcrumbParent: '/topo',
          requiredPerm: 'topology:view'
        },
        props: true
      },
      // 发布单元 = 服务集 × 集群 (矩阵格子 / 两条详情路径的共同终点, 整页实例表; 不进菜单)
      {
        path: 'topo/clusters/:clusterId/services/:serviceId',
        name: 'topo-cell',
        component: () => import('@/views/topo/TopologyCellView.vue'),
        meta: {
          title: '发布单元',
          activeMenu: '/topo',
          breadcrumbParent: '/topo',
          requiredPerm: 'topology:view'
        },
        props: true
      },
      // 集群与服务集目录 (纯 CRUD 配置页 — 低频不进菜单, 从台账页头/统计卡进入; 先例: 服务导入)
      {
        path: 'topo/config',
        name: 'topo-config',
        component: () => import('@/views/topo/TopologyConfigView.vue'),
        meta: {
          title: '集群与服务集管理',
          activeMenu: '/topo',
          breadcrumbParent: '/topo',
          hideInMenu: true,
          requiredPerm: 'topology:view'
        }
      },
      // 批量加入服务集 / 集群 (两动作一页, 唯一加入流程; 不进菜单 — 从详情页空态 / 未加入卡 / 通用服务清单批量栏进入)
      {
        path: 'topo/bind-batch',
        name: 'topo-bind-batch',
        component: () => import('@/views/topo/TopologyBindBatchView.vue'),
        meta: {
          title: '批量加入',
          activeMenu: '/topo',
          breadcrumbParent: '/topo',
          requiredPerm: 'topology:operate'
        }
      },
      // 批量移出 (加入的逆向, 同组件 op 由路径区分; 不进菜单 — 从总览「已加入服务集」卡进入)
      {
        path: 'topo/unbind-batch',
        name: 'topo-unbind-batch',
        component: () => import('@/views/topo/TopologyBindBatchView.vue'),
        meta: {
          title: '批量移出',
          activeMenu: '/topo',
          breadcrumbParent: '/topo',
          requiredPerm: 'topology:operate'
        }
      },
      // ============ 服务发版与回滚 (SPEC_RELEASE_ROLLBACK, services 分区 order 20) ============
      // 主线末环: 台账(5) → 实体清单(通用10/systemd15) → 发版(20) → 服务集重启(25); 辅助类(标签/引用账号)后置
      {
        path: 'release',
        name: 'release-list',
        component: () => import('@/views/release/ReleaseListView.vue'),
        meta: {
          title: '发版管理',
          menu: { area: 'primary', section: 'services', order: 20 },
          requiredPerm: 'release:view'
        }
      },
      // 发布向导四步 (FE2): 制品 → 范围 → 落位与解析 → 批次与冻结; 不进菜单, 从列表页头「新建发布」进入
      {
        path: 'release/wizard',
        name: 'release-wizard',
        component: () => import('@/views/release/ReleaseWizardView.vue'),
        meta: {
          title: '新建发布单',
          activeMenu: '/release',
          breadcrumbParent: '/release',
          hideInMenu: true,
          requiredPerm: 'release:operate'
        }
      },
      // 发布单详情 (FE3): 批次进度 + 操作条 + 行状态表; 不进菜单, 从列表「查看」进入
      {
        path: 'release/tasks/:taskId',
        name: 'release-detail',
        component: () => import('@/views/release/ReleaseDetailView.vue'),
        meta: {
          title: '发布单详情',
          activeMenu: '/release',
          breadcrumbParent: '/release',
          requiredPerm: 'release:view'
        },
        props: true
      },
      // ============ 服务集重启 (SPEC_RESTART, restart/ 包, services 分区 order 25) ============
      // 命名对齐拓扑术语: 按「服务集」批量滚动重启 (STOP→START→VERIFY), 与单服务启停 (通用服务/systemd 详情页) 区分
      {
        path: 'restart',
        name: 'restart-list',
        component: () => import('@/views/restart/RestartListView.vue'),
        meta: {
          title: '服务集重启',
          menu: { area: 'primary', section: 'services', order: 25 },
          requiredPerm: 'restart:view'
        }
      },
      // 重启向导两步 (范围 → 策略与冻结); 不进菜单, 从列表页头「新建重启」进入
      {
        path: 'restart/wizard',
        name: 'restart-wizard',
        component: () => import('@/views/restart/RestartWizardView.vue'),
        meta: {
          title: '新建重启单',
          activeMenu: '/restart',
          breadcrumbParent: '/restart',
          hideInMenu: true,
          requiredPerm: 'restart:operate'
        }
      },
      // 重启单详情: 批次进度 + 操作条 + 行状态表; 不进菜单, 从列表「查看」进入
      {
        path: 'restart/tasks/:taskId',
        name: 'restart-detail',
        component: () => import('@/views/restart/RestartDetailView.vue'),
        meta: {
          title: '重启单详情',
          activeMenu: '/restart',
          breadcrumbParent: '/restart',
          requiredPerm: 'restart:view'
        },
        props: true
      },
      // ============ SSH账号管理 ============
      {
        path: 'account/list',
        name: 'account-list',
        component: () => import('@/views/account/AccountListView.vue'),
        meta: {
          title: 'SSH账号清单',
          menu: { area: 'primary', section: 'credentials', order: 10 },
          requiredPerm: 'account:view'
        }
      },
      {
        path: 'account/detail/:id',
        name: 'account-detail',
        component: () => import('@/views/account/AccountDetailView.vue'),
        meta: {
          title: 'SSH账号详情',
          activeMenu: '/account/list',
          breadcrumbParent: '/account/list',
          requiredPerm: 'account:view'
        },
        props: true
      },
      {
        path: 'account/create',
        name: 'account-create',
        component: () => import('@/views/account/AccountCreateView.vue'),
        meta: {
          title: '新建 SSH账号',
          activeMenu: '/account/list',
          breadcrumbParent: '/account/list',
          requiredPerm: 'account:edit'
        }
      },
      {
        path: 'account/import',
        name: 'account-import',
        component: () => import('@/views/account/AccountImportView.vue'),
        meta: {
          title: 'SSH账号导入',
          menu: { area: 'primary', section: 'credentials', order: 20 },
          requiredPerm: 'account:import'
        }
      },
      {
        path: 'account/password-query',
        name: 'account-password-query',
        component: () => import('@/views/account/PasswordQueryView.vue'),
        meta: {
          title: 'SSH密码查询',
          menu: { area: 'primary', section: 'credentials', order: 15 },
          // 明文密码查看 — 高敏, POWER_USER 及以上
          requiredPerm: 'account:password:view'
        }
      },
      {
        path: 'account/expiring',
        name: 'account-expiring',
        component: () => import('@/views/account/ExpiringAccountView.vue'),
        meta: {
          title: '临期账号',
          menu: { area: 'primary', section: 'credentials', order: 25 },
          requiredPerm: 'account:view'
        }
      },
      // 服务引用账号 (SPEC_SERVICE_REFERENCED_ACCOUNTS §4.1): 归服务管理组 order 35 辅助区末位
      // (2026-11-26 从 order 12 后移 — 交叉查询视图不再楔进「通用服务/systemd」实体清单主线).
      // 账号/服务详情是共享终点，下钻带 from=account-service-refs 便于返回，不改其 activeMenu。
      {
        path: 'account/service-refs',
        name: 'account-service-refs',
        component: () => import('@/views/account/ServiceReferencedAccountView.vue'),
        meta: {
          title: '服务引用账号',
          menu: { area: 'primary', section: 'services', order: 35 },
          requiredPerm: 'account:view'
        }
      },
      {
        path: 'account-label',
        name: 'account-label',
        component: () => import('@/views/account/AccountLabelView.vue'),
        meta: {
          title: '账号标签管理',
          menu: { area: 'primary', section: 'credentials', order: 30 },
          requiredPerm: 'account:view'
        }
      },
      // ============ 运维作业 ============
      {
        path: 'op/collect',
        name: 'op-collect',
        component: () => import('@/views/operation/CollectOpView.vue'),
        meta: {
          title: '主机信息采集',
          menu: { area: 'primary', section: 'operations', order: 10 },
          requiredPerm: 'host:collect'
        }
      },
      {
        path: 'op/check',
        name: 'op-check',
        component: () => import('@/views/operation/CheckOpView.vue'),
        meta: {
          title: 'SSH账号登录校验',
          menu: { area: 'primary', section: 'operations', order: 20 },
          requiredPerm: 'account:ssh:check'
        }
      },
      {
        path: 'op/expire',
        name: 'op-expire',
        component: () => import('@/views/operation/ExpireOpView.vue'),
        meta: {
          title: 'SSH账号过期时间查询',
          menu: { area: 'primary', section: 'operations', order: 30 },
          requiredPerm: 'account:ssh:check'
        }
      },
      {
        path: 'op/reset-expiry',
        name: 'op-reset-expiry',
        component: () => import('@/views/operation/ResetExpiryOpView.vue'),
        meta: {
          title: 'SSH账号密码延期',
          menu: { area: 'primary', section: 'operations', order: 40 },
          requiredPerm: 'account:password:reset-expiry'
        }
      },
      // SSH账号密码修改 (主机侧改密向导, SPEC_CHANGE_PASSWORD §3.1 E1):
      // 与其它 SSH op 同组同命名 (operationLabel: changePassword → SSH账号密码修改) —
      // 语义是"SSH 上去改主机侧密码", 不是平台登录密码 (后者在个人中心改)
      {
        path: 'op/change-password',
        name: 'op-change-password',
        component: () => import('@/views/account/ChangePasswordWizardView.vue'),
        meta: {
          title: 'SSH账号密码修改',
          menu: { area: 'primary', section: 'operations', order: 45 },
          // 批量改密 — 高敏, POWER_USER 及以上 (后端 account:password:change 方法级收紧)
          requiredPerm: 'account:password:change'
        }
      },
      // ============ 定时调度 (Quartz 闹钟 → 复用 task 链路) ============
      {
        path: 'scheduled-tasks',
        name: 'scheduled-task-list',
        component: () => import('@/views/scheduled-task/ScheduleListView.vue'),
        meta: {
          title: '定时调度',
          menu: { area: 'primary', section: 'operations', order: 50 },
          requiredPerm: 'schedule:view'
        }
      },
      {
        path: 'scheduled-tasks/create',
        name: 'scheduled-task-create',
        component: () => import('@/views/scheduled-task/ScheduleFormView.vue'),
        meta: {
          title: '新建定时调度',
          activeMenu: '/scheduled-tasks',
          breadcrumbParent: '/scheduled-tasks',
          requiredPerm: 'schedule:operate'
        }
      },
      {
        path: 'scheduled-tasks/:id',
        name: 'scheduled-task-detail',
        component: () => import('@/views/scheduled-task/ScheduleDetailView.vue'),
        meta: {
          title: '调度详情',
          activeMenu: '/scheduled-tasks',
          breadcrumbParent: '/scheduled-tasks',
          requiredPerm: 'schedule:view'
        },
        props: true
      },
      // ============ 任务中心 ============
      {
        path: 'task',
        name: 'task-list',
        component: () => import('@/views/task/TaskListView.vue'),
        meta: {
          title: '执行记录',
          menu: { area: 'primary', section: 'tasks', order: 10 },
          requiredPerm: 'task:view'
        }
      },
      {
        path: 'task/:id',
        name: 'task-detail',
        component: () => import('@/views/task/TaskDetailView.vue'),
        meta: {
          title: '任务详情',
          activeMenu: '/task',
          breadcrumbParent: '/task',
          requiredPerm: 'task:view'
        },
        props: true
      },
      // ============ 辅助区 ============
      {
        path: 'about',
        name: 'about',
        component: () => import('@/views/system/AboutView.vue'),
        meta: {
          title: '系统信息',
          menu: { area: 'utility', order: 10, icon: 'Setting' }
        }
      },
      {
        path: 'system/api-docs',
        name: 'system-api-docs',
        component: () => import('@/views/system/ApiDocsView.vue'),
        meta: {
          title: 'API 文档',
          menu: { area: 'utility', order: 20, icon: 'Document' },
          // D14 刻意收紧: POWER_USER 及以上 (种子 system:apidocs 挂 POWER_USER)
          requiredPerm: 'system:apidocs'
        }
      },
      // ============ 个人中心 (平台用户; 不进凭据 section, 不关联账号清单侧栏高亮) ============
      {
        path: 'profile',
        name: 'profile',
        component: () => import('@/views/account/ProfileView.vue'),
        meta: {
          title: '个人中心',
          hideInMenu: true,
          requiredPerm: 'auth:profile:edit'
        }
      },
      // ============ 系统管理 (section: system, 按权限点过滤) ============
      {
        path: 'admin/users',
        name: 'admin-user-list',
        component: () => import('@/views/admin/UserListView.vue'),
        meta: {
          title: '用户管理',
          menu: { area: 'primary', section: 'system', order: 10 },
          requiredPerm: 'admin:user:manage'
        }
      },
      {
        path: 'admin/users/pending',
        name: 'admin-user-pending',
        component: () => import('@/views/admin/UserListView.vue'),
        meta: {
          title: '待审核用户',
          activeMenu: '/admin/users',
          breadcrumbParent: '/admin/users',
          menu: { area: 'primary', section: 'system', order: 11 },
          requiredPerm: 'admin:user:manage'
        }
      },
      {
        path: 'admin/roles',
        name: 'admin-role-permission',
        component: () => import('@/views/admin/RolePermissionView.vue'),
        meta: {
          title: '角色与权限',
          menu: { area: 'primary', section: 'system', order: 15 },
          requiredPerm: 'admin:role:manage'
        }
      },
      {
        path: 'admin/simulate',
        name: 'admin-permission-simulate',
        component: () => import('@/views/admin/PermissionSimulateView.vue'),
        meta: {
          title: '权限仿真',
          menu: { area: 'primary', section: 'system', order: 16 },
          requiredPerm: 'admin:role:manage'
        }
      },
      {
        path: 'admin/sessions',
        name: 'admin-session-list',
        component: () => import('@/views/admin/SessionListView.vue'),
        meta: {
          title: '在线会话',
          menu: { area: 'primary', section: 'system', order: 20 },
          requiredPerm: 'admin:session:manage'
        }
      },
      {
        path: 'admin/login-logs',
        name: 'admin-login-logs',
        component: () => import('@/views/admin/LoginLogView.vue'),
        meta: {
          title: '登录审计',
          menu: { area: 'primary', section: 'system', order: 30 },
          requiredPerm: 'admin:log:view'
        }
      }
    ]
  },
  {
    path: '/:pathMatch(.*)*',
    name: 'not-found',
    component: () => import('@/views/NotFoundView.vue'),
    meta: { title: '页面不存在' }
  }
]
