import { createApp } from 'vue'
import { createPinia } from 'pinia'
import ElementPlus from 'element-plus'
import 'element-plus/dist/index.css'
import zhCn from 'element-plus/es/locale/lang/zh-cn'
import * as ElementPlusIconsVue from '@element-plus/icons-vue'

import App from './App.vue'
import router from './router'
import { vPermission } from './directives/permission'
import './styles/index.scss'
import {
  setAuthTokenGetter,
  setRouterGetter,
  setAuthCleaner,
  setOperatorResolver
} from './utils/request'
import { useAuthStore } from './stores/auth'

const app = createApp(App)

// 注册全部 Element Plus 图标 (图少时 OK; 多了再换按需导入)
for (const [key, component] of Object.entries(ElementPlusIconsVue)) {
  app.component(key, component)
}

app.use(createPinia())

// ============ 会话恢复 (必须在 app.use(router) 之前) ============
// 必须先 createPinia() 再 useAuthStore(), 否则 store 拿到的是 transient pinia.
// restore() 同步从 localStorage 恢复 token+user 并发起 /auth/me 拉 permissions;
// 首个 beforeEach 经 whenReady() 等其落地 — 顺序错位 (在 App.vue onMounted) 会让
// 守卫在 permissions 就绪前误判 403 / 302, 这是 mount 前同步发起的唯一可靠时机.
const authStore = useAuthStore()
authStore.restore()

app.use(router)
app.use(ElementPlus, { locale: zhCn })
// v-permission — 权限点指令 (SPEC_PERMISSION_SYSTEM §6.4)
app.directive('permission', vPermission)

// ============ 鉴权注入 (避免 request ↔ store ↔ router 循环依赖) ============
setAuthTokenGetter(() => authStore.token)
setAuthCleaner(() => authStore.clearAuth())
setOperatorResolver(() => authStore.currentUser?.username ?? 'system')
// setRouterGetter 必须传 lazy getter — useRouter() 需要在 app context 内调用
setRouterGetter(() => {
  // 通过 app.config.globalProperties.$router 拿 (install 后已注入)
  return (app.config.globalProperties.$router as ReturnType<typeof router.push> extends never
    ? never
    : ReturnType<typeof useRouter>) ?? null
})

app.mount('#app')
