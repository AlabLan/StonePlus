<template>
  <PageHeader
    :title="title"
    :subtitle="subtitle"
  >
    <template #actions>
      <el-button
        v-if="from"
        :icon="Back"
        @click="onBack"
      >
        {{ fromLabel }}
      </el-button>
      <el-button
        v-if="canCancel"
        type="warning"
        :icon="CircleClose"
        :loading="acting"
        @click="onCancel"
      >
        取消任务
      </el-button>
      <el-button
        v-if="canRetry"
        type="primary"
        :icon="RefreshRight"
        :loading="acting"
        @click="onRetry"
      >
        重试并创建新任务
      </el-button>
      <!-- E4 (SPEC_CHANGE_PASSWORD §3.2): checkSsh 有失败子项且终态时, 一键把失败账号
           预填进改密向导 (?accountIds= 深链) —— 免去用户在向导里重新勾选同一批账号 -->
      <el-button
        v-if="canLaunchChangePassword"
        type="warning"
        plain
        :icon="Key"
        :loading="cpLaunching"
        @click="onLaunchChangePassword"
      >
        对失败账号发起修改密码
      </el-button>
    </template>
  </PageHeader>

  <div
    v-loading="loading"
    class="page-body"
  >
    <template v-if="detail?.task">
      <!-- 状态 + 进度 -->
      <el-card
        shadow="never"
        class="info-card"
      >
        <div class="info-row">
          <div class="info-item">
            <span class="info-label">状态</span>
            <TaskStatusBadge :status="detail.task.status as TaskStatus" />
          </div>
          <div class="info-item">
            <span class="info-label">触发</span>
            <StatusTag
              :value="detail.task.triggerType"
              :meta-map="TASK_TRIGGER_TYPE_META"
            />
          </div>
          <div class="info-item">
            <span class="info-label">操作员</span>
            <span>{{ detail.task.operator || '-' }}</span>
          </div>
          <div class="info-item">
            <span class="info-label">创建</span>
            <span>{{ formatUtc(detail.task.createTime, settings.timezone) }}</span>
          </div>
          <div
            v-if="detail.task.startedAt"
            class="info-item"
          >
            <span class="info-label">开始</span>
            <span>{{ formatUtc(detail.task.startedAt, settings.timezone) }}</span>
          </div>
          <div
            v-if="detail.task.finishedAt"
            class="info-item"
          >
            <span class="info-label">完成</span>
            <span>{{ formatUtc(detail.task.finishedAt, settings.timezone) }}</span>
          </div>
        </div>
        <el-progress
          :percentage="progressPct"
          :status="progressStatus"
          :stroke-width="18"
          style="margin-top: 16px"
        />
        <div class="stats">
          <span class="muted">共 {{ detail.task.totalCount }} 项</span>
          <el-tag
            type="success"
            size="small"
          >
            成功 {{ detail.task.successCount }}
          </el-tag>
          <el-tag
            v-if="detail.task.skippedCount"
            type="info"
            size="small"
          >
            跳过 {{ detail.task.skippedCount }}
          </el-tag>
          <el-tooltip
            v-if="detail.task.failedCount && isBatchOp"
            content="批量口径：未达成 = 执行失败 + 业务结论未达成（如绑定歧义/未命中）；细分结论见下方结果分布与子项列表"
            placement="top"
          >
            <el-tag
              type="danger"
              size="small"
            >
              未达成 {{ detail.task.failedCount }}
            </el-tag>
          </el-tooltip>
          <el-tag
            v-else-if="detail.task.failedCount"
            type="danger"
            size="small"
          >
            失败 {{ detail.task.failedCount }}
          </el-tag>
        </div>
        <!-- 批量任务结果分布 (2026-10-27): item 按 processItemStatus 结论聚合 —
             绑定三分/启动待确认/跳过等细化结论一眼可读, 不必逐条翻子项表 -->
        <div
          v-if="outcomeDistribution.length"
          class="outcome-dist"
        >
          <span class="muted">结果分布:</span>
          <el-tag
            v-for="d in outcomeDistribution"
            :key="d.label"
            :type="d.type"
            size="small"
            effect="plain"
          >
            {{ d.label }} {{ d.count }}
          </el-tag>
        </div>
        <el-alert
          v-if="detail.task.errorMessage"
          type="error"
          :closable="false"
          show-icon
          :title="detail.task.errorMessage"
          style="margin-top: 12px"
        />
      </el-card>

      <!-- 子项列表 -->
      <el-card
        shadow="never"
        class="info-card items-card"
        :class="{ 'items-card--observing': isTaskRunning }"
      >
        <template #header>
          <span>执行目标（{{ itemTotal }}）</span>
        </template>

        <!-- 运行中: 中间大转圈 + 说明, 内容模糊化 (进程类 op 的观察/确认窗口并入中央提示+倒计时) -->
        <div
          v-if="isTaskRunning"
          class="running-overlay"
        >
          <el-icon
            class="is-loading running-overlay__spinner"
            :size="48"
          >
            <Loading />
          </el-icon>
          <p class="running-overlay__title">
            {{ observeMeta?.title ?? '任务执行中…' }}
          </p>
          <template v-if="observeMeta">
            <p class="running-overlay__hint">
              {{ observeMeta.hint }}
            </p>
            <p class="running-overlay__hint">
              <template v-if="observeRemainSec > 0">
                预计还需约 {{ observeRemainSec }} 秒。
              </template>
              执行结果将在观察结束后显示。
            </p>
          </template>
          <p
            v-else
            class="running-overlay__hint"
          >
            {{ formatOperationName(detail.task.opName) }} 正在执行，执行目标结果将实时刷新。
          </p>
        </div>

        <!-- 筛选栏 -->
        <el-form
          :inline="true"
          :model="itemFilter"
          class="filter-bar"
          size="small"
        >
          <el-form-item label="状态">
            <el-select
              v-model="itemFilter.success"
              clearable
              placeholder="全部"
              style="width: 100px"
            >
              <el-option
                label="成功"
                :value="true"
              />
              <el-option
                label="失败"
                :value="false"
              />
            </el-select>
          </el-form-item>
          <el-form-item label="IP">
            <el-input
              v-model="itemFilter.ip"
              placeholder="关键字"
              clearable
              style="width: 150px"
              @keyup.enter="onFilterSearch"
            />
          </el-form-item>
          <el-form-item label="分类">
            <el-select
              v-model="itemFilter.category"
              clearable
              placeholder="全部"
              style="width: 170px"
            >
              <el-option
                v-for="c in FAILURE_CATEGORIES"
                :key="c"
                :label="c"
                :value="c"
              />
            </el-select>
          </el-form-item>
          <el-form-item>
            <el-button
              type="primary"
              :icon="Search"
              @click="onFilterSearch"
            >
              查询
            </el-button>
            <el-button
              :icon="Refresh"
              @click="onFilterReset"
            >
              重置
            </el-button>
          </el-form-item>
        </el-form>

        <!-- 账号检查类子项表 (checkSsh / getExpireTime) -->
        <el-table
          v-if="isAccountOp"
          :data="itemRecords"
          size="small"
          max-height="500"
        >
          <el-table-column
            label="状态"
            width="80"
          >
            <template #default="{ row }">
              <el-tag
                :type="row.success ? 'success' : 'danger'"
                size="small"
              >
                {{ row.success ? '成功' : '失败' }}
              </el-tag>
            </template>
          </el-table-column>
          <el-table-column
            label="IP"
            width="140"
            show-overflow-tooltip
          >
            <template #default="{ row }">
              {{ row.ip }}
            </template>
          </el-table-column>
          <el-table-column
            label="用户名"
            width="110"
            show-overflow-tooltip
          >
            <template #default="{ row }">
              {{ row.username || '-' }}
            </template>
          </el-table-column>
          <el-table-column
            label="端口"
            width="70"
          >
            <template #default="{ row }">
              {{ row.port ?? '-' }}
            </template>
          </el-table-column>
          <el-table-column
            label="结果"
            min-width="160"
            show-overflow-tooltip
          >
            <template #default="{ row }">
              <span v-if="row.resultData">{{ summarizeResult(row.resultData) }}</span>
              <span
                v-else
                class="muted"
              >-</span>
            </template>
          </el-table-column>
          <el-table-column
            label="耗时"
            width="90"
          >
            <template #default="{ row }">
              <span v-if="row.elapsedMs != null">{{ row.elapsedMs }} ms</span>
              <span
                v-else
                class="muted"
              >-</span>
            </template>
          </el-table-column>
          <el-table-column
            label="开始时间"
            width="170"
          >
            <template #default="{ row }">
              <span v-if="row.startedAt">{{ formatUtc(row.startedAt, settings.timezone) }}</span>
              <span
                v-else
                class="muted"
              >-</span>
            </template>
          </el-table-column>
          <el-table-column
            label="分类"
            width="130"
          >
            <template #default="{ row }">
              <el-tag
                v-if="row.category"
                :type="FAILURE_CATEGORY_META[row.category as FailureCategory]?.tagType ?? 'info'"
                effect="plain"
                size="small"
              >
                {{ FAILURE_CATEGORY_META[row.category as FailureCategory]?.label ?? row.category }}
              </el-tag>
              <span
                v-else
                class="muted"
              >-</span>
            </template>
          </el-table-column>
          <el-table-column
            label="操作"
            width="80"
            fixed="right"
          >
            <template #default="{ row }">
              <el-button
                text
                type="primary"
                size="small"
                @click="openItemDetail(row.id)"
              >
                详情
              </el-button>
            </template>
          </el-table-column>
          <template #empty>
            <EmptyState description="该任务没有子项" />
          </template>
        </el-table>

        <!-- 主机采集类子项表 (collectHostInfo) -->
        <el-table
          v-else-if="isProcessOp"
          :data="itemRecords"
          size="small"
          max-height="500"
        >
          <el-table-column
            label="状态"
            width="90"
          >
            <template #default="{ row }">
              <el-tag
                :type="processItemStatus(row).type"
                size="small"
              >
                {{ processItemStatus(row).label }}
              </el-tag>
            </template>
          </el-table-column>
          <el-table-column
            label="操作"
            width="90"
          >
            <template #default="{ row }">
              <el-tag
                :type="opTagType(row.opName)"
                size="small"
              >
                {{ formatOperationName(row.opName) }}
              </el-tag>
            </template>
          </el-table-column>
          <el-table-column
            label="IP"
            width="140"
            show-overflow-tooltip
          >
            <template #default="{ row }">
              {{ row.ip }}
            </template>
          </el-table-column>
          <el-table-column
            label="纳管 ID"
            width="180"
            show-overflow-tooltip
          >
            <template #default="{ row }">
              <el-link
                v-if="row.processId"
                type="primary"
                @click="$router.push(`/process/detail/${row.processId as string}`)"
              >
                {{ row.processId }}
              </el-link>
              <span
                v-else
                class="muted"
              >-</span>
            </template>
          </el-table-column>
          <el-table-column
            label="结果"
            min-width="220"
            show-overflow-tooltip
          >
            <template #default="{ row }">
              <span v-if="row.resultData">{{ processResultText(row.resultData) }}</span>
              <span
                v-else
                class="muted"
              >-</span>
            </template>
          </el-table-column>
          <el-table-column
            label="耗时"
            width="90"
          >
            <template #default="{ row }">
              <span v-if="row.elapsedMs != null">{{ row.elapsedMs }} ms</span>
              <span
                v-else
                class="muted"
              >-</span>
            </template>
          </el-table-column>
          <el-table-column
            label="开始时间"
            width="170"
          >
            <template #default="{ row }">
              <span v-if="row.startedAt">{{ formatUtc(row.startedAt, settings.timezone) }}</span>
              <span
                v-else
                class="muted"
              >-</span>
            </template>
          </el-table-column>
          <el-table-column
            label="操作"
            width="80"
            fixed="right"
          >
            <template #default="{ row }">
              <el-button
                text
                type="primary"
                size="small"
                @click="openOpItemDetail(row.id)"
              >
                命令
              </el-button>
            </template>
          </el-table-column>
          <template #empty>
            <EmptyState description="该任务没有子项" />
          </template>
        </el-table>

        <!-- systemd 纳管子项表 (systemdStart/Stop/Restart/StatusSync) -->
        <el-table
          v-else-if="isSystemdOp"
          :data="itemRecords"
          size="small"
          max-height="500"
        >
          <el-table-column
            label="状态"
            width="80"
          >
            <template #default="{ row }">
              <el-tag
                :type="row.success ? 'success' : 'danger'"
                size="small"
              >
                {{ row.success ? '成功' : '失败' }}
              </el-tag>
            </template>
          </el-table-column>
          <el-table-column
            label="操作"
            width="130"
          >
            <template #default="{ row }">
              <el-tag
                :type="opTagType(row.opName)"
                size="small"
              >
                {{ formatOperationName(row.opName) }}
              </el-tag>
            </template>
          </el-table-column>
          <el-table-column
            label="IP"
            width="140"
            show-overflow-tooltip
          >
            <template #default="{ row }">
              {{ row.ip }}
            </template>
          </el-table-column>
          <el-table-column
            label="纳管 ID"
            width="180"
            show-overflow-tooltip
          >
            <template #default="{ row }">
              <el-link
                v-if="row.serviceId"
                type="primary"
                @click="$router.push(`/systemd/detail/${row.serviceId as string}`)"
              >
                {{ row.serviceId }}
              </el-link>
              <span
                v-else
                class="muted"
              >-</span>
            </template>
          </el-table-column>
          <el-table-column
            label="结果"
            min-width="180"
            show-overflow-tooltip
          >
            <template #default="{ row }">
              <span v-if="row.resultData">{{ summarizeResult(row.resultData) }}</span>
              <span
                v-else
                class="muted"
              >-</span>
            </template>
          </el-table-column>
          <el-table-column
            label="耗时"
            width="90"
          >
            <template #default="{ row }">
              <span v-if="row.elapsedMs != null">{{ row.elapsedMs }} ms</span>
              <span
                v-else
                class="muted"
              >-</span>
            </template>
          </el-table-column>
          <el-table-column
            label="开始时间"
            width="170"
          >
            <template #default="{ row }">
              <span v-if="row.startedAt">{{ formatUtc(row.startedAt, settings.timezone) }}</span>
              <span
                v-else
                class="muted"
              >-</span>
            </template>
          </el-table-column>
          <el-table-column
            label="操作"
            width="80"
            fixed="right"
          >
            <template #default="{ row }">
              <el-button
                text
                type="primary"
                size="small"
                @click="openOpItemDetail(row.id)"
              >
                命令
              </el-button>
            </template>
          </el-table-column>
          <template #empty>
            <EmptyState description="该任务没有子项" />
          </template>
        </el-table>

        <!-- 改密类子项表 (changePassword; 独立分支 — 读 change_password_log, 字段与账号类完全不同) -->
        <el-table
          v-else-if="isChangePasswordOp"
          :data="itemRecords"
          size="small"
          max-height="500"
        >
          <el-table-column
            label="状态"
            width="80"
          >
            <template #default="{ row }">
              <el-tag
                :type="row.result === 'SUCCESS' ? 'success' : 'danger'"
                size="small"
              >
                {{ row.result === 'SUCCESS' ? '成功' : '失败' }}
              </el-tag>
            </template>
          </el-table-column>
          <el-table-column
            label="IP"
            width="140"
            show-overflow-tooltip
          >
            <template #default="{ row }">
              {{ row.ip }}
            </template>
          </el-table-column>
          <el-table-column
            label="目标账号"
            width="120"
          >
            <template #default="{ row }">
              {{ row.username }}
            </template>
          </el-table-column>
          <el-table-column
            label="结果"
            min-width="140"
            show-overflow-tooltip
          >
            <template #default="{ row }">
              <el-tag
                :type="cpResultTagType(row as unknown as ChangePasswordLogVO)"
                effect="plain"
                size="small"
              >
                {{ cpResultLabel(row as unknown as ChangePasswordLogVO) }}
              </el-tag>
            </template>
          </el-table-column>
          <el-table-column
            label="执行账号"
            width="170"
            show-overflow-tooltip
          >
            <template #default="{ row }">
              <span v-if="row.executorType">
                {{ row.executorType }}<template
                  v-if="row.executorAccountId"
                > · <el-link
                  type="primary"
                  :underline="false"
                  @click="$router.push(`/account/detail/${row.executorAccountId}`)"
                >{{ row.executorAccountId }}</el-link></template>
              </span>
              <span
                v-else
                class="muted"
              >-</span>
            </template>
          </el-table-column>
          <el-table-column
            label="改密后过期时间"
            width="180"
          >
            <template #default="{ row }">
              <span v-if="row.afterNeverExpire">永不过期</span>
              <span v-else-if="row.afterExpireTime">
                {{ formatUtc(row.afterExpireTime, settings.timezone) }}
              </span>
              <span
                v-else
                class="muted"
              >未确认</span>
            </template>
          </el-table-column>
          <el-table-column
            label="时间"
            width="170"
          >
            <template #default="{ row }">
              <span v-if="row.createTime">{{ formatUtc(row.createTime, settings.timezone) }}</span>
              <span
                v-else
                class="muted"
              >-</span>
            </template>
          </el-table-column>
          <el-table-column
            label="操作"
            width="80"
            fixed="right"
          >
            <template #default="{ row }">
              <el-button
                text
                type="primary"
                size="small"
                @click="openChangePasswordItem(row.id)"
              >
                详情
              </el-button>
            </template>
          </el-table-column>
          <template #empty>
            <EmptyState description="该任务没有子项" />
          </template>
        </el-table>

        <!-- 主机采集类子项表 (collectHostInfo) -->
        <el-table
          v-else
          :data="itemRecords"
          size="small"
          max-height="500"
        >
          <el-table-column
            label="状态"
            width="80"
          >
            <template #default="{ row }">
              <el-tag
                :type="row.success ? 'success' : 'danger'"
                size="small"
              >
                {{ row.success ? '成功' : '失败' }}
              </el-tag>
            </template>
          </el-table-column>
          <el-table-column
            label="IP"
            width="140"
            show-overflow-tooltip
          >
            <template #default="{ row }">
              {{ row.ip }}
            </template>
          </el-table-column>
          <el-table-column
            label="结果"
            min-width="180"
            show-overflow-tooltip
          >
            <template #default="{ row }">
              <span v-if="row.resultData">{{ summarizeResult(row.resultData) }}</span>
              <span
                v-else
                class="muted"
              >-</span>
            </template>
          </el-table-column>
          <el-table-column
            label="耗时"
            width="90"
          >
            <template #default="{ row }">
              <span v-if="row.elapsedMs != null">{{ row.elapsedMs }} ms</span>
              <span
                v-else
                class="muted"
              >-</span>
            </template>
          </el-table-column>
          <el-table-column
            label="开始时间"
            width="170"
          >
            <template #default="{ row }">
              <span v-if="row.startedAt">{{ formatUtc(row.startedAt, settings.timezone) }}</span>
              <span
                v-else
                class="muted"
              >-</span>
            </template>
          </el-table-column>
          <el-table-column
            label="分类"
            width="130"
          >
            <template #default="{ row }">
              <el-tag
                v-if="row.category"
                :type="FAILURE_CATEGORY_META[row.category as FailureCategory]?.tagType ?? 'info'"
                effect="plain"
                size="small"
              >
                {{ FAILURE_CATEGORY_META[row.category as FailureCategory]?.label ?? row.category }}
              </el-tag>
              <span
                v-else
                class="muted"
              >-</span>
            </template>
          </el-table-column>
          <el-table-column
            label="错误"
            min-width="160"
            show-overflow-tooltip
          >
            <template #default="{ row }">
              <el-text
                v-if="row.errorMessage"
                type="danger"
              >
                {{ row.errorMessage }}
              </el-text>
              <span
                v-else
                class="muted"
              >-</span>
            </template>
          </el-table-column>
          <el-table-column
            label="操作"
            width="80"
            fixed="right"
          >
            <template #default="{ row }">
              <el-button
                text
                type="primary"
                size="small"
                @click="openItemDetail(row.id)"
              >
                详情
              </el-button>
            </template>
          </el-table-column>
          <template #empty>
            <EmptyState description="该任务没有子项" />
          </template>
        </el-table>

        <el-pagination
          v-if="itemTotal > itemPageSize"
          layout="total, prev, pager, next"
          :total="itemTotal"
          :page-size="itemPageSize"
          :current-page="itemCurrentPage"
          style="margin-top: 12px; justify-content: flex-end"
          @current-change="onItemPageChange"
        />
      </el-card>
    </template>
  </div>

  <!-- 子项详情抽屉 -->
  <ItemDetailDrawer
    v-model:visible="drawerVisible"
    :item-id="activeItemId"
    :is-account-op="isAccountOp"
  />

  <!-- 进程 / systemd 纳管子项命令记录弹窗 -->
  <el-dialog
    v-model="opItemDialogVisible"
    :title="`命令记录 — ${opItemDetail?.opName ?? 'op'}`"
    width="760px"
    destroy-on-close
  >
    <div
      v-loading="opItemLoading"
      class="process-cmd-dialog"
    >
      <template v-if="opItemDetail">
        <el-descriptions
          :column="2"
          border
          size="small"
        >
          <el-descriptions-item label="执行主机">
            {{ opItemDetail.ip }} ({{ opItemDetail.username }})
          </el-descriptions-item>
          <el-descriptions-item label="状态">
            <!-- 与子项表同源派生 (processItemStatus): process 类按 resultData 出
                 绑定歧义/未命中/待确认等业务结论, systemd/其他回退 success 位 —
                 避免"表格黄「绑定歧义」、弹窗红「失败」"的两套结论 (2026-10-27 review P1) -->
            <el-tag
              :type="processItemStatus(opItemDetail).type"
              size="small"
            >
              {{ processItemStatus(opItemDetail).label }}
            </el-tag>
          </el-descriptions-item>
          <el-descriptions-item
            v-if="opItemDetail.errorMessage"
            label="结论"
            :span="2"
          >
            {{ opItemDetail.errorMessage }}
          </el-descriptions-item>
          <el-descriptions-item
            v-if="categoryLabel(opItemDetail)"
            label="分类"
            :span="2"
          >
            {{ categoryLabel(opItemDetail) }}
          </el-descriptions-item>
          <el-descriptions-item label="耗时">
            <span v-if="opItemDetail.elapsedMs != null">{{ opItemDetail.elapsedMs }} ms</span>
            <span
              v-else
              class="muted"
            >-</span>
          </el-descriptions-item>
          <el-descriptions-item label="结束时间">
            <span v-if="opItemDetail.finishedAt">{{ formatUtc(opItemDetail.finishedAt, settings.timezone) }}</span>
            <span
              v-else
              class="muted"
            >-</span>
          </el-descriptions-item>
        </el-descriptions>

        <template v-if="processResultEntries(opItemDetail.resultData).length">
          <el-divider content-position="left">
            结果数据
          </el-divider>
          <el-descriptions
            :column="1"
            border
            size="small"
          >
            <el-descriptions-item
              v-for="entry in processResultEntries(opItemDetail.resultData)"
              :key="entry.key"
              :label="entry.key"
            >
              <span class="result-entry-value">{{ entry.value }}</span>
            </el-descriptions-item>
          </el-descriptions>
        </template>

        <el-divider content-position="left">
          执行的命令
        </el-divider>
        <template v-if="commandLines(opItemDetail.commandLog).length">
          <div
            v-for="line in commandLines(opItemDetail.commandLog)"
            :key="line.seq"
            class="cmd-block"
          >
            <div class="cmd-block__head">
              <span>#{{ line.seq }}</span>
              <el-tag
                size="small"
                :type="line.exit === 0 ? 'success' : 'danger'"
              >
                exit={{ line.exit ?? '-' }}
              </el-tag>
              <span
                v-if="line.elapsedMs != null"
                class="muted"
              >
                {{ line.elapsedMs }} ms
              </span>
            </div>
            <pre class="cmd-block__command">{{ line.command }}</pre>
            <pre
              v-if="line.stdout"
              class="cmd-block__output"
            >{{ line.stdout }}</pre>
            <pre
              v-if="line.stderr"
              class="cmd-block__output cmd-block__output--err"
            >{{ line.stderr }}</pre>
          </div>
        </template>
        <EmptyState
          v-else
          description="该任务没有命令记录"
        />
      </template>
    </div>
    <template #footer>
      <el-button @click="opItemDialogVisible = false">
        关闭
      </el-button>
    </template>
  </el-dialog>

  <!-- 改密类子项详情 (changePassword) — 复用 ItemDetailDrawer, 组织方式与账号/主机类 op 完全一致 -->
  <ItemDetailDrawer
    :visible="cpItemDialogVisible"
    :item-id="cpItemId"
    :is-account-op="false"
    :is-change-password-op="true"
    @update:visible="cpItemDialogVisible = $event"
  />
</template>

<script setup lang="ts">
import { computed, onMounted, onUnmounted, reactive, ref, watch } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import { Back, CircleClose, RefreshRight, Search, Refresh, Key } from '@element-plus/icons-vue'
import { ElMessage } from 'element-plus'
import PageHeader from '@/components/common/PageHeader.vue'
import StatusTag from '@/components/common/StatusTag.vue'
import TaskStatusBadge from '@/components/common/TaskStatusBadge.vue'
import EmptyState from '@/components/common/EmptyState.vue'
import ItemDetailDrawer from './ItemDetailDrawer.vue'
import {
  getTaskDetail, cancelTask, retryTask,
  listCheckItemsByTask, listCollectItemsByTask, listProcessOpItemsByTask, getProcessOpItem,
  listSystemdOpItemsByTask, getSystemdOpItem,
  listChangePasswordItemsByTask,
  type TaskDetailVO, type AccountCheckItem, type HostCollectItem, type ProcessOpItem,
  type SystemdOpItem, type ChangePasswordLogVO,
  type ItemFilterParams
} from '@/api/task'
import { TASK_TRIGGER_TYPE_META, FAILURE_CATEGORY_META, LAST_CHANGE_CODE_META, type TaskStatus, type FailureCategory, type LastChangeCode } from '@/constants/enums'
import { useAuthStore } from '@/stores/auth'
import { formatUtc } from '@/utils/datetime'
import { useSettingsStore } from '@/stores/settings'
import { formatOperationName } from '@/utils/operationLabel'
import { resolveFromLabel, resolveFromPath } from '@/utils/taskFromTargets'

const props = defineProps<{ id: string }>()
const router = useRouter()
const route = useRoute()
const settings = useSettingsStore()
const auth = useAuthStore()

// ============== 来源页 (从各页面跳转时, 显示"返回 xxx"按钮) ==============
// 来源映射集中维护在 utils/taskFromTargets.ts (scheduled-tasks / process / systemd /
// account / host / op-collect / op-check / op-expire / op-reset-expiry / account-expiring);
// 无匹配 = 用户直接打开任务详情, 不显示返回按钮.
const from = computed(() => route.query.from as string | undefined)
const fromId = computed(() => route.query.fromId as string | undefined)
const fromLabel = computed(() => resolveFromLabel(from.value, fromId.value))
function onBack() {
  const path = resolveFromPath(from.value, fromId.value)
  if (path === null) {
    // 兜底: 浏览器后退 (理论上不会走到这里, 因为无 from 时按钮不显示)
    router.back()
    return
  }
  router.push(path)
}

const loading = ref(false)
const detail = ref<TaskDetailVO | null>(null)
const acting = ref(false)

// ============ 子项分页 + 筛选 ============
type ItemRow = AccountCheckItem | HostCollectItem | ProcessOpItem | SystemdOpItem
const itemRecords = ref<ItemRow[]>([])
const itemTotal = ref(0)
const itemCurrentPage = ref(1)
const itemPageSize = 20

const FAILURE_CATEGORIES = [
  'CONNECT_TIMEOUT', 'COMMAND_TIMEOUT', 'AUTH_FAIL',
  'PASSWORD_EXPIRED', 'TOO_MANY_AUTH_FAILURES', 'NETWORK_ERROR',
  'NO_PRIVILEGED_ACCOUNT', 'COMMAND_FAILED', 'NOT_EXECUTED', 'UNKNOWN'
] as const

const itemFilter = reactive<ItemFilterParams>({
  success: undefined,
  ip: '',
  category: undefined
})

function buildFilters(): ItemFilterParams {
  return {
    success: itemFilter.success,
    ip: itemFilter.ip || undefined,
    category: itemFilter.category || undefined
  }
}

function onFilterSearch() {
  itemCurrentPage.value = 1
  loadItems()
}

function onFilterReset() {
  itemFilter.success = undefined
  itemFilter.ip = ''
  itemFilter.category = undefined
  itemCurrentPage.value = 1
  loadItems()
}

const isAccountOp = computed(() => {
  const op = detail.value?.task?.opName
  return op === 'checkSsh' || op === 'getExpireTime' || op === 'resetExpiry'
})

const isProcessOp = computed(() => {
  const op = detail.value?.task?.opName
  return op === 'processStart' || op === 'processStop' || op === 'processRestart'
    || op === 'processHealthCheck'
    // 服务批量操作 (2026-10-27, 模式 A: 一个 task 装 N item, item 即纳管)
    || op === 'processStartBatch' || op === 'processStopBatch'
    || op === 'processRestartBatch' || op === 'processBindBatch'
})

const isSystemdOp = computed(() => {
  const op = detail.value?.task?.opName
  return op === 'systemdStart' || op === 'systemdStop' || op === 'systemdRestart'
    || op === 'systemdStatusSync'
})

/**
 * 改密类 op (changePassword) — <b>独立分支</b>, 不复用账号类分支.
 * <p>
 * 理由: 账号类分支读的是 {@code account_check_item}, 改密读的是 {@code change_password_log}
 * (单表多源, 字段完全不同: 有 source / verified / 改密前后过期时间). 按 process/systemd 的先例
 * 给它一张自己的表 —— 硬塞进账号类分支会让两边都为对方长出一堆空列.
 */
const isChangePasswordOp = computed(() => detail.value?.task?.opName === 'changePassword')

/** 进程/systemd 类子项操作标签颜色: 启动/探活=success, 停止=warning, 重启=info, 其他=info */
function opTagType(opName: string): 'success' | 'warning' | 'info' | 'primary' {
  if (opName === 'processStart' || opName === 'processHealthCheck'
    || opName === 'systemdStart' || opName === 'systemdStatusSync'
    || opName === 'processStartBatch' || opName === 'processBindBatch') return 'success'
  if (opName === 'processStop' || opName === 'systemdStop'
    || opName === 'processStopBatch') return 'warning'
  return 'info'
}

async function loadItems() {
  const page = { current: itemCurrentPage.value, size: itemPageSize }
  const filters = buildFilters()
  if (isAccountOp.value) {
    const r = await listCheckItemsByTask(props.id, page, filters)
    itemRecords.value = r.records as ItemRow[]
    itemTotal.value = r.total
  } else if (isProcessOp.value) {
    const r = await listProcessOpItemsByTask(props.id, page)
    itemRecords.value = r.records as ItemRow[]
    itemTotal.value = r.total
  } else if (isSystemdOp.value) {
    const r = await listSystemdOpItemsByTask(props.id, page)
    itemRecords.value = r.records as ItemRow[]
    itemTotal.value = r.total
  } else if (isChangePasswordOp.value) {
    const r = await listChangePasswordItemsByTask(props.id, page)
    // 改密行的字段与其余 op 的 item 几乎不重叠 (source / verified / 改密前后过期时间),
    // 与 ItemRow 没有结构重叠, 必须 unknown 中转 (其余分支因字段同构可直接 cast)
    itemRecords.value = r.records as unknown as ItemRow[]
    itemTotal.value = r.total
  } else {
    const r = await listCollectItemsByTask(props.id, page, filters)
    itemRecords.value = r.records as ItemRow[]
    itemTotal.value = r.total
  }
}

function onItemPageChange(p: number) {
  itemCurrentPage.value = p
  loadItems()
}

const canCancel = computed(() => {
  const s = detail.value?.task?.status
  return s === 'PENDING' || s === 'RUNNING'
})
/**
 * 可重试 = FAILED <b>且</b> op 未声明不可重试.
 * <p>
 * changePassword 的 config 里带着当次要设置的新密码, 重试等于<b>把旧密码再设一遍</b>
 * (用户以为在"重试失败的那次", 实际把后来手工改成的密码又回滚了) ——
 * 后端 {@code TaskServiceImpl.retry} 会直接拒绝, 前端据此隐藏按钮, 免得用户点了拿一个 400.
 */
const canRetry = computed(() =>
  detail.value?.task?.status === 'FAILED' && !isChangePasswordOp.value
)

// ============== E4: 对失败账号发起修改密码 (SPEC_CHANGE_PASSWORD §3.2) ==============

const cpLaunching = ref(false)

/**
 * E4 按钮可见性 = checkSsh + 终态 + 有失败子项 + 有改密权限.
 * <p>
 * 只对 checkSsh 开放: getExpireTime / resetExpiry 的"失败"是查询/延期失败, 账号密码本身
 * 未必错, 改密不是对症动作; changePassword 自身失败走人工核实, 不能套娃再发起改密.
 * 权限与 E2/E3 同口径 (后端改密端点全部 {ADMIN, POWER_USER}), USER 看不到按钮,
 * 免得点进向导后被 403 卡死.
 */
const canLaunchChangePassword = computed(() => {
  const t = detail.value?.task
  if (!t || t.opName !== 'checkSsh') return false
  if (t.status === 'PENDING' || t.status === 'RUNNING') return false
  if (!t.failedCount) return false
  return auth.hasPermission('account:password:change')
})

/**
 * 收集失败子项的 accountId 并预填向导.
 * <p>
 * 失败子项可能超过表格一页 (itemPageSize=20), 不能从 {@code itemRecords} 取 ——
 * 必须按 success=false 全量拉 (size=500 逐页翻到 total 为止, 上限 10 页防御).
 * accountId 去重: 同一账号在任务里理论只出现一次, 防御性去重避免向导里重复行.
 */
async function onLaunchChangePassword() {
  const accountIds = new Set<string>()
  cpLaunching.value = true
  try {
    const pageSize = 500
    const maxPages = 10
    for (let current = 1; current <= maxPages; current++) {
      const r = await listCheckItemsByTask(props.id, { current, size: pageSize }, { success: false })
      for (const item of r.records) {
        if (item.accountId) accountIds.add(item.accountId)
      }
      if (current * pageSize >= r.total) break
    }
  } catch {
    ElMessage.error('获取失败子项失败, 请稍后重试')
    return
  } finally {
    cpLaunching.value = false
  }
  if (accountIds.size === 0) {
    ElMessage.warning('该任务没有可发起改密的失败账号')
    return
  }
  router.push({
    path: '/op/change-password',
    query: { accountIds: [...accountIds].join(',') },
  })
}

const isTaskRunning = computed(() => {
  const s = detail.value?.task?.status
  return s === 'PENDING' || s === 'RUNNING'
})

/**
 * 进程类 op 的"运行中遮罩"提示 (2026-11-27 v2):
 * title / hint / 预计秒数全部由后端按 op × 档位 (force / reviveWatchSeconds)
 * 实时生成 (TaskDetailVO.estimate, ProcessTaskEstimator), 数字插值自 yml
 * 实际配置 — 前端零硬编码, 调参自动跟随. 无预估的 op (systemd 系) 退回
 * 通用转圈文案.
 */
const observeMeta = computed(() => {
  const t = detail.value?.task
  if (!t || (t.status !== 'PENDING' && t.status !== 'RUNNING')) return null
  const e = detail.value?.estimate
  if (!e?.estimatedSec) return null
  return { title: e.title, hint: e.hint, estimateMs: e.estimatedSec * 1000 }
})

let observeTimer: ReturnType<typeof setInterval> | null = null
const nowTick = ref(Date.now())

const observeRemainSec = computed(() => {
  const started = detail.value?.task?.startedAt
  const estimateMs = observeMeta.value?.estimateMs
  if (!started || !estimateMs) return 0
  const remain = Date.parse(started) + estimateMs - nowTick.value
  return remain > 0 ? Math.ceil(remain / 1000) : 0
})

watch(observeMeta, (v) => {
  if (observeTimer) {
    clearInterval(observeTimer)
    observeTimer = null
  }
  if (v) {
    nowTick.value = Date.now()
    observeTimer = setInterval(() => { nowTick.value = Date.now() }, 1000)
  }
})

const progressPct = computed(() => {
  const t = detail.value?.task
  if (!t?.totalCount) return 0
  const done = (t.successCount ?? 0) + (t.failedCount ?? 0) + (t.skippedCount ?? 0)
  return Math.floor((done / t.totalCount) * 100)
})

const progressStatus = computed(() => {
  const s = detail.value?.task?.status
  if (s === 'FAILED') return 'exception'
  if (s === 'PARTIAL') return 'warning'
  if (s === 'SUCCESS' || s === 'CANCELLED') return 'success'
  return undefined
})

const title = computed(() => `任务 ${props.id.slice(0, 8)}`)
const subtitle = computed(() => {
  const task = detail.value?.task
  return task
    ? `${formatOperationName(task.opName)} · 共 ${task.totalCount ?? 0} 个执行目标`
    : '正在加载任务信息'
})

async function load() {
  loading.value = true
  try {
    detail.value = await getTaskDetail(props.id)
    // 任务详情加载后拉取子项
    if (detail.value?.task) {
      await loadItems()
      await loadOutcomeDistribution()
    }
  } finally {
    loading.value = false
  }
}

async function onCancel() {
  acting.value = true
  try {
    await cancelTask(props.id)
    ElMessage.success('已取消')
    await load()
  } finally {
    acting.value = false
  }
}

async function onRetry() {
  acting.value = true
  try {
    const r = await retryTask(props.id)
    ElMessage.success(`已创建重试任务：${r.id}`)
    await router.push(`/task/${r.id}`)
  } finally {
    acting.value = false
  }
}

// ============ 子项详情抽屉 ============
const drawerVisible = ref(false)
const activeItemId = ref<string | null>(null)

function openItemDetail(itemId: string) {
  activeItemId.value = itemId
  drawerVisible.value = true
}

// ============ 进程 / systemd 纳管子项命令日志弹窗 ============
const opItemDialogVisible = ref(false)
const opItemDetail = ref<ProcessOpItem | SystemdOpItem | null>(null)
const opItemLoading = ref(false)

/** 按 opName 分派: systemd* → systemd op-items, 其余 (processStart/Stop/Restart/HealthCheck) → process op-items */
async function openOpItemDetail(itemId: string) {
  opItemDialogVisible.value = true
  opItemLoading.value = true
  try {
    opItemDetail.value = isSystemdOp.value
      ? await getSystemdOpItem(itemId)
      : await getProcessOpItem(itemId)
  } catch (e) {
    opItemDialogVisible.value = false
    ElMessage.error((e as Error).message || '加载命令记录失败')
  } finally {
    opItemLoading.value = false
  }
}

// ============ 改密类子项详情 (复用 ItemDetailDrawer 的 isChangePasswordOp 分支) ============
//
// 组织方式与账号/主机类 op 的抽屉完全一致: 通用执行信息 + 账号信息 + 改密信息 + 命令日志,
// 不再自拼弹窗 —— 2026-09-17 用户反馈要对齐密码延期 op 的展示形态.
const cpItemDialogVisible = ref(false)
const cpItemId = ref<string | null>(null)

/** 打开改密子项详情抽屉 (数据由 ItemDetailDrawer 内部拉取) */
function openChangePasswordItem(itemId: string) {
  cpItemId.value = itemId
  cpItemDialogVisible.value = true
}

/**
 * 结果展示 (后端判定见 SPEC §1.2):
 * <ul>
 *   <li>SUCCESS + verified → 已改密（指纹确认）: shadow 指纹真的变了, 强证据</li>
 *   <li>SUCCESS + !verified → 已改密（指纹不可得）: 只有 exit 0, 值得人工再核一遍</li>
 *   <li>FAILED + STATE_UNKNOWN → 矛盾态: 命令说成功但指纹没变 —— 用户要做的是"人工核实",
 *       所以文案不能写成普通失败 (写成失败用户会直接重试, 而现状可能已经改了)</li>
 *   <li>FAILED + 其他 → <b>失败分类</b> 而非裸"失败": 分类才带行动信息
 *       (密码错误 → 查执行账号 sudo 密码 / 无特权账号 → 先补账号 / 连接超时 → 查网络),
 *       且与全站"失败分类走 FAILURE_CATEGORY_META 中文映射"口径一致</li>
 * </ul>
 */
function cpResultLabel(row: ChangePasswordLogVO): string {
  if (row.result === 'SUCCESS') {
    return row.verified ? '已改密（指纹确认）' : '已改密（指纹不可得）'
  }
  if (row.category === 'STATE_UNKNOWN') return '矛盾态，请人工核实'
  return FAILURE_CATEGORY_META[row.category as FailureCategory]?.label ?? '失败'
}

function cpResultTagType(row: ChangePasswordLogVO): 'success' | 'info' | 'warning' | 'danger' {
  if (row.result === 'SUCCESS') return row.verified ? 'success' : 'info'
  if (row.category === 'STATE_UNKNOWN') return 'warning'
  return (FAILURE_CATEGORY_META[row.category as FailureCategory]?.tagType ?? 'danger') as 'success' | 'info' | 'warning' | 'danger'
}

/** commandLog JSON 数组 → 展示行 (序号 / 命令 / exit / 耗时).
 * 后端 CommandRecord 字段: seq, cmd, exit, stdout, stderr, ms, path */
function commandLines(raw: string | null | undefined): { seq: number; command: string; exit: number | null; elapsedMs: number | null; stdout: string; stderr: string }[] {
  if (!raw) return []
  try {
    const arr = JSON.parse(raw) as { seq?: number; cmd?: string; exit?: number; ms?: number; stdout?: string; stderr?: string }[]
    if (!Array.isArray(arr)) return []
    return arr.map((c, i) => ({
      seq: c.seq ?? i + 1,
      command: c.cmd ?? '',
      exit: c.exit ?? null,
      elapsedMs: c.ms ?? null,
      stdout: c.stdout ?? '',
      stderr: c.stderr ?? ''
    }))
  } catch {
    return []
  }
}

/** resultData 摘要：尝试提取关键信息，过长截断 */
function summarizeResult(raw: string | null): string {
  if (!raw) return '-'
  try {
    const obj = JSON.parse(raw)
    if (typeof obj === 'object' && obj !== null && !Array.isArray(obj)) {
      const entries = Object.entries(obj).slice(0, 2)
      const summary = entries.map(([k, v]) => `${k}: ${v}`).join(', ')
      return Object.keys(obj).length > 2 ? `${summary} …` : summary
    }
    return String(obj).slice(0, 60)
  } catch {
    return raw.slice(0, 60)
  }
}

/** 批量绑定三分结果 → 中文 (processBindBatch result_data.status, 2026-10-27) */
const BATCH_BIND_STATUS_LABEL: Record<string, string> = {
  BIND_OK: '绑定成功',
  BIND_AMBIGUOUS: '绑定歧义',
  BIND_NO_MATCH: '未命中',
  SKIPPED: '已跳过（状态不支持）'
}

/**
 * process 类子项状态列 — success 位是"SSH 执行是否成功",
 * 业务结论从 resultData (code/status) 派生:
 * <ul>
 *   <li>终局失败 code (启动未发现进程 / 停止超时等) → 失败</li>
 *   <li>待确认结局 (多候选 / 预匹配已运行 / 停止后仍存活 / 追踪丢失) → 待确认</li>
 *   <li>探活结论 (ALIVE/REBIND/FAILED/DRIFT_MULTI) 与批量绑定三分 → 对应展示</li>
 *   <li>识别不了 (异常形态) → 回退 success 位</li>
 * </ul>
 * 单条 op 的 item (START_NO_MATCH_TIMEOUT 也是 success=true) 同样由此纠正展示.
 */
const PROCESS_OUTCOME_FAIL_CODES = new Set([
  'START_NO_MATCH_TIMEOUT', 'START_EXEC_FAILED',
  'STOP_TIMEOUT', 'STOP_EXEC_FAILED', 'PROCESS_DIED'
])
const PROCESS_OUTCOME_PENDING_CODES = new Set([
  'START_MATCH_MULTI', 'START_PRE_MATCH_READY',
  'STOP_VERIFY_FAILED', 'PROCESS_DRIFT_MULTI'
])

function processItemStatus(row: { success?: boolean | null; resultData?: string | null }):
{ label: string; type: 'success' | 'danger' | 'warning' | 'info' } {
  let status = ''
  let code = ''
  try {
    const obj = row.resultData ? JSON.parse(row.resultData) : null
    if (obj && typeof obj === 'object' && !Array.isArray(obj)) {
      if (typeof obj.status === 'string') status = obj.status
      if (typeof obj.code === 'string') code = obj.code
    }
  } catch {
    /* resultData 非 JSON → 回退 success 位 */
  }
  if (status === 'SKIPPED') return { label: '跳过', type: 'info' }
  if (status === 'ALIVE') return { label: '成功', type: 'success' }
  if (status === 'REBIND') return { label: '已自动重绑', type: 'success' }
  if (status === 'FAILED') return { label: '失败', type: 'danger' }
  if (status === 'DRIFT_MULTI') return { label: '追踪丢失', type: 'warning' }
  if (status === 'BIND_OK') return { label: '绑定成功', type: 'success' }
  if (status === 'BIND_AMBIGUOUS') return { label: '绑定歧义', type: 'warning' }
  if (status === 'BIND_NO_MATCH') return { label: '未命中', type: 'info' }
  if (PROCESS_OUTCOME_FAIL_CODES.has(code)) return { label: '失败', type: 'danger' }
  if (PROCESS_OUTCOME_PENDING_CODES.has(code)) return { label: '待确认', type: 'warning' }
  return { label: row.success ? '成功' : '失败', type: row.success ? 'success' : 'danger' }
}

/**
 * process 类子项结果摘要 — 识别 code (LAST_CHANGE_CODE_META 中文标签) 与
 * 批量绑定三分 status 后展示人话; 识别不了 (探活/异常形态) 回退 summarizeResult.
 * 歧义/未命中的行, 其「纳管 ID」列链接即详情页入口 (特征向导在详情页).
 */
function processResultText(raw: string | null): string {
  if (!raw) return '-'
  try {
    const obj = JSON.parse(raw)
    if (typeof obj !== 'object' || obj === null || Array.isArray(obj)) {
      return summarizeResult(raw)
    }
    const parts: string[] = []
    if (typeof obj.status === 'string' && BATCH_BIND_STATUS_LABEL[obj.status]) {
      parts.push(BATCH_BIND_STATUS_LABEL[obj.status])
      if (typeof obj.matchCount === 'number' && obj.status !== 'SKIPPED') {
        parts.push(`候选 ${obj.matchCount}`)
      }
    } else if (typeof obj.status === 'string' && obj.status in PROCESS_RESULT_STATUS_LABEL) {
      // 探活结论 (ALIVE/REBIND/FAILED/DRIFT_MULTI) — 复用弹窗字段值文案, 不再回退原始 KV 摘要
      parts.push(PROCESS_RESULT_STATUS_LABEL[obj.status])
      if (typeof obj.matchCount === 'number' && obj.status !== 'SKIPPED') {
        parts.push(`候选 ${obj.matchCount}`)
      }
    } else if (typeof obj.code === 'string'
      && (obj.code as string) in LAST_CHANGE_CODE_META) {
      parts.push(LAST_CHANGE_CODE_META[obj.code as LastChangeCode].label)
    }
    if (parts.length === 0) return summarizeResult(raw)
    if (typeof obj.message === 'string' && obj.message && !parts.includes(obj.message)) {
      parts.push(obj.message)
    }
    return parts.join(' — ')
  } catch {
    return summarizeResult(raw)
  }
}

/**
 * 探活 / 批量绑定 result_data.status → 详情弹窗字段值文案.
 * 与 processItemStatus 的 tag 结论是两个视角: 前者答"这个字段值是什么",
 * 后者答"这一行算成功吗" — 刻意不共用映射 (ALIVE 在 tag 里是"成功", 在详情里是"存活").
 */
const PROCESS_RESULT_STATUS_LABEL: Record<string, string> = {
  ALIVE: '存活',
  REBIND: '已自动重绑',
  FAILED: '进程死亡',
  DRIFT_MULTI: '追踪丢失',
  BIND_OK: '绑定成功',
  BIND_AMBIGUOUS: '绑定歧义',
  BIND_NO_MATCH: '未命中',
  SKIPPED: '已跳过（状态不支持）'
}

/** resultData 键 → 中文 (未收录键原样展示) */
const RESULT_KEY_LABELS: Record<string, string> = {
  status: '状态',
  code: '结果码',
  message: '说明',
  matchCount: '匹配候选数',
  compact: '压缩写入',
  winner: '重绑进程',
  meta: '身份快照',
  pid: 'PID',
  newPid: '换绑新 PID',
  preMatch: '预匹配发现'
}

/**
 * winner (ProcessCandidate) / meta (ProcessCandidate.Meta) 子键 → 中文 —
 * 后端探活快照标准结构. 压缩改造前的存量行 result_data 内嵌完整 winner/meta JSON,
 * 结构化展平保证老数据回放同样可读 (2026-11-10)
 */
const RESULT_NESTED_KEY_LABELS: Record<string, string> = {
  pid: 'PID',
  ppid: '父 PID',
  user: '属主',
  cwd: '工作目录 (ps)',
  realCwd: '工作目录 (/proc)',
  startTime: '启动时刻',
  etime: '已运行时长',
  cmdline: '命令行',
  pinnedCmdline: '命令行 (/proc)',
  listeningPorts: '监听端口'
}

interface ResultEntry {
  key: string
  value: string
}

/** resultData JSON → KV 行 (命令记录弹窗"结果数据"区块):
 * 标量直出/翻译; winner/meta 按标准结构展平; 其余未知嵌套 stringify 兜底 */
function processResultEntries(raw: string | null | undefined): ResultEntry[] {
  if (!raw) return []
  let obj: unknown
  try {
    obj = JSON.parse(raw)
  } catch {
    return [{ key: '原始值', value: String(raw) }]
  }
  if (obj === null || typeof obj !== 'object' || Array.isArray(obj)) {
    return [{ key: '原始值', value: String(obj) }]
  }
  const out: ResultEntry[] = []
  for (const [k, v] of Object.entries(obj as Record<string, unknown>)) {
    if ((k === 'winner' || k === 'meta')
      && v !== null && typeof v === 'object' && !Array.isArray(v)) {
      out.push(...expandSnapshot(k, v as Record<string, unknown>))
    } else {
      out.push({ key: RESULT_KEY_LABELS[k] ?? k, value: formatResultValue(k, v) })
    }
  }
  return out
}

/** winner/meta 结构化展平: 子键中文 + 端口/时刻格式化 (标签形如「身份快照 · 属主」) */
function expandSnapshot(parent: string, obj: Record<string, unknown>): ResultEntry[] {
  const prefix = RESULT_KEY_LABELS[parent] ?? parent
  const out: ResultEntry[] = []
  for (const [k, v] of Object.entries(obj)) {
    const key = `${prefix} · ${RESULT_NESTED_KEY_LABELS[k] ?? k}`
    if (k === 'listeningPorts') {
      out.push({ key, value: formatPortBindings(v) })
    } else if (k === 'startTime' && typeof v === 'string' && /^\d{4}-\d{2}-\d{2}T/.test(v)) {
      out.push({ key, value: formatUtc(v, settings.timezone) })
    } else {
      out.push({ key, value: formatScalar(v) })
    }
  }
  return out
}

/**
 * PortBinding 数组 → "ip:port" 顿号列表. 后端 IPv6 已去方括号, 展示按需加回 ([::]:8080);
 * 三态语义: null=未采集 (ss 缺失/命令异常) / 空=无监听 / 非空=绑定列表
 */
function formatPortBindings(v: unknown): string {
  if (v === null || v === undefined) return '未采集'
  if (Array.isArray(v) && v.length === 0) return '无监听'
  if (!Array.isArray(v)) return JSON.stringify(v)
  return v.map(p => {
    if (p && typeof p === 'object' && 'ip' in p && 'port' in p) {
      const ip = String((p as { ip: unknown }).ip)
      const port = String((p as { port: unknown }).port)
      return ip.includes(':') ? `[${ip}]:${port}` : `${ip}:${port}`
    }
    return JSON.stringify(p)
  }).join('、')
}

function formatScalar(v: unknown): string {
  if (v === null || v === undefined) return '-'
  if (typeof v === 'boolean') return v ? '是' : '否'
  if (typeof v === 'number') return String(v)
  if (typeof v === 'string') return v
  return JSON.stringify(v)
}

function formatResultValue(key: string, v: unknown): string {
  if (v === null || v === undefined) return '-'
  if (typeof v === 'boolean') return v ? '是' : '否'
  if (typeof v === 'string') {
    if (key === 'status') return PROCESS_RESULT_STATUS_LABEL[v] ?? v
    if (key === 'code' && v in LAST_CHANGE_CODE_META) {
      return LAST_CHANGE_CODE_META[v as LastChangeCode].label
    }
    return v
  }
  if (typeof v === 'number') return String(v)
  return JSON.stringify(v)
}

/** item.category (FailureCategory, 仅失败行落值) → 中文; 无映射回退原值 */
function categoryLabel(item: ProcessOpItem | SystemdOpItem | null): string | null {
  const cat = item?.category
  if (!cat) return null
  return FAILURE_CATEGORY_META[cat as FailureCategory]?.label ?? cat
}

/**
 * 批量任务结果分布 (2026-10-27) — item 按 processItemStatus 的业务结论
 * (失败/待确认/跳过/绑定成功/绑定歧义/未命中…) 聚合, 仅 4 个批量 op 显示;
 * 批量 ≤100 条一次拉全 (单批上限保证). 拉不到不影响主流程.
 */
const isBatchOp = computed(() => {
  const op = detail.value?.task?.opName
  return op === 'processStartBatch' || op === 'processStopBatch'
    || op === 'processRestartBatch' || op === 'processBindBatch'
})

type OutcomeTagType = 'success' | 'danger' | 'warning' | 'info'

const outcomeDistribution = ref<{ label: string; type: OutcomeTagType; count: number }[]>([])

async function loadOutcomeDistribution() {
  outcomeDistribution.value = []
  if (!isBatchOp.value) return
  try {
    const r = await listProcessOpItemsByTask(props.id, { current: 1, size: 100 })
    const counts = new Map<string, { type: OutcomeTagType; count: number }>()
    for (const item of r.records as ProcessOpItem[]) {
      const s = processItemStatus(item)
      const cur = counts.get(s.label)
      if (cur) cur.count++
      else counts.set(s.label, { type: s.type, count: 1 })
    }
    outcomeDistribution.value = [...counts.entries()]
      .map(([label, v]) => ({ label, type: v.type, count: v.count }))
  } catch {
    /* 分布是辅助信息, 拉不到不打扰主流程 */
  }
}

// 任务运行中自动轮询
let pollTimer: ReturnType<typeof setInterval> | null = null

watch(detail, (d) => {
  if (pollTimer) {
    clearInterval(pollTimer)
    pollTimer = null
  }
  if (!d?.task) return
  const status = d.task.status
  if (status === 'PENDING' || status === 'RUNNING') {
    pollTimer = setInterval(load, 2000)
  }
})

onMounted(load)
onUnmounted(() => {
  if (pollTimer) clearInterval(pollTimer)
  if (observeTimer) clearInterval(observeTimer)
})
</script>

<style scoped>
/* 运行中: 子项卡内容模糊化 */
.items-card {
  position: relative;
}

.items-card--observing .el-card__body {
  filter: blur(3px);
  opacity: 0.55;
  pointer-events: none;
  user-select: none;
}

/* 运行中: 中间大转圈 + 说明遮罩 */
.running-overlay {
  position: absolute;
  inset: 0;
  z-index: 10;
  display: flex;
  flex-direction: column;
  align-items: center;
  justify-content: center;
  gap: 10px;
  padding: 24px;
  text-align: center;
  background: rgba(255, 255, 255, 0.55);
}

.running-overlay__spinner {
  color: var(--el-color-primary);
}

.running-overlay__title {
  margin: 0;
  font-size: 14px;
  font-weight: 500;
  color: var(--sp-text-primary, #303133);
}

.running-overlay__hint {
  margin: 0;
  max-width: 440px;
  font-size: 12px;
  line-height: 1.7;
  color: var(--sp-text-secondary, #909399);
}

.process-cmd-dialog {
  max-height: 60vh;
  overflow-y: auto;
}

.result-entry-value {
  word-break: break-all;
  white-space: pre-wrap;
}

.cmd-block {
  margin-bottom: var(--sp-space-3);
  border: 1px solid var(--el-border-color-lighter);
  border-radius: 6px;
  padding: var(--sp-space-2) var(--sp-space-3);
}

.cmd-block__head {
  display: flex;
  align-items: center;
  gap: var(--sp-space-2);
  margin-bottom: 6px;
  font-size: 12px;
  color: var(--sp-text-secondary);
}

.cmd-block__command {
  margin: 0;
  padding: 8px;
  background: var(--sp-bg-code, #f6f7f9);
  border-radius: 4px;
  font-family: var(--sp-font-mono, ui-monospace, SFMono-Regular, Menlo, monospace);
  font-size: 12px;
  white-space: pre-wrap;
  word-break: break-all;
}

.cmd-block__output {
  margin: 6px 0 0;
  padding: 8px;
  background: var(--sp-bg-code, #f6f7f9);
  border-radius: 4px;
  font-family: var(--sp-font-mono, ui-monospace, SFMono-Regular, Menlo, monospace);
  font-size: 12px;
  white-space: pre-wrap;
  word-break: break-all;
  max-height: 160px;
  overflow-y: auto;
}

.cmd-block__output--err {
  color: var(--el-color-danger);
}

.muted {
  color: var(--sp-text-muted);
}

.info-card {
  margin-bottom: var(--sp-space-4);
}

.info-row {
  display: flex;
  flex-wrap: wrap;
  gap: var(--sp-space-8);
}

.info-item {
  display: flex;
  align-items: center;
  gap: var(--sp-space-2);
}

.info-label {
  color: var(--sp-text-muted);
  font-size: var(--sp-font-size-xs);
}

.stats {
  display: flex;
  align-items: center;
  gap: var(--sp-space-3);
  margin-top: var(--sp-space-3);
}

/* 批量任务结果分布行 */
.outcome-dist {
  display: flex;
  flex-wrap: wrap;
  align-items: center;
  gap: var(--sp-space-2);
  margin-top: var(--sp-space-2);
  font-size: var(--sp-font-size-xs);
}
</style>
