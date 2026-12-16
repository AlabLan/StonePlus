<template>
  <div class="page-body pattern-wizard">
    <PageHeader
      :title="detail ? `特征匹配 · ${detail.name}` : '特征匹配'"
      :subtitle="subtitle"
    >
      <template #actions>
        <el-button @click="backToDetail">
          返回服务详情
        </el-button>
      </template>
    </PageHeader>

    <el-alert
      v-if="loadError"
      type="error"
      :title="loadError"
      :closable="false"
      show-icon
    />

    <el-card
      v-else-if="detail"
      shadow="never"
    >
      <!-- v2.1 单页布局 (2026-09-22): 取代四步向导 — 包含特征平铺, 排除/工作目录收进
           「高级特征」折叠块 (编辑器内部), 多数场景只填包含特征即可保存, 不必逐步翻页.
           测试始终携带全部已配置特征, 结果即保存后的真实语义 -->
      <ProcessPatternEditor
        v-model="includeDraft"
        v-model:exclude-patterns="excludeDraft"
        v-model:cwd-pattern="cwdDraft"
        :process-id="id"
        :show-exclude="true"
        :show-cwd="true"
        :show-bind="false"
        :recommend-patterns="recommendPatterns"
        :patterns-saved="!dirty"
        :bound-pid="detail.mainPid ?? null"
        @tested="onTested"
      />

      <!-- 底部状态 + 操作条 (v2.3 UI): 测试结论与保存/绑定合并为一条通栏 ——
           左侧彩色状态点 + 结论(粗) + 去向说明(muted), 右侧动作按钮;
           替代原「分级 alert + 独立保存行 + 行尾 muted 提示」三层文字 (同屏四处解释同一结果)。
           保存前语义确认逻辑不变 (script 内) -->
      <div class="pattern-wizard__footer">
        <div class="pattern-wizard__status">
          <span
            class="pattern-wizard__dot"
            :class="`is-${verdict.tone}`"
          />
          <div class="pattern-wizard__text">
            <span class="pattern-wizard__title">{{ verdict.title }}</span>
            <span class="pattern-wizard__desc">{{ verdict.desc }}</span>
          </div>
        </div>
        <div class="pattern-wizard__ops">
          <el-button
            :loading="saving"
            @click="save"
          >
            保存特征
          </el-button>
          <el-tooltip
            :disabled="canBindNow"
            :content="bindDisabledReason"
            placement="top"
          >
            <span>
              <el-button
                type="success"
                :icon="Link"
                :loading="saving || binding"
                :disabled="!canBindNow"
                @click="bindNow"
              >
                {{ bindButtonLabel }}
              </el-button>
            </span>
          </el-tooltip>
        </div>
      </div>
    </el-card>

    <el-skeleton
      v-else
      :rows="6"
      animated
    />
  </div>
</template>

<script setup lang="ts">
import { computed, ref } from 'vue'
import { useRoute, useRouter, onBeforeRouteLeave } from 'vue-router'
import { ElMessage, ElMessageBox } from 'element-plus'
import { Link } from '@element-plus/icons-vue'
import PageHeader from '@/components/common/PageHeader.vue'
import ProcessPatternEditor from '@/components/business/ProcessPatternEditor.vue'
import {
  getProcess,
  updateProcessMatchPatterns,
  confirmBindProcess,
  type ProcessManagedVO,
  type TestPatternsResponse
} from '@/api/process'
import { useErrorHandler } from '@/composables/useErrorHandler'

const route = useRoute()
const router = useRouter()
const { handle } = useErrorHandler()

const id = route.params.id as string

const detail = ref<ProcessManagedVO | null>(null)
const loadError = ref('')

/** 三组特征草稿 — 进入页面时从已保存值初始化, 保存成功后回详情页 */
const includeDraft = ref<string[]>([])
const excludeDraft = ref<string[]>([])
const cwdDraft = ref('')

const saving = ref(false)
/** 最近一次实时测试结果 (编辑器 @tested 同步; 保存前的 ACTIVE 分级确认依据) */
const lastTest = ref<TestPatternsResponse | null>(null)

/** 推荐特征: 部署路径 (固定文案, 点击仅填入输入框) */
const recommendPatterns = computed(() => {
  const list: { label: string; value: string }[] = []
  if (detail.value?.deployPath?.trim()) list.push({ label: '部署路径', value: detail.value.deployPath })
  return list
})

const subtitle = computed(() =>
  detail.value ? '配置特征并实时测试，直到在主机上唯一命中该服务的进程' : '加载中…'
)

/** 草稿与已保存值的差异 (离开未保存提示) */
const dirty = computed(() => {
  if (!detail.value) return false
  const savedEx = detail.value.excludePatterns ?? []
  const savedCwd = detail.value.cwdPattern ?? ''
  const draftEx = excludeDraft.value.filter((p) => p.trim() !== '')
  const savedIncludes = detail.value.matchPatterns ?? []
  const draftIncludes = includeDraft.value.filter((p) => p.trim() !== '')
  return (
    JSON.stringify(draftIncludes) !== JSON.stringify(savedIncludes) ||
    JSON.stringify(draftEx) !== JSON.stringify(savedEx) ||
    cwdDraft.value.trim() !== savedCwd
  )
})

/** 唯一命中提示: 讲清绑定语义 (PID 未变 → 放心绑定; ACTIVE 换绑 → 讲清后果) */
const activeConfirmHint = computed(() => {
  if (detail.value?.businessState !== 'ACTIVE') {
    return '点击「确认绑定 PID」，平台会用已保存的特征做最终确认并接管这个进程。'
  }
  const hitPid = lastTest.value?.candidates?.[0]?.pid
  if (hitPid != null && detail.value.mainPid != null && hitPid !== detail.value.mainPid) {
    return `注意：命中的是另一个进程（PID ${hitPid}），当前管理的是 PID ${detail.value.mainPid}。绑定后平台会自动转为管理新命中的进程。`
  }
  return '命中的就是当前正在管理的进程，无需重新绑定；如有特征修改，直接保存即可。'
})

function onTested(resp: TestPatternsResponse | null) {
  lastTest.value = resp
}

async function load() {
  try {
    const d = await getProcess(id)
    detail.value = d
    includeDraft.value = [...(d.matchPatterns ?? [])]
    excludeDraft.value = [...(d.excludePatterns ?? [])]
    cwdDraft.value = d.cwdPattern ?? ''
  } catch (e) {
    loadError.value = '加载服务信息失败，请返回详情页后重试'
    handle(e)
  }
}

/**
 * ACTIVE 态的三级后果确认 (v2 定稿): 保存不拦, 但要把后果讲清楚再让用户确认。
 * 只在「当前正在管理某个进程 (mainPid 非空)」且本次测试结果与它不再一一对应时出现。
 */
async function confirmActiveConsequence(): Promise<boolean> {
  const d = detail.value
  if (!d || d.businessState !== 'ACTIVE' || d.mainPid == null || !lastTest.value) return true
  const count = lastTest.value.matchCount
  const hitPid = lastTest.value.candidates?.[0]?.pid
  if (count === 1 && hitPid === d.mainPid) return true  // 命中即当前进程, 无后果
  if (count === 1) {
    try {
      await ElMessageBox.confirm(
        `按新特征找到的是另一个进程（PID ${hitPid}，当前管理的是 PID ${d.mainPid}）。`
          + '保存后平台会自动转为管理那个新进程；之后对服务执行停止等操作时，作用的将是它。确定要这样修改吗？',
        '保存前请确认',
        { type: 'error', confirmButtonText: '确认保存', cancelButtonText: '再想想' }
      )
      return true
    } catch {
      return false
    }
  }
  if (count === 0) {
    try {
      await ElMessageBox.confirm(
        '按新特征没有找到任何进程。保存后平台会认为服务已停止（进程实际可能还在运行）。'
          + '如果你正在为更换版本或启动方式做准备，保存后请尽快重启服务；否则请先核对特征。确定保存吗？',
        '保存前请确认',
        { type: 'warning', confirmButtonText: '保存', cancelButtonText: '再想想' }
      )
      return true
    } catch {
      return false
    }
  }
  try {
    await ElMessageBox.confirm(
      `按新特征找到了 ${count} 个进程，平台无法确定该管理哪一个。保存后该服务会标记为待处理，`
        + '需要回到特征匹配继续调整。确定保存吗？',
      '保存前请确认',
      { type: 'warning', confirmButtonText: '保存', cancelButtonText: '再想想' }
    )
    return true
  } catch {
    return false
  }
}

/** 结构预检 + ACTIVE 后果确认 + 调保存接口 + 用返回值回填草稿/快照 (防离开守卫误判 dirty) */
async function persistPatterns(): Promise<boolean> {
  const nonEmpty = includeDraft.value.filter((p) => p.trim() !== '')
  if (nonEmpty.length === 0) {
    ElMessage.warning('请至少填写一个包含特征')
    return false
  }
  const excludes = excludeDraft.value.filter((p) => p.trim() !== '')
  const overlap = excludes.find((e) => nonEmpty.includes(e))
  if (overlap) {
    ElMessage.warning(`排除特征「${overlap}」同时也在包含特征里 —— 同一内容不可能既必须出现又必须排除，请检查`)
    return false
  }
  const cwd = cwdDraft.value.trim()
  if (cwd && !cwd.startsWith('/')) {
    ElMessage.warning('期望工作目录需要填写绝对路径（以 / 开头）')
    return false
  }
  if (!lastTest.value) {
    ElMessage.warning('请先点击「实时测试」确认匹配效果，再保存')
    return false
  }
  if (!(await confirmActiveConsequence())) return false
  saving.value = true
  try {
    const updated = await updateProcessMatchPatterns(id, {
      patterns: nonEmpty,
      ...(excludes.length ? { excludePatterns: excludes } : {}),
      ...(cwd ? { cwdPattern: cwd } : {})
    })
    // 用服务器归一化后的值回填草稿与快照 — 否则离开守卫的 dirty 判定
    // 会拿"进页面时的旧快照"对比, 保存成功后跳页仍误弹"未保存的修改"
    // (典型: cwd 尾部斜杠被后端归一化, 草稿与库里值字符串不等)
    detail.value = updated
    includeDraft.value = [...(updated.matchPatterns ?? [])]
    excludeDraft.value = [...(updated.excludePatterns ?? [])]
    cwdDraft.value = updated.cwdPattern ?? ''
    return true
  } catch (e) {
    handle(e)
    return false
  } finally {
    saving.value = false
  }
}

/** 仅保存 — 留在当前页继续调整 */
async function save() {
  if (await persistPatterns()) {
    ElMessage.success('特征已保存，可继续调整或直接绑定接管')
  }
}

/* ============== 绑定 (候选唯一才可用; 绑定用已保存特征, 有未保存修改时先自动保存) ============== */

const binding = ref(false)

/** 命中的就是当前正在管理的进程 (测试唯一 + PID 与 mainPid 相同) — 绑定纯属重复动作, 按钮应禁用 */
const sameAsBound = computed(() => {
  const pid = lastTest.value?.candidates?.[0]?.pid
  return pid != null && detail.value?.mainPid != null && pid === detail.value.mainPid
})

/** 绑定前提: 最近一次实时测试命中唯一, 且命中的不是当前已绑定进程 */
const canBindNow = computed(() => !!lastTest.value && lastTest.value.matchCount === 1 && !sameAsBound.value)

const bindDisabledReason = computed(() => {
  if (!lastTest.value) return '请先实时测试，确认特征能找到唯一的进程'
  if (sameAsBound.value) return '平台当前绑定的就是这个进程，无需重复绑定；如有特征修改，点「保存特征」即可'
  return '当前特征命中的进程不唯一，请继续收紧特征'
})

const bindButtonLabel = computed(() => {
  if (sameAsBound.value) return '当前绑定的就是此进程'
  return dirty.value ? '保存并绑定' : '确认绑定 PID'
})

/**
 * 底部状态条 (v2.3 UI): 测试结论的一句话版 + 去向说明 — 原四个分级 alert 的语义压缩。
 * tone 只驱动状态点颜色 (idle 灰 / ok 绿 / warn 琥珀), 文字层级靠字重区分, 不再整块染色。
 */
const verdict = computed(() => {
  if (!lastTest.value) {
    return {
      tone: 'idle',
      title: '先实时测试，再保存',
      desc: '点击「实时测试」，确认特征能找到且只找到目标进程'
    }
  }
  const count = lastTest.value.matchCount
  if (count === 1) {
    return {
      tone: 'ok',
      title: `已找到唯一进程（PID ${lastTest.value.candidates?.[0]?.pid}）`,
      desc: activeConfirmHint.value
    }
  }
  if (count === 0) {
    return {
      tone: 'warn',
      title: '当前特征没有找到任何进程',
      desc: '可以保存（例如正在为重启换版本做准备），但保存后平台会暂时找不到该服务的进程，可随时回来继续调整'
    }
  }
  return {
    tone: 'warn',
    title: `当前特征找到了 ${count} 个进程`,
    desc: '可以保存中间进度，但平台无法确定该管理哪一个；建议继续收紧特征，直到只找到一个进程'
  }
})

/** 绑定 = 服务端用已保存特征再匹 (唯一命中才接管)。草稿有修改时先保存再绑, 避免绑定用旧特征的错位 */
async function bindNow() {
  if (!canBindNow.value) return
  if (dirty.value && !(await persistPatterns())) return
  binding.value = true
  try {
    const r = await confirmBindProcess(id)
    // no-op = 命中的就是当前追踪进程 (后端幂等未落库); 其余 message 均为后端生成的绑定结论
    if (r.noop) {
      ElMessage.info(r.message)
    } else {
      ElMessage.success(r.message)
    }
    router.push(`/process/detail/${id}`)
  } catch (e) {
    // 典型: 测试→绑定窗口内候选变化, 服务端再匹 ≠1 拒绝 — 留在本页重测即可
    handle(e)
  } finally {
    binding.value = false
  }
}


function backToDetail(): void {
  router.push(`/process/detail/${id}`)
}

/** 未保存的修改离开前确认 (保存成功/取消到无差异时不拦) */
onBeforeRouteLeave(async () => {
  if (!dirty.value) return true
  try {
    await ElMessageBox.confirm('特征有未保存的修改，离开后将丢失。确定离开吗？', '未保存的修改', {
      type: 'warning',
      confirmButtonText: '离开',
      cancelButtonText: '留在本页'
    })
    return true
  } catch {
    return false
  }
})

load()
</script>

<style scoped>
/* 底部状态 + 操作条: 负边距通栏 (吃掉 el-card body 的默认 padding 贴到卡片边缘),
   sticky 吸底 — 候选表长时保存/绑定始终可达 */
/* 底部状态 + 操作条: 负边距通栏 (吃掉 el-card body 的默认 padding 贴到卡片边缘)。
   v2.3.1: 去掉 sticky 吸底 — 吸底时操作条贴着视口底部, 与上方内容的视觉间距随滚动变化,
   读起来永远像"紧贴"; 候选表通常很短, 确定性的静态间距更耐看 */
.pattern-wizard__footer {
  display: flex;
  align-items: center;
  justify-content: space-between;
  flex-wrap: wrap;
  gap: 12px 20px;
  margin: 20px calc(var(--el-card-padding, 20px) * -1) calc(var(--el-card-padding, 20px) * -1);
  padding: 12px var(--el-card-padding, 20px);
  background: var(--el-bg-color, #fff);
  border-top: 1px solid var(--el-border-color-lighter);
  border-radius: 0 0 calc(var(--sp-radius-lg, 10px) - 1px) calc(var(--sp-radius-lg, 10px) - 1px);
}

.pattern-wizard__status {
  display: flex;
  align-items: flex-start;
  gap: 10px;
  flex: 1;
  min-width: 240px;
}

/* 状态点 — 颜色即结论 (idle 灰 / ok 绿 / warn 琥珀), 替代整块染色的 alert */
.pattern-wizard__dot {
  width: 8px;
  height: 8px;
  margin-top: 6px;
  border-radius: 50%;
  flex-shrink: 0;
}

.pattern-wizard__dot.is-idle {
  background: var(--el-text-color-placeholder, #c0c4cc);
}

.pattern-wizard__dot.is-ok {
  background: var(--el-color-success);
}

.pattern-wizard__dot.is-warn {
  background: var(--el-color-warning);
}

.pattern-wizard__text {
  display: flex;
  flex-direction: column;
  gap: 2px;
  min-width: 0;
}

.pattern-wizard__title {
  font-size: 13px;
  font-weight: 600;
  color: var(--sp-text-primary, var(--el-text-color-primary));
  line-height: 1.5;
}

.pattern-wizard__desc {
  font-size: 12px;
  color: var(--sp-text-muted, var(--el-text-color-secondary));
  line-height: 1.6;
}

.pattern-wizard__ops {
  display: flex;
  align-items: center;
  gap: 12px;
  margin-left: auto;
}
</style>
