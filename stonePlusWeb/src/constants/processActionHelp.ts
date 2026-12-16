/**
 * 进程动作二级菜单悬停解释 (两页共用: 列表页 + 详情页).
 * <p>
 * 2026-10-26 v4 随「停止/重启 二级化」新增 — 目标用户懂 Linux kill 语义,
 * 文案直接以 kill / kill -9 对齐, 一句话讲清差别 (数字对应
 * stone-plus.process.* 配置默认值: stop-grace-sec=30 / match-window=30 / stop-observe-seconds=20;
 * 观察档默认不勾, 弹窗里用户可选)。
 */
export const PROCESS_ACTION_HELP = {
  /** 优雅停止 (force=false) */
  gracefulStop:
    'kill：通知进程自行退出，默认最多等 30 秒，未退出自动改用 kill -9 强制结束；'
    + '停止时可选是否观察（默认不观察；可选观察 20 秒，防被守护进程自动重启漏检）。',
  /** 强制停止 (force=true) */
  forceStop:
    'kill -9：立即终止，进程无收尾机会（可能丢失未保存的数据）。',
  /** 优雅重启 (restart force=false) */
  gracefulRestart:
    '先用 kill 停止旧进程（最多等 30 秒），确认停稳后按原命令启动；'
    + '旧进程停不下来或被守护进程重启时，会中止并明确提示。',
  /** 强制重启 (restart force=true) */
  forceRestart:
    '先用 kill -9 停止旧进程，确认停稳后立即按原命令启动。'
} as const
