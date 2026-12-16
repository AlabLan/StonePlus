<template>
  <PageHeader
    title="拓扑目录管理"
    subtitle="业务域 / 集群 / 服务集的定义入口：名称 / 环境 / 类别 / 归属在这里维护；成员实例的查看与操作请在「服务台账」中点击对应数字进入"
  >
    <template #actions>
      <el-button
        type="primary"
        :icon="Plus"
        @click="openCreate"
      >
        新建{{ tab === 'cluster' ? '集群' : tab === 'domain' ? '业务域' : '服务集' }}
      </el-button>
    </template>
  </PageHeader>

  <div class="page-body">
    <el-form
      :inline="true"
      class="filter-bar"
    >
      <el-form-item label="关键字">
        <el-input
          v-model="kw"
          placeholder="名称 / 描述"
          clearable
          style="width: 220px"
          @keyup.enter="reload"
        />
      </el-form-item>
      <el-form-item
        v-if="tab === 'service'"
        label="类别"
      >
        <el-select
          v-model="cat"
          clearable
          placeholder="全部"
          style="width: 130px"
        >
          <el-option
            v-for="(meta, key) in TOPO_SERVICE_CATEGORY_META"
            :key="key"
            :label="meta.label"
            :value="key"
          />
        </el-select>
      </el-form-item>
      <el-form-item>
        <el-button
          type="primary"
          :icon="Search"
          @click="reload"
        >
          查询
        </el-button>
        <el-button
          :icon="Refresh"
          @click="reset"
        >
          重置
        </el-button>
      </el-form-item>
    </el-form>

    <el-tabs
      v-model="tab"
      @tab-change="reload"
    >
      <!-- ================= 业务域 ================= -->
      <el-tab-pane
        :label="`业务域（${domains.length}）`"
        name="domain"
      >
        <el-table
          v-loading="loading"
          :data="domains"
        >
          <el-table-column
            prop="name"
            label="域名"
            min-width="160"
          >
            <template #default="{ row }">
              <b>{{ row.name }}</b>
            </template>
          </el-table-column>
          <el-table-column
            prop="description"
            label="描述"
            min-width="220"
            show-overflow-tooltip
          >
            <template #default="{ row }">
              <span
                v-if="row.description"
              >{{ row.description }}</span>
              <span
                v-else
                class="muted"
              >-</span>
            </template>
          </el-table-column>
          <el-table-column
            label="集群"
            width="100"
            align="right"
          >
            <template #default="{ row }">
              <el-button
                link
                type="primary"
                @click="goDomainOverview(row as unknown as TopoDomainVO, 'cluster')"
              >
                {{ row.clusterCount }}
              </el-button>
            </template>
          </el-table-column>
          <el-table-column
            label="服务集"
            width="100"
            align="right"
          >
            <template #default="{ row }">
              <el-button
                link
                type="primary"
                @click="goDomainOverview(row as unknown as TopoDomainVO, 'service')"
              >
                {{ row.serviceCount }}
              </el-button>
            </template>
          </el-table-column>
          <el-table-column
            label="创建时间"
            width="170"
          >
            <template #default="{ row }">
              {{ formatUtc(row.createTime, settings.timezone) }}
            </template>
          </el-table-column>
          <el-table-column
            label="操作"
            width="130"
            fixed="right"
          >
            <template #default="{ row }">
              <el-button
                link
                type="primary"
                :disabled="!canOperate"
                @click="openDomainEdit(row as unknown as TopoDomainVO)"
              >
                编辑
              </el-button>
              <el-button
                link
                type="danger"
                :disabled="!canOperate"
                @click="onDomainDelete(row as unknown as TopoDomainVO)"
              >
                删除
              </el-button>
            </template>
          </el-table-column>
        </el-table>
      </el-tab-pane>

      <!-- ================= 集群 ================= -->
      <el-tab-pane
        :label="`集群（${clusters.length}）`"
        name="cluster"
      >
        <div
          v-if="canOperate"
          class="batch-bar"
        >
          <span class="batch-hint">已选 {{ selectedClusterIds.length }} 个集群</span>
          <el-select
            v-model="batchDomainId"
            placeholder="选择业务域（空=未归属）"
            clearable
            style="width: 220px"
          >
            <el-option
              v-for="d in domains"
              :key="d.id"
              :label="d.name"
              :value="d.id"
            />
          </el-select>
          <el-button
            type="primary"
            :disabled="selectedClusterIds.length === 0"
            :loading="assigning"
            @click="onBatchAssign('cluster')"
          >
            批量改归属
          </el-button>
        </div>
        <el-table
          v-loading="loading"
          :data="clusters"
          @selection-change="(rows: unknown[]) => selectedClusterIds = (rows as TopoClusterVO[]).map(r => r.id)"
        >
          <el-table-column
            v-if="canOperate"
            type="selection"
            width="42"
          />
          <el-table-column
            prop="name"
            label="集群名"
            min-width="140"
          >
            <template #default="{ row }">
              <b>{{ row.name }}</b>
            </template>
          </el-table-column>
          <el-table-column
            label="环境"
            width="90"
          >
            <template #default="{ row }">
              <StatusTag
                :value="row.env"
                :meta-map="TOPO_CLUSTER_ENV_META"
              />
            </template>
          </el-table-column>
          <el-table-column
            label="业务域"
            width="120"
          >
            <template #default="{ row }">
              <el-tag
                v-if="row.domainName"
                size="small"
                type="info"
              >
                {{ row.domainName }}
              </el-tag>
              <span
                v-else
                class="muted"
              >未归属</span>
            </template>
          </el-table-column>
          <el-table-column
            prop="description"
            label="描述"
            min-width="180"
            show-overflow-tooltip
          >
            <template #default="{ row }">
              <span
                v-if="row.description"
              >{{ row.description }}</span>
              <span
                v-else
                class="muted"
              >-</span>
            </template>
          </el-table-column>
          <el-table-column
            label="成员实例"
            width="100"
            align="right"
          >
            <template #default="{ row }">
              <el-tooltip
                content="查看该集群的服务集与实例"
                placement="top"
              >
                <el-button
                  link
                  type="primary"
                  @click="goClusterDrill(row as unknown as TopoClusterVO)"
                >
                  {{ row.memberCount }}
                </el-button>
              </el-tooltip>
            </template>
          </el-table-column>
          <el-table-column
            label="在用服务集"
            width="120"
            align="right"
          >
            <template #default="{ row }">
              {{ row.serviceCount }} / {{ totalServices }}
            </template>
          </el-table-column>
          <el-table-column
            label="创建时间"
            width="170"
          >
            <template #default="{ row }">
              {{ formatUtc(row.createTime, settings.timezone) }}
            </template>
          </el-table-column>
          <el-table-column
            label="操作"
            width="130"
            fixed="right"
          >
            <template #default="{ row }">
              <el-button
                link
                type="primary"
                :disabled="!canOperate"
                @click="openEdit(row as unknown as TopoClusterVO)"
              >
                编辑
              </el-button>
              <el-button
                link
                type="danger"
                :disabled="!canOperate"
                @click="onDelete('cluster', row as unknown as TopoClusterVO)"
              >
                删除
              </el-button>
            </template>
          </el-table-column>
        </el-table>
      </el-tab-pane>

      <!-- ================= 服务集 ================= -->
      <el-tab-pane
        :label="`服务集（${services.length}）`"
        name="service"
      >
        <div
          v-if="canOperate"
          class="batch-bar"
        >
          <span class="batch-hint">已选 {{ selectedServiceIds.length }} 个服务集</span>
          <el-select
            v-model="batchDomainId"
            placeholder="选择业务域（空=未归属）"
            clearable
            style="width: 220px"
          >
            <el-option
              v-for="d in domains"
              :key="d.id"
              :label="d.name"
              :value="d.id"
            />
          </el-select>
          <el-button
            type="primary"
            :disabled="selectedServiceIds.length === 0"
            :loading="assigning"
            @click="onBatchAssign('service')"
          >
            批量改归属
          </el-button>
        </div>
        <el-table
          v-loading="loading"
          :data="services"
          @selection-change="(rows: unknown[]) => selectedServiceIds = (rows as TopoServiceVO[]).map(r => r.id)"
        >
          <el-table-column
            v-if="canOperate"
            type="selection"
            width="42"
          />
          <el-table-column
            prop="name"
            label="服务集名称"
            min-width="160"
          >
            <template #default="{ row }">
              <b>{{ row.name }}</b>
            </template>
          </el-table-column>
          <el-table-column
            label="类别"
            width="100"
          >
            <template #default="{ row }">
              <StatusTag
                :value="row.category"
                :meta-map="TOPO_SERVICE_CATEGORY_META"
              />
            </template>
          </el-table-column>
          <el-table-column
            label="业务域"
            width="120"
          >
            <template #default="{ row }">
              <el-tag
                v-if="row.domainName"
                size="small"
                type="info"
              >
                {{ row.domainName }}
              </el-tag>
              <span
                v-else
                class="muted"
              >未归属</span>
            </template>
          </el-table-column>
          <el-table-column
            prop="description"
            label="描述"
            min-width="180"
            show-overflow-tooltip
          >
            <template #default="{ row }">
              <span
                v-if="row.description"
              >{{ row.description }}</span>
              <span
                v-else
                class="muted"
              >-</span>
            </template>
          </el-table-column>
          <el-table-column
            label="成员实例"
            width="100"
            align="right"
          >
            <template #default="{ row }">
              <el-tooltip
                content="查看该服务集按集群分组的实例"
                placement="top"
              >
                <el-button
                  link
                  type="primary"
                  @click="goServiceDrill(row as unknown as TopoServiceVO)"
                >
                  {{ row.instanceCount }}
                </el-button>
              </el-tooltip>
            </template>
          </el-table-column>
          <el-table-column
            label="所在集群"
            width="110"
            align="right"
          >
            <template #default="{ row }">
              {{ row.clusterCount }} / {{ totalClusters }}
            </template>
          </el-table-column>
          <el-table-column
            label="未指定集群"
            width="110"
            align="right"
          >
            <template #default="{ row }">
              <el-tooltip
                v-if="row.unclusteredCount > 0"
                content="已加入服务集但未指定集群，点击查看"
                placement="top"
              >
                <el-button
                  link
                  type="warning"
                  @click="goServiceDrill(row as unknown as TopoServiceVO)"
                >
                  {{ row.unclusteredCount }}
                </el-button>
              </el-tooltip>
              <span
                v-else
                class="muted"
              >0</span>
            </template>
          </el-table-column>
          <el-table-column
            label="创建时间"
            width="170"
          >
            <template #default="{ row }">
              {{ formatUtc(row.createTime, settings.timezone) }}
            </template>
          </el-table-column>
          <el-table-column
            label="操作"
            width="130"
            fixed="right"
          >
            <template #default="{ row }">
              <el-button
                link
                type="primary"
                :disabled="!canOperate"
                @click="openEdit(row as unknown as TopoClusterVO)"
              >
                编辑
              </el-button>
              <el-button
                link
                type="danger"
                :disabled="!canOperate"
                @click="onDelete('service', row as unknown as TopoServiceVO)"
              >
                删除
              </el-button>
            </template>
          </el-table-column>
        </el-table>
      </el-tab-pane>
    </el-tabs>
  </div>

  <!-- 新建/编辑业务域 -->
  <el-dialog
    v-model="domainFormVisible"
    :title="domainForm.id ? '编辑业务域' : '新建业务域'"
    width="440px"
    :close-on-click-modal="false"
  >
    <el-form
      :model="domainForm"
      label-width="70px"
    >
      <el-form-item
        label="域名"
        required
      >
        <el-input
          v-model="domainForm.name"
          maxlength="64"
          placeholder="如 老集群域"
        />
      </el-form-item>
      <el-form-item label="描述">
        <el-input
          v-model="domainForm.description"
          type="textarea"
          :rows="2"
          maxlength="255"
          placeholder="如 tomcat WAR 部署形态（可选）"
        />
      </el-form-item>
    </el-form>
    <div class="form-note">
      业务域是纯组织维度：大家都能看到所有域。集群只能归属一个域；服务集可跨域运行（实例可部署在其它域的集群上）。域名全局唯一。
    </div>
    <template #footer>
      <el-button @click="domainFormVisible = false">
        取消
      </el-button>
      <el-button
        type="primary"
        :loading="saving"
        @click="saveDomain"
      >
        保存
      </el-button>
    </template>
  </el-dialog>

  <!-- 新建/编辑集群 -->
  <el-dialog
    v-model="clusterFormVisible"
    :title="clusterForm.id ? '编辑集群' : '新建集群'"
    width="480px"
    :close-on-click-modal="false"
  >
    <el-form
      :model="clusterForm"
      label-width="70px"
    >
      <el-form-item
        label="集群名"
        required
      >
        <el-input
          v-model="clusterForm.name"
          maxlength="64"
          placeholder="如 华东A"
        />
      </el-form-item>
      <el-form-item label="环境">
        <el-select
          v-model="clusterForm.env"
          clearable
          placeholder="可不选"
          style="width: 100%"
        >
          <el-option
            v-for="(meta, key) in TOPO_CLUSTER_ENV_META"
            :key="key"
            :label="meta.label"
            :value="key"
          />
        </el-select>
      </el-form-item>
      <el-form-item label="业务域">
        <el-select
          v-model="clusterForm.domainId"
          clearable
          placeholder="未归属（可不选）"
          style="width: 100%"
        >
          <el-option
            v-for="d in domains"
            :key="d.id"
            :label="d.name"
            :value="d.id"
          />
        </el-select>
      </el-form-item>
      <el-form-item label="描述">
        <el-input
          v-model="clusterForm.description"
          type="textarea"
          :rows="2"
          maxlength="255"
          placeholder="集群用途备注（可选）"
        />
      </el-form-item>
    </el-form>
    <div class="form-note">
      环境只是集群的一个备注属性 —— 不同环境本就是不同集群，无需单独切换视图。
    </div>
    <template #footer>
      <el-button @click="clusterFormVisible = false">
        取消
      </el-button>
      <el-button
        type="primary"
        :loading="saving"
        @click="saveCluster"
      >
        保存
      </el-button>
    </template>
  </el-dialog>

  <!-- 新建/编辑服务集 -->
  <el-dialog
    v-model="serviceFormVisible"
    :title="serviceForm.id ? '编辑服务集' : '新建服务集'"
    width="480px"
    :close-on-click-modal="false"
  >
    <el-form
      :model="serviceForm"
      label-width="80px"
    >
      <el-form-item
        label="名称"
        required
      >
        <el-input
          v-model="serviceForm.name"
          maxlength="64"
          placeholder="如 order-service"
        />
      </el-form-item>
      <el-form-item label="类别">
        <el-select
          v-model="serviceForm.category"
          style="width: 100%"
        >
          <el-option
            v-for="(meta, key) in TOPO_SERVICE_CATEGORY_META"
            :key="key"
            :label="meta.label"
            :value="key"
          />
        </el-select>
      </el-form-item>
      <el-form-item label="业务域">
        <el-select
          v-model="serviceForm.domainId"
          clearable
          placeholder="未归属（可不选）"
          style="width: 100%"
        >
          <el-option
            v-for="d in domains"
            :key="d.id"
            :label="d.name"
            :value="d.id"
          />
        </el-select>
      </el-form-item>
      <el-form-item label="描述">
        <el-input
          v-model="serviceForm.description"
          type="textarea"
          :rows="2"
          maxlength="255"
          placeholder="服务集用途备注（可选）"
        />
      </el-form-item>
    </el-form>
    <template #footer>
      <el-button @click="serviceFormVisible = false">
        取消
      </el-button>
      <el-button
        type="primary"
        :loading="saving"
        @click="saveService"
      >
        保存
      </el-button>
    </template>
  </el-dialog>
</template>

<script setup lang="ts">
import { computed, onMounted, ref, watch } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import { Plus, Refresh, Search } from '@element-plus/icons-vue'
import { ElMessage, ElMessageBox } from 'element-plus'
import PageHeader from '@/components/common/PageHeader.vue'
import StatusTag from '@/components/common/StatusTag.vue'
import {
  listTopoDomains, createTopoDomain, updateTopoDomain, deleteTopoDomain,
  assignTopoClusters, assignTopoServices,
  pageTopoClusters, createTopoCluster, updateTopoCluster, deleteTopoCluster,
  pageTopoServices, createTopoService, updateTopoService, deleteTopoService,
  type TopoClusterVO, type TopoServiceVO, type TopoDomainVO
} from '@/api/topo'
import {
  TOPO_SERVICE_CATEGORY_META, TOPO_CLUSTER_ENV_META,
  type TopoServiceCategory, type TopoClusterEnv
} from '@/constants/enums'
import { useAuthStore } from '@/stores/auth'
import { useSettingsStore } from '@/stores/settings'
import { useErrorHandler } from '@/composables/useErrorHandler'
import { formatUtc } from '@/utils/datetime'

/**
 * 业务域/集群/服务集目录 (SPEC_SERVICE_TOPOLOGY + SPEC_SERVICE_DOMAIN): 纯 CRUD 配置页。
 * 成员实例的查看/移出/调整已收敛到台账详情页 (/topo/clusters/:id, /topo/services/:id) —
 * 本页计数只做深链入口; 加入类流程统一走 /topo/bind-batch。
 * 域是纯组织维度 (无隔离); 集群单域归属, 服务集可跨域运行。
 */
const auth = useAuthStore()
const settings = useSettingsStore()
const router = useRouter()
const route = useRoute()
const { handle } = useErrorHandler()
const canOperate = computed(() => auth.hasPermission('topology:operate'))

type ConfigTab = 'cluster' | 'service' | 'domain'
// 初始 tab 支持深链 (?tab=service / cluster / domain — 总览统计卡及"管理业务域"按维度直达)
const tab = ref<ConfigTab>(
  route.query.tab === 'service' || route.query.tab === 'domain' ? route.query.tab : 'cluster'
)
const kw = ref('')
const cat = ref<string>('')
const loading = ref(false)
const saving = ref(false)

const clusters = ref<TopoClusterVO[]>([])
const services = ref<TopoServiceVO[]>([])
const domains = ref<TopoDomainVO[]>([])
// 批量改归属: 勾选 id 集 (两 tab 共用 batchDomainId, 切 tab 清空勾选)
const selectedClusterIds = ref<string[]>([])
const selectedServiceIds = ref<string[]>([])
const batchDomainId = ref<string>('')
const assigning = ref(false)
const totalClusters = computed(() => clusters.value.length)
const totalServices = computed(() => services.value.length)

const reload = async () => {
  loading.value = true
  try {
    // 两个 tab 的徽标计数都取自各自列表（服务集（N）/ 集群（N））——必须双查，
    // 只查当前 tab 的话另一个 tab 徽标会一直显示 0（2026-11-09 实战坑）
    const keyword = kw.value.trim() || undefined
    // 三个 tab 都查 (徽标计数 + 归属下拉/编辑表单需要域名映射), 只查当前 tab 会让其它 tab 徽标为 0
    const [c, s, d] = await Promise.all([
      pageTopoClusters({ current: 1, size: 500 }, { keyword }),
      pageTopoServices({ current: 1, size: 500 }, { keyword, category: cat.value || undefined }),
      listTopoDomains()
    ])
    clusters.value = c.records ?? []
    services.value = s.records ?? []
    domains.value = d
  } catch (e) {
    handle(e)
  } finally {
    loading.value = false
  }
}
const reset = () => {
  kw.value = ''
  cat.value = ''
  void reload()
}
onMounted(reload)
watch(tab, () => {
  kw.value = ''
  cat.value = ''
  // 切 tab 清勾选, 避免把集群勾选误用到服务集批量改归属
  selectedClusterIds.value = []
  selectedServiceIds.value = []
})
// 深链 tab 变化 (总览统计卡 ?tab=service|cluster, 域管理 ?tab=domain) → 切 tab 并重查
watch(() => route.query.tab, (t) => {
  const next: ConfigTab = t === 'service' || t === 'domain' ? t : 'cluster'
  if (next !== tab.value) tab.value = next
})

/* ---------- 计数 → 台账详情页深链 ---------- */
const goClusterDrill = (row: TopoClusterVO) => {
  void router.push(`/topo/clusters/${row.id}`)
}
const goServiceDrill = (row: TopoServiceVO) => {
  void router.push(`/topo/services/${row.id}`)
}
/** 域计数 → 台账该域视图 (?domain=id), 第二个参数仅占位表明来源维度 (计数同源, 都是切到该域) */
const goDomainOverview = (row: TopoDomainVO, _kind: 'cluster' | 'service') => {
  void router.push(`/topo?domain=${row.id}`)
}

/* ---------- 新建 / 编辑 ---------- */
const domainFormVisible = ref(false)
const domainForm = ref<{ id: string; name: string; description: string }>({ id: '', name: '', description: '' })
const clusterFormVisible = ref(false)
const clusterForm = ref<{ id: string; name: string; env: TopoClusterEnv | ''; domainId: string; description: string }>({ id: '', name: '', env: '', domainId: '', description: '' })
const serviceFormVisible = ref(false)
const serviceForm = ref<{ id: string; name: string; category: TopoServiceCategory; domainId: string; description: string }>({ id: '', name: '', category: 'APP', domainId: '', description: '' })

const openCreate = () => {
  if (tab.value === 'domain') {
    domainForm.value = { id: '', name: '', description: '' }
    domainFormVisible.value = true
  } else if (tab.value === 'cluster') {
    clusterForm.value = { id: '', name: '', env: '', domainId: '', description: '' }
    clusterFormVisible.value = true
  } else {
    serviceForm.value = { id: '', name: '', category: 'APP', domainId: '', description: '' }
    serviceFormVisible.value = true
  }
}
const openEdit = (row: TopoClusterVO | TopoServiceVO) => {
  // Absentable 是交叉类型, `in` 收窄对它失效 — 显式断言分流
  if ('env' in row) {
    const c = row as TopoClusterVO
    clusterForm.value = { id: c.id, name: c.name, env: (c.env ?? '') as TopoClusterEnv | '', domainId: c.domainId ?? '', description: c.description ?? '' }
    clusterFormVisible.value = true
  } else {
    const s = row as TopoServiceVO
    serviceForm.value = { id: s.id, name: s.name, category: (s.category ?? 'APP') as TopoServiceCategory, domainId: s.domainId ?? '', description: s.description ?? '' }
    serviceFormVisible.value = true
  }
}
const openDomainEdit = (row: TopoDomainVO) => {
  domainForm.value = { id: row.id, name: row.name, description: row.description ?? '' }
  domainFormVisible.value = true
}

const saveDomain = async () => {
  const f = domainForm.value
  if (!f.name.trim()) {
    ElMessage.warning('请填写域名')
    return
  }
  saving.value = true
  try {
    const body = { name: f.name.trim(), description: f.description.trim() || undefined }
    if (f.id) await updateTopoDomain(f.id, body)
    else await createTopoDomain(body)
    ElMessage.success(f.id ? '业务域已更新' : '业务域已创建')
    domainFormVisible.value = false
    await reload()
  } catch (e) {
    handle(e)
  } finally {
    saving.value = false
  }
}

const saveCluster = async () => {
  const f = clusterForm.value
  if (!f.name.trim()) {
    ElMessage.warning('请填写集群名')
    return
  }
  saving.value = true
  try {
    const body = { name: f.name.trim(), env: f.env || undefined, domainId: f.domainId || undefined, description: f.description.trim() || undefined }
    if (f.id) await updateTopoCluster(f.id, body)
    else await createTopoCluster(body)
    ElMessage.success(f.id ? '集群已更新' : '集群已创建')
    clusterFormVisible.value = false
    await reload()
  } catch (e) {
    handle(e)
  } finally {
    saving.value = false
  }
}
const saveService = async () => {
  const f = serviceForm.value
  if (!f.name.trim()) {
    ElMessage.warning('请填写服务集名称')
    return
  }
  saving.value = true
  try {
    const body = { name: f.name.trim(), category: f.category, domainId: f.domainId || undefined, description: f.description.trim() || undefined }
    if (f.id) await updateTopoService(f.id, body)
    else await createTopoService(body)
    ElMessage.success(f.id ? '服务集已更新' : '服务集已创建')
    serviceFormVisible.value = false
    await reload()
  } catch (e) {
    handle(e)
  } finally {
    saving.value = false
  }
}

/* ---------- 删除 (有实例时前置拦截 + 解释) ---------- */
const onDelete = async (kind: 'cluster' | 'service', row: TopoClusterVO | TopoServiceVO) => {
  const isCluster = kind === 'cluster'
  const count = isCluster ? (row as TopoClusterVO).memberCount : (row as TopoServiceVO).instanceCount
  if (count > 0) {
    const metric = isCluster
      ? `该集群上还有 ${count} 个实例，来自 ${(row as TopoClusterVO).serviceCount} 个服务集。请先把这些实例移出集群，再回来删除。`
      : `该服务集还有 ${count} 个实例，分布在 ${(row as TopoServiceVO).clusterCount} 个集群上。请先把这些实例移出服务集，再回来删除。`
    await ElMessageBox.alert(`暂时无法删除。${metric}`, '删除被阻止', { confirmButtonText: '我知道了', type: 'warning' })
    return
  }
  try {
    await ElMessageBox.confirm(
      `该${isCluster ? '集群上没有实例' : '服务集下没有实例'}，可以安全删除。删除后不可恢复。`,
      `删除${isCluster ? '集群' : '服务集'}「${row.name}」`,
      { confirmButtonText: '确认删除', cancelButtonText: '取消', type: 'warning' }
    )
  } catch {
    return
  }
  try {
    if (isCluster) await deleteTopoCluster(row.id)
    else await deleteTopoService(row.id)
    ElMessage.success(isCluster ? '集群已删除' : '服务集已删除')
    await reload()
  } catch (e) {
    handle(e)
  }
}

/* ---------- 业务域删除 + 批量改归属 ---------- */
const onDomainDelete = async (row: TopoDomainVO) => {
  if (row.clusterCount > 0 || row.serviceCount > 0) {
    await ElMessageBox.alert(
      `业务域「${row.name}」下还有 ${row.clusterCount} 个集群、${row.serviceCount} 个服务集。请先把它们的归属改到其它域（或改为未归属），再回来删除。`,
      '删除被阻止', { confirmButtonText: '我知道了', type: 'warning' }
    )
    return
  }
  try {
    await ElMessageBox.confirm(
      `业务域「${row.name}」为空，可以安全删除。删除后不可恢复。`,
      '删除业务域', { confirmButtonText: '确认删除', cancelButtonText: '取消', type: 'warning' }
    )
  } catch {
    return
  }
  try {
    await deleteTopoDomain(row.id)
    ElMessage.success('业务域已删除')
    await reload()
  } catch (e) {
    handle(e)
  }
}

const onBatchAssign = async (kind: 'cluster' | 'service') => {
  const ids = kind === 'cluster' ? selectedClusterIds.value : selectedServiceIds.value
  if (ids.length === 0) return
  const domainName = batchDomainId.value
    ? domains.value.find(d => d.id === batchDomainId.value)?.name ?? '该域'
    : '未归属'
  try {
    await ElMessageBox.confirm(
      `将选中的 ${ids.length} 个${kind === 'cluster' ? '集群' : '服务集'}归属改为「${domainName}」？`,
      '批量改归属', { confirmButtonText: '确认', cancelButtonText: '取消', type: 'warning' }
    )
  } catch {
    return
  }
  assigning.value = true
  try {
    const body = { ids, domainId: batchDomainId.value || undefined }
    if (kind === 'cluster') await assignTopoClusters(body)
    else await assignTopoServices(body)
    ElMessage.success(`已将 ${ids.length} 个${kind === 'cluster' ? '集群' : '服务集'}的归属改为「${domainName}」`)
    if (kind === 'cluster') selectedClusterIds.value = []
    else selectedServiceIds.value = []
    await reload()
  } catch (e) {
    handle(e)
  } finally {
    assigning.value = false
  }
}
</script>

<style scoped>
.batch-bar {
  display: flex;
  align-items: center;
  gap: 10px;
  padding: 8px 12px;
  margin-bottom: 10px;
  background: var(--el-fill-color-lighter);
  border-radius: 6px;
}
.batch-hint {
  font-size: 13px;
  color: var(--el-text-color-secondary);
}
.muted {
  color: var(--el-text-color-placeholder);
  font-size: 12.5px;
}
.form-note {
  margin-top: 12px;
  font-size: 12px;
  color: var(--el-text-color-secondary);
  background: var(--el-color-primary-light-9);
  border-radius: 6px;
  padding: 8px 12px;
}
</style>
