<template>
  <PageHeader
    title="权限仿真"
    subtitle="发布前预演 / 权限反查 — 不改动任何策略 (SPEC_PERMISSION_SYSTEM §6 仿真面板)"
  />

  <div class="page-body">
    <el-tabs v-model="activeTab">
      <el-tab-pane
        label="正向仿真"
        name="simulate"
      />
      <el-tab-pane
        label="权限反查"
        name="effective"
      />
    </el-tabs>

    <!-- ============ Tab 1: 正向仿真 ============ -->
    <div
      v-if="activeTab === 'simulate'"
      v-loading="metadataLoading"
      class="sim-panel"
    >
      <el-form
        label-width="110px"
        class="sim-form"
      >
        <el-form-item label="目标类型">
          <el-radio-group v-model="sim.targetType">
            <el-radio-button value="USER">
              用户
            </el-radio-button>
            <el-radio-button value="ROLE">
              角色
            </el-radio-button>
          </el-radio-group>
        </el-form-item>

        <el-form-item
          v-if="sim.targetType === 'USER'"
          label="目标用户"
        >
          <el-select
            v-model="sim.targetId"
            filterable
            placeholder="选择用户"
            class="sim-target-select"
            @visible-change="(v: boolean) => v && ensureUsersLoaded()"
          >
            <el-option
              v-for="u in users"
              :key="u.id"
              :label="`${u.username} (${u.id})`"
              :value="u.id"
            />
          </el-select>
        </el-form-item>
        <el-form-item
          v-else
          label="目标角色"
        >
          <el-select
            v-model="sim.targetId"
            filterable
            placeholder="选择角色"
            class="sim-target-select"
          >
            <el-option
              v-for="r in roles"
              :key="r.code"
              :label="`${r.name} (${r.code})`"
              :value="r.code"
            />
          </el-select>
        </el-form-item>

        <el-form-item label="权限点">
          <el-tree-select
            v-model="sim.permCode"
            :data="permTreeOptions"
            check-strictly
            :render-after-expand="false"
            placeholder="选择权限点 (按目录分组)"
            class="sim-target-select"
          />
        </el-form-item>

        <el-form-item label="判定范围">
          <el-radio-group v-model="sim.scope">
            <el-radio-button value="PUBLISHED">
              生效集
            </el-radio-button>
            <el-radio-button value="DRAFT">
              草稿集
            </el-radio-button>
          </el-radio-group>
        </el-form-item>

        <el-form-item label="上下文覆盖">
          <div class="ctx-editor">
            <div
              v-for="(row, index) in ctxRows"
              :key="index"
              class="ctx-editor__row"
            >
              <el-autocomplete
                v-model="row.key"
                :fetch-suggestions="suggestCtxKeys"
                placeholder="属性键 (如 env.ip)"
                class="ctx-editor__key"
              />
              <el-input
                v-model="row.rawValue"
                placeholder="值 (true/false/数字/字符串)"
                class="ctx-editor__value"
              />
              <el-button
                text
                type="danger"
                aria-label="删除此行"
                @click="ctxRows.splice(index, 1)"
              >
                <el-icon><Delete /></el-icon>
              </el-button>
            </div>
            <el-button
              size="small"
              :icon="Plus"
              @click="ctxRows.push({ key: '', rawValue: '' })"
            >
              添加上下文
            </el-button>
            <span
              v-if="attrMetadata"
              class="muted"
            > 键补全取自 /attributes/metadata (三维属性) </span>
          </div>
        </el-form-item>

        <el-form-item>
          <el-button
            type="primary"
            :loading="simulating"
            :disabled="!sim.targetId || !sim.permCode"
            @click="runSimulate"
          >
            运行仿真
          </el-button>
        </el-form-item>
      </el-form>

      <!-- ============ 仿真结果 ============ -->
      <div
        v-if="simResult"
        class="sim-result"
      >
        <div class="sim-result__verdict">
          <el-tag
            :type="simResult.allowed ? 'success' : 'danger'"
            size="large"
          >
            {{ simResult.allowed ? '允许' : '拒绝' }}
          </el-tag>
          <span class="muted">
            {{ simResult.subject }} × {{ simResult.permCode }} × {{ simResult.scope }}
          </span>
        </div>

        <h4 class="sim-result__section">
          判定解释 (explains)
        </h4>
        <el-empty
          v-if="!simResult.explains?.length"
          description="无解释 (未命中任何策略)"
          :image-size="60"
        />
        <ul
          v-else
          class="explain-list"
        >
          <li
            v-for="(line, i) in simResult.explains"
            :key="i"
            class="explain-list__item"
          >
            {{ line }}
          </li>
        </ul>

        <el-collapse>
          <el-collapse-item title="实际参与判定的 ctx 快照">
            <pre class="json-block">{{ JSON.stringify(simResult.ctxSnapshot ?? {}, null, 2) }}</pre>
          </el-collapse-item>
        </el-collapse>
      </div>
    </div>

    <!-- ============ Tab 2: 权限反查 ============ -->
    <div
      v-if="activeTab === 'effective'"
      class="eff-panel"
    >
      <el-form
        :inline="true"
        class="eff-form"
      >
        <el-form-item label="目标用户">
          <el-select
            v-model="eff.userId"
            filterable
            placeholder="选择用户"
            class="sim-target-select"
            @visible-change="(v: boolean) => v && ensureUsersLoaded()"
          >
            <el-option
              v-for="u in users"
              :key="u.id"
              :label="`${u.username} (${u.id})`"
              :value="u.id"
            />
          </el-select>
        </el-form-item>
        <el-form-item label="范围">
          <el-radio-group v-model="eff.scope">
            <el-radio-button value="PUBLISHED">
              生效集
            </el-radio-button>
            <el-radio-button value="DRAFT">
              草稿集
            </el-radio-button>
          </el-radio-group>
        </el-form-item>
        <el-form-item>
          <el-button
            type="primary"
            :loading="effLoading"
            :disabled="!eff.userId"
            @click="runEffective"
          >
            反查
          </el-button>
        </el-form-item>
      </el-form>

      <template v-if="effResult">
        <div class="eff-chain">
          <span class="muted">继承链: </span>
          <template
            v-for="(seg, i) in effResult.viaChain"
            :key="i"
          >
            <span class="eff-chain__seg">{{ seg }}</span>
          </template>
        </div>

        <div
          v-for="group in effGroups"
          :key="group.name"
          class="eff-group"
        >
          <h4 class="eff-group__title">
            {{ group.name }}
          </h4>
          <div class="eff-group__points">
            <button
              v-for="point in group.points"
              :key="point.permCode"
              class="eff-point"
              :class="point.allowed ? 'eff-point--allowed' : 'eff-point--denied'"
              type="button"
              @click="openPointDetail(point)"
            >
              <span class="eff-point__name">{{ point.name }}</span>
              <span class="eff-point__code">{{ point.permCode }}</span>
            </button>
          </div>
        </div>
      </template>
    </div>
  </div>

  <!-- ============ 反查单点详情抽屉 ============ -->
  <el-drawer
    v-model="pointDrawerVisible"
    :title="selectedPoint ? `${selectedPoint.name} (${selectedPoint.permCode})` : ''"
    size="640px"
  >
    <template v-if="selectedPoint">
      <div class="point-verdict">
        <el-tag
          :type="selectedPoint.allowed ? 'success' : 'danger'"
        >
          {{ selectedPoint.allowed ? '允许' : '拒绝' }}
        </el-tag>
      </div>
      <h4>命中策略</h4>
      <el-table :data="selectedPoint.matchedPolicies ?? []">
        <el-table-column
          label="裁决"
          width="110"
        >
          <template #default="{ row }">
            <el-tag
              :type="verdictTagType((row as unknown as EffectiveMatchedPolicy).verdict)"
              size="small"
            >
              {{ verdictLabel((row as unknown as EffectiveMatchedPolicy).verdict) }}
            </el-tag>
          </template>
        </el-table-column>
        <el-table-column
          label="来源角色"
          prop="roleCode"
          min-width="100"
        />
        <el-table-column
          label="策略点"
          prop="objCode"
          min-width="140"
        />
        <el-table-column
          label="规则"
          min-width="160"
        >
          <template #default="{ row }">
            <span class="rule-expr">{{ (row as unknown as EffectiveMatchedPolicy).ruleExpr }}</span>
          </template>
        </el-table-column>
        <el-table-column
          label="效果"
          width="70"
        >
          <template #default="{ row }">
            <el-tag
              :type="(row as unknown as EffectiveMatchedPolicy).eft === 'deny' ? 'danger' : 'success'"
              size="small"
              effect="plain"
            >
              {{ (row as unknown as EffectiveMatchedPolicy).eft }}
            </el-tag>
          </template>
        </el-table-column>
        <template #empty>
          <EmptyState
            compact
            description="未命中任何策略 (默认拒绝)"
          />
        </template>
      </el-table>
      <el-collapse class="point-explains">
        <el-collapse-item title="enforceX 解释原文">
          <ul class="explain-list">
            <li
              v-for="(line, i) in selectedPoint.explains ?? []"
              :key="i"
              class="explain-list__item"
            >
              {{ line }}
            </li>
          </ul>
        </el-collapse-item>
      </el-collapse>
    </template>
  </el-drawer>
</template>

<script setup lang="ts">
import { computed, onMounted, reactive, ref } from 'vue'
import { useRoute } from 'vue-router'
import { Delete, Plus } from '@element-plus/icons-vue'
import PageHeader from '@/components/common/PageHeader.vue'
import EmptyState from '@/components/common/EmptyState.vue'
import * as permApi from '@/api/permission'
import type {
  AttributeMetadataVO,
  EffectiveMatchedPolicy,
  EffectivePointVO,
  EffectiveResponse,
  PolicyScope,
  RoleVO,
  SimulateResponse,
  SimulateTargetType
} from '@/api/permission'
import * as adminApi from '@/api/admin'
import type { UserVO } from '@/api/admin'
import { buildCtxOverride, type CtxRow } from '@/utils/ctxOverride'
import { useErrorHandler } from '@/composables/useErrorHandler'

const { handle } = useErrorHandler()
const route = useRoute()

/**
 * 初始页签 — 支持 query 预填 (用户管理行内「查看实际权限」 → ?tab=effective&userId=...).
 */
const activeTab = ref<'simulate' | 'effective'>(
  route.query.tab === 'effective' ? 'effective' : 'simulate'
)

// ============ 基础数据 (角色 / 用户 / catalog / ABAC 元数据) ============
const roles = ref<RoleVO[]>([])
const users = ref<UserVO[]>([])
const usersLoaded = ref(false)
const catalog = ref<permApi.CatalogTreeVO[]>([])
const attrMetadata = ref<AttributeMetadataVO | null>(null)
const metadataLoading = ref(false)

async function ensureUsersLoaded() {
  if (usersLoaded.value) return
  try {
    const r = await adminApi.pageUsers({ size: 1000 })
    users.value = r.records
    usersLoaded.value = true
  } catch (e) {
    handle(e)
  }
}

interface PermTreeOption {
  value: string
  label: string
  disabled?: boolean
  children?: PermTreeOption[]
}

const permTreeOptions = computed<PermTreeOption[]>(() =>
  catalog.value.map((group) => ({
    value: `group:${group.group}`,
    label: group.group,
    disabled: true,
    children: (group.points ?? []).map((p) => ({
      value: p.code ?? '',
      label: `${p.name} (${p.code})`
    }))
  }))
)

// ============ 正向仿真 ============
const sim = reactive<{ targetType: SimulateTargetType; targetId: string; permCode: string; scope: PolicyScope }>({
  targetType: 'USER',
  targetId: '',
  permCode: '',
  scope: 'PUBLISHED'
})
const ctxRows = ref<CtxRow[]>([])
const simulating = ref(false)
const simResult = ref<SimulateResponse | null>(null)

function suggestCtxKeys(query: string, cb: (items: Array<{ value: string }>) => void) {
  const keys = attrMetadata.value?.attributes?.map((a) => a.key ?? '') ?? []
  const q = query.trim().toLowerCase()
  cb(
    keys
      .filter((k) => k && (!q || k.toLowerCase().includes(q)))
      .slice(0, 20)
      .map((value) => ({ value }))
  )
}

async function runSimulate() {
  if (!sim.targetId || !sim.permCode) return
  simulating.value = true
  try {
    simResult.value = await permApi.simulate({
      targetType: sim.targetType,
      targetId: sim.targetId,
      permCode: sim.permCode,
      scope: sim.scope,
      ctxOverride: buildCtxOverride(ctxRows.value)
    })
  } catch (e) {
    handle(e, { silent: true })
  } finally {
    simulating.value = false
  }
}

// ============ 权限反查 ============
// query.userId 预填 (用户管理「查看实际权限」一跳直达, mount 后自动执行反查)
const eff = reactive<{ userId: string; scope: PolicyScope }>({
  userId: typeof route.query.userId === 'string' ? route.query.userId : '',
  scope: 'PUBLISHED'
})
const effLoading = ref(false)
const effResult = ref<EffectiveResponse | null>(null)

interface EffGroup {
  name: string
  points: EffectivePointVO[]
}

// 按 catalog 分组顺序渲染矩阵 (points 自带 group 字段)
const effGroups = computed<EffGroup[]>(() => {
  const points = effResult.value?.points ?? []
  const order = catalog.value.map((g) => g.group)
  const byGroup = new Map<string, EffectivePointVO[]>()
  for (const p of points) {
    const key = p.group || '其他'
    if (!byGroup.has(key)) byGroup.set(key, [])
    byGroup.get(key)!.push(p)
  }
  return [...byGroup.entries()]
    .sort(([a], [b]) => {
      const ia = order.indexOf(a)
      const ib = order.indexOf(b)
      return (ia < 0 ? 999 : ia) - (ib < 0 ? 999 : ib)
    })
    .map(([name, pts]) => ({ name, points: pts }))
})

async function runEffective() {
  if (!eff.userId) return
  effLoading.value = true
  try {
    effResult.value = await permApi.getEffective(eff.userId, eff.scope)
  } catch (e) {
    handle(e)
  } finally {
    effLoading.value = false
  }
}

// ---- 单点详情 ----
const pointDrawerVisible = ref(false)
const selectedPoint = ref<EffectivePointVO | null>(null)

function openPointDetail(point: EffectivePointVO) {
  selectedPoint.value = point
  pointDrawerVisible.value = true
}

function verdictTagType(verdict: string | undefined): 'success' | 'danger' | 'warning' | 'info' {
  switch (verdict) {
    case 'MATCH_ALLOW':
      return 'success'
    case 'MATCH_DENY':
      return 'danger'
    case 'RULE_REJECTED':
      return 'warning'
    default:
      return 'info'
  }
}

function verdictLabel(verdict: string | undefined): string {
  switch (verdict) {
    case 'MATCH_ALLOW':
      return '放行来源'
    case 'MATCH_DENY':
      return '拒绝来源'
    case 'RULE_REJECTED':
      return '规则拦截'
    default:
      return verdict ?? '-'
  }
}

// ============ 初始化 ============
onMounted(async () => {
  metadataLoading.value = true
  try {
    const [rs, ct, md] = await Promise.all([
      permApi.listRoles(),
      permApi.getCatalog(),
      permApi.getAttributesMetadata()
    ])
    roles.value = rs
    catalog.value = ct
    attrMetadata.value = md
  } catch (e) {
    handle(e)
  } finally {
    metadataLoading.value = false
  }
  // query 预填链路: ?tab=effective&userId=xxx → 拉用户列表后自动执行反查
  if (activeTab.value === 'effective' && eff.userId) {
    await ensureUsersLoaded()
    await runEffective()
  }
})
</script>

<style scoped>
.page-body {
  padding: var(--sp-space-6);
}

.sim-form {
  max-width: 720px;
}

.sim-target-select {
  width: 360px;
}

.ctx-editor {
  width: 100%;
}

.ctx-editor__row {
  display: flex;
  gap: var(--sp-space-2);
  margin-bottom: var(--sp-space-2);
}

.ctx-editor__key {
  width: 240px;
}

.ctx-editor__value {
  width: 240px;
}

.sim-result {
  margin-top: var(--sp-space-4);
  max-width: 720px;
}

.sim-result__verdict {
  display: flex;
  align-items: center;
  gap: var(--sp-space-3);
}

.sim-result__section {
  margin: var(--sp-space-4) 0 var(--sp-space-2);
}

.explain-list {
  margin: 0;
  padding-left: var(--sp-space-4);
}

.explain-list__item {
  font-family: var(--sp-font-mono, monospace);
  font-size: var(--sp-font-size-sm);
  white-space: pre-wrap;
  word-break: break-all;
}

.json-block {
  margin: 0;
  font-size: var(--sp-font-size-sm);
  white-space: pre-wrap;
  word-break: break-all;
}

.eff-form {
  margin-bottom: var(--sp-space-3);
}

.eff-chain {
  margin-bottom: var(--sp-space-4);
}

.eff-chain__seg {
  font-family: var(--sp-font-mono, monospace);
  font-size: var(--sp-font-size-sm);
}

.eff-group {
  margin-bottom: var(--sp-space-4);
}

.eff-group__title {
  margin: 0 0 var(--sp-space-2);
}

.eff-group__points {
  display: flex;
  flex-wrap: wrap;
  gap: var(--sp-space-2);
}

.eff-point {
  display: flex;
  flex-direction: column;
  align-items: flex-start;
  padding: var(--sp-space-2) var(--sp-space-3);
  border: 1px solid var(--sp-border);
  border-radius: var(--sp-radius-md);
  background: var(--sp-surface-raised);
  cursor: pointer;
  font: inherit;
}

.eff-point--allowed {
  border-color: var(--el-color-success-light-5);
  background: var(--el-color-success-light-9);
}

.eff-point--denied {
  color: var(--sp-text-muted);
  background: var(--sp-surface-canvas);
}

.eff-point__code {
  font-family: var(--sp-font-mono, monospace);
  font-size: 11px;
}

.point-verdict {
  margin-bottom: var(--sp-space-4);
}

.point-explains {
  margin-top: var(--sp-space-4);
}

.rule-expr {
  font-family: var(--sp-font-mono, monospace);
  font-size: var(--sp-font-size-sm);
}

.muted {
  color: var(--sp-text-muted);
  font-size: var(--sp-font-size-sm);
}
</style>
