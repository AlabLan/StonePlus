import { defineConfig, loadEnv } from 'vite'
import vue from '@vitejs/plugin-vue'
import AutoImport from 'unplugin-auto-import/vite'
import Components from 'unplugin-vue-components/vite'
import { ElementPlusResolver } from 'unplugin-vue-components/resolvers'
import { fileURLToPath, URL } from 'node:url'

// https://vite.dev/config/
export default defineConfig(({ mode }) => {
  const env = loadEnv(mode, process.cwd(), '')
  const apiTarget = env.VITE_API_PROXY_TARGET || 'http://localhost:8080'

  return {
    plugins: [
      vue(),
      AutoImport({
        imports: ['vue', 'vue-router', 'pinia'],
        resolvers: [ElementPlusResolver()],
        dts: 'auto-imports.d.ts',
        eslintrc: { enabled: true }
      }),
      Components({
        resolvers: [ElementPlusResolver()],
        dts: 'components.d.ts'
      })
    ],
    resolve: {
      alias: {
        '@': fileURLToPath(new URL('./src', import.meta.url))
      }
    },
    server: {
      port: 5173,
      host: '0.0.0.0',
      proxy: {
        // 所有 /api/** 请求代理到后端; 避免与 static 资源冲突
        '/api': {
          target: apiTarget,
          changeOrigin: true,
          // 保留原始 /api 前缀 (后端 controller 直接接 /api/**)
          // 当前后端未启用 /api 前缀, 故前端路径不需要 /api
          rewrite: (path) => path.replace(/^\/api/, '')
        },
        // /actuator/** 路径透传后端 (dev 模式不在 /api 前缀下, 必须独立加一条)
        // 否则会被 vite dev server SPA fallback 接管, 返回 index.html (axios 静默假成功)
        '/actuator': {
          target: apiTarget,
          changeOrigin: true
        },
        // /system/features 公共特性探测 (无鉴权) — dev 模式不在 /api 前缀下,
        // 独立加一条避免 SPA fallback 接管返回 index.html (前端 GET 解析 HTML
        // 走兜底默认 enabled, 用户看不到"功能已关闭"提示)
        // ⚠️ 键必须是完整路径 /system/features, 不能写 /system 前缀 —
        // vite 代理按 startsWith 匹配, /system 会把前端路由 /systemd/* 一并代理到后端,
        // 直接输 URL / 刷新 systemd 页面时拿到 401 JSON 而非 SPA (2026-11-14 实测)
        '/system/features': {
          target: apiTarget,
          changeOrigin: true
        },
        // /ws/** WebSocket 升级代理 (远程终端 WebShell; 必须 ws:true 否则 501)
        // 终端 WS URL 由 useTerminalSocket 基于 location.origin 拼 /ws/terminal,
        // dev 下同源指向 vite 5173, 靠此条转发到后端 8080.
        // ws:true 必开 — 否则 vite 只代理 HTTP 不代理 Upgrade, 浏览器握手直接失败.
        '/ws': {
          target: apiTarget,
          changeOrigin: true,
          ws: true
        }
      }
    },
    // ============== 预编译 element-plus 子模块, 避免 dev 模式按页 reload ==============
    // unplugin-vue-components 把 <el-table> 等转成 element-plus/es/components/table 这类
    // 深层 import, 不在 element-plus 主入口的依赖图里, Vite 启动时静态扫描看不到.
    // 缺 include 时首次访问用到新子组件的 View 会触发 "new dependencies optimized ... reloading"
    // (full reload, 不是 HMR), dev 体验割裂. 用 glob 一次预编译全部子模块进 .vite/deps,
    // 之后所有 View 直接命中缓存.
    // 注意: 必须用 `**` 全量覆盖 — 组件还有 style/css、style/index 等更深层子路径
    // (element-plus/es/components/progress/style/css), 只匹配一层的 `*` 会在访问对应
    // 组件时触发 re-optimize; re-optimize 要删 .vite/deps_temp 旧目录, 被 WorkBuddy
    // safe-delete 批量删除保护拦截会导致 dev server 直接崩溃退出.
    optimizeDeps: {
      include: [
        'vue',
        'vue-router',
        'pinia',
        'axios',
        'dayjs',
        'dayjs/plugin/utc',
        'dayjs/plugin/timezone',
        'dayjs/plugin/relativeTime',
        'dayjs/locale/zh-cn',
        '@element-plus/icons-vue',
        // WebShell 终端 (xterm.js) — 预编译避免进入终端页时触发 re-optimize
        '@xterm/xterm',
        '@xterm/addon-fit',
        // 文件编辑器 (CodeMirror 6) — 语言包是动态 import 的深层路径, 不预编译会在
        // 首次打开编辑器时触发 re-optimize (re-optimize 删 .vite/deps 被沙箱拦 → dev 崩溃)
        'codemirror',
        '@codemirror/state',
        '@codemirror/view',
        '@codemirror/language',
        // ⚠️ 必须逐个列具体子路径, 不能写 '@codemirror/legacy-modes/mode/*' 这种 glob:
        // 该包的 exports 只有 './mode/*' 与 './package.json', **没有 '.'**, 而 Vite 展开 glob 时
        // 需要先解析包根 → 抛 `Missing "." specifier in "@codemirror/legacy-modes" package`,
        // **dev server 直接起不来** (2026-09-16 实测: 同一份配置里 element-plus/es/components/**
        // 能正常展开出 3286 个产物, 差的就是 legacy-modes 缺 '.' 导出)。
        // 下面 6 个与 codeLanguageLoader.ts 的 case 一一对应 —— 那边加新 mode 时这里要同步,
        // 漏了不会报错, 只是首次打开编辑器会触发一次 re-optimize。
        '@codemirror/legacy-modes/mode/shell',
        '@codemirror/legacy-modes/mode/nginx',
        '@codemirror/legacy-modes/mode/properties',
        '@codemirror/legacy-modes/mode/dockerfile',
        '@codemirror/legacy-modes/mode/toml',
        '@codemirror/legacy-modes/mode/go',
        '@codemirror/lang-json',
        '@codemirror/lang-yaml',
        '@codemirror/lang-python',
        '@codemirror/lang-xml',
        '@codemirror/lang-html',
        '@codemirror/lang-javascript',
        '@codemirror/lang-css',
        '@codemirror/lang-markdown',
        '@codemirror/lang-java',
        '@codemirror/lang-sql',
        '@codemirror/lang-cpp',
        // shfmt WASM — 预编译避免运行时触发 re-optimize (会删 .vite/deps 缓存, 沙箱拦批量删除导致 dev 崩溃)
        '@wasm-fmt/shfmt/vite',
        'element-plus/es/components/**'
      ]
    },
    build: {
      target: 'es2022',
      outDir: 'dist',
      assetsDir: 'assets',
      sourcemap: false,
      // 单 chunk 上限 2MB — vendor-swagger (swagger-ui ~1.7MB) 单独拆 chunk + 路由懒加载,
      // 仅 ADMIN 进 /system/api-docs 才拉取; 主 bundle 不受影响
      chunkSizeWarningLimit: 2000,
      rollupOptions: {
        output: {
          // 拆出 Element Plus / vue / dayjs 大依赖, 利于缓存
          manualChunks: {
            'vendor-vue': ['vue', 'vue-router', 'pinia'],
            'vendor-element': ['element-plus', '@element-plus/icons-vue'],
            'vendor-dayjs': ['dayjs'],
            // swagger-ui 单独拆 chunk (ApiDocsView ADMIN only, 避免主 bundle 增重 ~3MB)
            'vendor-swagger': ['swagger-ui-dist']
          }
        }
      }
    }
  }
})
