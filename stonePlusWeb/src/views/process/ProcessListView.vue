<template>
  <PageHeader
    title="通用服务"
    subtitle="统一纳管远端进程服务 — 支持启动 / 停止 / 重启与健康检查，进程意外退出可自动重新接管"
  >
    <template #actions>
      <template v-if="!batchMode">
        <el-button
          :icon="Upload"
          @click="$router.push('/process/import')"
        >
          导入服务
        </el-button>
        <el-button
          type="primary"
          :icon="Plus"
          @click="$router.push('/process/create')"
        >
          纳管服务
        </el-button>
        <!-- 批量操作入口 (页面状态不进路由, 刷新即退出 — 冻结决策 #5) -->
        <el-button
          :icon="Operation"
          plain
          type="primary"
          @click="enterBatchMode"
        >
          批量操作
        </el-button>
      </template>
      <template v-else>
        <el-button
          type="warning"
          plain
          @click="exitBatchMode"
        >
          退出批量
        </el-button>
      </template>
    </template>
  </PageHeader>

  <div class="page-body">
    <!-- 批量模式: 操作选择条替换状态统计条 (操作 + 候选数) -->
    <ProcessBatchActionBar
      v-if="batchMode"
      v-model="currentOpModel"
      :counts="stateCounts"
    />
    <StatusChipBar
      v-else
      :model-value="filter.businessState"
      :meta="CHIP_STATE_META"
      :counts="stateCounts"
      @update:model-value="onChipSelect"
    />

    <el-form
      :inline="true"
      :model="filter"
      class="filter-bar filter-bar--advanced"
    >
      <el-form-item label="关键字">
        <el-input
          v-model="filter.keyword"
          placeholder="服务名 / 部署IP / 账号"
          clearable
          class="fb-keyword"
          @keyup.enter="reload"
        />
      </el-form-item>
      <!-- 批量模式: 状态筛选让位于操作条候选态过滤 (businessStates IN) -->
      <el-form-item
        v-if="!batchMode"
        label="状态"
      >
        <el-select
          v-model="filter.businessState"
          clearable
          placeholder="全部"
          class="fb-status"
        >
          <el-option
            v-for="(meta, key) in PROCESS_BUSINESS_STATE_META"
            :key="key"
            :label="meta.label"
            :value="key"
          />
        </el-select>
      </el-form-item>
      <!-- 监听端口筛选 (2026-11-10): 三档口径与列渲染对齐 — any=有监听端口,
           none=未知(未监听: 运行中且 NULL/[] 合并口径, 不区分采集失败与确认无监听),
           eq 需补端口号; 批量模式与状态一样隐藏 -->
      <el-form-item
        v-if="!batchMode"
        label="监听端口"
      >
        <div class="port-filter">
          <el-select
            v-model="filter.portFilter"
            clearable
            placeholder="全部"
            class="fb-port"
          >
            <el-option
              label="有监听端口"
              value="ANY"
            />
            <el-option
              label="未知（未监听）"
              value="NONE"
            />
            <el-option
              label="包含指定端口"
              value="EQ"
            />
          </el-select>
          <el-input
            v-if="filter.portFilter === 'EQ'"
            v-model="filter.portNumber"
            placeholder="端口号"
            class="fb-port-num"
            @keyup.enter="reload"
          />
        </div>
      </el-form-item>
      <el-form-item label="标签">
        <div class="label-filter">
          <el-select
            v-model="filter.labelIds"
            multiple
            collapse-tags
            clearable
            filterable
            placeholder="全部"
            class="fb-label"
          >
            <el-option
              v-for="l in labels"
              :key="l.id"
              :label="l.labelName"
              :value="l.id"
            />
          </el-select>
          <el-radio-group
            v-model="filter.labelMatch"
            size="small"
          >
            <el-radio-button value="ALL">
              全部
            </el-radio-button>
            <el-radio-button value="ANY">
              任一
            </el-radio-button>
          </el-radio-group>
        </div>
      </el-form-item>
      <div class="filter-actions">
        <el-popover
          trigger="click"
          :width="400"
          placement="bottom-end"
        >
          <template #reference>
            <el-button :icon="Filter">
              更多筛选{{ advancedCount ? ` (${advancedCount})` : '' }}
            </el-button>
          </template>
          <div class="filter-adv-panel">
            <div class="filter-adv-row">
              <span class="filter-adv-label">部署主机</span>
              <el-select
                v-model="filter.hostId"
                clearable
                filterable
                :teleported="false"
                placeholder="全部"
                style="flex: 1"
              >
                <el-option
                  v-for="h in hosts"
                  :key="h.id"
                  :label="h.ip"
                  :value="h.id"
                />
              </el-select>
            </div>
            <div class="filter-adv-row">
              <span class="filter-adv-label">启动账号</span>
              <!--
                远程搜索下拉 (2026-11-13, 仓库首个 remote select): 全量账号候选已破
                options 通道 CAP=1000 (生产 1006 静默截断), 本地全量下拉既选不到尾部账号
                也撑不住继续增长 — 改 keyword 远程搜索, 已选回填项并入候选防 label 丢失
              -->
              <el-select
                v-model="filter.accountId"
                clearable
                filterable
                remote
                :remote-method="searchAccountCandidates"
                :loading="accountCandidatesLoading"
                :teleported="false"
                placeholder="输入用户名 / IP 搜索"
                style="flex: 1"
                @clear="onAccountFilterClear"
              >
                <el-option
                  v-for="a in accountCandidates"
                  :key="a.id"
                  :label="`${a.label}${a.subLabel ? ` @ ${a.subLabel}` : ''}`"
                  :value="a.id"
                />
              </el-select>
            </div>
            <div class="filter-adv-footer">
              <el-button
                text
                type="primary"
                :disabled="!advancedCount"
                @click="clearAdvanced"
              >
                清空高级筛选
              </el-button>
            </div>
          </div>
        </el-popover>
        <el-button
          type="primary"
          :icon="Search"
          title="查询"
          @click="reload"
        >
          <span class="fb-btn-text">查询</span>
        </el-button>
        <el-button
          :icon="Refresh"
          title="重置"
          @click="resetFilter"
        >
          <span class="fb-btn-text">重置</span>
        </el-button>
      </div>
    </el-form>

    <el-table
      v-loading="loading"
      :data="rows"
      :empty-text="emptyText"
      @sort-change="onSortChange"
    >
      <!-- 批量模式: 勾选列 (跨页保持 — 已选集合在 processBatch store);
           表头 checkbox = 全选/取消当前页候选 (半选态) -->
      <el-table-column
        v-if="batchMode"
        width="46"
        align="center"
      >
        <template #header>
          <el-checkbox
            :model-value="pageAllSelected"
            :indeterminate="pageSomeSelected"
            :disabled="!pageCandidates.length"
            :aria-label="'全选本页候选'"
            @change="(v: boolean | number | string | undefined) => togglePageAll(!!v)"
          />
        </template>
        <template #default="{ row }">
          <el-tooltip
            v-if="!isBatchCandidateRow(row as unknown as ProcessManagedVO)"
            :content="candidateDisabledReason(row as unknown as ProcessManagedVO)"
            placement="top"
          >
            <span>
              <el-checkbox
                :model-value="false"
                disabled
                :aria-label="`${row.name} 不可选`"
              />
            </span>
          </el-tooltip>
          <el-checkbox
            v-else
            :model-value="batchStore.isChecked(row.id as string)"
            :aria-label="`勾选 ${row.name}`"
            @change="() => batchStore.toggle(row as unknown as ProcessManagedVO)"
          />
        </template>
      </el-table-column>
      <el-table-column
        label="状态"
        width="128"
      >
        <template #default="{ row }">
          <div class="state-cell">
            <StatusTag
              :value="row.businessState"
              :meta-map="PROCESS_BUSINESS_STATE_META"
            />
            <!-- 候选角标 (2026-10-27): 绑定候选态显示最近一次特征匹配的候选数 —
                 批量绑定后未达成的服务业务态不变, 角标 0/N 即是结果 -->
            <el-tooltip
              v-if="matchCountBadge(row.businessState, row.lastMatchCount)"
              content="最近一次特征匹配的候选数（保存特征 / 启动 / 批量绑定后刷新）：0=无候选，1=唯一，N=歧义需调整特征"
              placement="top"
            >
              <span>
                <el-tag
                  :type="matchCountBadge(row.businessState, row.lastMatchCount)!.type"
                  size="small"
                  effect="plain"
                  class="match-count-badge"
                >
                  {{ matchCountBadge(row.businessState, row.lastMatchCount)!.text }}
                </el-tag>
              </span>
            </el-tooltip>
            <el-tooltip
              v-if="!batchMode"
              content="以调试模式启动（控制台输出写入部署目录 .stoneplus-debug-start.log），排障完成后请停止并恢复正常启动"
              placement="top"
            >
              <el-tag
                v-if="row.debugRunning === true"
                size="small"
                type="warning"
                effect="dark"
              >
                DEBUG
              </el-tag>
            </el-tooltip>
          </div>
        </template>
      </el-table-column>
      <el-table-column
        prop="name"
        label="服务名"
        min-width="130"
        show-overflow-tooltip
      >
        <template #default="{ row }">
          <el-link
            type="primary"
            @click="$router.push(`/process/detail/${row.id as string}`)"
          >
            {{ row.name }}
          </el-link>
        </template>
      </el-table-column>
      <el-table-column
        label="部署主机"
        width="130"
      >
        <template #default="{ row }">
          <span v-if="row.hostIp">{{ row.hostIp }}</span>
          <el-tooltip
            v-else
            :content="`主机记录 ${row.hostId}`"
            placement="top"
          >
            <span class="muted">未知主机</span>
          </el-tooltip>
        </template>
      </el-table-column>
      <el-table-column
        label="启动账号"
        width="120"
        show-overflow-tooltip
      >
        <template #default="{ row }">
          <!-- username/hostIp 由后端 VO 批量补齐 (2026-11-13), miss = 归属账号已删 (fail-soft) -->
          <span>{{ row.username ?? '-' }}</span>
        </template>
      </el-table-column>
      <el-table-column
        v-if="!batchMode"
        label="最近探活"
        width="110"
      >
        <template #header>
          <el-tooltip
            content="平台最近一次确认服务状态的时刻（手动探活与定时探活都会刷新；连接失败不计入）。用于判断该服务当前状态是否仍然可信"
            placement="top"
          >
            <span class="th-hint">
              最近探活<el-icon class="th-hint__icon">
                <QuestionFilled />
              </el-icon>
            </span>
          </el-tooltip>
        </template>
        <template #default="{ row }">
          <span v-if="row.lastHealthCheckAt"><TimeDisplay :iso="row.lastHealthCheckAt" /></span>
          <span
            v-else
            class="muted"
          >从未探活</span>
        </template>
      </el-table-column>
      <el-table-column
        prop="uptime"
        label="已运行"
        width="140"
        sortable="custom"
        :sort-orders="['descending', 'ascending', null]"
      >
        <template #header>
          <el-tooltip
            content="进程从启动到现在的运行时长（仅运行中时有值）。悬停数值可看精确启动时刻"
            placement="top"
          >
            <span class="th-hint sortable-hint">
              已运行<el-icon class="th-hint__icon">
                <QuestionFilled />
              </el-icon>
            </span>
          </el-tooltip>
        </template>
        <template #default="{ row }">
          <el-tooltip
            v-if="row.processStartTime"
            :content="`启动于 ${formatUtc(row.processStartTime, settings.timezone)}`"
            placement="top"
          >
            <span>{{ formatDuration(row.processStartTime) }}</span>
          </el-tooltip>
          <span
            v-else
            class="muted"
          >-</span>
        </template>
      </el-table-column>
      <el-table-column
        label="监听端口"
        width="150"
      >
        <template #header>
          <el-tooltip
            content="服务最近一次探活时采集到的 TCP 监听端口快照（仅运行中的服务显示；未探活、采集失败或当前未监听显示“未知”）。点击端口可查看全部"
            placement="top"
          >
            <span class="th-hint">
              监听端口<el-icon class="th-hint__icon">
                <QuestionFilled />
              </el-icon>
            </span>
          </el-tooltip>
        </template>
        <template #default="{ row }">
          <!-- 非 ACTIVE 不渲染端口: 身份字段描述"当前进程", 进程不存在时无端口可言 (对齐详情页身份卡片整卡不渲染的 v3 不变量) -->
          <ListeningPortChips
            :state="row.businessState"
            :ports="row.listeningPorts"
          />
        </template>
      </el-table-column>
      <el-table-column
        label="标签"
        min-width="140"
      >
        <template #default="{ row }">
          <el-tag
            v-for="lid in row.labelIds ?? []"
            :key="lid"
            size="small"
            :color="labelMap[lid]?.color"
            effect="dark"
            class="label-chip"
          >
            {{ labelName(lid) }}
          </el-tag>
          <span
            v-if="!(row.labelIds ?? []).length"
            class="muted"
          >-</span>
        </template>
      </el-table-column>
      <!-- 所属服务集 (V32): processIds 批量反查回填; 加入服务集是低频管理动作, 日常巡检在「服务台账」 -->
      <el-table-column
        v-if="canViewTopo"
        label="所属服务集"
        min-width="150"
      >
        <template #default="{ row }">
          <el-tooltip
            v-if="topoMap[row.id as string]"
            :content="`所在集群：${topoMap[row.id as string].clusterNames.join('、') || '未指定集群'}`"
            placement="top"
          >
            <span>
              <el-tag
                size="small"
                effect="plain"
              >
                {{ topoMap[row.id as string].serviceName }}
              </el-tag>
              <el-tag
                v-if="!topoMap[row.id as string].clusterNames.length"
                size="small"
                type="warning"
                effect="plain"
              >
                未指定集群
              </el-tag>
            </span>
          </el-tooltip>
          <span
            v-else
            class="muted"
          >未加入</span>
        </template>
      </el-table-column>
      <!-- 当前版本 (发版域台账联动 SPEC §10.5): 该实例最新 SUCCESS 发版行的 to_version;
           无账本/回退至未登记 = 未登记灰字, 影子来源版本带「存量」tag (正式=纯版本号) -->
      <el-table-column
        v-if="canViewRelease"
        label="当前版本"
        width="130"
      >
        <template #default="{ row }">
          <template v-if="releaseMap[row.id as string]">
            <span>{{ releaseMap[row.id as string].version }}</span>
            <el-tag
              v-if="releaseMap[row.id as string].source && releaseMap[row.id as string].source !== 'UPLOADED'"
              size="small"
              type="warning"
              effect="plain"
              class="shadow-tag"
            >
              存量
            </el-tag>
          </template>
          <span
            v-else
            class="muted"
          >未登记</span>
        </template>
      </el-table-column>
      <el-table-column
        v-if="!batchMode"
        label="操作"
        width="228"
        fixed="right"
      >
        <template #default="{ row }">
          <div class="row-actions">
            <el-button
              type="primary"
              link
              @click="$router.push(`/process/detail/${row.id as string}`)"
            >
              详情
            </el-button>
            <!-- v4 (2026-10-26): 停止/重启 二级化 — 一级触发器就是"停止/重启",
                 二级项挂 kill 语义悬停解释; 选择后确认弹窗仍是第二道门。
                 与"更多"平级为独立触发器 (el-dropdown-menu 内不可嵌套 el-dropdown) -->
            <el-dropdown
              v-if="row.businessState === 'ACTIVE'"
              trigger="click"
              @command="(cmd) => onAction(cmd as ProcessAction, row as unknown as ProcessManagedVO)"
            >
              <el-button
                text
                aria-label="停止操作"
                class="row-more-btn"
              >
                停止<el-icon class="row-more-btn__icon">
                  <ArrowDown />
                </el-icon>
              </el-button>
              <template #dropdown>
                <el-dropdown-menu>
                  <el-dropdown-item command="stop">
                    <el-tooltip
                      :content="PROCESS_ACTION_HELP.gracefulStop"
                      placement="left"
                      :hide-after="0"
                    >
                      <span>优雅停止</span>
                    </el-tooltip>
                  </el-dropdown-item>
                  <el-dropdown-item command="force-stop">
                    <el-tooltip
                      :content="PROCESS_ACTION_HELP.forceStop"
                      placement="left"
                      :hide-after="0"
                    >
                      <span>强制停止</span>
                    </el-tooltip>
                  </el-dropdown-item>
                </el-dropdown-menu>
              </template>
            </el-dropdown>
            <el-dropdown
              v-if="row.businessState === 'ACTIVE' || row.businessState === 'READY'"
              trigger="click"
              @command="(cmd) => onAction(cmd as ProcessAction, row as unknown as ProcessManagedVO)"
            >
              <el-button
                text
                aria-label="重启操作"
                class="row-more-btn"
              >
                重启<el-icon class="row-more-btn__icon">
                  <ArrowDown />
                </el-icon>
              </el-button>
              <template #dropdown>
                <el-dropdown-menu>
                  <el-dropdown-item command="restart">
                    <el-tooltip
                      :content="PROCESS_ACTION_HELP.gracefulRestart"
                      placement="left"
                      :hide-after="0"
                    >
                      <span>优雅重启</span>
                    </el-tooltip>
                  </el-dropdown-item>
                  <el-dropdown-item command="force-restart">
                    <el-tooltip
                      :content="PROCESS_ACTION_HELP.forceRestart"
                      placement="left"
                      :hide-after="0"
                    >
                      <span>强制重启</span>
                    </el-tooltip>
                  </el-dropdown-item>
                </el-dropdown-menu>
              </template>
            </el-dropdown>
            <el-dropdown
              trigger="click"
              @command="(cmd) => onMoreCommand(cmd as string, row as unknown as ProcessManagedVO)"
            >
              <el-button
                text
                aria-label="更多操作"
                class="row-more-btn"
              >
                更多<el-icon class="row-more-btn__icon">
                  <ArrowDown />
                </el-icon>
              </el-button>
              <template #dropdown>
                <el-dropdown-menu>
                  <template v-if="canStart(row)">
                    <el-dropdown-item command="start">
                      启动
                    </el-dropdown-item>
                  </template>
                  <template v-if="row.businessState === 'ACTIVE'">
                    <el-dropdown-item command="health-check">
                      探活
                    </el-dropdown-item>
                  </template>
                  <template v-if="row.businessState === 'READY'">
                    <el-dropdown-item command="bind">
                      绑定 PID
                    </el-dropdown-item>
                  </template>
                  <template v-if="row.businessState === 'UNTRACKED'">
                    <el-dropdown-item command="tune-patterns">
                      调整特征
                    </el-dropdown-item>
                  </template>
                  <template v-else-if="row.businessState === 'FAILED'">
                    <!-- v3 强绑: FAILED 但进程实际还在时, 特征候选=1 可一步强绑恢复 (追踪乱后兜底) -->
                    <el-dropdown-item command="bind">
                      强绑恢复
                    </el-dropdown-item>
                  </template>
                  <!-- 服务台账 (V32): 行级只留「调整服务集」(改归属) — 加入走批量栏, 移出统一在台账详情页 -->
                  <el-dropdown-item
                    v-if="canOperateTopo && topoMap[row.id as string]"
                    command="topo-bind"
                    divided
                  >
                    调整服务集
                  </el-dropdown-item>
                  <el-dropdown-item
                    command="delete"
                    divided
                  >
                    删除
                  </el-dropdown-item>
                </el-dropdown-menu>
              </template>
            </el-dropdown>
          </div>
        </template>
      </el-table-column>
      <template #empty>
        <EmptyState />
      </template>
    </el-table>

    <div class="pagination">
      <el-pagination
        v-model:current-page="page.current"
        v-model:page-size="page.size"
        :total="total"
        :page-sizes="[10, 20, 50, 100]"
        layout="total, sizes, prev, pager, next"
        @size-change="reload"
        @current-change="reload"
      />
    </div>

    <!-- 批量模式底栏: 已选数 + 已选列表 + 提交 -->
    <div
      v-if="batchMode"
      class="batch-footer"
    >
      <span class="batch-footer__count">
        已选 <b>{{ batchStore.count }}</b> / {{ PROCESS_BATCH_MAX_ITEMS }}
        <template v-if="batchStore.count"> · {{ batchStore.hostCount }} 台主机</template>
      </span>
      <span
        v-if="!batchStore.currentOp"
        class="batch-footer__hint"
      >请先在上方点选一个操作</span>
      <div class="batch-footer__actions">
        <el-button
          v-if="canOperateTopo"
          :disabled="!batchStore.count"
          @click="gotoBindBatch('svc')"
        >
          加入服务集
        </el-button>
        <el-button
          v-if="canOperateTopo"
          :disabled="!batchStore.count"
          @click="gotoBindBatch('clu')"
        >
          加入集群
        </el-button>
        <el-tooltip
          content="按当前筛选条件（关键字/标签/主机/账号）把全部候选勾入已选，跨页生效；单批上限 100 条"
          placement="top"
        >
          <el-button
            :disabled="!batchStore.currentOp"
            :loading="loading"
            @click="selectAllFiltered"
          >
            全选筛选结果
          </el-button>
        </el-tooltip>
        <el-button
          :disabled="!batchStore.count"
          @click="drawerVisible = true"
        >
          已选列表
        </el-button>
        <el-button
          type="primary"
          :disabled="!batchStore.count || !batchStore.currentOp"
          @click="drawerVisible = true"
        >
          提交批量{{ currentMeta?.actionLabel ?? '操作' }}
        </el-button>
      </div>
    </div>
  </div>

  <!-- 已选抽屉 (跨页勾选的统一管理入口) -->
  <BatchSelectionDrawer
    v-model:visible="drawerVisible"
    :current-op="batchStore.currentOp ?? ''"
    :selections="batchStore.selectedList"
    :labels="labels"
    :submitting="submitting"
    @remove="batchStore.uncheck"
    @clear="batchStore.clear()"
    @submit="confirmVisible = true"
  />

  <!-- 批量确认弹窗 (参数区按 op 分派; 提交后端再做 as-of-now 状态门) -->
  <ProcessBatchConfirmDialog
    v-model:visible="confirmVisible"
    :op="batchStore.currentOp ?? ''"
    :count="batchStore.count"
    :host-count="batchStore.hostCount"
    :active-count="activeSelectedCount"
    :submitting="submitting"
    @confirm="onBatchSubmit"
  />

  <!-- 调整服务集 (单实例换归属; 加入走 /topo/bind-batch 批量页) -->
  <TopoBindDialog
    v-if="canViewTopo"
    v-model="topoBindVisible"
    :instance-id="topoBindInstance?.id ?? ''"
    :current-service-name="topoBindInstance?.serviceName ?? ''"
    @bound="loadTopoColumn"
  />
</template>

<script setup lang="ts">
import { computed, onMounted, reactive, ref, watch } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import { Plus, Search, Refresh, ArrowDown, QuestionFilled, Filter, Upload, Operation } from '@element-plus/icons-vue'
import { ElMessage } from 'element-plus'
import PageHeader from '@/components/common/PageHeader.vue'
import StatusChipBar from '@/components/common/StatusChipBar.vue'
import StatusTag from '@/components/common/StatusTag.vue'
import EmptyState from '@/components/common/EmptyState.vue'
import TimeDisplay from '@/components/common/TimeDisplay.vue'
import type { LabelMatchMode } from '@/types/api'
import { pageProcesses, deleteProcess, startProcess, stopProcess, restartProcess, healthCheckProcess, confirmBindProcess, getProcessStateCounts, submitBatchOp, type PortFilterMode, type ProcessBatchOp, type ProcessBatchSubmitVO, type ProcessManagedVO } from '@/api/process'
import { pageTopoInstances } from '@/api/topo'
import { getReleaseCurrentVersions, RELEASE_CURRENT_VERSIONS_CAP, type CurrentVersionVO } from '@/api/release'
import TopoBindDialog from '@/components/business/TopoBindDialog.vue'
import { useHostOptions, useProcessLabelOptions } from '@/composables/useOptions'
import { queryOptions, type AccountOptionAttrs } from '@/api/options'
import { PROCESS_BUSINESS_STATE, PROCESS_BUSINESS_STATE_META } from '@/constants/enums'
import { PROCESS_ACTION_HELP } from '@/constants/processActionHelp'
import { PROCESS_BATCH_MAX_ITEMS, PROCESS_BATCH_OP_META, isBatchCandidate, matchCountBadge } from '@/constants/processBatch'
import { useProcessBatchStore } from '@/stores/processBatch'
import { useAuthStore } from '@/stores/auth'
import { useErrorHandler } from '@/composables/useErrorHandler'
import { useSettingsStore } from '@/stores/settings'
import { formatDuration, formatUtc } from '@/utils/datetime'
import { isCancelError } from '@/utils/errors'
import { confirmDeleteWithKeyword } from '@/utils/deleteConfirm'
import ListeningPortChips from '@/components/business/ListeningPortChips.vue'
import ProcessBatchActionBar from './ProcessBatchActionBar.vue'
import BatchSelectionDrawer from './BatchSelectionDrawer.vue'
import ProcessBatchConfirmDialog from './ProcessBatchConfirmDialog.vue'
import {
  confirmStartProcess,
  confirmStopProcess,
  confirmRestartProcess,
  processProbeToast,
  DEBUG_LOG_NAME
} from '@/utils/processActionConfirm'

const { handle } = useErrorHandler()
const settings = useSettingsStore()
const router = useRouter()
const route = useRoute()
const auth = useAuthStore()
/** 服务拓扑列与操作 (V32): view 控列可见, operate 控行为可用 (后端每次独立复核);
 *  computed 跟随权限刷新 (对齐其余 topo 视图), 守卫 whenReady 保证 setup 时已水合 */
const canViewTopo = computed(() => auth.hasPermission('topology:view'))
const canOperateTopo = computed(() => auth.hasPermission('topology:operate'))
/** 发版域「当前版本」列 (SPEC §10.5 台账联动): view 即显列 (列是读, 写入口在发版域) */
const canViewRelease = computed(() => auth.hasPermission('release:view'))

/**
 * 状态统计条顺序 (关注优先序): 需要人操作的状态在前, 自动/正常的放后面 —
 * 元数据复用 PROCESS_BUSINESS_STATE_META, 这里只定顺序.
 */
const CHIP_STATE_META = {
  READY: PROCESS_BUSINESS_STATE_META.READY,
  UNTRACKED: PROCESS_BUSINESS_STATE_META.UNTRACKED,
  FAILED: PROCESS_BUSINESS_STATE_META.FAILED,
  ACTIVE: PROCESS_BUSINESS_STATE_META.ACTIVE,
  STOPPED: PROCESS_BUSINESS_STATE_META.STOPPED,
  DRAFT: PROCESS_BUSINESS_STATE_META.DRAFT
}

/** 全局状态分布 (不受关键字/标签等筛选影响); null = 加载中 */
const stateCounts = ref<Record<ProcessManagedVO['businessState'], number> | null>(null)

/** 静默刷新状态分布 (fire-and-forget, 失败不打扰列表主流程 — 下次 reload 会再试) */
async function loadStateCounts() {
  try {
    stateCounts.value = await getProcessStateCounts()
  } catch {
    /* 数量拉不到就保持上次值/'-', 不弹错 — 清单页主体是表格 */
  }
}

/** 点击统计 chip: 只切状态条件 (其他筛选不动), 回第一页立即生效; 再点已选 = 清空状态 */
function onChipSelect(key: string) {
  filter.businessState = key
  page.current = 1
  reload()
}

// ============== 批量模式 (2026-10-27, 冻结决策 #5: 页面状态不进路由, 刷新即退出) ==============

const batchStore = useProcessBatchStore()
/** 批量模式开关 — 组件内 ref, 不进路由 */
const batchMode = ref(false)
/** 已选抽屉 / 确认弹窗可见性 */
const drawerVisible = ref(false)
const confirmVisible = ref(false)
const submitting = ref(false)

/** ActionBar v-model 桥接: store 的 null ↔ 组件的 '' */
const currentOpModel = computed<ProcessBatchOp | ''>({
  get: () => batchStore.currentOp ?? '',
  set: (v) => batchStore.setOp(v === '' ? null : v)
})

const currentMeta = computed(() =>
  batchStore.currentOp ? PROCESS_BATCH_OP_META[batchStore.currentOp] : null
)

/** 已选中且处于运行中的数量 (确认弹窗危险面文案) */
const activeSelectedCount = computed(
  () => batchStore.selectedList.filter((s) => s.businessState === 'ACTIVE').length
)

/** 进入批量模式: 清空上次残留 + 回默认筛选, 列表按无操作状态拉全量 */
function enterBatchMode() {
  batchMode.value = true
  batchStore.enterBatchMode()
  filter.businessState = ''
  page.current = 1
  reload()
}

/** 退出批量模式 (与刷新等效) */
function exitBatchMode() {
  batchMode.value = false
  drawerVisible.value = false
  confirmVisible.value = false
  batchStore.exitBatchMode()
  filter.businessState = ''
  page.current = 1
  reload()
}

/** 切换操作: 已选集合按新操作候选矩阵裁剪 (store 内) + 列表按候选态重新拉取 */
watch(currentOpModel, () => {
  page.current = 1
  reload()
})

/**
 * 行是否为当前操作候选 (勾选可用性): 状态命中候选矩阵 + bind/start 要求包含特征
 * (无特征草稿行禁选 — 后端提交侧同样会 SKIP, 前端从源头杜绝).
 */
function isBatchCandidateRow(row: ProcessManagedVO): boolean {
  if (!batchStore.currentOp) return false
  return isBatchCandidate(batchStore.currentOp, row)
}

/** 候选外行的禁选原因 (tooltip) */
function candidateDisabledReason(row: ProcessManagedVO): string {
  if (!batchStore.currentOp) return '请先在上方点选一个操作'
  const meta = PROCESS_BATCH_OP_META[batchStore.currentOp]
  const stateOk = meta.candidateStates.includes(row.businessState)
  if (!stateOk) {
    return `${row.name}: 状态不支持批量${meta.actionLabel} (仅 ${meta.candidateStates.join('/')})`
  }
  return `${row.name}: 无包含特征 (无特征草稿), 无法批量${meta.actionLabel}`
}

// ---- 全选: 表头 checkbox = 本页候选三态; 底栏按钮 = 全选筛选结果 (跨页) ----

/** 当前页候选行 (行勾选可用性与 checkbox 列一致) */
const pageCandidates = computed(() =>
  rows.value.filter((r) => isBatchCandidateRow(r))
)

const pageSelectedCount = computed(
  () => pageCandidates.value.filter((r) => batchStore.isChecked(r.id as string)).length
)

const pageAllSelected = computed(
  () => pageCandidates.value.length > 0
    && pageSelectedCount.value === pageCandidates.value.length
)

const pageSomeSelected = computed(
  () => pageSelectedCount.value > 0 && !pageAllSelected.value
)

/** 表头全选: 勾选/取消当前页全部候选 (checkMany 走候选门 + 上限截断) */
function togglePageAll(checked: boolean) {
  if (checked) {
    const r = batchStore.checkMany(pageCandidates.value)
    if (r.added > 0 && batchStore.atLimit) {
      ElMessage.warning(`已达单批上限 ${PROCESS_BATCH_MAX_ITEMS} 条, 本页仅部分被勾选`)
    }
  } else {
    for (const r of pageCandidates.value) batchStore.uncheck(r.id as string)
  }
}

/**
 * 全选当前筛选结果 (跨页): 按当前筛选条件 + 当前操作候选态拉全量
 * (单批上限 100, size=100 分页拉取直到拉完或达到上限), 逐条走 checkMany.
 * 与 reload 同一套筛选参数 (关键字/标签/主机/账号), 已选行跳过不重复计.
 */
async function selectAllFiltered() {
  const op = batchStore.currentOp
  if (!op) {
    ElMessage.warning('请先在上方点选一个操作')
    return
  }
  loading.value = true
  try {
    const states = PROCESS_BATCH_OP_META[op].candidateStates
    const seen = new Set(batchStore.selectedIds)
    let added = 0
    let skippedState = 0
    let skippedPatterns = 0
    let current = 1
    let total = 0
    for (;;) {
      const r = await pageProcesses(
        { current, size: 100 },
        {
          keyword: filter.keyword || undefined,
          businessStates: states,
          hostId: filter.hostId || undefined,
          accountId: filter.accountId || undefined,
          labelIds: filter.labelIds.length ? filter.labelIds : undefined,
          labelMatch: filter.labelIds.length >= 2 ? filter.labelMatch : undefined
        }
      )
      total = r.total
      const fresh = r.records.filter((row) => {
        if (seen.has(row.id as string)) return false
        seen.add(row.id as string)
        return true
      })
      const part = batchStore.checkMany(fresh)
      added += part.added
      skippedState += part.skippedState
      skippedPatterns += part.skippedPatterns
      // 拉完 / 上限截断 / 防御性页数兜底
      if (current * 100 >= r.total || batchStore.atLimit || current >= 10) break
      current++
    }
    const skippedTotal = skippedState + skippedPatterns
    if (added === 0) {
      ElMessage.warning(`筛选结果中没有可批量${PROCESS_BATCH_OP_META[op].actionLabel}的候选`
        + (skippedTotal ? `（${skippedTotal} 条状态不支持或无特征）` : ''))
      return
    }
    let msg = `已勾选 ${added} 个候选`
    if (skippedTotal > 0) {
      msg += `；${skippedTotal} 条因状态不支持或无包含特征被跳过`
    }
    if (batchStore.atLimit) {
      msg += `；已达单批上限 ${PROCESS_BATCH_MAX_ITEMS} 条（筛选结果共 ${total} 条）`
    }
    ElMessage.success(msg)
  } catch (e) {
    handle(e)
  } finally {
    loading.value = false
  }
}

/** 确认弹窗提交 — 参数按 op 组装请求体, 提交后按结果分派展示 */
async function onBatchSubmit(params: { force: boolean; reviveWatchSeconds?: number; debug: boolean }) {
  const op = batchStore.currentOp
  if (!op || !batchStore.count) return
  // 单批上限双保险 (store 已截断, 防御性兜底)
  if (batchStore.count > PROCESS_BATCH_MAX_ITEMS) {
    ElMessage.warning(`单批最多 ${PROCESS_BATCH_MAX_ITEMS} 条, 当前 ${batchStore.count} 条`)
    return
  }
  submitting.value = true
  try {
    const r: ProcessBatchSubmitVO = await submitBatchOp(op, batchStore.selectedIds, {
      force: params.force,
      ...(params.reviveWatchSeconds !== undefined
        ? { reviveWatchSeconds: params.reviveWatchSeconds }
        : {}),
      debug: params.debug
    })
    confirmVisible.value = false
    drawerVisible.value = false
    // 部分 skipped → 显式告知 (后端 as-of-now 状态门剔除的条目)
    if (r.skipped.length > 0) {
      const detail = r.skipped
        .slice(0, 3)
        .map((s) => `${s.name ?? s.processId}（${s.reason}）`)
        .join('、')
      ElMessage.warning(
        `已提交批量任务，其中 ${r.skipped.length} 条被跳过: ${detail}` +
          (r.skipped.length > 3 ? ' 等' : '')
      )
    } else {
      ElMessage.success(`已提交批量任务: ${r.task.id}`)
    }
    // 提交成功 → 退出批量模式, 跳任务详情 (模式 A: 一个 task 装 N item)
    exitBatchMode()
    await router.push({ path: `/task/${r.task.id}`, query: { from: 'process-batch' } })
  } catch (e) {
    // 全部不合格 → 后端 400 (message 含明细); 弹窗保持打开供用户调整
    if (!isCancelError(e)) handle(e)
  } finally {
    submitting.value = false
  }
}


const loading = ref(false)
const rows = ref<ProcessManagedVO[]>([])
const total = ref(0)
const page = reactive({ current: 1, size: 10 })
const filter = reactive<{
  keyword: string
  businessState: string
  hostId: string
  accountId: string
  labelIds: string[]
  labelMatch: LabelMatchMode
  /** 监听端口筛选: '' = 不筛, 其余见 PortFilterMode 口径 */
  portFilter: '' | PortFilterMode
  /** portFilter=eq 时的端口号输入 (字符串态, reload 时归一化校验) */
  portNumber: string
}>({
  keyword: '',
  businessState: '',
  hostId: '',
  accountId: '',
  labelIds: [],
  labelMatch: 'ALL',
  portFilter: '',
  portNumber: ''
})

/**
 * 主机候选 id→IP 映射 — OPTIONS 通道 scope=COLLECTABLE (SPEC_OPTION_CHANNEL §5.2; 含 FAILED:
 * 采集失败的主机其纳管记录仍在, 若用 ENABLED 会漏掉它们, 映射未命中后兜底渲染 hostId 给用户看);
 * 投影 ip←label
 */
const { items: hostItems } = useHostOptions('COLLECTABLE')
const hosts = computed(() => hostItems.value.map((h) => ({ id: h.id, ip: h.label })))

/**
 * 「已运行」列远程排序状态 (2026-10-27): '' = 未排序 (默认 update_time DESC)。
 * 服务端分页 ⇒ 排序必须发后端 (前端本地排只能排当前页, 翻页即穿帮)。
 * 独立 ref 不混进 filter — 排序是"视图序"不是筛选条件, 切排序/翻页
 * 都不碰 filter 对象, 「排序时筛选保持不清」因此天然成立。
 */
const uptimeSort = ref<'' | 'desc' | 'asc'>('')

/** el-table sort-change → 记录排序 + 回第 1 页 + 重查; 第三态 null = 取消排序回默认 */
function onSortChange(ctx: { prop: string | null; order: 'ascending' | 'descending' | null }) {
  if (ctx.prop !== 'uptime') return
  uptimeSort.value =
    ctx.order === 'descending' ? 'desc' : ctx.order === 'ascending' ? 'asc' : ''
  page.current = 1
  reload()
}
/** 空态文案: 标签多选时点破 ALL/ANY 语义, 防止"以为没数据" */
const emptyText = computed(() => {
  if (filter.labelIds.length >= 2) {
    return filter.labelMatch === 'ALL' ? '无同时含全部所选标签的服务' : '无含任一所选标签的服务'
  }
  return '暂无数据'
})

// ============== 启动账号筛选: keyword 远程搜索 (2026-11-13) ==============
// 全量账号字典已被 options 通道 CAP=1000 截断 (生产 1006), 弃本地全量下拉;
// 候选按输入远程查, 已选值并入候选保证回显 label 不丢
const accountCandidates = ref<{ id: string; label: string; subLabel?: string }[]>([])
const accountCandidatesLoading = ref(false)

/** el-select remote-method: username / ip 模糊搜账号候选 (展示截 50 — 注意不能传 size,
 *  通道契约「page/size 任一即分页」会把响应翻成 PageResult, TS 重载只认 page 是个坑) */
async function searchAccountCandidates(query: string) {
  accountCandidatesLoading.value = true
  try {
    const kw = query.trim()
    const items = await queryOptions<AccountOptionAttrs>('account', kw ? { keyword: kw } : {})
    const fetched = items
      .slice(0, 50)
      .map((a) => ({ id: a.id, label: a.label, subLabel: a.subLabel ?? undefined }))
    // 已选值并入候选 — 否则换搜索词后选中项消失, el-select 回显成裸 id
    const selectedId = filter.accountId
    const selected = selectedId ? fetched.find((a) => a.id === selectedId) : undefined
    if (selectedId && !selected) {
      const hit = await queryOptions<AccountOptionAttrs>('account', { ids: [selectedId] }).catch(() => [])
      for (const h of hit) fetched.unshift({ id: h.id, label: h.label, subLabel: h.subLabel ?? undefined })
    }
    accountCandidates.value = fetched
  } catch {
    accountCandidates.value = []
  } finally {
    accountCandidatesLoading.value = false
  }
}

/** 清空筛选: 候选同步清空, 下次聚焦重新搜索 */
function onAccountFilterClear() {
  accountCandidates.value = []
  void searchAccountCandidates('')
}

/** 服务标签字典 (id → 标签对象), 供列表标签列展示 — OPTIONS 通道投影 (labelName←label / color←attrs.color) */
const { items: processLabelItems } = useProcessLabelOptions()
const labels = computed(() =>
  processLabelItems.value.map((l) => ({ id: l.id, labelName: l.label, color: l.attrs.color ?? undefined }))
)
const labelMap = computed(() => {
  const m: Record<string, (typeof labels.value)[number]> = {}
  for (const l of labels.value) m[l.id] = l
  return m
})
function labelName(id: string): string {
  return labelMap.value[id]?.labelName ?? id
}

/** DRAFT / STOPPED / FAILED / UNTRACKED(追踪丢失, 转移与 DRAFT 一致) 可启动 (READY 走重启); 参数放宽到最小形状, 兼容 el-table 行 */
function canStart(row: { businessState?: ProcessManagedVO['businessState'] }): boolean {
  return (
    row.businessState === PROCESS_BUSINESS_STATE.DRAFT ||
    row.businessState === PROCESS_BUSINESS_STATE.STOPPED ||
    row.businessState === PROCESS_BUSINESS_STATE.FAILED ||
    row.businessState === PROCESS_BUSINESS_STATE.UNTRACKED
  )
}

/** 端口筛选参数归一化 (2026-11-10): '' = 不筛 (空对象); EQ 校验 1-65535 整数,
 *  非法返回 null (调用方拦截本次查询并提示); 值即后端枚举常量 (大写, Spring 精确名转换) */
function portFilterParams(): { portFilter?: PortFilterMode; port?: number } | null {
  if (!filter.portFilter) return {}
  if (filter.portFilter !== 'EQ') return { portFilter: filter.portFilter }
  const raw = filter.portNumber.trim()
  const n = Number(raw)
  if (!/^\d+$/.test(raw) || n < 1 || n > 65535) return null
  return { portFilter: 'EQ', port: n }
}

async function reload() {
  loading.value = true
  try {
    // 批量模式 + 已选操作: 列表按该操作候选态过滤 (businessStates IN 查询 —
    // 分页场景不能前端过滤; 未选操作时拉全量). 用户自己的状态下拉在批量模式让位.
    const batchStates =
      batchMode.value && batchStore.currentOp
        ? PROCESS_BATCH_OP_META[batchStore.currentOp].candidateStates
        : undefined
    // 端口筛选: eq 需合法端口号, 非法拦截本次查询 (主行筛选按「查询」/回车生效)
    const portParams = portFilterParams()
    if (portParams === null) {
      ElMessage.warning('请输入 1-65535 的端口号')
      return
    }
    const r = await pageProcesses(
      {
        current: page.current,
        size: page.size,
        // 已运行远程排序: 语义键 "uptime" (后端语义白名单 + PageQuery 字符归一化);
        // 未排序不带参数 = 后端默认 update_time DESC
        ...(uptimeSort.value
          ? { orderBy: 'uptime', asc: uptimeSort.value === 'asc' }
          : {})
      },
      {
        keyword: filter.keyword || undefined,
        businessState:
          !batchStates && filter.businessState
            ? (filter.businessState as ProcessManagedVO['businessState'])
            : undefined,
        businessStates: batchStates,
        hostId: filter.hostId || undefined,
        accountId: filter.accountId || undefined,
        labelIds: filter.labelIds.length ? filter.labelIds : undefined,
        labelMatch: filter.labelIds.length >= 2 ? filter.labelMatch : undefined,
        ...portParams
      }
    )
    rows.value = r.records
    total.value = r.total
    // 服务拓扑列回填: 本页一次 processIds 批量反查 (拓扑域 owns 读, 进程域不动)
    void loadTopoColumn()
    // 发版域「当前版本」列回填: 同一拓扑列生命周期 (分页/筛选变化随 reload 重查)
    void loadReleaseColumn()
  } catch (e) {
    handle(e)
  } finally {
    loading.value = false
    // 每次列表查询后顺带静默刷新状态分布 — 启停/删除/探活等会改变状态分布,
    // 在 reload 出口统一挂钩即可覆盖全部触发路径 (含进入页面)
    loadStateCounts()
  }
}

/** 已启用的高级筛选数量 (更多筛选按钮计数): 部署主机 / 启动账号 */
const advancedCount = computed(() => [filter.hostId, filter.accountId].filter(Boolean).length)

// ============ 服务拓扑 (V32): 所属服务集列 + 加入/调整/移出操作 ============

/** processId → 绑定摘要; 未出现的 key = 未加入服务集 */
const topoMap = ref<Record<string, { instanceId: string; serviceName: string; clusterNames: string[] }>>({})

/** 反查序号: 快速翻页/切筛选时丢弃过期响应 (fire-and-forget 的乱序保护) */
let topoColumnSeq = 0

async function loadTopoColumn() {
  const seq = ++topoColumnSeq
  if (!canViewTopo.value || !rows.value.length) {
    topoMap.value = {}
    return
  }
  try {
    const ids = rows.value.map((r) => r.id as string)
    const r = await pageTopoInstances({ current: 1, size: 200 }, { processIds: ids, bound: true })
    if (seq !== topoColumnSeq) return // 已有更新的反查在途/完成, 本次响应作废
    const m: typeof topoMap.value = {}
    for (const it of r.records ?? []) {
      if (it.processId) m[it.processId] = { instanceId: it.id!, serviceName: it.serviceName ?? '', clusterNames: it.clusterNames ?? [] }
    }
    topoMap.value = m
  } catch (e) {
    if (seq === topoColumnSeq) handle(e) // 过期请求的错误不弹 (避免双重报错)
  }
}

/** processId → 当前版本 (该实例最新 SUCCESS 发版行的 to_version); 未出现的 key = 未登记 */
const releaseMap = ref<Record<string, CurrentVersionVO>>({})

/** 反查序号: 快速翻页/切筛选时丢弃过期响应 (loadTopoColumn 同款乱序保护) */
let releaseColumnSeq = 0

/** 发版域「当前版本」列 (SPEC §10.5 台账联动): 照抄 loadTopoColumn 模式 —
 *  本页数据就绪后一次批量反查; 失败静默降级空列 (整列「未登记」, 不打扰列表主流程);
 *  单页行数上限 100 < RELEASE_CURRENT_VERSIONS_CAP(200), 不会触发后端 cap 拒绝 */
async function loadReleaseColumn() {
  const seq = ++releaseColumnSeq
  if (!canViewRelease.value || !rows.value.length) {
    releaseMap.value = {}
    return
  }
  try {
    const ids = rows.value.slice(0, RELEASE_CURRENT_VERSIONS_CAP).map((r) => r.id as string)
    const m = await getReleaseCurrentVersions(ids)
    if (seq !== releaseColumnSeq) return // 已有更新的反查在途/完成, 本次响应作废
    releaseMap.value = m ?? {}
  } catch {
    if (seq === releaseColumnSeq) releaseMap.value = {} // 静默降级, 不弹错
  }
}

const topoBindVisible = ref(false)
const topoBindInstance = ref<{ id: string; serviceName: string } | null>(null)

/** 已绑 → 调整弹窗 (单实例改归属); 加入/移出已收敛: 加入=批量栏, 移出=台账详情页 */
function openTopoBind(row: ProcessManagedVO) {
  const t = topoMap.value[row.id as string]
  if (!t) return
  topoBindInstance.value = { id: t.instanceId, serviceName: t.serviceName }
  topoBindVisible.value = true
}

/** 跳批量加入页 (两动作拆分); 勾选经 sessionStorage 跨页携带 (纳管 id) */
function gotoBindBatch(mode: 'svc' | 'clu', ids?: string[]) {
  const carried = ids ?? [...batchStore.selectedIds]
  sessionStorage.setItem('topo-bind-batch-ids', JSON.stringify(carried))
  router.push({ path: '/topo/bind-batch', query: { mode, from: 'process' } })
}

/** 更多菜单命令分流: topo-bind 走拓扑域, 其余照旧走进程动作层 */
function onMoreCommand(cmd: string, row: ProcessManagedVO) {
  if (cmd === 'topo-bind') openTopoBind(row)
  else void onAction(cmd as ProcessAction, row)
}

/** 清空高级筛选并重查 (与「重置」行为对齐: 清完立刻生效) */
function clearAdvanced() {
  filter.hostId = ''
  filter.accountId = ''
  page.current = 1
  reload()
}

function resetFilter() {
  filter.keyword = ''
  filter.businessState = ''
  filter.hostId = ''
  filter.accountId = ''
  filter.labelIds = []
  filter.labelMatch = 'ALL'
  filter.portFilter = ''
  filter.portNumber = ''
  uptimeSort.value = '' // 重置 = 回初始视图, 排序一并取消
  page.current = 1
  reload()
}

type ProcessAction = 'start' | 'stop' | 'force-stop' | 'restart' | 'force-restart' | 'health-check' | 'bind' | 'tune-patterns' | 'delete'

async function onAction(action: ProcessAction, row: ProcessManagedVO) {
  const id = row.id as string
  try {
    if (action === 'start') {
      // 启动确认 (正常 / 调试二选一) — 与详情页共用同一确认层 (2026-09-14 对齐:
      // 此前列表页为裸提交, 既无确认也无法发起调试启动)
      const c = await confirmStartProcess(row)
      if (!c.confirmed) return
      const r = await startProcess(id, c.debug)
      ElMessage.success(c.debug
        ? `已提交调试启动任务: ${r.id} — 失败时可在部署目录 ${DEBUG_LOG_NAME} 查看输出`
        : `已提交启动任务: ${r.id}`)
      router.push({ path: `/task/${r.id}`, query: { from: 'process-list' } })
      return
    } else if (action === 'stop') {
      // 停止确认: 读 execStop 展示真实策略 (配了自定义停止命令时不再谎报"默认策略") + 观察窗 radio
      const c = await confirmStopProcess(row)
      if (!c.confirmed) return
      const r = await stopProcess(id, false, c.reviveWatchSeconds)
      ElMessage.success(`已提交停止任务: ${r.id}`)
      router.push({ path: `/task/${r.id}`, query: { from: 'process-list' } })
      return
    } else if (action === 'force-stop') {
      // 强制停止走同一确认层 (危险语义由标题 + 确认按钮 + "不等待退出通知" 文案承担)
      const c = await confirmStopProcess(row, { force: true })
      if (!c.confirmed) return
      const r = await stopProcess(id, true, c.reviveWatchSeconds)
      ElMessage.success(`已提交强制停止任务: ${r.id}`)
      router.push({ path: `/task/${r.id}`, query: { from: 'process-list' } })
      return
    } else if (action === 'restart') {
      // 重启确认 (先停后启 + 服务中断提示) — 与详情页一致 (此前列表页一点即提交)
      const ok = await confirmRestartProcess(row)
      if (!ok) return
      const r = await restartProcess(id)
      ElMessage.success(`已提交重启任务: ${r.id}`)
      router.push({ path: `/task/${r.id}`, query: { from: 'process-list' } })
      return
    } else if (action === 'force-restart') {
      // v4 强制重启: 停止阶段 kill -9 — 确认弹窗策略行同步讲清破坏性
      const ok = await confirmRestartProcess(row, { force: true })
      if (!ok) return
      const r = await restartProcess(id, false, true)
      ElMessage.success(`已提交强制重启任务: ${r.id}`)
      router.push({ path: `/task/${r.id}`, query: { from: 'process-list' } })
      return
    } else if (action === 'health-check') {
      // 同步探活: 返回探活状态并刷新列表 (停止后长尾复活由探活收敛 — 用户点这里确认最新状态)
      // toast 类型/文案由共享层判定 — 失败走 warning (2026-09-14 与详情页收敛: 此前失败也发 success)
      const r = await healthCheckProcess(id)
      ElMessage(processProbeToast({ status: r.status, message: r.message }))
      reload()
      return
    } else if (action === 'bind') {
      // 同步 confirm-bind (v3 强绑): 服务端再匹候选=1 才绑 PID → ACTIVE;
      // ACTIVE 命中同 PID 幂等 noop=true (info 提示, 不落库); message 后端生成直接展示
      const r = await confirmBindProcess(id)
      if (r.noop) {
        ElMessage.info(r.message)
      } else {
        ElMessage.success(r.message)
        reload()
      }
    } else if (action === 'tune-patterns') {
      // UNTRACKED (候选=N): 跳详情页, 引导卡 + 特征匹配对话框引导调整特征使候选唯一
      router.push(`/process/detail/${id}`)
      return
    } else {
      // delete (v4: 任何状态可强制删除; GitHub 式输入「删除」确认, ACTIVE 提示孤儿语义)
      const active = row.businessState === 'ACTIVE'
      const ok = await confirmDeleteWithKeyword({
        title: active ? '强制删除纳管' : '删除纳管',
        message: `删除纳管 ${row.name} 后无法恢复，平台将不再管理该服务。`
          + (active ? '当前进程仍在运行，强制删除后平台不再接管，进程不会被自动停止。' : '')
      })
      if (!ok) return
      await deleteProcess(id)
      ElMessage.success('已删除')
    }
    reload()
  } catch (e) {
    // 停止/删除确认弹窗的取消已在分支内消化 (confirmed=false 提前 return);
    // 这里兜 API 错误弹 toast + 防御性取消识别
    if (!isCancelError(e)) handle(e)
  }
}

onMounted(() => {
  // 支持外部深链预填关键字 (服务拓扑页「在通用服务清单查看」跳转): /process/list?keyword=xxx
  if (typeof route.query.keyword === 'string' && route.query.keyword) {
    filter.keyword = route.query.keyword
  }
  // 表格数据自含 username/hostIp (2026-11-13 VO 直带) — 立即拉, 无需等任何映射字典
  reload()
  // 启动账号筛选候选首屏预拉一批 (remote select 聚焦即有列表; 输入后按 keyword 重查)
  void searchAccountCandidates('')
})
</script>

<style scoped>
/* 批量模式底栏: 已选数 + 已选列表 + 提交 (2026-10-27) */
.batch-footer {
  display: flex;
  align-items: center;
  gap: 12px;
  margin-top: 12px;
  padding: 10px 16px;
  border: 1px solid var(--el-color-primary-light-7);
  border-radius: 6px;
  background: var(--el-color-primary-light-9);
}

.batch-footer__count {
  font-size: 13px;
  color: var(--el-text-color-primary);
}

.batch-footer__count b {
  font-weight: 600;
}

.batch-footer__hint {
  font-size: 12px;
  color: var(--el-text-color-secondary);
}

.batch-footer__actions {
  margin-left: auto;
  display: flex;
  gap: 8px;
}

/* 筛选条布局与 label 颜色走全局 .filter-bar--advanced / .filter-bar (index.scss), 不在此处覆盖 */

/* 标签筛选: 多选下拉 + 全部/任一 语义开关 */
.label-filter {
  display: inline-flex;
  gap: 8px;
  align-items: center;
}

/* 监听端口筛选: 下拉 + (eq 时的) 端口号输入, 同排组合 */
.port-filter {
  display: inline-flex;
  gap: 8px;
  align-items: center;
}

.row-actions {
  display: inline-flex;
  align-items: center;
  gap: var(--sp-space-2);
}

.row-more-btn {
  display: inline-flex;
  align-items: center;
  padding: 4px 6px;
  font-size: var(--sp-font-size-sm);
  color: var(--sp-text-secondary);
}

.row-more-btn:hover {
  color: var(--sp-brand-primary);
}

.row-more-btn__icon {
  margin-left: 2px;
  font-size: 10px;
}

.muted {
  color: var(--sp-text-muted);
}

/* 当前版本列「存量」影子 tag 与版本号的间距 */
.shadow-tag {
  margin-left: 4px;
}

/* 表头术语解释: label + ? 图标 (与详情页 .desc-label 同模式, 用于区分「最近探活」与「已运行」) */
.th-hint {
  display: inline-flex;
  align-items: center;
  gap: 2px;
  cursor: help;
}

.th-hint__icon {
  font-size: 12px;
  color: var(--sp-text-muted);
}

/* 可排序列 (已运行): 术语提示与排序箭头共存 — 右侧留出箭头位避免贴死 */
.sortable-hint {
  margin-right: 4px;
}

.label-chip {
  margin-right: 4px;
  margin-bottom: 2px;
  color: var(--sp-surface-raised);
  border: 0;
}

/* 状态列: 状态 tag + 候选角标 + DEBUG 徽标横排 */
.state-cell {
  display: inline-flex;
  align-items: center;
  gap: 6px;
}

/* 候选角标 — 弱化的枚举值小 tag (plain), 与状态 tag 同排不抢视觉 */
.match-count-badge {
  font-size: 11px;
  padding: 0 5px;
  height: 18px;
  line-height: 16px;
}
</style>
