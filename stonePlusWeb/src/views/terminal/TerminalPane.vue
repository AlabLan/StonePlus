<template>
  <div class="pane">
    <div class="pane-toolbar">
      <span
        class="pane-state"
        :class="`is-${phase}`"
      >
        <span class="pane-state__dot" />
        {{ stateText }}
      </span>
      <span class="pane-toolbar__spacer" />
      <el-tooltip
        v-if="fromPath"
        content="回到来源页，当前终端会话将断开"
        placement="bottom"
      >
        <el-button
          size="small"
          :icon="Back"
          @click="goBack"
        >
          返回{{ fromTitle ?? '' }}
        </el-button>
      </el-tooltip>
      <el-tooltip
        content="开启后：选中的文字自动进剪贴板；双击屏幕上的词会立即输入到命令行光标处"
        placement="bottom"
      >
        <el-button
          size="small"
          :icon="DocumentCopy"
          :type="settings.copyOnSelect ? 'primary' : 'info'"
          aria-label="选中复制与双击粘贴开关"
          @click="settings.setCopyOnSelect(!settings.copyOnSelect)"
        >
          {{ settings.copyOnSelect ? '已开' : '已关' }}
        </el-button>
      </el-tooltip>
      <el-tooltip
        content="用图形界面浏览这台机器的文件（以上面登录的账号身份）"
        placement="bottom"
      >
        <el-button
          size="small"
          :icon="FolderOpened"
          @click="goFileManager"
        >
          文件
        </el-button>
      </el-tooltip>
      <el-button
        v-if="phase === 'open'"
        size="small"
        @click="disconnect"
      >
        断开
      </el-button>
      <el-button
        v-else-if="phase === 'connecting'"
        size="small"
        disabled
      >
        正在连接…
      </el-button>
      <el-button
        v-else-if="phase === 'closed' || phase === 'failed' || phase === 'idle'"
        size="small"
        type="primary"
        @click="connect"
      >
        重新连接
      </el-button>
    </div>

    <div
      ref="wrapEl"
      class="pane-wrap"
    >
      <div
        ref="hostEl"
        class="pane-host"
      />
      <!-- 状态覆盖层: 终端未就绪时挡住输入, 避免用户在断开/失败的窗口里盲打 -->
      <div
        v-if="overlay"
        class="pane-overlay"
        :class="`is-${overlay.kind}`"
      >
        <template v-if="overlay.kind === 'error'">
          <el-icon
            class="overlay-icon"
            color="var(--sp-danger)"
            :size="22"
          >
            <WarningFilled />
          </el-icon>
          <p class="overlay-title">
            终端连接失败
          </p>
          <p class="overlay-hint">
            {{ overlay.hint }}
          </p>
          <div class="overlay-actions">
            <el-button
              v-if="overlay.primaryAction === 'checkSsh'"
              type="primary"
              @click="goCheckSsh"
            >
              去账号详情诊断
            </el-button>
            <el-button
              v-else
              type="primary"
              @click="connect"
            >
              重试
            </el-button>
            <!-- 服务端原始消息: 默认折叠, 用户主动展开时看 (跟阿里云/腾讯云控制台错误态一致) -->
            <el-collapse
              v-if="overlay.message"
              class="overlay-detail-collapse"
            >
              <el-collapse-item
                title="查看服务端消息"
                name="detail"
              >
                <p class="overlay-detail-text">
                  {{ overlay.message }}
                </p>
              </el-collapse-item>
            </el-collapse>
          </div>
        </template>
        <template v-else-if="overlay.kind === 'closed'">
          <p class="overlay-title">
            连接已断开
          </p>
          <p class="overlay-hint">
            若始终无法连接，请刷新页面或退出后重新登录再试
          </p>
          <el-button
            type="primary"
            @click="connect"
          >
            重新连接
          </el-button>
        </template>
        <template v-else>
          <el-icon
            class="overlay-spin"
            :size="26"
            color="#c8ccd4"
          >
            <Loading />
          </el-icon>
          <p class="overlay-title overlay-title--muted">
            正在连接…
          </p>
        </template>
      </div>
    </div>
  </div>
</template>

<script setup lang="ts">
import { computed, onBeforeUnmount, onMounted, ref, watch } from 'vue'
import { useRouter } from 'vue-router'
import { Back, DocumentCopy, FolderOpened, Loading, WarningFilled } from '@element-plus/icons-vue'
import { Terminal } from '@xterm/xterm'
import { FitAddon } from '@xterm/addon-fit'
import '@xterm/xterm/css/xterm.css'
import { useAuthStore } from '@/stores/auth'
import { useSettingsStore } from '@/stores/settings'
import { copyTextSilently } from '@/composables/useClipboard'
import { useTerminalSocket, buildTerminalWsUrl } from '@/composables/useTerminalSocket'
import type { TerminalErrorPayload } from '@/composables/useTerminalSocket'

/**
 * 单个远程终端会话 (多标签页中的一个标签内容).
 *
 * <p>职责: 建立并维持一条 WebSocket ↔ SSH 会话, 渲染 xterm 终端.
 * 标签标题 (IP · 用户名) 由父级 {@code TerminalView} 解析传入 — 本组件只干活, 不做元信息请求.
 * 切换标签用 {@code v-show} (保持挂载, 不中断会话), 组件卸载时才真正断开.
 */
const props = defineProps<{
  hostId: string
  accountId: string
  /** 新会话初始工作目录 (如服务详情页"终端"按钮带入的部署目录); started 后自动 cd 一次 */
  cwd?: string
  /** 来源页回程路径 (站内绝对路径) — 有值时工具条显示"返回"按钮 */
  from?: string
  /** 返回按钮文案后缀 (传「服务详情」→ 按钮显示「返回服务详情」) */
  fromTitle?: string
}>()
const emit = defineEmits<{ (e: 'phase-change', phase: Phase): void }>()

/** 会话展示阶段 (比 socket 状态细: 区分"建连失败"与"中途断开") */
type Phase = 'idle' | 'connecting' | 'open' | 'closed' | 'failed'
const phase = ref<Phase>('idle')
/**
 * 失败详情 — 服务端 error 帧透出 (含归类). 用于失败覆盖层的"建议操作"和跳转入口.
 * 浏览器侧 WS 异常 (握手前就 1006) 时, category 落 UNKNOWN, hostId/accountId 缺失,
 * 兜底文案 + 复制原文给运维.
 */
const errorInfo = ref<TerminalErrorPayload | null>(null)
const hadOpened = ref(false)

const auth = useAuthStore()
const settings = useSettingsStore()
const router = useRouter()

/**
 * 根据 FailureCategory 给出"建议操作"一句话 — 用户视角, 不透技术术语.
 * <p>UNKNOWN 落到通用提示 + 复制原始 message (运维排障用).
 */
function hintByCategory(category: TerminalErrorPayload['category']): string {
  switch (category) {
    case 'AUTH_FAIL':
      return '密码可能不对, 去账号详情做一次 SSH 登录校验确认下'
    case 'PASSWORD_EXPIRED':
      return '这台机器的密码已经过期, 去账号详情做密码延期或改密'
    case 'TOO_MANY_AUTH_FAILURES':
      return '这台机器拒绝了太多次登录, 账号可能被临时锁了, 联系这台机器的运维'
    case 'CONNECT_TIMEOUT':
      return '连不上这台机器, 可能是网络不通或防火墙拦了, 检查下网络'
    case 'COMMAND_TIMEOUT':
      return '连上了但命令没在时间内返回, 机器可能卡了, 重试一下'
    case 'NETWORK_ERROR':
      return '网络层连不上, 可能是机器关机 / IP 变了 / 防火墙拦了'
    case 'NO_PRIVILEGED_ACCOUNT':
      return '这台机器上没有合适的特权账号, 联系管理员开一个'
    case 'COMMAND_FAILED':
      return '命令执行失败, 复制下面的详情联系管理员'
    case 'UNKNOWN':
    default:
      return '未知原因, 复制下面的详情发给运维看看'
  }
}

const stateText = computed(() => {
  switch (phase.value) {
    case 'connecting':
      return '正在连接'
    case 'open':
      return '已连接'
    case 'closed':
      return '已断开'
    case 'failed':
      return '连接失败'
    default:
      return '未连接'
  }
})

const overlay = computed(() => {
  if (phase.value === 'connecting') return { kind: 'connecting' as const }
  if (phase.value === 'open') return null
  if (phase.value === 'failed') {
    const category = errorInfo.value?.category ?? 'UNKNOWN'
    // 主 CTA 选择: 认证类失败 (AUTH_FAIL / PASSWORD_EXPIRED / TOO_MANY_AUTH_FAILURES)
    // 有明确的自助操作 — 去账号详情, 那边能跑 SSH 登录校验 / 密码延期
    // 其他 (网络/超时/未知) 没有强自助, 主 CTA 直接给"重试"
    const primaryAction: 'checkSsh' | 'retry' =
      category === 'AUTH_FAIL'
        || category === 'PASSWORD_EXPIRED'
        || category === 'TOO_MANY_AUTH_FAILURES'
        ? 'checkSsh'
        : 'retry'
    return {
      kind: 'error' as const,
      message: errorInfo.value?.message ?? '',
      hint: errorInfo.value ? hintByCategory(errorInfo.value.category) : '未知原因',
      primaryAction
    }
  }
  if (phase.value === 'closed') return { kind: 'closed' as const }
  return null
})

// ============== 终端渲染 ==============
const wrapEl = ref<HTMLElement | null>(null)
const hostEl = ref<HTMLElement | null>(null)
let term: Terminal | null = null
let fit: FitAddon | null = null
let resizeObserver: ResizeObserver | null = null
let resizeTimer: ReturnType<typeof setTimeout> | null = null

const socket = useTerminalSocket({
  onStarted: () => {
    hadOpened.value = true
    phase.value = 'open'
    fitAndReport()
    term?.focus()
    enterCwd()
  },
  onData: (chunk) => {
    term?.write(chunk)
  },
  onError: (payload) => {
    // 服务端拒绝建连 (error 帧后连接会被关闭): 记下完整 payload 交给 failed 覆盖层
    errorInfo.value = payload
  },
  onClosed: () => {
    if (hadOpened.value) {
      phase.value = 'closed'
    } else {
      phase.value = 'failed'
      // 兜底: 浏览器侧 WS 异常 (握手前就 1006, 收不到 error 帧) — errorInfo 没值,
      // 给个 UNKNOWN 通用提示, 引导用户去 SSH 登录校验
      if (!errorInfo.value) {
        errorInfo.value = {
          message: '无法连接到远程主机',
          category: 'UNKNOWN'
        }
      }
    }
  }
})

watch(phase, (p) => emit('phase-change', p))

function socketOpen(): boolean {
  return socket.state.value === 'open'
}

function connect(): void {
  if (!props.hostId || !props.accountId || !auth.token) return
  errorInfo.value = null
  hadOpened.value = false
  phase.value = 'connecting'
  socket.open(buildTerminalWsUrl(props.hostId, props.accountId, auth.token))
}

/** 跳到账号详情页 (那边有"SSH 登录校验"按钮一键跑) */
function goCheckSsh(): void {
  const accId = errorInfo.value?.accountId ?? props.accountId
  if (!accId) return
  router.push({ path: `/account/detail/${accId}` })
}

/** 跳到文件管理 — 以本会话同一 (主机, 账号) 浏览文件; 离开会话页会断开本标签连接 */
function goFileManager(): void {
  if (!props.hostId || !props.accountId) return
  router.push({
    path: '/files',
    query: { hostId: props.hostId, accountId: props.accountId, scope: 'HOST' }
  })
}

/** 来源页回程路径 — 只认站内绝对路径 (服务详情页经 /terminal?from= 带入, TerminalView 已校验, 这里再兜一道) */
const fromPath = computed(() => (props.from && props.from.startsWith('/') ? props.from : ''))

/** 回到来源页 (如服务详情) — 离开终端页会卸载本 pane, 连接随之断开 (与「文件」按钮同语义) */
function goBack(): void {
  if (!fromPath.value) return
  router.push(fromPath.value)
}

/**
 * 进入初始工作目录 — 会话建立后注入一条 cd 命令 (后端零改动).
 * 注入走标准输入通道, 与用户手敲完全同路径: 终端上可见回显, 审计管道照常落
 * terminal_session_command (会话第一条命令是这条 cd, 合理且可追溯).
 * cd 后串一条 pwd: 让用户在终端里直接看到落点路径 (cd 失败时 && 短路, pwd 不回显假路径).
 * 路径不存在时远端 shell 报 No such file 并停在原目录 — 不做前端预校验 (失败对用户可见, 足够).
 * WS 消息按序到达, 注入的 cd 一定先于用户此后敲入的任何字符; 远端 bash 未读完 profile
 * 期间注入的字节由 stdin 缓冲兜住, 不会丢.
 */
function enterCwd(): void {
  if (!props.cwd) return
  // bash 单引号转义: ' → '\'' (结束引号 + 转义引号 + 重开引号); "\\''" 即字面 4 字符 '\''
  const escaped = props.cwd.replace(/'/g, "'\\''")
  socket.send(`cd '${escaped}' && pwd\r`)
}

function disconnect(): void {
  socket.close()
  phase.value = 'closed'
}

function fitAndReport(): void {
  if (!term || !fit || !socketOpen()) return
  try {
    fit.fit()
  } catch {
    return // 容器尺寸异常 (如 v-show 隐藏期间 0 宽) — 忽略, 切回时 ResizeObserver 会再触发
  }
  socket.resize(term.cols, term.rows)
}

function scheduleFit(): void {
  if (resizeTimer != null) clearTimeout(resizeTimer)
  resizeTimer = setTimeout(() => {
    resizeTimer = null
    fitAndReport()
  }, 150)
}

function createTerminal(): void {
  if (!hostEl.value) return
  term = new Terminal({
    fontSize: 13,
    fontFamily: "'SF Mono', Menlo, Consolas, 'Liberation Mono', monospace",
    cursorBlink: true,
    scrollback: 5000,
    allowProposedApi: false
  })
  fit = new FitAddon()
  term.loadAddon(fit)
  term.open(hostEl.value)
  term.onData((data) => socket.send(data))
  // 「选中即复制 + 双击引用输入」一体开关 (settings.copyOnSelect):
  // 拖选/双击/三击选中文本 → 静默进剪贴板 (onSelectionChange 高频触发, 不弹 toast;
  // 同值跳过防重复写); 双击选词 → 把"刚选中的那个词"粘贴到光标处
  // (选词+复制+粘贴三连, 快速引用屏幕上已有的词, 鼠标版 bash ESC+.).
  // 双击走 term.paste 与 Cmd+V 同路径 (bracketed paste 保护); 词选择无换行, 不会误执行;
  // 粘贴后清掉选区高亮 + focus() 把键盘焦点拉回终端 (HTTP 环境 Clipboard API 不可用,
  // 复制走 execCommand 降级路径 — 焦点若被临时 textarea 抢走, 词粘上了键盘却没反应,
  // 用户得再点一下才能输入; 根治在 useClipboard.execCommandCopy 恢复焦点, 这里兜底).
  // 注意代价: 双击不再能"只复制不输入", 误触多出的词 Ctrl+U 可清.
  // ⚠️ 三击选行会先触发一次 dblclick — 100ms 延迟落地 + mousedown 取消: 第三击很快
  // 落下时取消排定的粘贴, 让三击保持"只复制整行不输入". 窗口是双击粘贴跟手度与
  // 三击防护的折中: 100ms 挡得住快三击, 慢三击 (第三击间隔 100~500ms) 会漏防误粘一个词.
  // 监听挂宿主 div 上, 组件卸载随 DOM 销毁回收, 无需显式移除.
  let lastCopiedSelection = ''
  let pasteTimer: ReturnType<typeof setTimeout> | null = null
  hostEl.value.addEventListener('mousedown', () => {
    if (pasteTimer != null) {
      clearTimeout(pasteTimer)
      pasteTimer = null
    }
  }, true)
  term.onSelectionChange(() => {
    if (!settings.copyOnSelect) return
    const sel = term?.getSelection()
    if (!sel || sel === lastCopiedSelection) return
    lastCopiedSelection = sel
    void copyTextSilently(sel)
  })
  hostEl.value.addEventListener('dblclick', () => {
    if (!settings.copyOnSelect) return
    const sel = term?.getSelection()
    if (!sel) return
    if (pasteTimer != null) clearTimeout(pasteTimer)
    pasteTimer = setTimeout(() => {
      pasteTimer = null
      term?.paste(sel)
      term?.clearSelection()
      term?.focus()
    }, 100)
  })
}

onMounted(() => {
  createTerminal()
  // v-show 切回标签时容器尺寸变化 → 触发 refit; 浏览器窗口变化同样覆盖
  if (typeof ResizeObserver !== 'undefined' && wrapEl.value) {
    resizeObserver = new ResizeObserver(scheduleFit)
    resizeObserver.observe(wrapEl.value)
  }
  // 连接建立是异步的: started 帧到达后再 fit 并上报窗口尺寸
  connect()
})

onBeforeUnmount(() => {
  resizeObserver?.disconnect()
  if (resizeTimer != null) clearTimeout(resizeTimer)
  socket.dispose()
  fit?.dispose()
  term?.dispose()
  term = null
  fit = null
})
</script>

<style scoped>
.pane {
  display: flex;
  flex-direction: column;
  height: 100%;
  background: #0d1117;
}

/* ============ 会话工具条 (每标签一条) ============ */
.pane-toolbar {
  display: flex;
  align-items: center;
  gap: var(--sp-space-3);
  flex-shrink: 0;
  padding: 4px 8px;
  background: #161b22;
  border-bottom: 1px solid rgba(255, 255, 255, 0.06);
}

.pane-state {
  display: inline-flex;
  align-items: center;
  gap: 6px;
  color: #8b949e;
  font-size: 12px;
}

.pane-state__dot {
  width: 7px;
  height: 7px;
  border-radius: 50%;
  background: #6e7681;
}

.pane-state.is-connecting .pane-state__dot {
  background: #d29922;
  animation: dot-pulse 1.2s ease-in-out infinite;
}

.pane-state.is-open .pane-state__dot {
  background: #3fb950;
}

@keyframes dot-pulse {
  0%,
  100% {
    opacity: 1;
  }
  50% {
    opacity: 0.35;
  }
}

.pane-toolbar__spacer {
  flex: 1;
}

.pane-toolbar :deep(.el-button) {
  min-height: 24px;
  padding: 0 10px;
  font-size: 12px;
}

/* ============ 终端区 ============ */
.pane-wrap {
  position: relative;
  flex: 1;
  min-height: 0;
  padding: var(--sp-space-2);
}

.pane-host {
  height: 100%;
}

/* xterm 根元素默认 inline, 需撑满宿主 */
.pane-host :deep(.xterm) {
  height: 100%;
}

/* ============ 状态覆盖层 ============ */
.pane-overlay {
  position: absolute;
  inset: 0;
  display: flex;
  flex-direction: column;
  align-items: center;
  justify-content: center;
  gap: var(--sp-space-3);
  padding: var(--sp-space-6);
  text-align: center;
  background: rgba(13, 17, 23, 0.94);
}

.overlay-title {
  margin: 0;
  max-width: 520px;
  color: #e6edf3;
  font-size: var(--sp-font-size-md);
  line-height: 1.6;
}

.overlay-title--muted {
  color: #c8ccd4;
  font-weight: 400;
}

.overlay-hint {
  margin: 0;
  max-width: 460px;
  color: #c8ccd4;
  font-size: var(--sp-font-size-sm);
  line-height: 1.5;
}

/* 失败覆盖层: 按钮组 (主 CTA + 留白) */
.overlay-actions {
  display: flex;
  flex-direction: column;
  align-items: center;
  gap: 12px;
  margin-top: 4px;
}

/* 失败覆盖层: 服务端 message 折叠区 (默认收起, 用户主动展开看) */
.overlay-detail-collapse {
  width: 100%;
  max-width: 460px;
  border-top: 1px solid rgba(255, 255, 255, 0.08);
  --el-collapse-border-color: transparent;
  --el-collapse-header-bg-color: transparent;
  --el-collapse-content-bg-color: transparent;
  --el-color-text-primary: #8b949e;
}
.overlay-detail-collapse :deep(.el-collapse-item__header) {
  font-size: 12px;
  padding: 8px 0;
  border: none;
}
.overlay-detail-collapse :deep(.el-collapse-item__content) {
  padding: 0 0 8px;
}
.overlay-detail-text {
  margin: 0;
  color: #6e7681;
  font-size: 12px;
  line-height: 1.6;
  word-break: break-all;
  user-select: text;
}

.overlay-spin {
  animation: overlay-spin 1s linear infinite;
}

@keyframes overlay-spin {
  from {
    transform: rotate(0deg);
  }
  to {
    transform: rotate(360deg);
  }
}
</style>
