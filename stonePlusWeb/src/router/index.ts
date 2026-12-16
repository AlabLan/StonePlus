import { createRouter, createWebHistory } from 'vue-router'
import { ElMessage } from 'element-plus'
import { routes } from './routes'
import { decideRoute } from './guard'
import {
  endNavigationProgress,
  startNavigationProgress
} from '@/utils/navigationProgress'
import { useAuthStore } from '@/stores/auth'

/**
 * 路由 base:
 * <ul>
 *   <li>prod (单 jar / 独立 nginx) — 用 {@code /app/}, 与后端 SPA fallback (SpaFallbackController) 对齐</li>
 *   <li>dev (vite dev server) — 用 {@code /}, 由 vite proxy 处理 API 转发</li>
 * </ul>
 */
const BASE_URL = import.meta.env.PROD ? '/app/' : '/'

const router = createRouter({
  history: createWebHistory(BASE_URL),
  routes,
  scrollBehavior: () => ({ left: 0, top: 0 })
})

/**
 * 鉴权守卫 — beforeEach.
 *
 * <p>逻辑外包给 {@link decideRoute} 纯函数便于单测; 这里负责:
 * <ul>
 *   <li>把 {@link useAuthStore} 适配成 {@link AuthGuardState}</li>
 *   <li>RBAC 拒绝时弹 ElMessage.error (403 文案)</li>
 * </ul>
 */
router.beforeEach(async (to) => {
  const auth = useAuthStore()
  // 会话恢复 (restore → /auth/me) 是 fire-and-forget — 权限点判定前必须等它落地,
  // 否则刷新带权限点的页面时 permissions 尚未就绪, 已登录用户会被误判 403.
  await auth.whenReady()
  const decision = decideRoute(to, auth)
  if (decision === false) {
    // 路由级 RBAC 拒绝 — 给角色定制文案
    ElMessage.error('您当前没有访问该页面的权限, 请联系管理员')
    return false
  }
  return decision
})

/**
 * 顶部进度条 (nprogress) — 路由触发任何切换都展示, 让用户知道点击已生效.
 * <p>{@code beforeResolve} 而非 {@code beforeEach}, 保证异步组件加载的等待
 * 时间也被进度条覆盖; 同一 tick 触发的多个 start 会被 inflight 计数吸收.
 */
router.beforeResolve((_to, _from) => {
  startNavigationProgress()
})

router.afterEach((to) => {
  document.title = `${to.meta.title ?? 'StonePlus'} · StonePlus`
})

router.onError(() => {
  // 路由加载失败也要关闭进度条, 否则会卡在条形上.
  endNavigationProgress()
})

router.afterEach(() => {
  endNavigationProgress()
})

export default router