<template>
  <div class="not-found">
    <div class="not-found__panel">
      <div
        class="not-found__art"
        aria-hidden="true"
      >
        <svg
          viewBox="0 0 200 120"
          width="200"
          height="120"
          fill="none"
        >
          <defs>
            <linearGradient
              id="sp-nf-stroke"
              x1="0"
              y1="0"
              x2="1"
              y2="1"
            >
              <stop
                offset="0"
                stop-color="var(--sp-text-primary)"
                stop-opacity="0.9"
              />
              <stop
                offset="1"
                stop-color="var(--sp-text-muted)"
                stop-opacity="0.5"
              />
            </linearGradient>
          </defs>
          <text
            x="100"
            y="86"
            text-anchor="middle"
            font-size="86"
            font-weight="700"
            fill="url(#sp-nf-stroke)"
            font-family="Inter, system-ui, sans-serif"
            letter-spacing="-4"
          >
            404
          </text>
          <path
            d="M20 102 H180"
            stroke="var(--sp-border-strong)"
            stroke-width="1.5"
            stroke-linecap="round"
            stroke-dasharray="4 4"
          />
        </svg>
      </div>

      <h1 class="not-found__title">
        页面不存在
      </h1>
      <p class="not-found__subtitle">
        您访问的页面可能已移动、删除或从未存在
      </p>

      <div class="not-found__actions">
        <el-button
          type="primary"
          size="large"
          @click="$router.push('/')"
        >
          返回工作台
        </el-button>
        <el-button
          size="large"
          @click="$router.back()"
        >
          返回上一页
        </el-button>
      </div>

      <div class="not-found__divider" />

      <div class="not-found__suggestion-title">
        可能你想去
      </div>
      <div class="not-found__suggestions">
        <button
          v-for="item in suggestions"
          :key="item.path"
          type="button"
          class="not-found__suggestion"
          @click="$router.push(item.path)"
        >
          <el-icon><component :is="item.icon" /></el-icon>
          <span>{{ item.title }}</span>
          <el-icon class="not-found__suggestion-arrow">
            <ArrowRight />
          </el-icon>
        </button>
      </div>
    </div>
  </div>
</template>

<script setup lang="ts">
import { ArrowRight, Connection, Cpu, Monitor, UserFilled } from '@element-plus/icons-vue'

const suggestions = [
  { title: '主机资产', path: '/host/list', icon: Monitor },
  { title: 'SSH账号清单', path: '/account/list', icon: UserFilled },
  { title: '执行记录', path: '/task', icon: Cpu },
  { title: '系统信息', path: '/about', icon: Connection }
]
</script>

<style scoped>
.not-found {
  display: flex;
  align-items: center;
  justify-content: center;
  min-height: calc(100vh - 56px);
  padding: var(--sp-space-6);
  background: var(--sp-surface-canvas);
}

.not-found__panel {
  display: flex;
  flex-direction: column;
  align-items: center;
  width: 100%;
  max-width: 480px;
  padding: var(--sp-space-10) var(--sp-space-8);
  text-align: center;
}

.not-found__art {
  margin-bottom: var(--sp-space-5);
  opacity: 0.85;
}

.not-found__title {
  margin: 0 0 var(--sp-space-2);
  font-size: var(--sp-font-size-xl);
  font-weight: 600;
  letter-spacing: -0.01em;
  color: var(--sp-text-primary);
}

.not-found__subtitle {
  margin: 0 0 var(--sp-space-6);
  font-size: var(--sp-font-size-sm);
  color: var(--sp-text-muted);
  line-height: 1.6;
}

.not-found__actions {
  display: flex;
  gap: var(--sp-space-3);
}

.not-found__actions :deep(.el-button) {
  min-width: 120px;
  height: 40px;
}

.not-found__divider {
  width: 100%;
  height: 1px;
  margin: var(--sp-space-8) 0 var(--sp-space-5);
  background: var(--sp-divider);
}

.not-found__suggestion-title {
  width: 100%;
  text-align: left;
  font-size: var(--sp-font-size-xs);
  font-weight: 500;
  color: var(--sp-text-muted);
  text-transform: uppercase;
  letter-spacing: 0.06em;
  margin-bottom: var(--sp-space-3);
}

.not-found__suggestions {
  display: grid;
  grid-template-columns: 1fr 1fr;
  gap: var(--sp-space-2);
  width: 100%;
}

.not-found__suggestion {
  display: flex;
  align-items: center;
  gap: var(--sp-space-2);
  padding: var(--sp-space-3) var(--sp-space-4);
  background: var(--sp-surface-raised);
  border: 1px solid var(--sp-border);
  border-radius: var(--sp-radius-md);
  color: var(--sp-text-secondary);
  font-size: var(--sp-font-size-sm);
  font-weight: 500;
  cursor: pointer;
  transition: all 0.15s ease;
}

.not-found__suggestion:hover {
  border-color: var(--sp-brand-primary);
  color: var(--sp-brand-primary);
  background: var(--sp-surface-raised);
}

.not-found__suggestion .el-icon {
  font-size: 16px;
  color: var(--sp-text-muted);
  transition: color 0.15s ease;
}

.not-found__suggestion:hover .el-icon {
  color: var(--sp-accent);
}

.not-found__suggestion-arrow {
  margin-left: auto;
  font-size: 12px;
  opacity: 0;
  transform: translateX(-4px);
  transition: all 0.15s ease;
}

.not-found__suggestion:hover .not-found__suggestion-arrow {
  opacity: 1;
  transform: translateX(0);
}

@media (max-width: 480px) {
  .not-found__suggestions {
    grid-template-columns: 1fr;
  }

  .not-found__actions {
    flex-direction: column;
    width: 100%;
  }
}
</style>
