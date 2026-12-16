<template>
  <PageHeader
    title="发版管理"
    subtitle="管理版本包、发布单与回滚记录"
  >
    <template #actions>
      <el-button
        v-permission="'release:operate'"
        type="primary"
        :icon="Plus"
        @click="router.push('/release/wizard')"
      >
        新建发布
      </el-button>
      <el-button
        :icon="Refresh"
        @click="onRefresh"
      >
        刷新
      </el-button>
    </template>
  </PageHeader>

  <div class="page-body">
    <el-tabs
      v-model="activeTab"
      class="release-tabs"
      @tab-change="onTabChange"
    >
      <!-- ============ Tab 1: 发布单 ============ -->
      <el-tab-pane
        label="发布单"
        name="tasks"
      >
        <el-form
          :inline="true"
          class="filter-bar"
        >
          <el-form-item label="服务集">
            <el-select
              v-model="taskFilter.serviceId"
              clearable
              filterable
              placeholder="全部"
              style="width: 200px"
              @change="reloadTasks"
            >
              <el-option
                v-for="item in serviceItems"
                :key="item.id"
                :label="item.label"
                :value="item.id"
              />
            </el-select>
          </el-form-item>
          <el-form-item label="状态">
            <el-select
              v-model="taskFilter.status"
              clearable
              placeholder="全部"
              style="width: 140px"
              @change="reloadTasks"
            >
              <el-option
                v-for="(meta, key) in RELEASE_TASK_STATUS_META"
                :key="key"
                :label="meta.label"
                :value="key"
              />
            </el-select>
          </el-form-item>
          <el-form-item label="种类">
            <el-select
              v-model="taskFilter.kind"
              clearable
              placeholder="全部"
              style="width: 120px"
              @change="reloadTasks"
            >
              <el-option
                v-for="(meta, key) in RELEASE_TASK_KIND_META"
                :key="key"
                :label="meta.label"
                :value="key"
              />
            </el-select>
          </el-form-item>
        </el-form>

        <el-table
          v-loading="tasksLoading"
          :data="taskRecords"
        >
          <el-table-column
            label="名称"
            min-width="220"
          >
            <template #default="{ row }">
              <el-link
                type="primary"
                @click="goDetail(row.id)"
              >
                {{ row.name || '(未命名)' }}
              </el-link>
            </template>
          </el-table-column>
          <el-table-column
            label="类型"
            width="80"
            align="center"
          >
            <template #default="{ row }">
              <el-tag
                :type="row.kind === 'ROLLBACK' ? 'warning' : 'primary'"
                size="small"
                effect="light"
              >
                {{ row.kind === 'ROLLBACK' ? '回滚' : '发布' }}
              </el-tag>
            </template>
          </el-table-column>
          <el-table-column
            label="关联"
            width="190"
          >
            <template #default="{ row }">
              <!-- 发布/回滚对应关系显式化: 回滚单 → 源发布单; 发布单 → 回滚单 (回滚成功后回填) -->
              <el-link
                v-if="row.kind === 'ROLLBACK' && row.sourceReleaseId"
                type="primary"
                class="mono link-small"
                :title="linkTitle(row.sourceReleaseId)"
                @click="goDetail(row.sourceReleaseId)"
              >
                源自发布单 #{{ shortId(row.sourceReleaseId) }}
              </el-link>
              <el-link
                v-else-if="row.kind === 'DEPLOY' && row.rolledBackBy"
                class="mono link-small badge-rolled-back-link"
                :title="`回滚单 #${row.rolledBackBy}`"
                @click="goDetail(row.rolledBackBy)"
              >
                已被回滚单 #{{ shortId(row.rolledBackBy) }} 回滚
              </el-link>
              <span
                v-else
                class="muted"
              >-</span>
            </template>
          </el-table-column>
          <el-table-column
            label="服务集"
            min-width="140"
            show-overflow-tooltip
          >
            <template #default="{ row }">
              {{ row.serviceName || '-' }}
            </template>
          </el-table-column>
          <el-table-column
            label="目标版本"
            width="130"
            show-overflow-tooltip
          >
            <template #default="{ row }">
              {{ row.artifactVersion || '-' }}
            </template>
          </el-table-column>
          <el-table-column
            label="状态"
            width="110"
          >
            <template #default="{ row }">
              <StatusTag
                :value="row.status"
                :meta-map="RELEASE_TASK_STATUS_META"
              />
            </template>
          </el-table-column>
          <el-table-column
            label="批次"
            width="80"
          >
            <template #default="{ row }">
              {{ row.batchCount }} 批
            </template>
          </el-table-column>
          <el-table-column
            label="结果分布"
            min-width="180"
          >
            <template #default="{ row }">
              <template v-if="isTaskTerminal(row.status)">
                <span class="result-success">成功 {{ row.successCount }}</span>
                <span
                  v-if="row.failedCount > 0"
                  class="result-failed"
                >· 失败 {{ row.failedCount }}</span>
                <span
                  v-if="row.skippedCount > 0"
                  class="muted"
                >· 跳过 {{ row.skippedCount }}</span>
                <span
                  v-if="row.cancelledCount > 0"
                  class="muted"
                >· 取消 {{ row.cancelledCount }}</span>
              </template>
              <span
                v-else
                class="muted"
              >-</span>
            </template>
          </el-table-column>
          <el-table-column
            label="操作人"
            prop="operator"
            width="110"
            show-overflow-tooltip
          />
          <el-table-column
            label="创建时间"
            width="160"
          >
            <template #default="{ row }">
              <TimeDisplay
                :iso="row.createTime"
                format="YYYY-MM-DD HH:mm"
              />
            </template>
          </el-table-column>
          <el-table-column
            label="操作"
            width="110"
            fixed="right"
          >
            <template #default="{ row }">
              <el-button
                link
                type="primary"
                @click="goDetail(row.id)"
              >
                查看
              </el-button>
              <el-button
                v-if="row.status === 'DRAFT' || isTaskTerminal(row.status)"
                link
                type="danger"
                @click="onDeleteTask(row as ReleaseTaskVO)"
              >
                删除
              </el-button>
            </template>
          </el-table-column>
        </el-table>

        <el-pagination
          v-model:current-page="taskPage.current"
          v-model:page-size="taskPage.size"
          class="pagination"
          layout="total, prev, pager, next, sizes"
          :total="taskTotal"
          @change="() => loadTasks()"
        />
      </el-tab-pane>

      <!-- ============ Tab 2: 制品库 ============ -->
      <el-tab-pane
        label="制品库"
        name="artifacts"
      >
        <el-form
          :inline="true"
          class="filter-bar"
          @submit.prevent
        >
          <el-form-item label="业务域">
            <el-select
              v-model="artifactFilter.domainId"
              clearable
              filterable
              placeholder="全部"
              style="width: 170px"
              @change="onArtifactDomainChange"
            >
              <el-option
                v-for="d in domainItems"
                :key="d.id"
                :label="d.label"
                :value="d.id"
              />
              <el-option
                label="未归属"
                value="NONE"
              />
            </el-select>
          </el-form-item>
          <el-form-item label="服务集">
            <el-select
              v-model="artifactFilter.serviceId"
              clearable
              filterable
              placeholder="全部"
              style="width: 200px"
              @change="reloadArtifacts"
            >
              <el-option
                v-for="item in artifactServiceItems"
                :key="item.id"
                :label="item.label"
                :value="item.id"
              />
            </el-select>
          </el-form-item>
          <el-form-item label="关键字">
            <el-input
              v-model="artifactFilter.keyword"
              clearable
              placeholder="版本号"
              style="width: 200px"
              @keyup.enter="reloadArtifacts"
              @clear="reloadArtifacts"
            />
          </el-form-item>
          <el-form-item label="状态">
            <el-select
              v-model="artifactFilter.status"
              clearable
              placeholder="全部"
              style="width: 130px"
              @change="reloadArtifacts"
            >
              <el-option
                v-for="(meta, key) in RELEASE_ARTIFACT_STATUS_META"
                :key="key"
                :label="meta.label"
                :value="key"
              />
            </el-select>
          </el-form-item>
          <el-form-item>
            <el-button
              :icon="Search"
              @click="reloadArtifacts"
            >
              搜索
            </el-button>
            <el-button
              v-permission="'release:operate'"
              type="primary"
              :icon="Plus"
              @click="openCreatePackage"
            >
              新建版本包
            </el-button>
          </el-form-item>
        </el-form>

        <el-table
          v-loading="artifactsLoading"
          :data="artifactRecords"
        >
          <el-table-column
            label="服务集"
            min-width="150"
            show-overflow-tooltip
          >
            <template #default="{ row }">
              {{ row.serviceName || '-' }}
            </template>
          </el-table-column>
          <el-table-column
            label="所属域"
            min-width="110"
            show-overflow-tooltip
          >
            <template #default="{ row }">
              {{ row.domainName || '未归属' }}
            </template>
          </el-table-column>
          <el-table-column
            label="版本"
            min-width="170"
            show-overflow-tooltip
          >
            <template #default="{ row }">
              {{ row.artifactVersion || '(未生成)' }}
              <el-tooltip
                v-if="row.excessLabel"
                :content="row.excessLabel"
                placement="top"
              >
                <el-icon class="excess-icon">
                  <WarningFilled />
                </el-icon>
              </el-tooltip>
            </template>
          </el-table-column>
          <el-table-column
            label="备注"
            min-width="140"
            show-overflow-tooltip
          >
            <template #default="{ row }">
              {{ row.remark || '-' }}
            </template>
          </el-table-column>
          <el-table-column
            label="文件数"
            width="80"
            align="center"
          >
            <template #default="{ row }">
              {{ row.fileCount }}
            </template>
          </el-table-column>
          <el-table-column
            label="总大小"
            width="100"
          >
            <template #default="{ row }">
              {{ formatFileSize(row.totalSize) }}
            </template>
          </el-table-column>
          <el-table-column
            label="状态"
            width="110"
          >
            <template #default="{ row }">
              <!-- 影子 = 存量登记 (台账记账, 平台无文件); 其余按状态 META -->
              <el-tag
                v-if="row.shadow"
                type="info"
                size="small"
              >
                存量登记
              </el-tag>
              <StatusTag
                v-else
                :value="row.status"
                :meta-map="RELEASE_ARTIFACT_STATUS_META"
              />
            </template>
          </el-table-column>
          <el-table-column
            label="来源"
            width="90"
          >
            <template #default="{ row }">
              {{ row.sourceLabel }}
            </template>
          </el-table-column>
          <el-table-column
            label="入库时间"
            width="160"
            sortable="custom"
            :sort-orders="['descending', 'ascending', null]"
            @sort-change="onArtifactSortChange"
          >
            <template #default="{ row }">
              <TimeDisplay
                :iso="row.createTime"
                format="YYYY-MM-DD HH:mm"
              />
            </template>
          </el-table-column>
          <el-table-column
            label="操作"
            width="140"
            fixed="right"
          >
            <template #default="{ row }">
              <el-button
                link
                type="primary"
                @click="openPackage(row as ReleaseArtifactVO)"
              >
                详情
              </el-button>
              <el-button
                v-permission="'release:operate'"
                link
                type="danger"
                @click="onDeleteArtifact(row as ReleaseArtifactVO)"
              >
                删除
              </el-button>
            </template>
          </el-table-column>
        </el-table>

        <el-pagination
          v-model:current-page="artifactPage.current"
          v-model:page-size="artifactPage.size"
          class="pagination"
          layout="total, prev, pager, next, sizes"
          :total="artifactTotal"
          @change="() => loadArtifacts()"
        />
      </el-tab-pane>
    </el-tabs>
  </div>

  <!-- ============ 三步上传流 ① 建包 ============ -->
  <el-dialog
    v-model="createVisible"
    title="新建版本包"
    width="480px"
    :close-on-click-modal="false"
  >
    <el-form
      :model="packageForm"
      label-width="96px"
    >
      <el-form-item label="业务域">
        <el-select
          v-model="packageForm.domainId"
          clearable
          filterable
          placeholder="全部域"
          style="width: 100%"
          @change="loadPackageServiceItems"
        >
          <el-option
            v-for="d in domainItems"
            :key="d.id"
            :label="d.label"
            :value="d.id"
          />
          <el-option
            label="未归属"
            value="NONE"
          />
        </el-select>
      </el-form-item>
      <el-form-item
        label="服务集"
        required
      >
        <el-select
          v-model="packageForm.serviceId"
          filterable
          placeholder="选择服务集"
          style="width: 100%"
        >
          <el-option
            v-for="item in packageServiceItems"
            :key="item.id"
            :label="item.label"
            :value="item.id"
          />
        </el-select>
      </el-form-item>
      <el-form-item label="版本号">
        <el-input
          v-model="packageForm.version"
          placeholder="留空将自动生成 (定稿时计算)"
          maxlength="64"
        />
      </el-form-item>
      <el-form-item label="备注">
        <el-input
          v-model="packageForm.remark"
          placeholder="变更说明 (可空)"
          maxlength="255"
        />
      </el-form-item>
    </el-form>
    <template #footer>
      <el-button @click="createVisible = false">
        取消
      </el-button>
      <el-button
        type="primary"
        :loading="creatingPackage"
        :disabled="!packageForm.serviceId"
        @click="onCreatePackage"
      >
        建包并添加文件
      </el-button>
    </template>
  </el-dialog>

  <!-- ============ 三步上传流 ② 包详情抽屉 (含 DRAFT 编辑) ============ -->
  <el-drawer
    v-model="packageVisible"
    size="640px"
    :title="`版本包 · ${detailVo?.artifact?.artifactVersion || '(未生成)'}`"
    :close-on-click-modal="false"
  >
    <!-- 基本信息卡 -->
    <div class="detail-card">
      <div class="detail-head">
        <el-tag
          v-if="detailVo?.artifact?.shadow"
          type="info"
          size="small"
        >
          存量登记
        </el-tag>
        <StatusTag
          v-else
          :value="detailVo?.artifact?.status ?? 'DRAFT'"
          :meta-map="RELEASE_ARTIFACT_STATUS_META"
        />
        <span class="muted detail-head-note">
          {{ detailVo?.artifact?.fileCount ?? 0 }} 个文件 · {{ formatFileSize(detailVo?.artifact?.totalSize) }}
        </span>
      </div>
      <el-descriptions
        :column="2"
        size="small"
        border
      >
        <el-descriptions-item label="服务集">
          {{ detailVo?.artifact?.serviceName || detailVo?.artifact?.serviceId || '-' }}
        </el-descriptions-item>
        <el-descriptions-item label="所属域">
          {{ detailVo?.artifact?.domainName || '未归属' }}
        </el-descriptions-item>
        <el-descriptions-item label="版本号">
          {{ detailVo?.artifact?.artifactVersion || '(定稿时自动生成)' }}
        </el-descriptions-item>
        <el-descriptions-item label="来源">
          {{ detailVo?.artifact?.sourceLabel }}
        </el-descriptions-item>
        <el-descriptions-item label="入库时间">
          <TimeDisplay
            :iso="detailVo?.artifact?.createTime"
            format="YYYY-MM-DD HH:mm"
          />
        </el-descriptions-item>
        <el-descriptions-item label="创建人">
          {{ detailVo?.artifact?.createBy || '-' }}
        </el-descriptions-item>
        <el-descriptions-item
          label="备注"
          :span="2"
        >
          {{ detailVo?.artifact?.remark || '-' }}
        </el-descriptions-item>
        <el-descriptions-item
          label="落盘目录"
          :span="2"
        >
          <span
            v-if="detailVo?.artifact?.storePath"
            class="mono"
          >{{ detailVo.artifact.storePath }}</span>
          <span v-else>-</span>
        </el-descriptions-item>
        <el-descriptions-item
          v-if="detailVo?.artifact?.excessLabel"
          label="保留提示"
          :span="2"
        >
          <span class="excess-text">{{ detailVo.artifact.excessLabel }}</span>
        </el-descriptions-item>
      </el-descriptions>
    </div>

    <!-- 引用状态 (删除拦截透明化) -->
    <el-alert
      v-if="detailVo && (detailVo.activeTaskCount > 0 || detailVo.currentVersionCount > 0)"
      type="warning"
      :closable="false"
      show-icon
      class="ref-alert"
    >
      <template #title>
        制品正被引用, 删除会被拦截:
        <template v-if="detailVo.activeTaskCount > 0">
          在途发布单 ×{{ detailVo.activeTaskCount }}
        </template>
        <template v-if="detailVo.activeTaskCount > 0 && detailVo.currentVersionCount > 0">
          ·
        </template>
        <template v-if="detailVo.currentVersionCount > 0">
          实例现行版本 ×{{ detailVo.currentVersionCount }}
        </template>
      </template>
    </el-alert>
    <el-alert
      v-if="detailVo?.artifact?.shadow"
      type="info"
      :closable="false"
      show-icon
      class="ref-alert"
      title="存量登记: 仅台账记账, 平台无制品文件, 不可作为发版目标; 上传同版本号的包可将其转正。"
    />

    <template v-if="detailVo?.artifact?.status === 'DRAFT'">
      <el-alert
        type="info"
        :closable="false"
        show-icon
        class="ref-alert"
        title="包处于编辑中: 可继续追加 / 删除文件; 定稿后文件清单冻结, 才能作为发版目标。"
      />
      <div class="section-title">
        追加文件 (jar / war)
      </div>
      <el-upload
        v-model:file-list="pendingFiles"
        class="package-upload"
        drag
        multiple
        accept=".jar,.war"
        :auto-upload="false"
      >
        <el-icon class="el-icon--upload">
          <UploadFilled />
        </el-icon>
        <div class="el-upload__text">
          拖拽文件到此处, 或 <em>点击选择</em>
        </div>
      </el-upload>
      <div class="package-actions">
        <el-button
          type="primary"
          :loading="addingFiles"
          :disabled="!pendingFiles.length"
          @click="onAddFiles"
        >
          追加选中文件 ({{ pendingFiles.length }})
        </el-button>
        <el-progress
          v-if="addingFiles"
          :percentage="addProgress"
          class="add-progress"
        />
      </div>
    </template>

    <div class="section-title">
      包内文件
    </div>
    <el-table
      :data="packageManifestFiles"
      size="small"
      empty-text="包内暂无文件"
    >
      <el-table-column
        label="文件名"
        prop="fileName"
        min-width="180"
        show-overflow-tooltip
      />
      <el-table-column
        label="大小"
        width="100"
      >
        <template #default="{ row }">
          {{ formatFileSize(row.size) }}
        </template>
      </el-table-column>
      <el-table-column
        label="sha256"
        width="130"
      >
        <template #default="{ row }">
          <el-tooltip
            :content="row.sha256 || ''"
            placement="top"
          >
            <span
              class="mono sha-copy"
              @click="copySha(row.sha256)"
            >{{ row.sha256?.slice(0, 12) ?? '-' }}</span>
          </el-tooltip>
        </template>
      </el-table-column>
      <el-table-column
        v-if="detailVo?.artifact?.status === 'DRAFT'"
        label="操作"
        width="70"
        fixed="right"
      >
        <template #default="{ row }">
          <el-button
            v-permission="'release:operate'"
            link
            type="danger"
            @click="onRemoveFile(row.fileName)"
          >
            删除
          </el-button>
        </template>
      </el-table-column>
    </el-table>

    <template #footer>
      <el-button @click="packageVisible = false">
        关闭
      </el-button>
      <el-button
        v-if="detailVo?.artifact?.status === 'DRAFT'"
        v-permission="'release:operate'"
        type="primary"
        :loading="finalizing"
        :disabled="!detailVo?.artifact?.fileCount"
        @click="onFinalizePackage"
      >
        完成定稿
      </el-button>
    </template>
  </el-drawer>
</template>

<script setup lang="ts">
import { computed, onMounted, onUnmounted, reactive, ref } from 'vue'
import { useRouter } from 'vue-router'
import { Plus, Refresh, Search, UploadFilled, WarningFilled } from '@element-plus/icons-vue'
import { ElMessage, ElMessageBox, type UploadFiles } from 'element-plus'
import PageHeader from '@/components/common/PageHeader.vue'
import StatusTag from '@/components/common/StatusTag.vue'
import TimeDisplay from '@/components/common/TimeDisplay.vue'
import { useOptions } from '@/composables/useOptions'
import { useErrorHandler } from '@/composables/useErrorHandler'
import {
  addReleaseArtifactFile,
  createReleaseArtifact,
  deleteReleaseArtifact,
  deleteReleaseTask,
  finalizeReleaseArtifact,
  getReleaseArtifactDetail,
  pageReleaseArtifacts,
  pageReleaseTasks,
  parseArtifactManifest,
  removeReleaseArtifactFile
} from '@/api/release'
import type {
  ReleaseArtifactDetailVO,
  ReleaseArtifactVO,
  ReleaseManifestFile,
  ReleaseTaskVO
} from '@/api/release'
import { queryOptions } from '@/api/options'
import type { OptionItem } from '@/api/options'
import { formatFileSize } from '@/utils/fileFormat'
import { isCancelError } from '@/utils/errors'
import {
  RELEASE_ARTIFACT_STATUS_META,
  RELEASE_TASK_IN_FLIGHT_STATUSES,
  RELEASE_TASK_KIND_META,
  RELEASE_TASK_STATUS_META,
  RELEASE_TASK_TERMINAL_STATUSES,
  type ReleaseTaskStatus
} from '@/constants/enums'

const router = useRouter()
const { handle } = useErrorHandler()

// ============ 服务集下拉 (options 通道, 两 Tab 共用候选集) ============
const { items: serviceItems } = useOptions('topo-service')

// ============ 发布单 Tab ============
const activeTab = ref<'tasks' | 'artifacts'>('tasks')
const taskRecords = ref<ReleaseTaskVO[]>([])
const taskTotal = ref(0)
const tasksLoading = ref(false)
const taskFilter = reactive({ serviceId: '', status: '', kind: '' })
const taskPage = reactive({ current: 1, size: 20 })

function isTaskTerminal(status: string): boolean {
  return RELEASE_TASK_TERMINAL_STATUSES.has(status as ReleaseTaskStatus)
}

async function loadTasks(silent = false) {
  if (!silent) tasksLoading.value = true
  try {
    const result = await pageReleaseTasks(
      { current: taskPage.current, size: taskPage.size },
      {
        serviceId: taskFilter.serviceId || undefined,
        status: taskFilter.status || undefined,
        kind: taskFilter.kind || undefined
      }
    )
    taskRecords.value = result.records
    taskTotal.value = result.total
    syncPolling()
  } catch (e) {
    if (!silent) handle(e)
  } finally {
    if (!silent) tasksLoading.value = false
  }
}

function reloadTasks() {
  taskPage.current = 1
  loadTasks()
}

// ============ 列表低频自刷 (在途单存在时 10s 一刷, 全终态自停) ============
const RELEASE_LIST_POLL_INTERVAL_MS = 10_000
let pollTimer: ReturnType<typeof setInterval> | null = null

function syncPolling() {
  const hasInFlight = taskRecords.value.some((row) =>
    RELEASE_TASK_IN_FLIGHT_STATUSES.has(row.status as ReleaseTaskStatus)
  )
  if (hasInFlight && pollTimer === null) {
    pollTimer = setInterval(() => void loadTasks(true), RELEASE_LIST_POLL_INTERVAL_MS)
  } else if (!hasInFlight && pollTimer !== null) {
    clearInterval(pollTimer)
    pollTimer = null
  }
}

onUnmounted(() => {
  if (pollTimer) clearInterval(pollTimer)
})

// ============ 制品库 Tab (首次切到时才拉取) ============
const artifactRecords = ref<ReleaseArtifactVO[]>([])
const artifactTotal = ref(0)
const artifactsLoading = ref(false)
const artifactLoaded = ref(false)
const artifactFilter = reactive({ domainId: '', serviceId: '', keyword: '', status: '' })
const artifactPage = reactive({ current: 1, size: 20 })
/** 入库时间排序: null = 默认倒序 (不传 orderBy), asc/desc 显式切换 */
const artifactTimeOrder = ref<'descending' | 'ascending' | null>(null)

// 业务域下拉 (topo-domain options; 列表筛选与建包弹窗共用候选)
const { items: domainItems } = useOptions('topo-domain')

/** 服务集候选 (列表筛选): 跟随域切片, NONE = 未归属 */
const artifactServiceItems = ref<OptionItem[]>([])
async function loadArtifactServiceItems() {
  try {
    artifactServiceItems.value = await queryOptions(
      'topo-service',
      artifactFilter.domainId ? { domainId: artifactFilter.domainId } : {}
    )
  } catch (e) {
    handle(e)
    artifactServiceItems.value = []
  }
}
/** 域切换 → 重拉服务集候选 + 清掉不在当前切片里的已选 + 回第一页 */
function onArtifactDomainChange() {
  if (
    artifactFilter.serviceId &&
    !artifactServiceItems.value.some(s => s.id === artifactFilter.serviceId)
  ) {
    artifactFilter.serviceId = ''
  }
  reloadArtifacts()
  loadArtifactServiceItems()
}

async function loadArtifacts(silent = false) {
  if (!silent) artifactsLoading.value = true
  try {
    const result = await pageReleaseArtifacts(
      {
        current: artifactPage.current,
        size: artifactPage.size,
        orderBy: artifactTimeOrder.value ? 'createTime' : undefined,
        asc: artifactTimeOrder.value === 'ascending' ? true : undefined
      },
      {
        domainId: artifactFilter.domainId || undefined,
        serviceId: artifactFilter.serviceId || undefined,
        status: artifactFilter.status || undefined,
        keyword: artifactFilter.keyword.trim() || undefined
      }
    )
    artifactRecords.value = result.records
    artifactTotal.value = result.total
    artifactLoaded.value = true
  } catch (e) {
    if (!silent) handle(e)
  } finally {
    if (!silent) artifactsLoading.value = false
  }
}

/** 入库时间列排序切换 (el-table sortable=custom) */
function onArtifactSortChange({ order }: { order: 'ascending' | 'descending' | null }) {
  artifactTimeOrder.value = order
  reloadArtifacts()
}

function reloadArtifacts() {
  artifactPage.current = 1
  loadArtifacts()
}

function onTabChange(name: number | string) {
  if (name === 'artifacts' && !artifactLoaded.value) {
    loadArtifacts()
  }
}

function onRefresh() {
  if (activeTab.value === 'tasks') {
    loadTasks()
    if (artifactLoaded.value) loadArtifacts(true)
  } else {
    loadArtifacts()
  }
}

// ============ 操作 ============

function goDetail(taskId: string) {
  router.push(`/release/tasks/${taskId}`)
}

/** 关联列短 ID: 完整 id 过长, 取尾段 8 位 + 悬停看全量 */
function shortId(id: string | undefined): string {
  return id ? id.slice(-8) : ''
}

function linkTitle(id: string | undefined): string {
  return id ? `发布单 #${id}` : ''
}

async function onDeleteTask(row: ReleaseTaskVO) {
  try {
    await ElMessageBox.confirm(
      '删除后发布单与全部批次、行结果 (含命令日志) 一并清除, 不可恢复。确定删除?',
      '删除发布单',
      { confirmButtonText: '删除', cancelButtonText: '取消', type: 'warning' }
    )
  } catch (e) {
    if (!isCancelError(e)) handle(e)
    return
  }
  try {
    await deleteReleaseTask(row.id)
    ElMessage.success('已删除')
    loadTasks()
  } catch (e) {
    handle(e)
  }
}

async function onDeleteArtifact(row: ReleaseArtifactVO) {
  const excessNote = row.excessLabel ? `\n${row.excessLabel}。` : ''
  try {
    await ElMessageBox.confirm(
      `将删除版本 ${row.artifactVersion}${row.shadow ? ' (存量登记)' : ''} 的制品记录, 删除后不可恢复, 确定删除?${excessNote}`,
      '删除制品',
      { confirmButtonText: '删除', cancelButtonText: '取消', type: 'warning' }
    )
  } catch (e) {
    if (!isCancelError(e)) handle(e)
    return
  }
  try {
    await deleteReleaseArtifact(row.id)
    ElMessage.success('已删除')
    loadArtifacts()
  } catch (e) {
    handle(e)
  }
}

// ============ 版本包三步流: 建包 → 追加文件 → 定稿 (v2 §3/§9.1) ============

const createVisible = ref(false)
const creatingPackage = ref(false)
const packageForm = reactive({ domainId: '', serviceId: '', version: '', remark: '' })
/** 建包弹窗的服务集候选 (独立于列表筛选, 跟随弹窗域选择) */
const packageServiceItems = ref<OptionItem[]>([])

async function loadPackageServiceItems() {
  // 域切换后已选服务集不在新切片 → 清掉 (防「显示的域与实际对象不符」, 向导同款)
  if (
    packageForm.serviceId &&
    !packageServiceItems.value.some(s => s.id === packageForm.serviceId)
  ) {
    packageForm.serviceId = ''
  }
  try {
    packageServiceItems.value = await queryOptions(
      'topo-service',
      packageForm.domainId ? { domainId: packageForm.domainId } : {}
    )
  } catch (e) {
    handle(e)
    packageServiceItems.value = []
  }
}

const packageVisible = ref(false)
const detailVo = ref<ReleaseArtifactDetailVO | null>(null)
const pendingFiles = ref<UploadFiles>([])
const addingFiles = ref(false)
const addProgress = ref(0)
const finalizing = ref(false)

const packageManifestFiles = computed<ReleaseManifestFile[]>(() =>
  parseArtifactManifest(detailVo.value?.artifact?.manifestJson)
)

function openCreatePackage() {
  packageForm.domainId = artifactFilter.domainId === 'NONE' ? 'NONE' : artifactFilter.domainId
  packageForm.serviceId = artifactFilter.serviceId || ''
  packageForm.version = ''
  packageForm.remark = ''
  createVisible.value = true
  void loadPackageServiceItems()
}

async function onCreatePackage() {
  if (!packageForm.serviceId) return
  creatingPackage.value = true
  try {
    await createReleaseArtifact({
      serviceId: packageForm.serviceId,
      version: packageForm.version.trim() || undefined,
      remark: packageForm.remark.trim() || undefined
    })
    createVisible.value = false
    ElMessage.success('版本包已创建 (编辑中), 请追加文件')
    await loadArtifacts(true)
  } catch (e) {
    handle(e)
  } finally {
    creatingPackage.value = false
  }
}

/** 详情抽屉: 走新详情端点 (完整 manifest + 引用计数) */
async function openPackage(row: ReleaseArtifactVO) {
  packageVisible.value = true
  detailVo.value = null
  pendingFiles.value = []
  try {
    detailVo.value = await getReleaseArtifactDetail(row.id)
  } catch (e) {
    handle(e)
    packageVisible.value = false
  }
}

async function reloadDetail() {
  const id = detailVo.value?.artifact.id
  if (!id) return
  try {
    detailVo.value = await getReleaseArtifactDetail(id)
  } catch (e) {
    handle(e)
  }
  await loadArtifacts(true)
}

/** 复制完整 sha256 */
async function copySha(sha: string | undefined) {
  if (!sha) return
  try {
    await navigator.clipboard.writeText(sha)
    ElMessage.success('已复制 sha256')
  } catch {
    ElMessage.warning('复制失败, 请手动选择复制')
  }
}

/** 多文件串行追加: 单文件失败即停 (避免半包状态), 已成功的文件保留在包内 */
async function onAddFiles() {
  const pkg = detailVo.value?.artifact
  const pkgId = pkg?.id
  const files = pendingFiles.value.map(f => f.raw as File | undefined).filter(Boolean) as File[]
  if (!pkgId || !files.length) return
  addingFiles.value = true
  addProgress.value = 0
  try {
    for (let i = 0; i < files.length; i++) {
      await addReleaseArtifactFile(pkgId, files[i], p => {
        addProgress.value = Math.round(((i + p / 100) / files.length) * 100)
      })
    }
    pendingFiles.value = []
    ElMessage.success(`已追加 ${files.length} 个文件`)
    await reloadDetail()
  } catch (e) {
    handle(e)
    // 串行追加中途失败: 已成功的文件仍在包内, 提示用户重新打开包核对清单
    ElMessage.warning('追加中断, 已成功的文件仍在包内; 请关闭后重新打开该包核对清单')
    await reloadDetail()
  } finally {
    addingFiles.value = false
  }
}

async function onRemoveFile(fileName: string) {
  const pkgId = detailVo.value?.artifact.id
  if (!pkgId || detailVo.value?.artifact.status !== 'DRAFT') return
  try {
    await ElMessageBox.confirm(`从包内删除 ${fileName}? 落盘文件一并删除, 不可恢复。`, '删除包内文件', {
      confirmButtonText: '删除', cancelButtonText: '取消', type: 'warning'
    })
  } catch {
    return
  }
  try {
    await removeReleaseArtifactFile(pkgId, fileName)
    ElMessage.success('已删除')
    await reloadDetail()
  } catch (e) {
    handle(e)
  }
}

async function onFinalizePackage() {
  const pkg = detailVo.value?.artifact
  const pkgId = pkg?.id
  if (!pkgId || pkg?.status !== 'DRAFT' || !pkg?.fileCount) return
  finalizing.value = true
  try {
    await finalizeReleaseArtifact(pkgId)
    ElMessage.success('版本包已定稿, 状态变为「可发版」')
    await reloadDetail()
  } catch (e) {
    handle(e)
  } finally {
    finalizing.value = false
  }
}

onMounted(() => {
  loadTasks()
})
</script>

<style scoped>
.release-tabs :deep(.el-tabs__content) {
  padding-top: 4px;
}

.filter-bar {
  margin-bottom: 4px;
}

.muted {
  color: var(--el-text-color-secondary);
  font-size: 12px;
}

.badges {
  margin-left: 8px;
  display: inline-flex;
  gap: 4px;
  vertical-align: middle;
}

/* 「已被回滚」紫徽标 (SPEC §10.3): Element Plus 无 purple type, 自绘淡紫 */
.badge-rolled-back {
  background: #f3e8ff;
  color: #7c3aed;
  border-color: #d8b4fe;
}

/* 关联列: 小字号等宽链接 + 回滚关系淡紫 (与「已被回滚」徽标同色系) */
.link-small {
  font-size: 12px;
}

.badge-rolled-back-link {
  color: #7c3aed;
}

.result-success {
  color: var(--el-color-success);
}

.result-failed {
  color: var(--el-color-danger);
}

.sha256 {
  font-family: 'JetBrains Mono', Menlo, Consolas, monospace;
  font-size: 12px;
}

.excess-icon {
  color: var(--el-color-warning);
  vertical-align: middle;
  margin-left: 4px;
}

.pagination {
  margin-top: 12px;
  justify-content: flex-end;
}

.package-head {
  display: flex;
  align-items: center;
  gap: 12px;
  margin-bottom: 12px;
}

.detail-head {
  display: flex;
  align-items: center;
  gap: 8px;
  margin-bottom: 12px;
}

.detail-head-note {
  margin-left: auto;
}

.detail-card {
  margin-bottom: 12px;
}

.ref-alert {
  margin-bottom: 12px;
}

.excess-text {
  color: var(--el-color-warning);
}

.sha-copy {
  cursor: copy;
}

.mono {
  font-family: 'JetBrains Mono', Menlo, Consolas, monospace;
  font-size: 12px;
  word-break: break-all;
}

.package-hint,
.section-title {
  margin-bottom: 12px;
}

.section-title {
  font-weight: 600;
  margin-top: 16px;
}

.package-upload :deep(.el-upload-dragger) {
  padding: 16px;
}

.package-actions {
  display: flex;
  align-items: center;
  gap: 16px;
  margin-top: 8px;
}

.add-progress {
  flex: 1;
}
</style>
