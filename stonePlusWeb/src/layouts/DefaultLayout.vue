<template>
  <el-container class="layout">
    <el-aside
      :width="collapsed ? '64px' : '232px'"
      class="aside"
    >
      <button
        class="logo"
        type="button"
        aria-label="返回工作台"
        @click="router.push('/')"
      >
        <span class="logo-mark">
          <svg
            viewBox="0 0 24 24"
            width="18"
            height="18"
            fill="none"
            aria-hidden="true"
          >
            <path
              d="M4 18 L10 6 L14 14 L20 4"
              stroke="currentColor"
              stroke-width="2.2"
              stroke-linecap="round"
              stroke-linejoin="round"
            />
          </svg>
        </span>
        <span
          v-if="!collapsed"
          class="logo-text"
        >StonePlus</span>
      </button>

      <el-scrollbar class="menu-scroll">
        <el-menu
          :default-active="activeMenu"
          :collapse="collapsed"
          :collapse-transition="false"
          :router="true"
          class="main-menu"
        >
          <template
            v-for="item in navigation.primary"
            :key="item.key"
          >
            <el-sub-menu
              v-if="item.children"
              :index="item.key"
            >
              <template #title>
                <el-icon><component :is="item.icon" /></el-icon>
                <span>{{ item.title }}</span>
              </template>
              <el-menu-item
                v-for="child in item.children"
                :key="child.key"
                :index="child.path ?? child.key"
              >
                {{ child.title }}
              </el-menu-item>
            </el-sub-menu>
            <el-menu-item
              v-else
              :index="item.path ?? item.key"
            >
              <el-icon><component :is="item.icon" /></el-icon>
              <template #title>
                {{ item.title }}
              </template>
            </el-menu-item>
          </template>
        </el-menu>
      </el-scrollbar>

      <el-menu
        :default-active="activeMenu"
        :collapse="collapsed"
        :collapse-transition="false"
        :router="true"
        class="utility-menu"
      >
        <el-menu-item
          v-for="item in navigation.utility"
          :key="item.key"
          :index="item.path ?? item.key"
        >
          <el-icon><component :is="item.icon" /></el-icon>
          <template #title>
            {{ item.title }}
          </template>
        </el-menu-item>
      </el-menu>
    </el-aside>

    <el-container>
      <el-header class="header">
        <el-tooltip
          :content="collapsed ? '展开导航' : '收起导航'"
          placement="bottom"
        >
          <el-button
            text
            class="collapse-button"
            :aria-label="collapsed ? '展开导航' : '收起导航'"
            @click="collapsed = !collapsed"
          >
            <el-icon><component :is="collapsed ? Expand : Fold" /></el-icon>
          </el-button>
        </el-tooltip>

        <el-breadcrumb
          aria-label="breadcrumb"
          separator="/"
          class="breadcrumb"
        >
          <el-breadcrumb-item
            v-for="(item, index) in breadcrumbs"
            :key="`${item.title}-${index}`"
            :to="item.path && index < breadcrumbs.length - 1 ? { path: item.path } : undefined"
          >
            {{ item.title }}
          </el-breadcrumb-item>
        </el-breadcrumb>

        <div class="header-right">
          <TimezonePicker />
          <UserDropdownMenu />
        </div>
      </el-header>

      <el-main class="main">
        <!-- 不包 <transition>: 所有 View 都是多根 SFC，Vue 3 Transition 无法为 Fragment 执行动画,
             会跳过子组件渲染。RouterView 必须继续直接挂载。 -->
        <RouterView />
      </el-main>
    </el-container>
  </el-container>
</template>

<script setup lang="ts">
import { computed, ref } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import { Expand, Fold } from '@element-plus/icons-vue'
import TimezonePicker from '@/components/common/TimezonePicker.vue'
import UserDropdownMenu from '@/components/common/UserDropdownMenu.vue'
import { routes } from '@/router/routes'
import { buildBreadcrumbs, buildNavigation, resolveActiveMenu } from '@/router/navigation'
import { useAuthStore } from '@/stores/auth'

const route = useRoute()
const router = useRouter()
const auth = useAuthStore()
const collapsed = ref(false)
// 菜单按当前用户权限点动态过滤 — 已登录用户看不到无权限的菜单项 (如 admin/* 需要对应 admin:* 权限)
const navigation = computed(() => buildNavigation(routes, { permissions: auth.permissions }))
const activeMenu = computed(() => resolveActiveMenu(route))
const breadcrumbs = computed(() => buildBreadcrumbs(route, routes))
</script>

<style scoped>
.layout {
  height: 100vh;
}

/* ============ 侧栏 — 浅色高级感 ============ */
.aside {
  display: flex;
  flex-direction: column;
  overflow: hidden;
  background: var(--sp-sidebar-bg);
  border-right: 1px solid var(--sp-sidebar-border);
  transition: width 0.2s cubic-bezier(0.4, 0, 0.2, 1);
}

.logo {
  display: flex;
  align-items: center;
  gap: var(--sp-space-2);
  width: 100%;
  height: 56px;
  padding: 0 var(--sp-space-4);
  color: var(--sp-text-primary);
  font: inherit;
  background: transparent;
  border: 0;
  cursor: pointer;
  flex-shrink: 0;
  transition: background 0.15s ease;
}

.logo:hover {
  background: var(--sp-sidebar-hover);
}

.logo-mark {
  display: grid;
  width: 28px;
  height: 28px;
  place-items: center;
  flex-shrink: 0;
  color: var(--sp-text-on-primary);
  background: linear-gradient(135deg, var(--sp-brand-primary) 0%, var(--sp-accent) 100%);
  border-radius: var(--sp-radius-md);
  box-shadow: var(--sp-shadow-primary);
  transition: transform 0.2s ease;
}

.logo:hover .logo-mark {
  transform: scale(1.05);
}

.logo-text {
  font-size: var(--sp-font-size-md);
  font-weight: 600;
  letter-spacing: -0.01em;
  white-space: nowrap;
  overflow: hidden;
  text-overflow: ellipsis;
}

.menu-scroll {
  flex: 1;
  padding: var(--sp-space-2) var(--sp-space-2) 0;
}

.main-menu,
.utility-menu {
  border-right: 0;
  background: transparent;
  /* 层级缩进走 EP 自己的变量, 不跟它的 padding 计算抢优先级.
     一级文字基线 = 20(padding) + 24(图标盒) + 5(间距) = 49px;
     二级再缩进 14px → 63px, 而 EP 的缩进是 base(20) + level(1) × level-padding,
     故 level-padding = 63 - 20 = 43px. 改图标盒宽度时这里要同步. */
  --el-menu-level-padding: 43px;
}

.utility-menu {
  padding: var(--sp-space-2);
  border-top: 1px solid var(--sp-divider);
  flex-shrink: 0;
}

/* 菜单项 — 完全扁平 Linear 风格 (2026-08-18):
   - margin: 0 (紧贴, 不留块间 gap)
   - border-radius: 0 (默认/hover/active 都不圆角, 纯矩形)
   - 层级区分靠 字号 / 字重 / 色阶 / 缩进 四层 (2026-09-14 重构):
       一级 = 14px · 500 · slate-600 · 38px 高
       二级 = 14px · 400 · slate-500 · 32px 高, 叠在分组导轨上 */
.main-menu :deep(.el-menu-item),
.main-menu :deep(.el-sub-menu__title),
.utility-menu :deep(.el-menu-item) {
  margin: 0;
  height: 38px;
  line-height: 38px;
  color: var(--sp-text-secondary);
  font-size: var(--sp-font-size-sm);
  font-weight: 500;
  border-radius: 0;
  transition: background-color 0.12s ease, color 0.12s ease;
}

.main-menu :deep(.el-menu-item .el-icon),
.main-menu :deep(.el-sub-menu__title .el-icon),
.utility-menu :deep(.el-menu-item .el-icon) {
  font-size: 16px;
  color: var(--sp-text-muted);
  transition: color 0.12s ease;
}

/* EP 只给 .el-menu-item 的图标定了盒宽 (24px) + 右间距 (5px), 非折叠态的
   .el-sub-menu__title 没有这条规则 → 分组标题图标只占 1em, 与文字紧贴且比
   独立项偏左. 补齐后一级两类标题文字落在同一基线 (49px). */
.main-menu :deep(.el-sub-menu__title .el-icon) {
  width: 24px;
  margin-right: 5px;
}

/* hover: 文字用深色 (原值 --sp-sidebar-text-active 是 #ffffff,
   配 --sp-sidebar-hover 近白底 = 标签悬停即消失) */
.main-menu :deep(.el-menu-item:hover),
.main-menu :deep(.el-sub-menu__title:hover),
.utility-menu :deep(.el-menu-item:hover) {
  color: var(--sp-text-primary);
  background: var(--sp-sidebar-hover);
}

.main-menu :deep(.el-menu-item:hover .el-icon),
.main-menu :deep(.el-sub-menu__title:hover .el-icon),
.utility-menu :deep(.el-menu-item:hover .el-icon) {
  color: var(--sp-text-primary);
}

/* 一级独立项 (工作台/远程终端/文件管理) — 主入口, 保留主色实心 active.
   带 :hover 变体是因为 hover 选择器权重 (4) 高于 is-active (3), 不显式压住的话
   悬停在当前项上会掉回 hover 浅底、看起来像"取消选中" */
.main-menu :deep(.el-menu-item.is-active),
.main-menu :deep(.el-menu-item.is-active:hover),
.utility-menu :deep(.el-menu-item.is-active),
.utility-menu :deep(.el-menu-item.is-active:hover) {
  color: var(--sp-sidebar-active-text);
  background: var(--sp-sidebar-active);
  font-weight: 600;
  /* 扁平化: 不加 box-shadow, 纯矩形实色 */
}

.main-menu :deep(.el-menu-item.is-active .el-icon),
.main-menu :deep(.el-menu-item.is-active:hover .el-icon),
.utility-menu :deep(.el-menu-item.is-active .el-icon),
.utility-menu :deep(.el-menu-item.is-active:hover .el-icon) {
  color: #ffffff;
}

/* 二级项 — 轻一档 + 浅一档 + 缩进 63px (一级 49px + 14px); 字号与一级同档,
   层级不再靠字号区分 (2026-09-14: 13px 偏小, 改回 sm 档) */
.main-menu :deep(.el-sub-menu .el-menu-item) {
  height: 32px;
  line-height: 32px;
  font-size: var(--sp-font-size-sm);
  font-weight: 400;
  color: var(--sp-sidebar-text);
  min-width: 0;
  border-radius: 0;
}

/* 分组导轨 — 与一级图标中心对齐 (20 + 24 / 2 = 32px), 把同组二级项串起来 */
.main-menu :deep(.el-menu--inline) {
  position: relative;
  background: transparent;
}

.main-menu :deep(.el-menu--inline)::before {
  position: absolute;
  top: 0;
  bottom: 0;
  left: 32px;
  width: 1px;
  background: var(--sp-border);
  content: '';
}

/* 二级 active — 淡底 + 主色字 + 左侧 teal 竖条 (用上 tokens 里一直没被引用的
   --sp-sidebar-active-indicator)。刻意区别于一级的实心矩形, 避免两行看起来同级 */
.main-menu :deep(.el-sub-menu .el-menu-item.is-active) {
  color: var(--sp-brand-primary);
  font-weight: 500;
  background: var(--sp-primary-soft-2);
  box-shadow: inset 3px 0 0 var(--sp-sidebar-active-indicator);
}

/* 展开态父级高亮 — EP 垂直模式只设 border-bottom-color (没画 border 时等于无效),
   停在子页时看不出属于哪个分区, 这里补上 */
.main-menu :deep(.el-sub-menu.is-active > .el-sub-menu__title) {
  color: var(--sp-text-primary);
}

/* 折叠态微调 */
.el-aside[class*='el-aside'] :deep(.el-menu--collapse) .el-sub-menu__title,
.el-aside :deep(.el-menu--collapse) > .el-menu-item {
  padding: 0 !important;
  justify-content: center;
}

/* ============ 顶栏 — 极简 56px ============ */
.header {
  display: flex;
  align-items: center;
  gap: var(--sp-space-3);
  height: 56px;
  padding: 0 var(--sp-space-6);
  background: var(--sp-surface-raised);
  border-bottom: 1px solid var(--sp-border);
}

.collapse-button {
  color: var(--sp-text-muted);
  transition: color 0.12s ease;
}

.collapse-button:hover {
  color: var(--sp-text-primary);
}

.breadcrumb {
  flex: 1;
  min-width: 0;
}

.breadcrumb :deep(.el-breadcrumb__item) {
  font-size: var(--sp-font-size-sm);
  font-weight: 500;
}

.breadcrumb :deep(.el-breadcrumb__item:last-child .el-breadcrumb__inner) {
  color: var(--sp-text-primary);
  font-weight: 600;
}

.breadcrumb :deep(.el-breadcrumb__separator) {
  color: var(--sp-text-muted);
  font-weight: 400;
}

.header-right {
  display: flex;
  align-items: center;
  gap: var(--sp-space-3);
}

/* ============ 主区 — canvas 极淡米白 ============ */
.main {
  padding: 0;
  overflow: auto;
  background: var(--sp-surface-canvas);
}

@media (max-width: 1024px) {
  .header {
    padding: 0 var(--sp-space-4);
  }
}
</style>
