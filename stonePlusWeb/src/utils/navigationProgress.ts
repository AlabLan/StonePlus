import NProgress from 'nprogress'
import 'nprogress/nprogress.css'

/**
 * 路由切换进度条. 单独抽出便于测试 + 替换实现 (e2e 注入 spy 验证触发).
 * <p>Element Plus router 用例: {@code NProgress.start()} 开顶部细条, done() 关掉.
 * 路由同帧切同 path 不必走动画, 所以用 inc() 计数 + done() 配对防止提前关闭.
 */

let inflight = 0

export function startNavigationProgress() {
  if (inflight === 0) NProgress.start()
  inflight += 1
}

export function endNavigationProgress() {
  if (inflight === 0) return
  inflight -= 1
  if (inflight === 0) NProgress.done()
}

export function resetNavigationProgress() {
  inflight = 0
  NProgress.remove()
}

/** 测试钩子, 暴露当前 inflight 计数. */
export function _navigationProgressInflight(): number {
  return inflight
}
