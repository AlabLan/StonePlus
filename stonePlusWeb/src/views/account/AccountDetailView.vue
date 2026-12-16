<template>
  <PageHeader
    :title="account?.username || 'SSH账号详情'"
    :subtitle="account?.ip"
  >
    <template #actions>
      <el-space
        wrap
        :size="8"
        class="header-actions"
      >
        <!-- ===== 常驻按钮 (用户频率 Top2, 点击即执行) ===== -->
        <el-button
          type="primary"
          :icon="Connection"
          :loading="checking"
          @click="onCheck"
        >
          登录校验
        </el-button>
        <el-button
          :icon="Key"
          :loading="queryingPassword"
          @click="onQueryPassword"
        >
          查看密码
        </el-button>

        <!-- ===== 二级菜单 ①: 会向主机发起 SSH 请求的动作, 菜单内按使用频率排序 =====
             与"平台 CRUD"严格区分 —— 用户在改密场景反馈的核心困惑就是"动没动主机"分不清,
             按这条边界分菜单, 菜单名本身就是答案; 修改密码虽低频但高危, 红字置底防误触 -->
        <el-dropdown
          trigger="click"
          @command="onMoreAction"
        >
          <el-button :icon="Connection">
            SSH 操作
          </el-button>
          <template #dropdown>
            <el-dropdown-menu>
              <el-dropdown-item
                command="expire"
                :icon="Timer"
                :disabled="!account"
              >
                过期时间查询
              </el-dropdown-item>
              <el-dropdown-item
                command="resetExpiry"
                :icon="RefreshRight"
                :disabled="!account"
              >
                密码延期
              </el-dropdown-item>
              <template v-if="canOpenTerminal">
                <el-dropdown-item
                  command="terminal"
                  :icon="Monitor"
                  divided
                >
                  远程终端
                </el-dropdown-item>
                <el-dropdown-item
                  command="fileManager"
                  :icon="FolderOpened"
                >
                  文件管理
                </el-dropdown-item>
              </template>
              <el-dropdown-item
                v-if="canChangePassword"
                command="changePassword"
                :icon="Key"
                divided
                class="danger-action"
              >
                修改密码
              </el-dropdown-item>
            </el-dropdown-menu>
          </template>
        </el-dropdown>

        <!-- ===== 二级菜单 ②: 纯平台记录读写 (不碰主机) ===== -->
        <el-dropdown
          trigger="click"
          @command="onMoreAction"
        >
          <el-button :icon="MoreFilled">
            平台管理
          </el-button>
          <template #dropdown>
            <el-dropdown-menu>
              <el-dropdown-item
                command="edit"
                :disabled="!account"
              >
                编辑账号
              </el-dropdown-item>
              <el-dropdown-item
                command="delete"
                divided
                class="danger-action"
              >
                删除账号
              </el-dropdown-item>
            </el-dropdown-menu>
          </template>
        </el-dropdown>
      </el-space>
    </template>
  </PageHeader>

  <div
    v-loading="loading"
    class="page-body"
  >
    <template v-if="account">
      <el-tabs v-model="activeTab">
        <!-- ========== 基本信息 ========== -->
        <el-tab-pane
          label="基本信息"
          name="basic"
        >
          <el-descriptions
            :column="3"
            border
          >
            <el-descriptions-item label="用户名">
              {{ account.username }}
            </el-descriptions-item>
            <el-descriptions-item label="账号类型">
              <StatusTag
                :value="account.accountType"
                :meta-map="ACCOUNT_TYPE_META"
              />
            </el-descriptions-item>
            <el-descriptions-item label="创建时间">
              {{ formatUtc(account.createTime, settings.timezone) }}
            </el-descriptions-item>
            <el-descriptions-item label="所属主机">
              <el-link
                type="primary"
                @click="$router.push(`/host/detail/${account.hostId}`)"
              >
                {{ account.ip }}
              </el-link>
              <span
                class="muted"
                style="margin-left: 6px"
              >{{ account.hostname || '-' }}</span>
            </el-descriptions-item>
            <el-descriptions-item label="操作系统">
              {{ account.osType || '-' }}
            </el-descriptions-item>
            <el-descriptions-item label="主机状态">
              <StatusTag
                v-if="account.hostStatus"
                :value="account.hostStatus"
                :meta-map="HOST_STATUS_META"
              />
              <span
                v-else
                class="muted"
              >-</span>
            </el-descriptions-item>
            <el-descriptions-item
              label="最近 SSH账号登录校验"
              :span="3"
            >
              <AccountCheckStatus :account="account" />
              <span
                v-if="account.lastCheckTime"
                class="muted"
                style="margin-left: 8px"
              >
                {{ formatUtc(account.lastCheckTime, settings.timezone) }}
              </span>
            </el-descriptions-item>
            <el-descriptions-item
              label="密码过期时间"
              :span="3"
            >
              <template v-if="account.passwordExpireTime">
                {{ formatUtc(account.passwordExpireTime, settings.timezone) }}
                <el-tag
                  v-if="account.passwordExpirePending"
                  type="warning"
                  effect="plain"
                  size="small"
                  style="margin-left: 6px"
                >
                  同步中
                </el-tag>
              </template>
              <el-tag
                v-else-if="account.passwordExpirePending"
                type="warning"
                effect="plain"
                size="small"
              >
                待同步
              </el-tag>
              <el-tag
                v-else
                type="success"
                effect="plain"
                size="small"
              >
                永不过期
              </el-tag>
            </el-descriptions-item>
            <el-descriptions-item
              label="标签"
              :span="3"
            >
              <template v-if="(account.labelIds ?? []).length">
                <el-tag
                  v-for="lid in account.labelIds"
                  :key="lid"
                  size="small"
                  :color="labelsMap[lid]?.color"
                  effect="dark"
                  class="label-chip"
                  style="margin-right: 6px"
                >
                  {{ labelsMap[lid]?.labelName ?? lid }}
                </el-tag>
              </template>
              <span
                v-else
                class="muted"
              >未打标签</span>
            </el-descriptions-item>
          </el-descriptions>
        </el-tab-pane>

        <!-- ========== 操作历史 ========== -->
        <el-tab-pane
          label="操作历史"
          name="history"
        >
          <!-- 顶部摘要: 最近一次 SSH账号登录校验 + 最近一次过期时间查询 + 最近一次 SSH账号密码延期 -->
          <section class="history-summary history-summary--3col">
            <article class="summary-card">
              <div class="summary-card__head">
                <span class="summary-card__label">最近 SSH账号登录校验</span>
                <StatusTag
                  v-if="latestCheck?.result"
                  :value="latestCheck.result"
                  :meta-map="CHECK_RESULT_META"
                />
                <span
                  v-else
                  class="muted"
                >无记录</span>
              </div>
              <div class="summary-card__body">
                <span
                  v-if="latestCheck"
                  class="text-mono"
                >
                  {{ formatUtc(latestCheck.checkTime, settings.timezone) }}
                </span>
                <span
                  v-else
                  class="muted"
                >尚未执行</span>
              </div>
              <div
                v-if="latestCheck?.category"
                class="summary-card__foot"
              >
                分类: <el-tag
                  size="small"
                  :type="FAILURE_CATEGORY_META[latestCheck.category as FailureCategory]?.tagType ?? 'info'"
                  effect="plain"
                >
                  {{ FAILURE_CATEGORY_META[latestCheck.category as FailureCategory]?.label ?? latestCheck.category }}
                </el-tag>
              </div>
            </article>

            <article class="summary-card">
              <div class="summary-card__head">
                <span class="summary-card__label">最近 SSH账号过期时间查询</span>
                <StatusTag
                  v-if="latestExpire?.result"
                  :value="latestExpire.result"
                  :meta-map="CHECK_RESULT_META"
                />
                <span
                  v-else
                  class="muted"
                >无记录</span>
              </div>
              <div class="summary-card__body">
                <span
                  v-if="latestExpire?.expireTime"
                  class="text-mono"
                >
                  {{ formatUtc(latestExpire.expireTime, settings.timezone) }}
                </span>
                <span
                  v-else-if="latestExpire?.result === 'SUCCESS'"
                  class="muted"
                >永不过期</span>
                <span
                  v-else
                  class="muted"
                >尚未查询</span>
              </div>
              <div
                v-if="latestExpire"
                class="summary-card__foot"
              >
                查询时间: <span class="muted text-mono">{{ formatUtc(latestExpire.checkTime, settings.timezone) }}</span>
              </div>
            </article>

            <article class="summary-card">
              <div class="summary-card__head">
                <span class="summary-card__label">最近 SSH账号密码延期</span>
                <StatusTag
                  v-if="latestResetExpiry?.result"
                  :value="latestResetExpiry.result"
                  :meta-map="CHECK_RESULT_META"
                />
                <span
                  v-else
                  class="muted"
                >无记录</span>
              </div>
              <div class="summary-card__body">
                <template v-if="latestResetExpiry">
                  <div class="reset-before-after">
                    <span class="muted">前</span>
                    <span class="text-mono">
                      <template v-if="latestResetExpiry.beforeNeverExpire">
                        <el-tag
                          size="small"
                          type="success"
                          effect="plain"
                        >永不过期</el-tag>
                      </template>
                      <template v-else-if="latestResetExpiry.beforeExpireTime">
                        {{ formatUtc(latestResetExpiry.beforeExpireTime, settings.timezone) }}
                      </template>
                      <template v-else>
                        <span class="muted">-</span>
                      </template>
                    </span>
                    <span class="reset-arrow">→</span>
                    <span class="muted">后</span>
                    <span class="text-mono">
                      <template v-if="latestResetExpiry.afterNeverExpire">
                        <el-tag
                          size="small"
                          type="success"
                          effect="plain"
                        >永不过期</el-tag>
                      </template>
                      <template v-else-if="latestResetExpiry.afterExpireTime">
                        {{ formatUtc(latestResetExpiry.afterExpireTime, settings.timezone) }}
                      </template>
                      <template v-else>
                        <span class="muted">待回填</span>
                      </template>
                    </span>
                  </div>
                </template>
                <span
                  v-else
                  class="muted"
                >尚未延期</span>
              </div>
              <div
                v-if="latestResetExpiry?.strategy || latestResetExpiry?.executorAccountId"
                class="summary-card__foot"
              >
                <span v-if="latestResetExpiry.strategy">
                  策略: <el-tag
                    size="small"
                    type="info"
                  >{{ latestResetExpiry.strategy }}</el-tag>
                </span>
                <span
                  v-if="latestResetExpiry.executorAccountId"
                  style="margin-left: 8px"
                >
                  执行: <el-link
                    type="primary"
                    size="small"
                    @click="$router.push(`/account/detail/${latestResetExpiry.executorAccountId}`)"
                  >
                    {{ latestResetExpiry.executorAccountId }}
                  </el-link>
                </span>
              </div>
            </article>
          </section>

          <el-divider class="history-divider" />

          <div class="history-toolbar">
            <el-radio-group
              v-model="historyType"
              @change="onHistoryTypeChange"
            >
              <el-radio-button :value="CHECK_TYPE.LOGIN_CHECK">
                SSH账号登录校验
              </el-radio-button>
              <el-radio-button :value="CHECK_TYPE.EXPIRE_QUERY">
                SSH账号过期时间查询
              </el-radio-button>
              <el-radio-button :value="CHECK_TYPE.RESET_EXPIRE">
                SSH账号密码延期
              </el-radio-button>
            </el-radio-group>
            <el-date-picker
              v-model="historyDateRange"
              type="datetimerange"
              range-separator="→"
              start-placeholder="开始"
              end-placeholder="结束"
              style="width: 340px"
            />
            <el-button
              type="primary"
              :icon="Search"
              size="small"
              @click="onHistorySearch"
            >
              查询
            </el-button>
            <el-button
              :icon="Refresh"
              size="small"
              @click="onHistoryReset"
            >
              重置
            </el-button>
            <span class="muted history-count">共 {{ historyTotal }} 条</span>
          </div>

          <!-- 三类历史的表格列结构差异较大, 按 historyType 分支渲染 -->
          <template v-if="historyType === CHECK_TYPE.RESET_EXPIRE">
            <el-table
              v-loading="historyLoading"
              :data="resetExpiryHistory"
              size="small"
            >
              <el-table-column
                label="时间"
                width="180"
              >
                <template #default="{ row }">
                  {{ formatUtc(row.createTime, settings.timezone) }}
                </template>
              </el-table-column>
              <el-table-column
                label="结果"
                width="80"
              >
                <template #default="{ row }">
                  <StatusTag
                    :value="row.result"
                    :meta-map="CHECK_RESULT_META"
                  />
                </template>
              </el-table-column>
              <el-table-column
                label="分类"
                width="120"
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
                label="执行账号"
                width="200"
                show-overflow-tooltip
              >
                <template #default="{ row }">
                  <el-link
                    v-if="row.executorAccountId"
                    type="primary"
                    @click="$router.push(`/account/detail/${row.executorAccountId}`)"
                  >
                    {{ row.executorAccountId }}
                  </el-link>
                  <span
                    v-else
                    class="muted"
                  >-</span>
                </template>
              </el-table-column>
              <el-table-column
                label="策略"
                width="80"
              >
                <template #default="{ row }">
                  <el-tag
                    v-if="row.strategy"
                    size="small"
                    type="info"
                  >
                    {{ row.strategy }}
                  </el-tag>
                  <span
                    v-else
                    class="muted"
                  >-</span>
                </template>
              </el-table-column>
              <el-table-column
                label="延期前"
                width="180"
              >
                <template #default="{ row }">
                  <el-tag
                    v-if="row.beforeNeverExpire"
                    size="small"
                    type="success"
                    effect="plain"
                  >
                    永不过期
                  </el-tag>
                  <span
                    v-else-if="row.beforeExpireTime"
                    class="text-mono"
                  >
                    {{ formatUtc(row.beforeExpireTime, settings.timezone) }}
                  </span>
                  <span
                    v-else
                    class="muted"
                  >-</span>
                </template>
              </el-table-column>
              <el-table-column
                label="延期后"
                width="180"
              >
                <template #default="{ row }">
                  <el-tag
                    v-if="row.afterNeverExpire"
                    size="small"
                    type="success"
                    effect="plain"
                  >
                    永不过期
                  </el-tag>
                  <span
                    v-else-if="row.afterExpireTime"
                    class="text-mono"
                  >
                    {{ formatUtc(row.afterExpireTime, settings.timezone) }}
                  </span>
                  <span
                    v-else
                    class="muted"
                  >待回填</span>
                </template>
              </el-table-column>
              <el-table-column
                label="消息"
                min-width="180"
                show-overflow-tooltip
              >
                <template #default="{ row }">
                  <span v-if="row.message">{{ row.message }}</span>
                  <span
                    v-else
                    class="muted"
                  >-</span>
                </template>
              </el-table-column>
              <template #empty>
                <EmptyState />
              </template>
            </el-table>
          </template>
          <template v-else>
            <el-table
              v-loading="historyLoading"
              :data="history"
              size="small"
            >
              <el-table-column
                label="时间"
                width="180"
              >
                <template #default="{ row }">
                  {{ formatUtc(row.checkTime, settings.timezone) }}
                </template>
              </el-table-column>
              <el-table-column
                label="结果"
                width="80"
              >
                <template #default="{ row }">
                  <StatusTag
                    :value="row.result"
                    :meta-map="CHECK_RESULT_META"
                  />
                </template>
              </el-table-column>
              <el-table-column
                label="分类"
                width="120"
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
                label="消息"
                min-width="200"
                show-overflow-tooltip
              >
                <template #default="{ row }">
                  <span v-if="row.message">{{ row.message }}</span>
                  <span
                    v-else
                    class="muted"
                  >-</span>
                </template>
              </el-table-column>
              <el-table-column
                v-if="historyType === CHECK_TYPE.EXPIRE_QUERY"
                label="过期时间"
                width="180"
              >
                <template #default="{ row }">
                  <span v-if="row.expireTime">{{ formatUtc(row.expireTime, settings.timezone) }}</span>
                  <el-tag
                    v-else-if="row.result === 'SUCCESS'"
                    type="success"
                    size="small"
                  >
                    永不过期
                  </el-tag>
                  <span
                    v-else
                    class="muted"
                  >-</span>
                </template>
              </el-table-column>
              <template #empty>
                <EmptyState />
              </template>
            </el-table>
          </template>

          <!-- 分页 (三类历史共用一套页码状态, 切 radio 时重置回第 1 页) -->
          <el-pagination
            v-if="historyTotal > historyPageSize"
            v-model:current-page="historyPage"
            :page-size="historyPageSize"
            :total="historyTotal"
            layout="total, prev, pager, next, jumper"
            style="margin-top: 12px; justify-content: flex-end"
            @current-change="loadHistory"
          />
        </el-tab-pane>

        <!-- ========== 改密历史 (change_password_log 单表多源) ========== -->
        <el-tab-pane
          label="改密历史"
          name="password"
        >
          <div class="password-history__bar">
            <span class="muted">
              这里记录该账号密码的每次变更：「主机改密」= 平台登录到主机真实修改了登录密码（下次登录主机就用新密码）；
              「仅改平台记录」= 只更新了平台里记录的密码（编辑账号时保存），主机上的登录密码不受影响。密码内容不在任何页面展示。
            </span>
            <div class="password-history__filters">
              <el-date-picker
                v-model="passwordHistoryDateRange"
                type="datetimerange"
                range-separator="→"
                start-placeholder="开始"
                end-placeholder="结束"
                style="width: 340px"
              />
              <el-button
                type="primary"
                :icon="Search"
                size="small"
                @click="onPasswordHistorySearch"
              >
                查询
              </el-button>
              <el-button
                :icon="Refresh"
                size="small"
                @click="onPasswordHistoryReset"
              >
                重置
              </el-button>
              <el-button
                :icon="RefreshRight"
                size="small"
                :loading="passwordHistoryLoading"
                @click="loadPasswordHistory()"
              >
                刷新
              </el-button>
            </div>
          </div>
          <el-table
            v-loading="passwordHistoryLoading"
            :data="passwordHistory"
            size="small"
            max-height="480"
          >
            <el-table-column
              label="时间"
              min-width="160"
            >
              <template #default="{ row }">
                {{ formatUtc(row.createTime, settings.timezone) }}
              </template>
            </el-table-column>
            <el-table-column
              label="来源"
              width="150"
            >
              <template #default="{ row }">
                <!-- 用户视角文案: 开发者术语 (SSH/库内/审计) 用户分不清, 用"主机上真改了 vs 只改平台记录"区分 -->
                <el-tooltip
                  :content="row.source === 'HOST_SSH'
                    ? '平台已登录主机真实修改该账号的登录密码, 平台记录同步为新密码'
                    : '只在平台里更新了记录的密码 (编辑账号时保存), 主机上的登录密码没有变化'"
                  placement="top"
                >
                  <el-tag
                    size="small"
                    :type="row.source === 'HOST_SSH' ? 'primary' : 'info'"
                  >
                    {{ row.source === 'HOST_SSH' ? '主机改密' : '仅改平台记录' }}
                  </el-tag>
                </el-tooltip>
              </template>
            </el-table-column>
            <el-table-column
              label="结果"
              min-width="160"
            >
              <template #default="{ row }">
                <StatusTag
                  :value="row.result"
                  :meta-map="CHECK_RESULT_META"
                />
                <el-tag
                  v-if="row.category"
                  size="small"
                  :type="FAILURE_CATEGORY_META[row.category as FailureCategory]?.tagType ?? 'info'"
                  effect="plain"
                  style="margin-left: 6px"
                >
                  {{ FAILURE_CATEGORY_META[row.category as FailureCategory]?.label ?? row.category }}
                </el-tag>
              </template>
            </el-table-column>
            <el-table-column
              label="证据"
              width="110"
            >
              <template #default="{ row }">
                <!-- verified=false 且判定成功 = 指纹不可得的弱证据, 运维据此决定要不要人工再核 -->
                <el-tag
                  v-if="row.verified"
                  size="small"
                  type="success"
                  effect="plain"
                >
                  指纹确认
                </el-tag>
                <el-tag
                  v-else-if="row.result === 'SUCCESS'"
                  size="small"
                  type="warning"
                  effect="plain"
                >
                  弱证据
                </el-tag>
                <span
                  v-else
                  class="muted"
                >—</span>
              </template>
            </el-table-column>
            <el-table-column
              label="执行账号"
              width="200"
              show-overflow-tooltip
            >
              <template #default="{ row }">
                <!-- 与"操作历史"tab 同一范式: 执行账号 ID 可点击跳该账号详情 -->
                <el-link
                  v-if="row.executorAccountId"
                  type="primary"
                  :underline="false"
                  @click="$router.push(`/account/detail/${row.executorAccountId}`)"
                >
                  {{ row.executorType ? `${row.executorType} · ` : '' }}{{ row.executorAccountId }}
                </el-link>
                <span
                  v-else
                  class="muted"
                >—</span>
              </template>
            </el-table-column>
            <el-table-column
              label="操作人"
              width="110"
            >
              <template #default="{ row }">
                {{ row.operator || '—' }}
              </template>
            </el-table-column>
            <el-table-column
              label="说明"
              min-width="220"
              show-overflow-tooltip
            >
              <template #default="{ row }">
                <span v-if="row.message">{{ row.message }}</span>
                <span
                  v-else-if="row.ciphertextSynced"
                  class="muted"
                >平台密文已同步</span>
                <span
                  v-else
                  class="muted"
                >—</span>
              </template>
            </el-table-column>
            <template #empty>
              <EmptyState />
            </template>
          </el-table>
          <el-pagination
            v-if="passwordHistoryTotal > passwordHistoryPageSize"
            v-model:current-page="passwordHistoryPage"
            :page-size="passwordHistoryPageSize"
            :total="passwordHistoryTotal"
            layout="total, prev, pager, next, jumper"
            style="margin-top: 12px; justify-content: flex-end"
            @current-change="loadPasswordHistory()"
          />
        </el-tab-pane>
      </el-tabs>
    </template>
  </div>

  <!-- ========== 编辑 Dialog ========== -->
  <el-dialog
    v-model="formVisible"
    title="编辑账号"
    width="540px"
    :close-on-click-modal="false"
  >
    <el-form
      ref="formRef"
      :model="form"
      label-width="100px"
    >
      <el-form-item label="账号类型">
        <el-select
          v-model="form.accountType"
          style="width: 100%"
        >
          <el-option
            v-for="(meta, key) in ACCOUNT_TYPE_META"
            :key="key"
            :label="meta.label"
            :value="key"
          />
        </el-select>
      </el-form-item>
      <el-form-item label="密码">
        <el-input
          v-model="form.password"
          type="password"
          show-password
          placeholder="不修改请留空"
        />
      </el-form-item>
      <el-form-item label="过期时间">
        <el-date-picker
          v-model="form.passwordExpireTime"
          type="datetime"
          placeholder="可选，保存后系统会自动重新检查"
          style="width: 100%"
        />
      </el-form-item>
      <el-form-item label="标签">
        <el-select
          v-model="form.labelIds"
          multiple
          clearable
          placeholder="选择标签"
          style="width: 100%"
        >
          <el-option
            v-for="l in labelOptions"
            :key="l.id"
            :label="l.labelName"
            :value="l.id"
          />
        </el-select>
      </el-form-item>
    </el-form>
    <template #footer>
      <el-button @click="formVisible = false">
        取消
      </el-button>
      <el-button
        type="primary"
        :loading="saving"
        @click="onSave"
      >
        保存
      </el-button>
    </template>
  </el-dialog>

  <!-- ========== 查看密码 Dialog (高敏, 复用 PasswordDialog) ========== -->
  <PasswordDialog
    v-model="passwordDialogVisible"
    :loading="passwordDialogLoading"
    :data="passwordDialogData"
  />

  <!-- 单台改密弹窗 (SPEC_CHANGE_PASSWORD §4.5 E3): 与"查看密码"并排, 同一凭据的两个方向 -->
  <ChangePasswordDialog
    v-model="changePasswordDialogVisible"
    :account="account"
    @submitted="onChangePasswordSubmitted"
  />
</template>

<script setup lang="ts">
import { computed, onMounted, reactive, ref, watch } from 'vue'
import { useRouter } from 'vue-router'
import { ElMessage, ElMessageBox, type FormInstance } from 'element-plus'
import { Connection, FolderOpened, Key, Monitor, MoreFilled, Refresh, RefreshRight, Search, Timer } from '@element-plus/icons-vue'
import PageHeader from '@/components/common/PageHeader.vue'
import StatusTag from '@/components/common/StatusTag.vue'
import EmptyState from '@/components/common/EmptyState.vue'
import AccountCheckStatus from '@/components/business/AccountCheckStatus.vue'
import PasswordDialog from '@/components/business/PasswordDialog.vue'
import ChangePasswordDialog from '@/components/business/ChangePasswordDialog.vue'
import type { TaskVO } from '@/api/task'
import {
  getAccount,
  updateAccount,
  deleteAccount,
  checkSshSingle,
  getExpireTimeSingle,
  resetExpirySingle,
  pageAccountHistory,
  pageAccountResetExpiryHistory,
  pageAccountChangePasswordHistory,
  getPlainPasswordById,
  type AccountDetailVO,
  type AccountCheckLogVO,
  type ResetExpiryLogVO,
  type ChangePasswordLogVO,
  type PlainPasswordVO
} from '@/api/account'
import { useAccountLabelOptions } from '@/composables/useOptions'
import {
  ACCOUNT_TYPE_META,
  CHECK_TYPE,
  CHECK_RESULT_META,
  FAILURE_CATEGORY_META,
  HOST_STATUS_META,
  type CheckType,
  type FailureCategory
} from '@/constants/enums'
import { formatUtc, toUtcIsoFromDate } from '@/utils/datetime'
import { useSettingsStore } from '@/stores/settings'
import { useAuthStore } from '@/stores/auth'
import { useErrorHandler } from '@/composables/useErrorHandler'
import { isCancelError } from '@/utils/errors'

const props = defineProps<{ id: string }>()
const router = useRouter()
const settings = useSettingsStore()
const auth = useAuthStore()
const { handle } = useErrorHandler()

/** 远程终端入口: 后端 WS 握手拒 GUEST — 非 GUEST 角色才显示 */
const canOpenTerminal = computed(() => auth.hasPermission('terminal:use'))

/** 打开该账号的远程终端 (多标签中心页预开会话) */
function onOpenTerminal(): void {
  if (!account.value) return
  router.push({ path: '/terminal', query: { hostId: account.value.hostId, accountId: account.value.id } })
}

/** 打开该账号的文件管理 (以该账号身份浏览主机文件) */
function onOpenFileManager(): void {
  if (!account.value) return
  router.push({
    path: '/files',
    query: { hostId: account.value.hostId, accountId: account.value.id, scope: 'HOST' }
  })
}

const loading = ref(false)
const account = ref<AccountDetailVO | null>(null)
const activeTab = ref('basic')

const checking = ref(false)
const expiring = ref(false)
const resettingExpiry = ref(false)

const formVisible = ref(false)
const saving = ref(false)
const formRef = ref<FormInstance>()
const form = reactive<{
  password: string
  accountType: string
  passwordExpireTime?: Date
  labelIds: string[]
}>({
  password: '',
  accountType: '',
  labelIds: []
})

/**
 * 账号标签下拉 + id → label 映射 (标签展示用) — 走 OPTIONS 通道投影 (SPEC_OPTION_CHANNEL §5.2):
 * labelName←item.label, color←item.attrs.color
 */
const { items: accountLabelItems } = useAccountLabelOptions()
const labelOptions = computed(() =>
  accountLabelItems.value.map((l) => ({ id: l.id, labelName: l.label, color: l.attrs.color ?? undefined }))
)
const labelsMap = computed(() => {
  const map: Record<string, (typeof labelOptions.value)[number]> = {}
  for (const l of labelOptions.value) map[l.id] = l
  return map
})

// 查看密码 dialog (复用 PasswordDialog 组件)
const queryingPassword = ref(false)
const passwordDialogVisible = ref(false)
const passwordDialogLoading = ref(false)
const passwordDialogData = ref<PlainPasswordVO | null>(null)

/**
 * 单台改密弹窗 (E3).
 * <p>
 * 入口按后端权限口径置灰: 改密端点方法级 {@code @RequiresRole({ADMIN, POWER_USER})} ——
 * 与"查看密码"同一套 (改密 = 明文查看的写版). 前端置灰只是"提前告知",
 * 真正的门槛在服务端 (USER 直接调接口会 403).
 */
const canChangePassword = computed(() => auth.hasPermission('account:password:change'))
const changePasswordDialogVisible = ref(false)

/** 改密任务提交后跳详情页, from=account 让详情页有"返回账号详情" */
function onChangePasswordSubmitted(task: TaskVO) {
  router.push({ path: `/task/${task.id}`, query: { from: 'account', fromId: props.id } })
}

const history = ref<AccountCheckLogVO[]>([])
/** SSH账号密码延期历史 (字段结构与 check_log 不同, 走独立 ref); 详见 {@link ResetExpiryLogVO} */
const resetExpiryHistory = ref<ResetExpiryLogVO[]>([])
const historyLoading = ref(false)
const historyType = ref<CheckType>(CHECK_TYPE.LOGIN_CHECK)
// 分页 + 时间区间过滤 (三类历史共用一套页码状态; 切 radio 回到第 1 页)
const historyPage = ref(1)
const historyPageSize = 20
const historyTotal = ref(0)
const historyDateRange = ref<[Date, Date] | null>(null)

// 历史摘要: 顶部三张小卡用 — 与当前 radio 无关, 始终显示三类最近一次结果
const latestCheck = computed<AccountCheckLogVO | null>(() => {
  const list = historyCache.check
  return list.length ? list[0]! : null
})
const latestExpire = computed<AccountCheckLogVO | null>(() => {
  const list = historyCache.expire
  return list.length ? list[0]! : null
})
const latestResetExpiry = computed<ResetExpiryLogVO | null>(() => {
  const list = historyCache.reset
  return list.length ? list[0]! : null
})

/**
 * 摘要用 — 跟 history tab radio 解耦, 进入"操作历史" tab 时各拉一次最新一条.
 * 用对象缓存避免 radio 切换时把已加载的"另一类"覆盖掉.
 */
/**
 * 摘要缓存 — 必须是 reactive: latestCheck 等 computed 读它, 普通对象无响应式追踪,
 * computed 会把"首次渲染时的空数组"永久缓存, 之后 loadHistorySummary 赋值不触发任何更新
 * (摘要卡从此永远显示"无记录" —— 此前正是这个 bug 让三张卡上线即死).
 */
const historyCache = reactive<{
  check: AccountCheckLogVO[]
  expire: AccountCheckLogVO[]
  reset: ResetExpiryLogVO[]
}>({
  check: [],
  expire: [],
  reset: []
})

async function reload() {
  loading.value = true
  try {
    account.value = await getAccount(props.id)
  } finally {
    loading.value = false
  }
}

/** 时间区间 → UTC ISO 参数 (null = 未选, 不过滤); 与 LoginLogView 同一换算工具 */
function historyRangeParams() {
  if (!historyDateRange.value) return {}
  return {
    dateFrom: toUtcIsoFromDate(historyDateRange.value[0], settings.timezone),
    dateTo: toUtcIsoFromDate(historyDateRange.value[1], settings.timezone),
  }
}

async function loadHistory() {
  historyLoading.value = true
  try {
    if (historyType.value === CHECK_TYPE.RESET_EXPIRE) {
      // SSH账号密码延期走独立路径 + 独立 VO (无 type 参数, 字段含 before/after 对比 + executor 二元 + never 标记)
      const r = await pageAccountResetExpiryHistory(props.id, {
        current: historyPage.value,
        size: historyPageSize,
        ...historyRangeParams(),
      })
      resetExpiryHistory.value = r.records
      historyTotal.value = r.total
      return
    }
    const r = await pageAccountHistory(props.id, {
      type: historyType.value,
      current: historyPage.value,
      size: historyPageSize,
      ...historyRangeParams(),
    })
    history.value = r.records
    historyTotal.value = r.total
  } finally {
    historyLoading.value = false
  }
}

/** radio 切换: 页码重置回第 1 页; 加载由 watch(historyType) 统一触发, 避免双发请求 */
function onHistoryTypeChange() {
  historyPage.value = 1
}

function onHistorySearch() {
  historyPage.value = 1
  loadHistory()
}

function onHistoryReset() {
  historyDateRange.value = null
  historyPage.value = 1
  loadHistory()
}

/**
 * 进入"操作历史" tab 时, 拉三类历史各第一条用于顶部摘要.
 * 用户切换 radio / 表格翻页 / 时间过滤都不会触发此函数 —— 摘要与主表完全解耦,
 * 过滤后的第一页不是"最近一次", 摘要必须自己拉.
 */
async function loadHistorySummary() {
  try {
    const [check, expire, reset] = await Promise.all([
      pageAccountHistory(props.id, { type: CHECK_TYPE.LOGIN_CHECK, current: 1, size: 1 }),
      pageAccountHistory(props.id, { type: CHECK_TYPE.EXPIRE_QUERY, current: 1, size: 1 }),
      pageAccountResetExpiryHistory(props.id, { current: 1, size: 1 })
    ])
    historyCache.check = [...check.records]
    historyCache.expire = [...expire.records]
    historyCache.reset = [...reset.records]
  } catch {
    // 摘要失败不影响主历史表, 静默
  }
}

async function onCheck() {
  if (!account.value) return
  checking.value = true
  try {
    const r = await checkSshSingle(account.value.id)
    ElMessage.success(`已提交 SSH账号登录校验任务：${r.id}`)
    router.push({ path: `/task/${r.id}`, query: { from: 'account', fromId: account.value.id } })
  } catch (e) {
    handle(e)
  } finally {
    checking.value = false
  }
}

async function onExpire() {
  if (!account.value) return
  expiring.value = true
  try {
    const r = await getExpireTimeSingle(account.value.id)
    ElMessage.success(`已提交 SSH账号过期时间查询任务：${r.id}`)
    router.push({ path: `/task/${r.id}`, query: { from: 'account', fromId: account.value.id } })
  } catch (e) {
    handle(e)
  } finally {
    expiring.value = false
  }
}

async function onResetExpiry() {
  if (!account.value) return
  resettingExpiry.value = true
  try {
    const r = await resetExpirySingle(account.value.id)
    ElMessage.success(`已提交 SSH账号密码延期任务：${r.id}`)
    router.push({ path: `/task/${r.id}`, query: { from: 'account', fromId: account.value.id } })
  } catch (e) {
    handle(e)
  } finally {
    resettingExpiry.value = false
  }
}

async function onMoreAction(command: string) {
  // 两个二级菜单(SSH 操作 / 平台管理)的统一分发 (菜单动作无 loading 态可言,
  // 这些动作都是"提交异步任务后跳任务详情"或"开对话框", 瞬时 loading 本就不承载信息)
  // 登录校验/查看密码是 Top2 高频, 常驻按钮直连 onCheck/onQueryPassword, 不走本分发
  if (command === 'changePassword') {
    changePasswordDialogVisible.value = true
    return
  }
  if (command === 'expire') {
    await onExpire()
    return
  }
  if (command === 'resetExpiry') {
    await onResetExpiry()
    return
  }
  if (command === 'terminal') {
    onOpenTerminal()
    return
  }
  if (command === 'fileManager') {
    onOpenFileManager()
    return
  }
  if (command === 'edit') {
    openEdit()
    return
  }
  if (command !== 'delete' || !account.value) return

  try {
    // 键入式二次确认 (与清单页删除同一机制): 不可恢复动作, 光点确认容易无意识通过
    await ElMessageBox.prompt(
      `即将永久删除账号 ${account.value.username}（@${account.value.ip}），此操作不可恢复。请输入「删除」二字以确认。`,
      '删除账号',
      {
        type: 'warning',
        confirmButtonText: '确认删除',
        cancelButtonText: '取消',
        inputPattern: /^删除$/,
        inputErrorMessage: '请输入「删除」二字以确认'
      }
    )
  } catch (e) {
    // 用户取消 → 静默
    if (isCancelError(e)) return
    handle(e)
    return
  }
  await onDelete()
}

async function onDelete() {
  if (!account.value) return
  try {
    await deleteAccount(account.value.id)
    ElMessage.success('已删除')
    router.push('/account/list')
  } catch (e) {
    handle(e)
  }
}

function openEdit() {
  if (!account.value) return
  form.password = ''
  form.accountType = account.value.accountType
  form.passwordExpireTime = undefined
  // 标签回显 (account.labelIds 来自后端; 空数组 = 清空意图可表达)
  form.labelIds = account.value.labelIds ?? []
  formVisible.value = true
}

async function onSave() {
  if (!account.value) return
  saving.value = true
  try {
    await updateAccount(account.value.id, {
      password: form.password || undefined,
      accountType: form.accountType as AccountDetailVO['accountType'],
      passwordExpireTime: form.passwordExpireTime
        ? toUtcIsoFromDate(form.passwordExpireTime, settings.timezone)
        : undefined
    }, form.labelIds)
    ElMessage.success('已保存')
    formVisible.value = false
    reload()
  } catch (e) {
    handle(e)
  } finally {
    saving.value = false
  }
}

async function onQueryPassword() {
  if (!account.value) return
  // 高敏二次确认 (与"删除"对称, 防止误触泄露明文密码)
  try {
    await ElMessageBox.confirm(
      `即将以明文形式展示账号 ${account.value.username} @ ${account.value.ip} 的密码，请确认操作合法`,
      '查看明文密码',
      {
        type: 'warning',
        confirmButtonText: '我已确认，继续查看',
        cancelButtonText: '取消'
      }
    )
  } catch (e) {
    if (isCancelError(e)) return
    handle(e)
    return
  }
  queryingPassword.value = true
  passwordDialogVisible.value = true
  passwordDialogLoading.value = true
  passwordDialogData.value = null
  try {
    passwordDialogData.value = await getPlainPasswordById(account.value.id)
  } catch (e) {
    handle(e)
    passwordDialogVisible.value = false
  } finally {
    queryingPassword.value = false
    passwordDialogLoading.value = false
  }
}

onMounted(async () => {
  await reload()
  // 摘要卡独立拉取 (loadHistory 分页/过滤后不再回填摘要缓存, 首屏摘要必须自己拉)
  await Promise.all([loadHistory(), loadHistorySummary()])
})

// 监听 active tab 切换 — 进入"操作历史"时拉摘要
watch(activeTab, async (t) => {
  if (t === 'history') {
    await Promise.all([loadHistory(), loadHistorySummary()])
  } else if (t === 'password') {
    await loadPasswordHistory()
  }
})

// 监听 historyType 切换
watch(historyType, () => loadHistory())

// ============== 改密历史 (change_password_log 单表多源) ==============

const passwordHistory = ref<ChangePasswordLogVO[]>([])
const passwordHistoryLoading = ref(false)
const passwordHistoryPage = ref(1)
const passwordHistoryPageSize = 20
const passwordHistoryTotal = ref(0)
const passwordHistoryDateRange = ref<[Date, Date] | null>(null)

function passwordHistoryRangeParams() {
  if (!passwordHistoryDateRange.value) return {}
  return {
    dateFrom: toUtcIsoFromDate(passwordHistoryDateRange.value[0], settings.timezone),
    dateTo: toUtcIsoFromDate(passwordHistoryDateRange.value[1], settings.timezone),
  }
}

/**
 * 拉本账号的改密历史 (主机侧改密 + 库内存储密码编辑, 两个来源都返回).
 * <p>切到该 tab 时才拉: 首屏多打一个与当前视图无关的请求没有意义.
 * <p>不复用"操作历史"那套 historyType 切换 —— 那张表的列结构与 check/resetExpiry 差异太大,
 * 硬塞进同一个分支只会让三处判空逻辑互相牵制.
 */
async function loadPasswordHistory() {
  passwordHistoryLoading.value = true
  try {
    const r = await pageAccountChangePasswordHistory(props.id, {
      current: passwordHistoryPage.value,
      size: passwordHistoryPageSize,
      ...passwordHistoryRangeParams(),
    })
    passwordHistory.value = r.records ?? []
    passwordHistoryTotal.value = r.total
  } catch (e) {
    handle(e)
  } finally {
    passwordHistoryLoading.value = false
  }
}

function onPasswordHistorySearch() {
  passwordHistoryPage.value = 1
  loadPasswordHistory()
}

function onPasswordHistoryReset() {
  passwordHistoryDateRange.value = null
  passwordHistoryPage.value = 1
  loadPasswordHistory()
}
</script>

<style scoped>
.page-body {
  min-height: 400px;
}

.password-history__bar {
  display: flex;
  flex-direction: column;
  align-items: flex-start;
  gap: 8px;
  margin-bottom: 8px;
}

.password-history__filters {
  display: flex;
  align-items: center;
  gap: 8px;
  width: 100%;
}

.header-actions {
  /* 页头操作区右对齐; 窄屏自动换行 */
  justify-content: flex-end;
}

.actions-divider {
  height: 20px;
  margin: 0 4px;
}

:deep(.danger-action) {
  color: var(--sp-danger);
}

/* ============ 操作历史 — 顶部摘要卡 ============ */
.history-summary {
  display: grid;
  grid-template-columns: 1fr 1fr;
  gap: var(--sp-space-3);
  margin-bottom: var(--sp-space-4);
}

/* 三列布局 (操作历史 tab 加了第三张「最近SSH账号密码延期」卡) */
.history-summary--3col {
  grid-template-columns: 1fr 1fr 1fr;
}

.summary-card {
  display: flex;
  flex-direction: column;
  gap: var(--sp-space-2);
  padding: var(--sp-space-4);
  background: var(--sp-surface-subtle);
  border: 1px solid var(--sp-border);
  border-radius: var(--sp-radius-md);
}

.summary-card__head {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: var(--sp-space-2);
}

.summary-card__label {
  font-size: var(--sp-font-size-sm);
  font-weight: 500;
  color: var(--sp-text-secondary);
}

.summary-card__body {
  font-size: var(--sp-font-size-md);
  color: var(--sp-text-primary);
  min-height: 22px;
}

.summary-card__foot {
  font-size: var(--sp-font-size-xs);
  color: var(--sp-text-muted);
}

.history-divider {
  margin: var(--sp-space-2) 0 var(--sp-space-4);
}

.history-toolbar {
  display: flex;
  flex-wrap: wrap;
  align-items: center;
  gap: var(--sp-space-4);
  margin-bottom: var(--sp-space-3);
}

.history-count {
  font-variant-numeric: tabular-nums;
}

@media (max-width: 768px) {
  .history-summary,
  .history-summary--3col {
    grid-template-columns: 1fr;
  }
}

/* ============ SSH账号密码延期摘要卡 — before/after 对比 ============ */
.reset-before-after {
  display: flex;
  align-items: center;
  flex-wrap: wrap;
  gap: var(--sp-space-2);
  font-size: var(--sp-font-size-sm);
}
.reset-arrow {
  color: var(--sp-text-muted);
  font-size: var(--sp-font-size-md);
}
</style>
