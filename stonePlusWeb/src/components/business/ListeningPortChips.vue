<template>
  <!-- 非 ACTIVE 不渲染端口: 身份字段描述"当前进程", 进程不存在时无端口可言 (对齐详情页身份卡片整卡不渲染的 v3 不变量);
       state 不传 = 调用方已保证只在运行中场景渲染 (详情页身份卡) -->
  <span
    v-if="inactive"
    class="lpc-muted"
  >-</span>
  <!-- 未知 = 未采集(null) 或 确认无监听([]) 合并显示 (2026-11-10 UI 口径: 用户只关心"当前有没有在听",
       采集失败/无监听的区分是采集链内部视角, 后端数据与筛选保持区分能力) -->
  <span
    v-else-if="!Array.isArray(ports) || ports.length === 0"
    class="lpc-muted"
  >未知</span>
  <span
    v-else
    class="port-wrap"
  >
    <!-- 与详情页同款: 只展示第一个端口, 更多折叠为 +N chip, 点击弹窗看全部 -->
    <el-tag
      v-for="p in preview.shown"
      :key="`${p.ip ?? '?'}:${p.port ?? 0}`"
      size="small"
      class="port-chip cell-clickable"
      effect="plain"
      :title="`点击查看全部监听端口（共 ${preview.total} 个）`"
      @click="portsVisible = true"
    >
      {{ formatPortLabel(p) }}
    </el-tag>
    <el-tag
      v-if="preview.extra > 0"
      size="small"
      class="port-more cell-clickable"
      effect="plain"
      :title="`点击查看全部监听端口（共 ${preview.total} 个）`"
      @click="portsVisible = true"
    >
      +{{ preview.extra }} 更多
    </el-tag>
  </span>
  <PortsDialog
    v-model="portsVisible"
    :ports="ports ?? []"
  />
</template>

<script setup lang="ts">
import { computed, ref } from 'vue'
import PortsDialog from '@/components/business/PortsDialog.vue'
import { portPreview, formatPortLabel, type PortBinding } from '@/utils/portFormat'

/**
 * 监听端口 chip 通用渲染 (2026-11-11 收编) — 四处列表场景的唯一实现:
 * 通用服务清单列 / 服务详情身份卡 / 台账实例表 (发布单元·服务集详情) / 批量加入移出页.
 *
 * <p>
 * 三态口径 (2026-11-10 定稿): 非 ACTIVE="-" / 未采集(null) 或 确认无监听([]) 合并显示「未知」/
 * 有端口 = 首个深色 mono chip + 蓝色「+N 更多」; 点击任意 chip 弹 PortsDialog 看全部
 * (弹窗内置, 调用方不再自持 portsVisible/portsList/PortsDialog).
 * 此前四页各自手抄: 台账域漂移成 plain 白底 tag、批量页空数组还显示旧文案「无监听端口」、
 * 表头提示文案三样 —— 口径变更只能改到作者想得到的那几处, 故收编为一处.
 */
const props = defineProps<{
  /** 进程业务态: 非 ACTIVE 渲染 "-"; 不传 = 调用方已保证运行中场景 (详情页身份卡) */
  state?: string
  /** 最近一次探活采集的监听端口 (未采集 null / 确认无监听 []) */
  ports?: PortBinding[] | null
}>()

const portsVisible = ref(false)

const inactive = computed(() => props.state !== undefined && props.state !== 'ACTIVE')
const preview = computed(() => portPreview(props.ports ?? []))
</script>

<style scoped>
.port-wrap {
  display: inline-flex;
  gap: 4px;
  flex-wrap: wrap;
}
.port-chip.cell-clickable {
  background: #0f172a;
  color: #e2e8f0;
  border-color: transparent;
  padding: 1px 7px;
  font-weight: 500;
  font-family: ui-monospace, SFMono-Regular, Menlo, Consolas, monospace;
  cursor: pointer;
}
.port-chip.cell-clickable:hover {
  background: #1e293b;
}
/* +N 更多 — 折叠提示 chip, 蓝色高亮引导点击展开弹窗 */
.port-more.cell-clickable {
  background: var(--sp-color-primary-light, #e6f1fb);
  color: var(--sp-color-primary, #185fa5);
  border-color: transparent;
  padding: 1px 7px;
  font-weight: 500;
  font-family: ui-monospace, SFMono-Regular, Menlo, Consolas, monospace;
  cursor: pointer;
}
.port-more.cell-clickable:hover {
  background: var(--sp-color-primary-light-2, #b5d4f4);
  color: var(--sp-color-primary, #185fa5);
}
.lpc-muted {
  color: var(--el-text-color-secondary);
}
</style>
