<template>
  <PageHeader
    :title="task?.name || '发布单详情'"
    :subtitle="headerSubtitle"
  >
    <template #actions>
      <!-- ============ 操作条 (按状态机精确切换, 全部写操作 release:operate) ============ -->
      <template v-if="task && task.status === 'DRAFT'">
        <el-tooltip
          :disabled="!isDraftStale"
          content="远端实况已变化 (探测结论过期), 分发会被平台拒绝; 请删除本草稿后重新走发布向导探测并生成新发布单"
          placement="bottom"
        >
          <span class="tooltip-span">
            <el-button
              v-permission="'release:operate'"
              type="primary"
              :disabled="isDraftStale"
              @click="onDistribute"
            >
              分发文件
            </el-button>
          </span>
        </el-tooltip>
        <el-button
          v-permission="'release:operate'"
          type="danger"
          plain
          @click="onDelete"
        >
          删除
        </el-button>
      </template>
      <el-button
        v-if="task && task.status === 'DISTRIBUTING'"
        v-permission="'release:operate'"
        type="danger"
        plain
        @click="onCancel"
      >
        终止
      </el-button>
      <template v-if="task && task.status === 'DISTRIBUTED'">
        <el-button
          v-permission="'release:operate'"
          type="primary"
          @click="onRestart"
        >
          开始重启
        </el-button>
        <el-button
          v-permission="'release:operate'"
          type="danger"
          plain
          @click="onCancel"
        >
          终止
        </el-button>
      </template>
      <el-button
        v-if="task && task.status === 'RESTARTING'"
        v-permission="'release:operate'"
        type="danger"
        plain
        @click="onCancel"
      >
        终止
      </el-button>
      <el-tooltip
        v-if="showRollbackButton"
        :disabled="rollbackAllowed"
        :content="rollbackBlockedReason"
        placement="bottom"
      >
        <span class="tooltip-span">
          <el-button
            v-permission="'release:operate'"
            type="primary"
            :disabled="!rollbackAllowed"
            @click="rollbackVisible = true"
          >
            回滚本次发版
          </el-button>
        </span>
      </el-tooltip>
      <el-button
        v-if="showRecreateButton"
        v-permission="'release:operate'"
        type="warning"
        plain
        @click="onRecreateFailed"
      >
        按失败行重建
      </el-button>
      <el-button
        v-if="task && isTaskTerminal"
        v-permission="'release:operate'"
        type="danger"
        plain
        @click="onDelete"
      >
        删除
      </el-button>
      <el-button
        :icon="Refresh"
        @click="refresh"
      >
        刷新
      </el-button>
    </template>
  </PageHeader>

  <div class="page-body">
    <!-- ============ 摘要 ============ -->
    <el-descriptions
      v-if="task"
      :column="4"
      border
      class="task-summary"
      size="small"
    >
      <el-descriptions-item label="状态">
        <StatusTag
          :value="task.status"
          :meta-map="RELEASE_TASK_STATUS_META"
        />
        <span class="badges">
          <el-tag
            v-if="task.kind === 'ROLLBACK'"
            type="warning"
            size="small"
          >
            回滚
          </el-tag>
          <router-link
            v-if="task.rolledBackBy"
            :to="`/release/tasks/${task.rolledBackBy}`"
          >
            <el-tag
              class="badge-rolled-back"
              size="small"
            >
              已被回滚
            </el-tag>
          </router-link>
        </span>
      </el-descriptions-item>
      <el-descriptions-item
        v-if="task.kind === 'ROLLBACK' && task.sourceReleaseId"
        label="来源"
      >
        <router-link
          class="source-link"
          :to="`/release/tasks/${task.sourceReleaseId}`"
        >
          源自发布单 #{{ task.sourceReleaseId }}
        </router-link>
      </el-descriptions-item>
      <el-descriptions-item
        :label="task.kind === 'ROLLBACK' ? '回退至' : '目标版本'"
      >
        {{ task.artifactVersion || '-' }}
      </el-descriptions-item>
      <el-descriptions-item label="操作人">
        {{ task.operator || '-' }}
      </el-descriptions-item>
      <el-descriptions-item label="范围">
        {{ scopeSummary }}
      </el-descriptions-item>
      <el-descriptions-item label="发布单元">
        {{ task.batchCount }} 个 · 验证 {{ task.verifyProbeCount }} 次
      </el-descriptions-item>
      <el-descriptions-item label="进度">
        {{ phaseLabel }} · 间隔 {{ rollingIntervalLabel }}
      </el-descriptions-item>
      <el-descriptions-item label="起止">
        {{ startFinishText }}
      </el-descriptions-item>
      <el-descriptions-item label="耗时">
        <span
          v-if="runningElapsedMs != null"
          class="running-elapsed"
        >{{ formatDuration(runningElapsedMs) }}</span>
        <span v-else-if="isTaskTerminal && task.durationMs">{{ formatDuration(task.durationMs) }}</span>
        <span
          v-else
          class="muted"
        >-</span>
      </el-descriptions-item>
      <el-descriptions-item
        v-if="isTaskTerminal"
        label="结果"
        :span="2"
      >
        <span class="result-success">成功 {{ task.successCount }}</span>
        <span
          v-if="task.failedCount > 0"
          class="result-failed"
        > · 失败 {{ task.failedCount }}</span>
        <span
          v-if="task.skippedCount > 0"
          class="muted"
        > · 跳过 {{ task.skippedCount }}</span>
        <span
          v-if="task.cancelledCount > 0"
          class="muted"
        > · 取消 {{ task.cancelledCount }}</span>
      </el-descriptions-item>
      <el-descriptions-item
        v-if="task.errorMessage"
        label="发布信息"
        :span="3"
      >
        <span class="result-failed">{{ task.errorMessage }}</span>
      </el-descriptions-item>
    </el-descriptions>

    <!-- DRAFT + 探测结论过期: 提交会被平台拒绝, 主动告知出路 -->
    <el-alert
      v-if="isDraftStale"
      class="draft-hint"
      type="warning"
      :closable="false"
      show-icon
      title="远端实况与冻结时的探测结论已不一致, 分发会被平台拒绝; 请删除本草稿, 重新走发布向导探测并生成新发布单。"
    />

    <!-- ============ 阶段总进度带 (分发 x/y → 重启 x/y → 验证完成) ============ -->
    <div class="phase-bar">
      <div
        class="phase-seg"
        :class="{ 'is-active': task?.currentPhase === 'DISTRIBUTION' }"
      >
        <span class="phase-seg__name">分发文件</span>
        <span class="phase-seg__count">{{ phaseProgress.distribution.done }}/{{ phaseProgress.distribution.total }}</span>
        <el-progress
          :percentage="phasePercent(phaseProgress.distribution)"
          :show-text="false"
          :stroke-width="6"
        />
      </div>
      <span class="phase-arrow">→</span>
      <div
        class="phase-seg"
        :class="{ 'is-active': task?.currentPhase === 'RESTART' }"
      >
        <span class="phase-seg__name">滚动重启</span>
        <span class="phase-seg__count">{{ phaseProgress.restart.done }}/{{ phaseProgress.restart.total }}</span>
        <el-progress
          :percentage="phasePercent(phaseProgress.restart)"
          :show-text="false"
          :stroke-width="6"
        />
      </div>
      <span class="phase-arrow">→</span>
      <div class="phase-seg phase-seg--final">
        <span class="phase-seg__name">验证完成</span>
        <span class="phase-seg__count">{{ phaseProgress.restart.done }}/{{ phaseProgress.restart.total }}</span>
      </div>
    </div>

    <!-- ============ 批次进度条 (发布单元 chip + 当前行级进度) ============ -->
    <div
      v-if="batches.length"
      class="batch-bar"
    >
      <div
        v-for="b in batches"
        :key="b.id"
        class="batch-chip"
        :class="`is-${b.status.toLowerCase()}`"
      >
        <span
          class="batch-chip__dot"
          aria-hidden="true"
        />
        <span class="batch-chip__title">
          批次 {{ b.seq }}<template v-if="b.name"> · {{ b.name }}</template>
        </span>
        <span class="batch-chip__meta">
          {{ b.itemCount }} 台
        </span>
        <span
          v-if="progressText(b)"
          class="batch-chip__progress"
        >{{ progressText(b) }}</span>
        <el-tag
          size="small"
          effect="light"
          :type="batchTagType(b.status)"
        >
          {{ batchStatusLabel(b.status) }}
        </el-tag>
      </div>
    </div>

    <!-- ============ 行筛选: 状态 chip 条 (关注优先序) + 批次下拉 ============ -->
    <StatusChipBar
      v-if="items.length > 0"
      :model-value="chipStatus"
      :meta="ROW_CHIP_META"
      :counts="rowCounts"
      @update:model-value="onChipStatus"
    />
    <div
      v-if="items.length > 0"
      class="filter-row"
    >
      <el-select
        v-model="batchFilter"
        clearable
        size="small"
        placeholder="全部批次"
        class="filter-select"
      >
        <el-option
          v-for="b in batches"
          :key="b.id"
          :label="batchOptionLabel(b)"
          :value="b.id"
        />
      </el-select>
    </div>

    <!-- ============ 实例行状态表 (客户端分页护栏: 一次拉全 ≤200 行) ============ -->
    <el-table
      v-loading="loading && items.length === 0"
      :data="pagedItems"
      row-key="id"
    >
      <el-table-column
        label="操作"
        width="110"
        fixed="right"
      >
        <template #default="{ row }">
          <el-button
            link
            type="primary"
            size="small"
            @click="openRowDrawer(row as ReleaseItemVO)"
          >
            详情
          </el-button>
          <el-button
            link
            type="primary"
            size="small"
            @click="openProcessDrawer(row as ReleaseItemVO)"
          >
            进程
          </el-button>
        </template>
      </el-table-column>
      <el-table-column
        label="实例"
        min-width="160"
      >
        <template #default="{ row }">
          <div class="cell-main">
            {{ row.processName || row.processId || '-' }}
          </div>
          <div class="cell-sub">
            {{ row.ip || '-' }}
          </div>
        </template>
      </el-table-column>
      <el-table-column
        label="所在集群"
        min-width="120"
        show-overflow-tooltip
      >
        <template #default="{ row }">
          {{ (row.clusterNames ?? []).join('、') || '未分组' }}
        </template>
      </el-table-column>
      <el-table-column
        label="批次"
        width="70"
      >
        <template #default="{ row }">
          <span :title="batchTitle(row.batchId)">{{ batchSeq(row.batchId) ?? '-' }}</span>
        </template>
      </el-table-column>
      <el-table-column
        label="状态 · 阶段全景"
        width="230"
      >
        <template #default="{ row }">
          <StatusTag
            :value="row.status"
            :meta-map="RELEASE_ITEM_STATUS_META"
          />
          <div class="stage-chain">
            <el-tooltip
              v-for="node in stageChain(row as ReleaseItemVO)"
              :key="node.stage"
              :content="stageTooltip(row as ReleaseItemVO, node)"
              placement="top"
              effect="dark"
            >
              <span
                class="stage-pill"
                :class="`is-${node.status}`"
              >{{ stageShort(node.stage) }}<b>{{ stageMark(node.status) }}</b></span>
            </el-tooltip>
          </div>
        </template>
      </el-table-column>
      <el-table-column
        label="版本"
        min-width="180"
        show-overflow-tooltip
      >
        <template #default="{ row }">
          <template v-if="row.fromVersion || row.toVersion">
            <span
              v-if="row.fromVersion"
              class="mono"
            >{{ row.fromVersion }}</span>
            <span
              v-else
              class="muted"
            >未登记</span>
            <span class="version-arrow"> → </span>
            <span
              v-if="row.toVersion"
              class="mono"
              :class="{ 'version-to': row.status === 'SUCCESS' }"
            >{{ row.toVersion }}</span>
            <span
              v-else
              class="muted"
            >未登记</span>
          </template>
          <span
            v-else
            class="muted"
          >未登记</span>
        </template>
      </el-table-column>
      <el-table-column
        label="失败原因"
        min-width="170"
      >
        <template #default="{ row }">
          <el-tooltip
            v-if="row.status === 'FAILED' && row.errorCategory"
            :content="failureTooltip(row as ReleaseItemVO)"
            placement="top"
            effect="dark"
          >
            <el-tag
              type="danger"
              size="small"
            >
              {{ errorCategoryLabel(row.errorCategory) }}
            </el-tag>
          </el-tooltip>
          <span
            v-else
            class="muted"
          >-</span>
        </template>
      </el-table-column>
      <el-table-column
        label="耗时"
        width="100"
      >
        <template #default="{ row }">
          <span v-if="row.durationMs">{{ formatDuration(row.durationMs) }}</span>
          <span
            v-else
            class="muted"
          >-</span>
        </template>
      </el-table-column>
    </el-table>

    <el-empty
      v-if="!loading && items.length === 0"
      description="暂无实例行"
    />

    <!-- 客户端分页 (筛选后的行集切片; 行数护栏 200 = 单张发布单上限, 不需要后端分页) -->
    <el-pagination
      v-model:current-page="rowPage.current"
      v-model:page-size="rowPage.size"
      class="row-pagination"
      layout="total, sizes, prev, pager, next"
      :total="filteredItems.length"
      :page-sizes="[10, 20, 50, 100]"
    />
  </div>

  <!-- ============ 单台执行详情抽屉 (阶段时间线 + 解析/备份/命令日志证据) ============ -->
  <el-drawer
    v-model="rowDrawerVisible"
    size="720px"
    :title="rowDrawerTitle"
    :close-on-click-modal="false"
  >
    <div
      v-loading="rowDrawerLoading"
      class="row-drawer"
    >
      <template v-if="drawerRow">
        <!-- 实例身份头 -->
        <el-descriptions
          :column="2"
          size="small"
          border
          class="drawer-head"
        >
          <el-descriptions-item label="状态">
            <StatusTag
              :value="drawerRow.status"
              :meta-map="RELEASE_ITEM_STATUS_META"
            />
            <span
              v-if="drawerRow.failStage"
              class="muted"
            >失败于「{{ stageLabel(drawerRow.failStage) }}」</span>
          </el-descriptions-item>
          <el-descriptions-item label="批次">
            {{ batchTitle(drawerRow.batchId) || '-' }}
          </el-descriptions-item>
          <el-descriptions-item label="版本">
            <span
              v-if="drawerRow.fromVersion"
              class="mono"
            >{{ drawerRow.fromVersion }}</span>
            <span
              v-else
              class="muted"
            >未登记</span>
            <span class="version-arrow"> → </span>
            <span
              v-if="drawerRow.toVersion"
              class="mono"
            >{{ drawerRow.toVersion }}</span>
            <span
              v-else
              class="muted"
            >未登记</span>
          </el-descriptions-item>
          <el-descriptions-item label="耗时">
            {{ drawerRow.durationMs ? formatDuration(drawerRow.durationMs) : '-' }}
          </el-descriptions-item>
        </el-descriptions>

        <!-- 阶段时间线 (stage_states_json: 七阶段 status/起止) -->
        <div class="drawer-section-title">
          阶段时间线
        </div>
        <el-timeline
          v-if="drawerStageNodes.length"
          class="stage-timeline"
        >
          <el-timeline-item
            v-for="node in drawerStageNodes"
            :key="node.stage"
            :type="timelineItemType(node.status)"
            :hollow="node.status === 'PENDING' || node.status === 'RUNNING'"
            :timestamp="node.timeText"
          >
            <span class="stage-node-name">{{ stageLabel(node.stage) }}</span>
            <el-tag
              size="small"
              :type="stageTagType(node.status)"
            >
              {{ STAGE_STATUS_LABEL[node.status] }}
            </el-tag>
            <span
              v-if="node.error"
              class="row-error"
            >{{ node.error }}</span>
          </el-timeline-item>
        </el-timeline>
        <span
          v-else
          class="muted"
        >尚未开始执行</span>

        <!-- 解析结论 (V2: resolvedJson = 执行账本 ResolvedPlan, 逐文件一行;
             注意不是 preview 的 ResolvedFiles 展示形状 — hitFiles 字段在账本里不存在) -->
        <div class="drawer-section-title">
          解析结论 · 逐文件
        </div>
        <el-table
          v-if="resolvedFiles(drawerRow.id)?.files?.length"
          :data="resolvedFiles(drawerRow.id)!.files"
          size="small"
          class="backup-table"
        >
          <el-table-column
            label="包内文件"
            prop="artifactFile"
            min-width="150"
            show-overflow-tooltip
          />
          <el-table-column
            label="解析目录"
            min-width="170"
            show-overflow-tooltip
          >
            <template #default="{ row: f }">
              <code>{{ f.targetDir || '-' }}</code>
            </template>
          </el-table-column>
          <el-table-column
            label="将备份的旧文件"
            min-width="150"
            show-overflow-tooltip
          >
            <template #default="{ row: f }">
              {{ backupNamesOf(f as FileResolved) }}
            </template>
          </el-table-column>
          <el-table-column
            label="结论"
            min-width="110"
          >
            <template #default="{ row: f }">
              <span v-if="(f as FileResolved).isNewFile">新增落位</span>
              <span v-else>备份后替换</span>
            </template>
          </el-table-column>
        </el-table>
        <span
          v-if="!resolvedFiles(drawerRow.id)?.files?.length"
          class="muted"
        >未执行到解析阶段</span>

        <!-- 备份清单 (原名记账, 回滚恢复依据) -->
        <div class="drawer-section-title">
          备份清单
        </div>
        <el-table
          v-if="backupRows(drawerRow.id).length"
          :data="backupRows(drawerRow.id)"
          size="small"
          class="backup-table"
        >
          <el-table-column
            label="原文件"
            prop="path"
            min-width="180"
            show-overflow-tooltip
          />
          <el-table-column
            label="备份位置"
            min-width="200"
            show-overflow-tooltip
          >
            <template #default="{ row: bak }">
              {{ bak.bakPath || '-' }}
            </template>
          </el-table-column>
          <el-table-column
            label="大小"
            width="90"
          >
            <template #default="{ row: bak }">
              {{ formatBytes(bak.size) }}
            </template>
          </el-table-column>
          <el-table-column
            label="sha256"
            width="100"
          >
            <template #default="{ row: bak }">
              <span
                v-if="bak.sha256"
                class="mono"
              >{{ String(bak.sha256).slice(0, 8) }}</span>
              <span
                v-else
                class="muted"
              >-</span>
            </template>
          </el-table-column>
        </el-table>
        <span
          v-else
          class="muted"
        >无备份记录 (未执行到备份阶段, 或本次动作无需备份)</span>

        <!-- 命令日志 (只读; USER 命令已脱敏; stdout/stderr 分区同显) -->
        <div class="drawer-section-title">
          命令日志
          <span class="muted">USER 命令已脱敏 (密码等敏感值抹除)</span>
        </div>
        <template v-if="logEntries(drawerRow.id).length">
          <div
            v-for="(entry, index) in logEntries(drawerRow.id)"
            :key="index"
            class="log-entry"
          >
            <div class="log-head">
              <el-tag
                size="small"
                :type="entry.source === 'USER' ? 'warning' : 'info'"
              >
                {{ entry.source === 'USER' ? '用户命令' : '平台命令' }}
              </el-tag>
              <span class="log-stage">{{ stageLabel(entry.stage) }}</span>
              <span :class="entry.exitCode === 0 ? 'log-ok' : 'log-fail'">
                exit {{ entry.exitCode ?? '-' }}
              </span>
              <span class="muted">{{ formatDuration(entry.durationMs) }}</span>
            </div>
            <pre class="log-command">{{ entry.command }}</pre>
            <pre
              v-if="entry.stdoutTail"
              class="log-output"
            >{{ entry.stdoutTail }}</pre>
            <pre
              v-if="entry.stderrTail"
              class="log-output log-output--err"
            >{{ entry.stderrTail }}</pre>
          </div>
        </template>
        <span
          v-else
          class="muted"
        >该行没有命令记录</span>
      </template>
    </div>
  </el-drawer>

  <!-- ============ 进程现状抽屉 (实时, 与进程纳管清单同口径 — 非发布单冻结快照) ============ -->
  <el-drawer
    v-model="processDrawerVisible"
    size="520px"
    :title="processDrawerTitle"
    :close-on-click-modal="false"
  >
    <div
      v-loading="processLoading"
      class="row-drawer"
    >
      <template v-if="processInfo">
        <el-descriptions
          :column="2"
          size="small"
          border
        >
          <el-descriptions-item label="状态">
            <StatusTag
              :value="processInfo.businessState"
              :meta-map="PROCESS_BUSINESS_STATE_META"
            />
            <el-tag
              v-if="processInfo.debugRunning === true"
              size="small"
              type="warning"
              effect="dark"
              class="debug-tag"
            >
              DEBUG
            </el-tag>
          </el-descriptions-item>
          <el-descriptions-item label="服务名">
            {{ processInfo.name }}
          </el-descriptions-item>
          <el-descriptions-item label="部署主机">
            {{ processInfo.hostIp || '未知主机' }}
          </el-descriptions-item>
          <el-descriptions-item label="启动账号">
            {{ processInfo.username ?? '-' }}
          </el-descriptions-item>
          <el-descriptions-item
            label="部署路径"
            :span="2"
          >
            <span class="mono">{{ processInfo.deployPath || '-' }}</span>
          </el-descriptions-item>
          <el-descriptions-item label="监听端口">
            <ListeningPortChips
              :state="processInfo.businessState"
              :ports="processInfo.listeningPorts"
            />
          </el-descriptions-item>
          <el-descriptions-item label="最近探活">
            <TimeDisplay
              v-if="processInfo.lastHealthCheckAt"
              :iso="processInfo.lastHealthCheckAt"
            />
            <span
              v-else
              class="muted"
            >从未探活</span>
          </el-descriptions-item>
          <el-descriptions-item label="已运行">
            <el-tooltip
              v-if="processInfo.processStartTime"
              :content="`启动于 ${formatUtc(processInfo.processStartTime, settings.timezone)}`"
              placement="top"
            >
              <span>{{ formatUptime(processInfo.processStartTime) }}</span>
            </el-tooltip>
            <span
              v-else
              class="muted"
            >-</span>
          </el-descriptions-item>
          <el-descriptions-item label="主进程 PID">
            <span
              v-if="processInfo.mainPid"
              class="mono"
            >{{ processInfo.mainPid }}</span>
            <span
              v-else
              class="muted"
            >-</span>
          </el-descriptions-item>
        </el-descriptions>
        <p class="muted process-note">
          实时数据, 随探活/启停变化; 发版或回滚重启后此处反映最新实况。
        </p>
      </template>
      <span
        v-else-if="processMissing"
        class="muted"
      >纳管记录已不存在 (该实例可能已从进程纳管删除)</span>
      <span
        v-else
        class="muted"
      >{{ processLoading ? '加载中…' : '加载失败, 点「刷新」重试' }}</span>
    </div>
    <template #footer>
      <el-button
        type="primary"
        plain
        :loading="processLoading"
        :disabled="!processRow"
        @click="probeAndRefresh"
      >
        探活并刷新
      </el-button>
      <el-button
        :disabled="!processInfo"
        @click="goProcessDetail"
      >
        打开进程详情页
      </el-button>
    </template>
  </el-drawer>

  <!-- ============ 回滚确认抽屉 (§10.4: 预填确认 → 调接口 → 终表 → 跳回滚单) ============ -->
  <ReleaseRollbackDrawer
    v-model="rollbackVisible"
    :source-id="taskId"
    :summary="rollbackSummary"
    @rolled-back="onRolledBack"
  />
</template>

<script setup lang="ts">
/**
 * 发布单详情页 (SPEC_RELEASE_ROLLBACK §10.3/§10.4, FE3) — 结构镜像 FileDistDetailView:
 * 摘要 descriptions + 批次进度 chip 条 + StatusChipBar 行筛选 + 客户端分页护栏
 * (一次拉全 ≤200 行) + 「详情」右侧抽屉懒加载行明细 (阶段时间线/解析/备份/命令日志) + 终态自停轮询。
 *
 * <p>操作条与后端状态机一一对应 (§6.1/§10.3): DRAFT 提交/删除 · 在途态 终止 · 终态 回滚/删除
 * (2026-11-25 简化: 无 WAIT_GATE/PAUSED 停等态, 批内失败直接落终态);
 * 回滚按钮态由详情接口的 RollbackSummary 驱动 (allowed=false 禁用 + blockedReason tooltip)。
 * 确认文案红线 (§10.6): 停止进程窗口说明、RESTORE_MANIFEST 只称「按备份尽力恢复」。
 * 回滚确认流在 {@link ReleaseRollbackDrawer}。
 */
import { computed, onMounted, onUnmounted, ref, watch } from 'vue'
import { useRouter } from 'vue-router'
import { Refresh } from '@element-plus/icons-vue'
import { ElMessage, ElMessageBox } from 'element-plus'
import PageHeader from '@/components/common/PageHeader.vue'
import StatusTag from '@/components/common/StatusTag.vue'
import StatusChipBar from '@/components/common/StatusChipBar.vue'
import ListeningPortChips from '@/components/business/ListeningPortChips.vue'
import ReleaseRollbackDrawer from '@/views/release/ReleaseRollbackDrawer.vue'
import { useReleasePolling } from '@/composables/useReleasePolling'
import { useErrorHandler } from '@/composables/useErrorHandler'
import { useOptions } from '@/composables/useOptions'
import {
  cancelReleaseTask,
  deleteReleaseTask,
  distributeReleaseTask,
  getReleaseItem,
  recreateFailedReleaseTask,
  restartReleaseTask
} from '@/api/release'
import { getProcess, healthCheckProcess, type ProcessManagedVO } from '@/api/process'
import type {
  ReleaseBatchVO,
  ReleaseItemDetailVO,
  ReleaseItemVO
} from '@/api/release'
import {
  PROCESS_BUSINESS_STATE_META,
  RELEASE_BATCH_STATUS_META,
  RELEASE_ERROR_CATEGORY_META,
  RELEASE_ITEM_STATUS_META,
  RELEASE_ITEM_IN_FLIGHT_STATUSES,
  RELEASE_PHASE_META,
  RELEASE_STAGE_META,
  RELEASE_TASK_IN_FLIGHT_STATUSES,
  RELEASE_TASK_STATUS_META,
  RELEASE_TASK_TERMINAL_STATUSES,
  ROLLING_INTERVAL_LABEL,
  type ReleaseBatchStatus,
  type ReleaseErrorCategory,
  type ReleasePhase,
  type ReleaseRollingInterval,
  type ReleaseStage
} from '@/constants/enums'
import { buildScopeSummary, shouldRefetchRowDetail } from '@/utils/releaseDetail'
import {
  buildStageChain,
  computePhaseProgress,
  describeRollingInterval,
  parseStageStates,
  type StageChainNode
} from '@/utils/releaseWizard'
import { formatUtc, formatDuration as formatUptime } from '@/utils/datetime'
import { useSettingsStore } from '@/stores/settings'

const props = defineProps<{ taskId: string }>()
const router = useRouter()
const { handle } = useErrorHandler()
const settings = useSettingsStore()

const { detail, items, loading, start, refetch } = useReleasePolling(computed(() => props.taskId))

const task = computed(() => detail.value?.task ?? null)
const batches = computed(() => detail.value?.batches ?? [])
const rollbackSummary = computed(() => detail.value?.rollback ?? null)

/** 页头副标题 = 身份一行消歧: 服务集 · 发布至/回退至 版本 (类型由操作条与状态列表达) */
const headerSubtitle = computed(() => {
  const t = task.value
  if (!t) return ''
  const svc = t.serviceName || '-'
  const ver = t.artifactVersion || '-'
  return t.kind === 'ROLLBACK' ? `${svc} · 回退至 ${ver}` : `${svc} · 发布至 ${ver}`
})

const isTaskTerminal = computed(
  () => task.value != null && RELEASE_TASK_TERMINAL_STATUSES.has(task.value.status)
)

// ============== 批次辅助 (chip 进度 / 行表批次列 / 筛选下拉) ==============

const batchById = computed(() => new Map(batches.value.map((b) => [b.id, b])))

function batchSeq(batchId: string | undefined): number | null {
  const b = batchId ? batchById.value.get(batchId) : undefined
  return b?.seq ?? null
}

function batchTitle(batchId: string | undefined): string {
  const b = batchId ? batchById.value.get(batchId) : undefined
  if (!b) return ''
  return `批次 ${b.seq}${b.name ? ` · ${b.name}` : ''}`
}

function batchOptionLabel(b: ReleaseBatchVO): string {
  return `批次 ${b.seq}${b.name ? ` · ${b.name}` : ''} (${b.itemCount} 台)`
}

function batchStatusLabel(status: string): string {
  return RELEASE_BATCH_STATUS_META[status as ReleaseBatchStatus]?.label ?? status
}

function batchTagType(status: string) {
  return RELEASE_BATCH_STATUS_META[status as ReleaseBatchStatus]?.tagType ?? 'info'
}

/** 批次行级进度 (success/total 从 items 实时统计); PENDING 批还没有进度可看 */
const batchProgress = computed(() =>
  items.value.reduce((acc, item) => {
    if (!item.batchId) return acc
    const p = acc.get(item.batchId) ?? { success: 0, failed: 0, total: 0 }
    p.total++
    if (item.status === 'SUCCESS') p.success++
    if (item.status === 'FAILED') p.failed++
    acc.set(item.batchId, p)
    return acc
  }, new Map<string, { success: number; failed: number; total: number }>())
)

function progressText(b: ReleaseBatchVO): string {
  if (b.status === 'PENDING') return ''
  const p = batchProgress.value.get(b.id)
  if (!p || p.total === 0) return ''
  const base = `${p.success}/${p.total} 成功`
  return p.failed > 0 ? `${base} · ${p.failed} 失败` : base
}

// ============== 摘要辅助 ==============

/** 当前相位 / 滚动间隔 (v2 §2.2) */
const phaseLabel = computed(() =>
  task.value?.currentPhase
    ? RELEASE_PHASE_META[task.value.currentPhase as ReleasePhase]?.label ?? task.value.currentPhase
    : '-'
)
const rollingIntervalLabel = computed(() =>
  ROLLING_INTERVAL_LABEL[(task.value?.rollingIntervalSeconds ?? 0) as ReleaseRollingInterval]
    ?? `${task.value?.rollingIntervalSeconds ?? 0}s`
)

/**
 * 总进度带: 优先用 task VO 的后端分段计数 (列表/详情聚合查询),
 * 字段缺席时退回 items.stageStatesJson 前端派生 (兼容旧后端)。
 */
const phaseProgress = computed(() => {
  const doneDist = task.value?.distributionDoneCount
  const doneRestart = task.value?.restartDoneCount
  if (doneDist != null && doneRestart != null) {
    const total = task.value?.totalCount ?? items.value.length
    return {
      distribution: { done: doneDist, total },
      restart: { done: doneRestart, total }
    }
  }
  return computePhaseProgress(items.value)
})
function phasePercent(p: { done: number; total: number }): number {
  return p.total > 0 ? Math.round((p.done / p.total) * 100) : 0
}

/** 集群 id → 名 (options 通道, 失败静默降级为不带名) */
const { items: clusterItems } = useOptions('topo-cluster')
const clusterNameOf = (id: string) => clusterItems.value.find((c) => c.id === id)?.label ?? null

/** 冻结台数: items 一次拉全必有 (≤200 护栏), 空时退回冻结时点数 */
const scopeItemCount = computed(() => items.value.length || task.value?.totalCount || 0)
const scopeSummary = computed(() =>
  buildScopeSummary(task.value?.scopeType, task.value?.scopeJson, scopeItemCount.value, clusterNameOf)
)

const startFinishText = computed(() => {
  const t = task.value
  if (!t?.startedAt) return '-'
  const start = formatUtc(t.startedAt, settings.timezone, 'MM-DD HH:mm')
  const end = t.finishedAt ? formatUtc(t.finishedAt, settings.timezone, 'MM-DD HH:mm') : ''
  return end ? `${start} ~ ${end}` : `${start} ~`
})

const isDraftStale = computed(
  () => task.value?.status === 'DRAFT' && task.value?.resolveStatus === 'STALE'
)

const hasRolledBack = computed(() => !!task.value?.rolledBackBy)

// ============== 回滚按钮态 (RollbackSummary 驱动) ==============

/** 可发起回滚的状态: 仅终态 (在途单先取消; 2026-11-25 简化后无停等态) */
const showRollbackButton = computed(() => {
  const s = task.value?.status
  if (!s) return false
  const entryState = isTaskTerminal.value
  return entryState && !hasRolledBack.value
})

const rollbackAllowed = computed(() => rollbackSummary.value?.allowed === true)

const rollbackBlockedReason = computed(
  () => rollbackSummary.value?.blockedReason || '当前没有可回滚的实例 (尚无已落位或已备份的行)'
)

const rollbackVisible = ref(false)

function onRolledBack() {
  // 回滚仅限终态源单 — 源单终态已回填 rolled_back_by, 刷一次最新态
  refetch()
}

// ============== 按失败行重建 (终态处置自动化) ==============

/** 展示条件: DEPLOY 终态单且有失败行 (回滚单不支持; 后端 30_164 兜底) */
const showRecreateButton = computed(() => {
  const t = task.value
  return !!t && t.kind === 'DEPLOY' && isTaskTerminal.value && (t.failedCount ?? 0) > 0
})

async function onRecreateFailed() {
  const t = task.value
  if (!t) return
  try {
    await ElMessageBox.confirm(
      `将以「${t.name ?? '当前发布单'} · 失败重建」为名创建新发布单, 范围收敛为本次 ` +
        `${t.failedCount} 个失败行 (沿用同一制品与逐文件落位计划, 创建时重新校验实例实况)。` +
        '新单为草稿, 确认后在其详情页分发并重启。确定重建?',
      '按失败行重建',
      { confirmButtonText: '创建新单', cancelButtonText: '再想想', type: 'info' }
    )
  } catch {
    return
  }
  try {
    const created = await recreateFailedReleaseTask(props.taskId)
    ElMessage.success('已按失败行创建新发布单 (草稿)')
    router.push(`/release/tasks/${created.id}`)
  } catch (e) {
    handle(e)
  }
}

// ============== 行筛选 (状态 chip 条 + 批次下拉; 纯前端 + 客户端分页) ==============

/** chip 条顺序 = 关注优先序 (需要人处理的在前) */
const ROW_CHIP_META: Record<string, { label: string; tagType: string }> = {
  FAILED: RELEASE_ITEM_STATUS_META.FAILED,
  RUNNING: RELEASE_ITEM_STATUS_META.RUNNING,
  DISTRIBUTED: RELEASE_ITEM_STATUS_META.DISTRIBUTED,
  PENDING: RELEASE_ITEM_STATUS_META.PENDING,
  SUCCESS: RELEASE_ITEM_STATUS_META.SUCCESS,
  SKIPPED: RELEASE_ITEM_STATUS_META.SKIPPED,
  CANCELLED: RELEASE_ITEM_STATUS_META.CANCELLED
}

const statusFilterValues = ref<string[]>([])
const batchFilter = ref('')

const rowCounts = computed<Record<string, number>>(() => {
  const counts: Record<string, number> = {}
  for (const row of items.value) {
    counts[row.status] = (counts[row.status] ?? 0) + 1
  }
  return counts
})

/** chip 条 ↔ 状态过滤值的双向桥接 (chip 单选; '' = 全部) */
const chipStatus = computed(() =>
  statusFilterValues.value.length === 1 ? statusFilterValues.value[0] : ''
)

function onChipStatus(key: string) {
  statusFilterValues.value = key ? [key] : []
  rowPage.value.current = 1
}

const filteredItems = computed(() =>
  items.value.filter((row) => {
    if (statusFilterValues.value.length > 0 && !statusFilterValues.value.includes(row.status)) {
      return false
    }
    if (batchFilter.value && row.batchId !== batchFilter.value) {
      return false
    }
    return true
  })
)

/** 客户端分页切片 — 筛选/行集变化时回到第一页 (FileDistDetailView 同款护栏) */
const rowPage = ref({ current: 1, size: 20 })
const pagedItems = computed(() => {
  const start = (rowPage.value.current - 1) * rowPage.value.size
  return filteredItems.value.slice(start, start + rowPage.value.size)
})
watch([statusFilterValues, batchFilter], () => {
  rowPage.value.current = 1
})
watch(items, () => {
  const maxPage = Math.max(1, Math.ceil(filteredItems.value.length / rowPage.value.size))
  if (rowPage.value.current > maxPage) {
    rowPage.value.current = 1
  }
})

// ============== 行列辅助 ==============

function stageLabel(stage: string | null | undefined): string {
  if (!stage) return ''
  return RELEASE_STAGE_META[stage as ReleaseStage] ?? stage
}

/** 行级七阶段胶囊链 (数据源 stage_states_json; 缺席 = 待执行) */
const STAGE_SHORT: Record<ReleaseStage, string> = {
  RESOLVE: '探测',
  TRANSFER: '传输',
  STOP: '停止',
  BACKUP: '备份',
  REPLACE: '落位',
  START: '启动',
  VERIFY: '验证'
}
const STAGE_STATUS_LABEL: Record<StageChainNode['status'], string> = {
  SUCCESS: '已完成',
  RUNNING: '进行中',
  FAILED: '失败',
  PENDING: '待执行'
}

function stageChain(row: ReleaseItemVO): StageChainNode[] {
  return buildStageChain(parseStageStates(row.stageStatesJson))
}
function stageShort(stage: ReleaseStage): string {
  return STAGE_SHORT[stage] ?? stage
}
function stageMark(status: StageChainNode['status']): string {
  return status === 'SUCCESS' ? '✓' : status === 'RUNNING' ? '●' : status === 'FAILED' ? '✗' : '○'
}
function stageTooltip(row: ReleaseItemVO, node: StageChainNode): string {
  const state = parseStageStates(row.stageStatesJson)[node.stage]
  const time = state?.startedAt
    ? `${formatUtc(state.startedAt, settings.timezone, 'HH:mm:ss')}${state.finishedAt
        ? ` ~ ${formatUtc(state.finishedAt, settings.timezone, 'HH:mm:ss')}` : ''}`
    : ''
  const err = row.failStage === node.stage && row.errorMessage ? ` · ${row.errorMessage}` : ''
  return `${stageLabel(node.stage)}: ${STAGE_STATUS_LABEL[node.status]}${time ? ` (${time})` : ''}${err}`
}

function errorCategoryLabel(category: string): string {
  return RELEASE_ERROR_CATEGORY_META[category as ReleaseErrorCategory]?.label ?? category
}

function failureTooltip(row: ReleaseItemVO): string {
  const head = row.failStage ? `失败于「${stageLabel(row.failStage)}」阶段` : '失败原因'
  return row.errorMessage ? `${head}: ${row.errorMessage}` : head
}

// ============== 运行中动态耗时 (1s tick, 镜像 FileDistDetailView) ==============

const nowTick = ref(Date.now())
let tickTimer: ReturnType<typeof setInterval> | null = null

const runningElapsedMs = computed<number | null>(() => {
  const t = task.value
  if (!t || !RELEASE_TASK_IN_FLIGHT_STATUSES.has(t.status) || !t.startedAt) return null
  const started = Date.parse(t.startedAt)
  if (Number.isNaN(started)) return null
  return Math.max(0, nowTick.value - started)
})

onMounted(() => {
  tickTimer = setInterval(() => {
    nowTick.value = Date.now()
  }, 1000)
})

onUnmounted(() => {
  if (tickTimer) clearInterval(tickTimer)
})

// ============== 单台执行详情抽屉 (懒加载行明细: 阶段时间线 / 解析 / 备份 / 命令日志) ==============
//
// 缓存口径 (2026-11-27 彻底修, shouldRefetchRowDetail): 缓存记录「取数时的行状态」,
// 状态推进 (DISTRIBUTED→SUCCESS) 或行在途 (RUNNING) 一律重取 — 行明细大列
// (备份清单/命令日志) 随执行推进增长, 只认 id 的缓存会把早期快照冻结到终态页。
// drawerRow 存行 id、行对象从轮询 items 实时派生 — 抽屉头部的状态/阶段/耗时
// 随执行推进, 不再是点击时的快照 (原 watch 因此复活)。

const detailCache = ref<Record<string, ReleaseItemDetailVO & { __statusAtFetch?: string }>>({})
const rowDrawerVisible = ref(false)
/** 抽屉当前行 id (行对象经 drawerRow 从轮询 items 派生, 与执行进度同源) */
const drawerRowId = ref<string | null>(null)
const rowDrawerLoading = ref(false)
/** 抽屉在途明细 2s 重取定时器 (关抽屉/卸载清理) */
let detailPollTimer: ReturnType<typeof setInterval> | null = null

/** 抽屉行 = 轮询 items 里同 id 的最新行 (轮询推进时自动跟随; 行被删则兜底缓存) */
const drawerRow = computed<ReleaseItemVO | null>(() => {
  if (!drawerRowId.value) return null
  return items.value.find(r => r.id === drawerRowId.value) ?? null
})

const rowDrawerTitle = computed(() => {
  const r = drawerRow.value
  return r ? `执行详情 — ${r.processName || r.processId} · ${r.ip || '-'}` : '执行详情'
})

function openRowDrawer(row: ReleaseItemVO) {
  drawerRowId.value = row.id
  rowDrawerVisible.value = true
  void ensureRowDetail(row)
}

/** 明细取数: 行在途/状态推进/无缓存 → 拉取并覆盖缓存 (幂等) */
async function ensureRowDetail(row: ReleaseItemVO) {
  const cached = detailCache.value[row.id]
  if (!shouldRefetchRowDetail(cached?.__statusAtFetch, row.status)) return
  if (rowDrawerLoading.value) return
  rowDrawerLoading.value = true
  try {
    const d = await getReleaseItem(props.taskId, row.id)
    detailCache.value = { ...detailCache.value, [row.id]: { ...d, __statusAtFetch: row.status } }
  } catch (e) {
    handle(e)
  } finally {
    rowDrawerLoading.value = false
  }
}

/** 抽屉开着且行在途: 每 2s 重取明细 (命令日志/备份清单在增长, 对齐轮询节奏) */
watch(
  () => (rowDrawerVisible.value ? drawerRow.value : undefined),
  (row) => {
    if (rowDrawerVisible.value && row && RELEASE_ITEM_IN_FLIGHT_STATUSES.has(row.status)) {
      void ensureRowDetail(row)
    }
  }
)

/** 抽屉开着且行在途: 2s 定时重取明细 (行状态没变但明细在增长); 关抽屉即清定时器 */
watch(rowDrawerVisible, (visible) => {
  if (detailPollTimer) {
    clearInterval(detailPollTimer)
    detailPollTimer = null
  }
  if (!visible) return
  const pull = () => {
    const row = drawerRow.value
    if (row && RELEASE_ITEM_IN_FLIGHT_STATUSES.has(row.status)) void ensureRowDetail(row)
  }
  pull()
  detailPollTimer = setInterval(pull, 2000)
})
onUnmounted(() => {
  if (detailPollTimer) clearInterval(detailPollTimer)
})

// ============ 进程现状抽屉 (实时, 与进程纳管清单同口径) ============
//
// 发布单行保存的是发布当时的冻结快照 (deployPath/ip 等), 进程现状是**实时**数据:
// 发版重启/回滚后业务状态、PID、端口都会变, 终态页核对「发完后的进程实况」靠这里。
// 每次打开抽屉重新拉 (实时数据不缓存), 30_070 = 纳管记录已删。

const processDrawerVisible = ref(false)
const processRow = ref<ReleaseItemVO | null>(null)

const processDrawerTitle = computed(() => {
  const r = processRow.value
  return r ? `进程现状 — ${r.processName || r.processId} · ${r.ip || '-'}` : '进程现状'
})

function openProcessDrawer(row: ReleaseItemVO) {
  processRow.value = row
  processDrawerVisible.value = true
  void loadProcessInfo()
}

const processInfo = ref<ProcessManagedVO | null>(null)
const processLoading = ref(false)
const processMissing = ref(false)

async function loadProcessInfo() {
  const pid = processRow.value?.processId
  if (!pid) return
  processLoading.value = true
  processMissing.value = false
  try {
    processInfo.value = await getProcess(pid)
  } catch (e) {
    processInfo.value = null
    // 仅「进程纳管不存在」(30_070) 归为记录被删; 网络/权限错误照常弹提示
    if (e instanceof Error && e.message.includes('进程纳管不存在')) {
      processMissing.value = true
    } else {
      handle(e)
    }
  } finally {
    processLoading.value = false
  }
}

/**
 * 探活并刷新 — 先同步探活 (kill -0 + 身份比对 + 漂移自动重绑, 状态以探活结果为准),
 * 再拉最新纳管实况。探活本身失败 (主机不可达等) 也不阻断刷新。
 */
async function probeAndRefresh() {
  const pid = processRow.value?.processId
  if (!pid || processLoading.value) return
  processLoading.value = true
  try {
    await healthCheckProcess(pid)
  } catch (e) {
    handle(e)
  }
  await loadProcessInfo()
}

function goProcessDetail() {
  if (processInfo.value?.id) {
    router.push(`/process/detail/${processInfo.value.id}`)
  }
}

/** 抽屉阶段时间线: stage_states_json 七阶段固定顺序, 未开始的阶段也列出 (空心 = 待执行) */
interface DrawerStageNode {
  stage: ReleaseStage
  status: StageChainNode['status']
  timeText: string
  error?: string
}

const drawerStageNodes = computed<DrawerStageNode[]>(() => {
  const row = drawerRow.value
  if (!row) return []
  const states = parseStageStates(row.stageStatesJson)
  return buildStageChain(states).map((node) => {
    const s = states[node.stage]
    const timeText = s?.startedAt
      ? `${formatUtc(s.startedAt, settings.timezone, 'HH:mm:ss')}${s.finishedAt
          ? ` ~ ${formatUtc(s.finishedAt, settings.timezone, 'HH:mm:ss')}` : ''}`
      : ''
    return {
      stage: node.stage,
      status: node.status,
      timeText,
      error: row.failStage === node.stage && row.errorMessage ? row.errorMessage : undefined
    }
  })
})

function timelineItemType(status: StageChainNode['status']): 'success' | 'danger' | 'primary' | 'info' {
  return status === 'SUCCESS' ? 'success'
    : status === 'FAILED' ? 'danger'
      : status === 'RUNNING' ? 'primary' : 'info'
}
function stageTagType(status: StageChainNode['status']): 'success' | 'danger' | 'primary' | 'info' {
  return timelineItemType(status)
}

/** 缓存取值: 剥离内部口径字段 __statusAtFetch, 返回纯明细 VO */
function rowDetail(itemId: string): ReleaseItemDetailVO | null {
  const { __statusAtFetch: _drop, ...vo } = detailCache.value[itemId] ?? {}
  return _drop !== undefined || Object.keys(vo).length ? vo as ReleaseItemDetailVO : null
}

function parseJson<T>(raw: string | null | undefined): T | null {
  if (!raw || !raw.trim()) return null
  try {
    return JSON.parse(raw) as T
  } catch {
    return null
  }
}

/**
 * V2: resolvedJson = 执行账本 ResolvedPlan (DistributionRowExecutor 落库形状,
 * 非_preview 的 ResolvedFiles 展示形状 — 账本无 hitFiles/coExistWarn 等展示字段)。
 * 手工解析类型, 与 BackupManifestEntry / ReleaseCommandEntry 同模式。
 */
interface FileResolved {
  artifactFile?: string
  targetDir?: string | null
  willBackupNames?: string[] | null
  isNewFile?: boolean
}

function resolvedFiles(itemId: string): { files: FileResolved[] } | null {
  return parseJson<{ files: FileResolved[] }>(rowDetail(itemId)?.resolvedJson)
}
function backupNamesOf(f: FileResolved): string {
  const names = f.willBackupNames ?? []
  return names.length ? names.join('、') : '无命中 (新增)'
}

/** backupManifestJson = [{path, bakPath, sha256, size, ...}] 原名记账 */
interface BackupManifestEntry {
  path?: string
  size?: number
  bakPath?: string | null
  sha256?: string | null
}

function backupRows(itemId: string): BackupManifestEntry[] {
  return parseJson<BackupManifestEntry[]>(rowDetail(itemId)?.backupManifestJson) ?? []
}

/** commandLog = ReleaseCommandLog.Entry[] (USER 已脱敏 / PLATFORM 原样) */
interface ReleaseCommandEntry {
  stage?: string
  command?: string
  exitCode?: number | null
  stdoutTail?: string | null
  stderrTail?: string | null
  durationMs?: number
  source?: string
}

function logEntries(itemId: string): ReleaseCommandEntry[] {
  return parseJson<ReleaseCommandEntry[]>(rowDetail(itemId)?.commandLog) ?? []
}

// ============== 动作 ==============

/** 手动刷新: 列表 + 抽屉明细缓存一并清 (终态行缓存同样作废, 重开抽屉即取最新) */
function refresh() {
  detailCache.value = {}
  refetch()
}

/** 第一段: 分发文件 (不改运行状态, 服务不中断; DRAFT 幂等重入) */
async function onDistribute() {
  if (isDraftStale.value) return
  const t = task.value
  if (!t) return
  try {
    await ElMessageBox.confirm(
      `将向 ${t.totalCount ?? items.value.length} 个实例分发版本 ${t.artifactVersion ?? '-'} 的文件。` +
        '分发只上传文件到目标机暂存, 不会停止进程, 服务不中断; 可提前执行。确定分发?',
      '分发文件',
      { confirmButtonText: '分发文件', cancelButtonText: '再想想', type: 'warning' }
    )
  } catch {
    return
  }
  try {
    await distributeReleaseTask(props.taskId)
    ElMessage.success('已开始分发, 发布单进入分发中')
    start()
  } catch (e) {
    handle(e)
  }
}

/** 第二段: 开始重启 (I11 分发门; 红线文案带滚动间隔) */
async function onRestart() {
  const t = task.value
  if (!t) return
  try {
    await ElMessageBox.confirm(
      `将按 ${t.batchCount} 个发布单元滚动重启 ${t.totalCount ?? items.value.length} 个实例, ` +
        `${describeRollingInterval(t.rollingIntervalSeconds, '发布单元')}。` +
        '发版将先停止现有进程再启动新版本, 期间服务不可用约几十秒 (停止+启动窗口)。确定开始重启?',
      '开始重启',
      { confirmButtonText: '开始重启', cancelButtonText: '再想想', type: 'warning' }
    )
  } catch {
    return
  }
  try {
    await restartReleaseTask(props.taskId)
    ElMessage.success('已开始重启')
    start()
  } catch (e) {
    handle(e)
  }
}

async function onCancel() {
  try {
    await ElMessageBox.confirm(
      '在途实例将在下一个检查点退出, 排队实例立即取消; 终止后发布单进入已取消终态, 不可恢复。确定终止?',
      '终止发布',
      { confirmButtonText: '终止', cancelButtonText: '取消', type: 'warning' }
    )
  } catch {
    return
  }
  try {
    await cancelReleaseTask(props.taskId)
    ElMessage.success('已终止')
    refetch()
  } catch (e) {
    handle(e)
  }
}

async function onDelete() {
  try {
    await ElMessageBox.confirm(
      '删除后发布单与全部批次、行结果 (含命令日志) 一并清除, 不可恢复。确定删除?',
      '删除发布单',
      { confirmButtonText: '删除', cancelButtonText: '取消', type: 'warning' }
    )
  } catch {
    return
  }
  try {
    await deleteReleaseTask(props.taskId)
    ElMessage.success('已删除')
    router.push('/release')
  } catch (e) {
    handle(e)
  }
}

// ============== 格式化 (镜像 FileDistDetailView) ==============

function formatBytes(bytes: number | null | undefined): string {
  if (bytes == null) return '-'
  if (bytes >= 1024 ** 3) return `${(bytes / 1024 ** 3).toFixed(2)} GB`
  if (bytes >= 1024 ** 2) return `${(bytes / 1024 ** 2).toFixed(1)} MB`
  if (bytes >= 1024) return `${(bytes / 1024).toFixed(0)} KB`
  return `${bytes} B`
}

function formatDuration(ms: number | null | undefined): string {
  if (ms == null) return '-'
  if (ms < 1000) return `${ms}ms`
  const s = Math.floor(ms / 1000)
  if (s < 60) return `${s}s`
  const m = Math.floor(s / 60)
  if (m < 60) return `${m}m${s % 60}s`
  return `${Math.floor(m / 60)}h${m % 60}m`
}

// DRAFT / 终态不需要持续轮询; 这里兜底一次性加载
onMounted(() => {
  if (detail.value == null) refetch()
})

// 在途状态 (其他入口提交/放行等) 变化的兜底: 非终态且无定时器时补启轮询
watch(
  () => task.value?.status,
  (status) => {
    if (status && RELEASE_TASK_IN_FLIGHT_STATUSES.has(status)) start()
  }
)
</script>

<style scoped>
.task-summary {
  margin-bottom: 12px;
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

.source-link {
  font-family: 'JetBrains Mono', Menlo, Consolas, monospace;
  font-size: 12px;
  word-break: break-all;
}

.running-elapsed {
  color: var(--el-color-primary);
  font-variant-numeric: tabular-nums;
  font-weight: 600;
}

.draft-hint {
  margin-bottom: 12px;
}

/* ============ 批次进度 chip 条 ============ */
.batch-bar {
  display: flex;
  flex-wrap: wrap;
  gap: 8px;
  margin-bottom: 12px;
}

.batch-chip {
  display: inline-flex;
  align-items: center;
  gap: 8px;
  padding: 5px 12px;
  border: 1px solid var(--el-border-color);
  border-radius: 6px;
  background: var(--el-bg-color);
  font-size: 13px;
  line-height: 20px;
}

.batch-chip__dot {
  width: 8px;
  height: 8px;
  border-radius: 50%;
  background: var(--el-border-color);
  flex: none;
}

.batch-chip.is-running .batch-chip__dot {
  background: var(--el-color-primary);
}

.batch-chip.is-wait_gate .batch-chip__dot {
  background: var(--el-color-warning);
}

.batch-chip.is-done .batch-chip__dot {
  background: var(--el-color-success);
}

.batch-chip.is-failed .batch-chip__dot {
  background: var(--el-color-danger);
}

.batch-chip.is-wait_gate {
  border-color: var(--el-color-warning-light-5);
  background: var(--el-color-warning-light-9);
}

.batch-chip__title {
  font-weight: 600;
}

.batch-chip__meta {
  color: var(--el-text-color-secondary);
  font-size: 12px;
}

.batch-chip__progress {
  color: var(--el-color-primary);
  font-size: 12px;
  font-variant-numeric: tabular-nums;
}

/* ============ 行筛选 ============ */
.filter-row {
  display: flex;
  align-items: center;
  gap: 12px;
  margin-bottom: 12px;
}

.filter-select {
  width: 220px;
}

.row-pagination {
  margin-top: 12px;
  justify-content: flex-end;
}

.muted {
  color: var(--el-text-color-secondary);
  font-size: 12px;
}

.mono {
  font-family: 'JetBrains Mono', Menlo, Consolas, monospace;
  font-size: 12px;
}

.result-success {
  color: var(--el-color-success);
}

.result-failed {
  color: var(--el-color-danger);
}

.warn-text {
  color: var(--el-color-warning-dark-2);
}

/* 行级七阶段胶囊链 (绿✓ / 橙● / 灰○ / 红✗) */
.stage-chain {
  display: flex;
  flex-wrap: wrap;
  gap: 3px;
  margin-top: 4px;
}

.stage-pill {
  display: inline-flex;
  align-items: center;
  gap: 1px;
  padding: 0 3px;
  border: 1px solid var(--el-border-color-lighter);
  border-radius: 3px;
  font-size: 10px;
  line-height: 16px;
  color: var(--el-text-color-secondary);
}

.stage-pill b {
  font-size: 10px;
}

.stage-pill.is-SUCCESS {
  color: var(--el-color-success);
  border-color: var(--el-color-success-light-5);
  background: var(--el-color-success-light-9);
}

.stage-pill.is-RUNNING {
  color: var(--el-color-warning);
  border-color: var(--el-color-warning-light-5);
  background: var(--el-color-warning-light-9);
}

.stage-pill.is-FAILED {
  color: var(--el-color-danger);
  border-color: var(--el-color-danger-light-5);
  background: var(--el-color-danger-light-9);
}

/* 总进度带: 分发 x/y → 重启 x/y → 验证完成 */
.phase-bar {
  display: flex;
  align-items: center;
  gap: 12px;
  margin-bottom: 12px;
  padding: 10px 14px;
  border: 1px solid var(--el-border-color-lighter);
  border-radius: 6px;
  background: var(--el-fill-color-lighter);
}

.phase-seg {
  flex: 1;
  min-width: 0;
  opacity: 0.72;
}

.phase-seg.is-active,
.phase-seg--final {
  opacity: 1;
}

.phase-seg__name {
  font-size: 12px;
  font-weight: 600;
  margin-right: 6px;
}

.phase-seg__count {
  font-size: 12px;
  color: var(--el-text-color-secondary);
}

.phase-arrow {
  color: var(--el-text-color-placeholder);
}

.version-arrow {
  color: var(--el-text-color-secondary);
}

.version-to {
  font-weight: 700;
}

.cell-main {
  font-weight: 500;
}

.cell-sub {
  font-size: 12px;
  color: var(--el-text-color-secondary);
}

.tooltip-span {
  display: inline-flex;
}

/* ============ 单台执行详情抽屉 ============ */
.row-drawer {
  min-height: 200px;
}

.drawer-head {
  margin-bottom: 16px;
}

.drawer-section-title {
  margin: 18px 0 8px;
  font-weight: 600;
  font-size: 13px;
  display: flex;
  align-items: center;
  gap: 8px;
}

.stage-timeline {
  padding-left: 4px;
}

.stage-node-name {
  font-weight: 500;
  margin-right: 8px;
}

.debug-tag {
  margin-left: 6px;
}

.process-note {
  margin-top: 10px;
  line-height: 1.6;
}

.row-error {
  color: var(--el-color-danger);
}

.row-drawer code {
  padding: 1px 6px;
  background: var(--el-fill-color-light);
  border-radius: 4px;
  font-size: 12px;
  word-break: break-all;
}

.backup-table {
  max-width: 900px;
}

.log-entry {
  margin-bottom: 12px;
  padding: 10px 12px;
  border: 1px solid var(--el-border-color-lighter);
  border-radius: 6px;
}

.log-head {
  display: flex;
  gap: 8px;
  align-items: center;
  margin-bottom: 6px;
  font-size: 12px;
}

.log-stage {
  font-weight: 600;
}

.log-ok {
  color: var(--el-color-success);
}

.log-fail {
  color: var(--el-color-danger);
  font-weight: 600;
}

.log-command {
  margin: 4px 0;
  padding: 6px 8px;
  background: var(--el-fill-color-light);
  border-radius: 4px;
  font-size: 12px;
  white-space: pre-wrap;
  word-break: break-all;
}

.log-output {
  max-height: 200px;
  margin: 4px 0 0;
  overflow: auto;
  padding: 6px 8px;
  background: var(--el-fill-color-lighter);
  border-radius: 4px;
  font-size: 12px;
  white-space: pre-wrap;
  word-break: break-all;
}

.log-output--err {
  color: var(--el-color-danger);
}
</style>
