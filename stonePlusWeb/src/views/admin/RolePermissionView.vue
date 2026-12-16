<template>
  <PageHeader
    title="角色与权限"
    subtitle="数据驱动授权 — 角色 CRUD / 授权勾选(写草稿) / 草稿·发布·快照 / 权限点目录 / 策略视图(只读)"
  />

  <div class="page-body">
    <el-tabs
      v-model="activeTab"
      class="role-perm__tabs"
    >
      <!-- ============ Tab 1: 角色与授权 ============ -->
      <el-tab-pane
        label="角色与授权"
        name="roles"
      />
      <!-- ============ Tab 2: 权限点目录 (只读) ============ -->
      <el-tab-pane
        label="权限点目录"
        name="catalog"
      />
      <!-- ============ Tab 3: 策略视图 (SPEC_POLICY_INSPECTOR, 纯只读观察层 PV1) ============ -->
      <el-tab-pane
        label="策略视图"
        name="policy"
      />
    </el-tabs>

    <!-- ============ 草稿状态栏 (Phase 2, 整集草稿 = 全局口径, 与当前 tab 无关) ============ -->
    <div class="draft-bar">
      <el-alert
        v-if="draft.hasDraft"
        type="warning"
        :closable="false"
      >
        <template #title>
          <div class="draft-bar__content">
            <span>
              有未发布的草稿变更
              <template v-if="summary.total">
                (+{{ summary.add }} −{{ summary.remove }} ~{{ summary.modify }})
              </template>
              , 发布后才生效
            </span>
            <span class="draft-bar__actions">
              <el-button
                size="small"
                @click="openDiffDrawer"
              >
                查看变更
              </el-button>
              <el-button
                size="small"
                @click="openPolicyPreview('diff')"
              >
                高级预览
              </el-button>
              <el-button
                size="small"
                type="primary"
                :loading="publishing"
                @click="onPublish"
              >
                发布
              </el-button>
              <el-button
                size="small"
                type="danger"
                link
                @click="onDiscardDraft"
              >
                丢弃草稿
              </el-button>
            </span>
          </div>
        </template>
      </el-alert>
      <el-button
        :icon="Collection"
        class="draft-bar__snapshots"
        @click="openSnapshotDrawer"
      >
        快照管理
      </el-button>
    </div>

    <!-- ============ 角色与授权 ============ -->
    <div v-if="activeTab === 'roles'">
      <!-- ============ 模式 1: 角色卡片墙 (v3 C 任务 — 第一屏) ============ -->
      <div v-if="!selectedRole">
        <div class="role-wall__toolbar">
          <span class="muted">
            预设角色 (「预置」徽标) 与自定义角色同层 — 授权均可编辑, 预设仅防删; ADMIN 超管授权/继承链全锁定。
          </span>
          <el-button
            type="primary"
            :icon="Plus"
            @click="openCreate"
          >
            新建角色
          </el-button>
        </div>
        <div
          v-loading="rolesLoading"
          class="role-wall__grid"
        >
          <div
            v-for="role in roles"
            :key="role.code"
            class="role-card"
            :class="{ 'role-card--admin': isAdminRole(role.code), 'role-card--disabled': role.status !== 1 }"
          >
            <div class="role-card__head">
              <span class="role-card__name">{{ role.name }}</span>
              <span class="role-card__code">{{ role.code }}</span>
              <el-tag
                v-if="isAdminRole(role.code)"
                type="danger"
                size="small"
              >
                超管
              </el-tag>
              <el-tag
                v-else-if="role.builtin"
                type="info"
                size="small"
                effect="plain"
              >
                预置
              </el-tag>
              <el-tag
                v-else
                type="primary"
                size="small"
                effect="plain"
              >
                自定义
              </el-tag>
              <el-tag
                v-if="HIGH_RISK_ROLE_CODES.has(role.code)"
                type="warning"
                size="small"
              >
                高危
              </el-tag>
              <el-tag
                v-if="SENSITIVE_ROLE_CODES.has(role.code)"
                type="danger"
                size="small"
              >
                涉敏
              </el-tag>
              <el-tag
                v-if="role.status !== 1"
                type="info"
                size="small"
              >
                已禁用
              </el-tag>
            </div>
            <div class="role-card__desc">
              {{ role.description || PRESET_ROLE_META[role.code]?.description || '—' }}
            </div>
            <div
              v-if="SENSITIVE_ROLE_CODES.has(role.code)"
              class="role-card__sensitive-note"
            >
              含账号导出 / 明文密码查看 / API 文档 · 不预挂任何岗位, 按需单独授予并留审计
            </div>
            <div class="role-card__inherit">
              继承自: <b>{{ parentsLabel(role.code) }}</b>
            </div>
            <div class="role-card__actions">
              <template v-if="isAdminRole(role.code)">
                <span class="muted">超管 · 全部权限 · 不可编辑</span>
              </template>
              <template v-else>
                <el-button
                  type="primary"
                  link
                  @click.stop="openGrants(role as unknown as RoleVO)"
                >
                  授权编辑
                </el-button>
                <el-button
                  type="primary"
                  link
                  @click.stop="openEdit(role as unknown as RoleVO)"
                >
                  编辑
                </el-button>
                <el-button
                  type="primary"
                  link
                  @click.stop="openParentsDialog(role as unknown as RoleVO)"
                >
                  继承设置
                </el-button>
                <el-button
                  type="danger"
                  link
                  :disabled="role.builtin"
                  @click.stop="onDeleteRole(role as unknown as RoleVO)"
                >
                  删除
                </el-button>
              </template>
            </div>
          </div>
        </div>
        <EmptyState
          v-if="!rolesLoading && !roles.length"
          compact
          description="暂无角色 — 右上角「新建角色」创建"
        />
      </div>

      <!-- ============ 模式 2: 授权编辑 (卡片点击进入; ADMIN 不可达) ============ -->
      <div v-else>
        <div class="grant-panel__header">
          <span class="grant-panel__title">
            <el-button
              link
              type="primary"
              @click="selectedRole = null"
            >
              ← 返回角色总览
            </el-button>
            <b>{{ selectedRole.name }}</b>
            <span class="muted"> ({{ selectedRole.code }})</span>
            <span class="muted grant-panel__inherit">继承自 {{ parentsLabel(selectedRole.code) }}</span>
          </span>
          <el-button
            type="primary"
            :loading="grantSaving"
            @click="onSaveGrants"
          >
            存入草稿
          </el-button>
        </div>
        <div class="grant-panel__filters">
          <el-input
            v-model="grantSearch"
            placeholder="搜索权限点 (名称 / 编码)"
            clearable
            class="grant-panel__search"
          />
          <span class="grant-panel__only-changed">
            <el-switch v-model="onlyChanged" />
            只看有变更
          </span>
        </div>
        <div
          v-loading="grantsLoading"
          class="grant-panel__tree"
        >
          <el-tree
            ref="grantTreeRef"
            :data="grantTreeData"
            show-checkbox
            node-key="key"
            default-expand-all
            :filter-node-method="grantFilterNode"
            :props="{ label: 'label', children: 'children' }"
          >
            <template #default="{ data }">
              <span class="grant-tree-node">
                <span>{{ data.label }}</span>
                <template v-if="!String(data.key).startsWith('group:')">
                  <el-tag
                    v-if="data.inherited"
                    size="small"
                    type="info"
                    effect="plain"
                    class="grant-tree-node__tag"
                  >继承自 {{ data.inherited.fromRoleName }}</el-tag>
                  <el-tag
                    v-if="conditionedCodes.has(String(data.key))"
                    size="small"
                    type="warning"
                    effect="plain"
                    class="grant-tree-node__tag"
                  >ABAC</el-tag>
                  <el-button
                    v-if="!data.inherited"
                    text
                    size="small"
                    type="primary"
                    class="grant-tree-node__cond-btn"
                    @click.stop="openConditionDialog(String(data.key))"
                  >条件</el-button>
                </template>
              </span>
            </template>
          </el-tree>
        </div>
        <div class="muted grant-panel__hint">
          <template v-if="currentGrantsHasDraft">
            当前展示 = 草稿口径 (own)。保存写入草稿区, 发布后才生效。
          </template>
          <template v-else>
            当前展示 = 生效口径 (own)。保存后进入草稿区, 发布才生效。
          </template>
          置灰勾选 = 经父角色继承 (PUBLISHED 口径), 不可在子角色上编辑; 保存只写 own 授权。
        </div>
      </div>
    </div>

    <!-- ============ 权限点目录 (只读) ============ -->
    <div v-if="activeTab === 'catalog'">
      <el-table
        v-loading="catalogLoading"
        :data="catalogRows"
        row-key="code"
        default-expand-all
      >
        <el-table-column
          prop="label"
          label="权限点"
          min-width="280"
        />
        <el-table-column
          label="授权角色 (PUBLISHED 生效, 含通配来源)"
          min-width="280"
        >
          <template #default="{ row }">
            <template v-if="!row.isGroup">
              <el-tag
                v-for="code in row.grantedRoleCodes"
                :key="code"
                size="small"
                type="success"
                effect="plain"
                class="granted-tag"
              >
                {{ code }}
              </el-tag>
              <span
                v-if="!row.grantedRoleCodes.length"
                class="muted"
              >无</span>
            </template>
          </template>
        </el-table-column>
      </el-table>
    </div>

    <!-- ============ 策略视图 (入口 1: 主 Tab; 观景层入口复用同一内核) ============ -->
    <div v-if="activeTab === 'policy'">
      <div v-loading="policyViewLoading">
        <CasbinPolicyView
          v-if="policyView"
          :key="policyRemountKey"
          :model="policyView.model"
          :p="policyDual"
          :g="policyView.g ?? []"
          :overlay-g="policyView.g ?? []"
          :diff-keys="policyView.diff"
          :meta="policyViewMeta"
          :initial-scope="policyInitialScope"
        />
        <EmptyState
          v-else-if="!policyViewLoading"
          compact
          description="策略视图暂不可用 — 请稍后重试或刷新页面"
        />
      </div>
    </div>
  </div>

  <!-- ============ 草稿 diff 抽屉 ============ -->
  <el-drawer
    v-model="diffDrawerVisible"
    title="草稿 vs 生效 变更对比"
    size="720px"
  >
    <el-table
      v-loading="diffLoading"
      :data="draft.items"
    >
      <el-table-column
        label="类型"
        width="90"
      >
        <template #default="{ row }">
          <el-tag
            :type="diffTagType(row as unknown as DraftDiffItem)"
            size="small"
          >
            {{ diffTagLabel(row as unknown as DraftDiffItem) }}
          </el-tag>
        </template>
      </el-table-column>
      <el-table-column
        label="角色"
        min-width="110"
      >
        <template #default="{ row }">
          {{ roleCodeOf((row as unknown as DraftDiffItem).subCode) }}
        </template>
      </el-table-column>
      <el-table-column
        label="权限点"
        prop="objCode"
        min-width="160"
      />
      <el-table-column
        label="规则"
        min-width="180"
      >
        <template #default="{ row }">
          <span class="rule-expr">{{ (row as unknown as DraftDiffItem).ruleExpr }}</span>
        </template>
      </el-table-column>
      <el-table-column
        label="效果"
        width="70"
      >
        <template #default="{ row }">
          <el-tag
            :type="(row as unknown as DraftDiffItem).eft === 'deny' ? 'danger' : 'success'"
            size="small"
            effect="plain"
          >
            {{ (row as unknown as DraftDiffItem).eft }}
          </el-tag>
        </template>
      </el-table-column>
      <template #empty>
        <EmptyState
          compact
          description="草稿与生效集一致, 无变更"
        />
      </template>
    </el-table>
  </el-drawer>

  <!-- ============ 快照管理抽屉 (SPEC_POLICY_INSPECTOR §4.5) ============ -->
  <el-drawer
    v-model="snapshotDrawerVisible"
    title="策略快照"
    size="860px"
  >
    <div class="snapshot-drawer__toolbar">
      <span class="muted">
        快照只含 p 行 (D10: 继承/绑定直改直生效, 不进时光机); 「恢复到草稿」不直接生效, 须再发布。
      </span>
      <el-button
        type="primary"
        size="small"
        :icon="Camera"
        class="snapshot-drawer__create"
        @click="openCreateSnapshot"
      >
        手动创建快照
      </el-button>
    </div>
    <el-table
      v-loading="snapshotsLoading"
      :data="snapshots"
    >
      <el-table-column
        label=""
        width="60"
      >
        <template #default="{ row }">
          <el-tag
            v-if="(row as unknown as SnapshotVO).head"
            type="success"
            size="small"
          >
            当前
          </el-tag>
        </template>
      </el-table-column>
      <el-table-column
        label="类型"
        width="95"
      >
        <template #default="{ row }">
          <el-tag
            :type="snapshotKindMeta((row as unknown as SnapshotVO).kind).type"
            size="small"
            effect="plain"
          >
            {{ snapshotKindMeta((row as unknown as SnapshotVO).kind).label }}
          </el-tag>
        </template>
      </el-table-column>
      <el-table-column
        prop="name"
        label="名称"
        min-width="150"
        show-overflow-tooltip
      />
      <el-table-column
        label="操作者"
        width="100"
      >
        <template #default="{ row }">
          {{ (row as unknown as SnapshotVO).operator || '—' }}
        </template>
      </el-table-column>
      <el-table-column
        label="策略数"
        prop="policyCount"
        width="70"
      />
      <el-table-column
        label="说明"
        min-width="130"
        show-overflow-tooltip
      >
        <template #default="{ row }">
          {{ (row as unknown as SnapshotVO).description || '-' }}
        </template>
      </el-table-column>
      <el-table-column
        label="创建时间"
        min-width="120"
      >
        <template #default="{ row }">
          <TimeDisplay
            v-if="(row as unknown as SnapshotVO).createTime"
            :iso="(row as unknown as SnapshotVO).createTime"
          />
        </template>
      </el-table-column>
      <el-table-column
        label="操作"
        width="205"
        fixed="right"
      >
        <template #default="{ row }">
          <el-button
            type="primary"
            link
            @click="openSnapshotPreview(row as unknown as SnapshotVO)"
          >
            预览
          </el-button>
          <el-button
            type="primary"
            link
            @click="openRemarkDialog(row as unknown as SnapshotVO)"
          >
            改备注
          </el-button>
          <el-button
            type="primary"
            link
            :disabled="(row as unknown as SnapshotVO).head"
            @click="onRestoreSnapshot(row as unknown as SnapshotVO)"
          >
            恢复到草稿
          </el-button>
        </template>
      </el-table-column>
      <template #empty>
        <EmptyState
          compact
          description="暂无快照 (首次发布后自动产生)"
        />
      </template>
    </el-table>
  </el-drawer>

  <!-- ============ 快照预览 Dialog (入口 2: 80% 宽, 默认对照生效差异态) ============ -->
  <el-dialog
    v-model="snapshotPreviewVisible"
    :title="`快照预览 — ${snapshotPreview?.name ?? ''}`"
    width="80%"
    top="4vh"
  >
    <div v-loading="snapshotPreviewLoading">
      <el-alert
        v-if="!snapshotPreviewLoading && snapshotPreview && !policyView"
        type="error"
        :closable="false"
        title="模型信息加载失败, 无法渲染策略视图 — 请关闭后重试"
      />
      <CasbinPolicyView
        v-else-if="!snapshotPreviewLoading && snapshotPreview && policyView"
        :key="snapshotPreview.id"
        :model="policyView.model"
        :p="{ published: snapshotPreview.p, draft: null }"
        :g="null"
        :overlay-g="policyView.g ?? []"
        :diff-keys="snapshotPreview.diffVsPublished"
        :meta="snapshotPreviewMeta"
        initial-scope="diff"
        :scope-names="{ published: '快照内容', diff: '对照生效差异' }"
      />
    </div>
    <template #footer>
      <el-button
        v-if="snapshotPreview && !snapshotPreview.head"
        type="warning"
        :loading="restoringSnapshot"
        @click="onRestoreSnapshot(snapshotPreview)"
      >
        恢复到草稿
      </el-button>
      <el-button @click="snapshotPreviewVisible = false">
        关闭
      </el-button>
    </template>
  </el-dialog>

  <!-- ============ 手动创建快照 Dialog (PV10) ============ -->
  <el-dialog
    v-model="createSnapshotVisible"
    title="手动创建快照"
    width="480px"
  >
    <el-alert
      type="info"
      :closable="false"
      class="snapshot-dialog__hint"
      title="对当前生效集 (PUBLISHED) 存档; 名称可留空由系统自动生成。"
    />
    <el-form label-width="80px">
      <el-form-item label="名称">
        <el-input
          v-model="createSnapshotForm.name"
          maxlength="128"
          show-word-limit
          placeholder="可留空 (自动生成)"
        />
      </el-form-item>
      <el-form-item label="说明">
        <el-input
          v-model="createSnapshotForm.description"
          type="textarea"
          :rows="3"
          maxlength="255"
          show-word-limit
          placeholder="选填"
        />
      </el-form-item>
    </el-form>
    <template #footer>
      <el-button @click="createSnapshotVisible = false">
        取消
      </el-button>
      <el-button
        type="primary"
        :loading="createSnapshotSaving"
        @click="onCreateSnapshot"
      >
        创建
      </el-button>
    </template>
  </el-dialog>

  <!-- ============ 改备注 Dialog (PV11: 仅 name/description, 快照内容不可变) ============ -->
  <el-dialog
    v-model="remarkDialogVisible"
    title="改备注 — 快照元信息"
    width="480px"
  >
    <el-alert
      type="info"
      :closable="false"
      class="snapshot-dialog__hint"
      title="仅修改名称与说明; 快照内容 (策略行/checksum) 不可变, 修改将记审计。"
    />
    <el-form label-width="80px">
      <el-form-item label="名称">
        <el-input
          v-model="remarkForm.name"
          maxlength="128"
          show-word-limit
        />
      </el-form-item>
      <el-form-item label="说明">
        <el-input
          v-model="remarkForm.description"
          type="textarea"
          :rows="3"
          maxlength="255"
          show-word-limit
        />
      </el-form-item>
    </el-form>
    <template #footer>
      <el-button @click="remarkDialogVisible = false">
        取消
      </el-button>
      <el-button
        type="primary"
        :loading="remarkSaving"
        @click="onSaveRemark"
      >
        保存
      </el-button>
    </template>
  </el-dialog>

  <!-- ============ 发布确认 Dialog (PV8: 可选 remark + 策略视图入口) ============ -->
  <el-dialog
    v-model="publishConfirmVisible"
    title="发布草稿"
    width="560px"
  >
    <p class="publish-confirm__summary">
      将发布全部草稿变更 (+{{ summary.add }} −{{ summary.remove }} ~{{ summary.modify }}),
      原子替换生效集并自动产生快照。确认发布?
    </p>
    <el-input
      v-model="publishRemark"
      type="textarea"
      :rows="3"
      maxlength="255"
      show-word-limit
      placeholder="发布备注 (选填, ≤255) — 写入新快照描述与发布审计"
      class="publish-confirm__remark"
    />
    <el-link
      type="primary"
      :underline="false"
      class="publish-confirm__preview-link"
      @click="openPolicyPreview('diff'); publishConfirmVisible = false"
    >
      以策略视图查看本次变更 →
    </el-link>
    <template #footer>
      <el-button @click="publishConfirmVisible = false">
        取消
      </el-button>
      <el-button
        type="primary"
        :loading="publishing"
        @click="onConfirmPublish"
      >
        确认发布
      </el-button>
    </template>
  </el-dialog>

  <!-- ============ 发布结果对话框 ============ -->
  <el-dialog
    v-model="publishResultVisible"
    title="发布完成"
    width="520px"
  >
    <template v-if="publishResult">
      <el-descriptions
        :column="1"
        border
      >
        <el-descriptions-item label="发布策略数">
          {{ publishResult.publishedCount }}
        </el-descriptions-item>
        <el-descriptions-item label="新增 / 移除">
          +{{ publishResult.added?.length ?? 0 }} / −{{ publishResult.removed?.length ?? 0 }}
        </el-descriptions-item>
        <el-descriptions-item label="新快照">
          {{ publishResult.snapshotId }}
        </el-descriptions-item>
        <el-descriptions-item label="发布前快照 (可回滚)">
          {{ publishResult.prePublishSnapshotId }}
        </el-descriptions-item>
      </el-descriptions>
      <el-alert
        v-if="publishNoChange"
        type="info"
        :closable="false"
        class="publish-result__hint"
        title="内容未变化，未产生新快照；备注已记入审计。"
      />
      <el-alert
        v-else
        type="success"
        :closable="false"
        class="publish-result__hint"
        title="已原子替换生效集并重载判定引擎; 回滚走「快照管理 → 恢复到草稿 → 再发布」。"
      />
    </template>
    <template #footer>
      <el-button
        type="primary"
        @click="publishResultVisible = false"
      >
        知道了
      </el-button>
    </template>
  </el-dialog>

  <!-- ============ ABAC 条件编辑 Dialog (Phase 3, 单次草稿整集保存) ============ -->
  <el-dialog
    v-model="conditionDialogVisible"
    :title="`条件编辑 — ${selectedRole?.code ?? ''} × ${conditionTargetPerm}`"
    width="760px"
  >
    <el-alert
      type="info"
      :closable="false"
      class="condition-dialog__hint"
      title="结构化编辑 (禁自由文本); 保存即整集覆盖草稿区, 发布后才生效。"
    />
    <ConditionEditor
      v-model="conditionEditNode"
      :metadata="attrMetadata"
    />
    <template #footer>
      <el-button @click="conditionDialogVisible = false">
        取消
      </el-button>
      <el-button
        type="primary"
        :loading="conditionSaving"
        @click="onSaveCondition"
      >
        存入草稿
      </el-button>
    </template>
  </el-dialog>

  <!-- ============ 新建 / 编辑角色 Dialog ============ -->
  <el-dialog
    v-model="roleDialogVisible"
    :title="roleDialogMode === 'create' ? '新建角色' : `编辑角色 ${editingRole?.code ?? ''}`"
    width="480px"
    @closed="resetRoleForm"
  >
    <el-form
      ref="roleFormRef"
      :model="roleForm"
      :rules="roleFormRules"
      label-width="80px"
    >
      <el-form-item
        label="角色码"
        prop="code"
      >
        <el-input
          v-model="roleForm.code"
          :disabled="roleDialogMode === 'edit'"
          placeholder="大写字母/数字/下划线, 如 OPS_READONLY"
        />
        <div
          v-if="roleDialogMode === 'create'"
          class="muted"
        >
          创建后不可修改
        </div>
      </el-form-item>
      <el-form-item
        label="名称"
        prop="name"
      >
        <el-input
          v-model="roleForm.name"
          placeholder="展示名, 如 运维只读"
          maxlength="64"
        />
      </el-form-item>
      <el-form-item
        label="说明"
        prop="description"
      >
        <el-input
          v-model="roleForm.description"
          type="textarea"
          :rows="2"
          maxlength="255"
        />
      </el-form-item>
      <el-form-item
        v-if="roleDialogMode === 'edit'"
        label="状态"
      >
        <el-switch
          v-model="roleForm.enabled"
          active-text="启用"
          inactive-text="禁用"
        />
      </el-form-item>
    </el-form>
    <template #footer>
      <el-button @click="roleDialogVisible = false">
        取消
      </el-button>
      <el-button
        type="primary"
        :loading="roleSaving"
        @click="onSubmitRole"
      >
        保存
      </el-button>
    </template>
  </el-dialog>

  <!-- ============ 继承设置 Dialog (v3: parents 全量替换, 直改直生效) ============ -->
  <el-dialog
    v-model="parentsDialogVisible"
    :title="`继承设置 — ${parentsTarget?.name ?? ''} (${parentsTarget?.code ?? ''})`"
    width="480px"
  >
    <el-alert
      type="info"
      :closable="false"
      class="parents-dialog__hint"
      title="子角色生效权限 = 自身授权 + 全部父链授权 (PUBLISHED 口径); 全量替换, 保存即生效并记审计。不允许成环继承。"
    />
    <el-form
      v-loading="parentsLoading"
      label-width="80px"
    >
      <el-form-item label="继承自">
        <el-select
          v-model="parentsSelected"
          multiple
          filterable
          collapse-tags
          collapse-tags-tooltip
          placeholder="选择父角色 (可多选; 清空 = 无继承)"
          class="parents-dialog__select"
        >
          <el-option
            v-for="opt in parentOptions"
            :key="opt.code"
            :value="opt.code"
            :disabled="opt.disabled"
            :label="opt.name"
          >
            <span class="parents-dialog__option-name">{{ opt.name }} ({{ opt.code }})</span>
            <el-tag
              v-if="opt.code === ADMIN_ROLE_CODE"
              size="small"
              type="danger"
              effect="plain"
            >
              不可作为父角色
            </el-tag>
            <el-tag
              v-else-if="opt.code === parentsTarget?.code"
              size="small"
              type="info"
              effect="plain"
            >
              不可继承自身
            </el-tag>
            <el-tag
              v-else-if="opt.builtin"
              size="small"
              type="info"
              effect="plain"
            >
              预置
            </el-tag>
          </el-option>
        </el-select>
      </el-form-item>
    </el-form>
    <template #footer>
      <el-button @click="parentsDialogVisible = false">
        取消
      </el-button>
      <el-button
        type="primary"
        :loading="parentsSaving"
        :disabled="parentsLoading"
        @click="onSaveParents"
      >
        保存
      </el-button>
    </template>
  </el-dialog>
</template>

<script setup lang="ts">
import { computed, onMounted, reactive, ref, watch } from 'vue'
import { ElMessage, ElMessageBox, type FormInstance, type FormRules, type TreeInstance } from 'element-plus'
import { Camera, Collection, Plus } from '@element-plus/icons-vue'
import PageHeader from '@/components/common/PageHeader.vue'
import EmptyState from '@/components/common/EmptyState.vue'
import TimeDisplay from '@/components/common/TimeDisplay.vue'
import * as permApi from '@/api/permission'
import { ROLE_INHERIT_CYCLE_CODE } from '@/api/permission'
import type {
  AttributeMetadataVO,
  CatalogTreeVO,
  ConditionNode,
  DraftDiffItem,
  DraftDiffVO,
  DraftPolicyLine,
  InheritedGrant,
  ParentRole,
  PolicyViewVO,
  PublishResultVO,
  RoleCreateRequest,
  RoleVO,
  SnapshotDetailVO,
  SnapshotKind,
  SnapshotVO
} from '@/api/permission'
import ConditionEditor from '@/components/business/condition/ConditionEditor.vue'
import CasbinPolicyView from '@/components/business/policy-view/CasbinPolicyView.vue'
import type { PolicyScopeKey } from '@/components/business/policy-view/types'
import {
  ADMIN_ROLE_CODE,
  HIGH_RISK_ROLE_CODES,
  PRESET_ROLE_META,
  SENSITIVE_ROLE_CODES,
  isAdminRole
} from '@/constants/roles'
import { normalizeTree } from '@/utils/conditionTree'
import { diffSummary, normalizeChangeType, roleCodeOf } from '@/utils/draftDiff'
import { useErrorHandler } from '@/composables/useErrorHandler'
import { isCancelError } from '@/utils/errors'

const { handle } = useErrorHandler()

const activeTab = ref<'roles' | 'catalog' | 'policy'>('roles')

// ============ 草稿 / 发布 / 快照 (全局口径) ============
const draft = ref<DraftDiffVO>({ hasDraft: false, draftToken: '', items: [] })
const summary = computed(() => diffSummary(draft.value.items ?? []))
/** 授权树 own 口径提示开关: true = 草稿区存在 (grants 走草稿优先). */
const currentGrantsHasDraft = computed(() => draft.value.hasDraft)

async function reloadDraft() {
  try {
    draft.value = await permApi.getDraftDiff()
  } catch (e) {
    handle(e, { silent: true })
  }
}

// ============ 策略视图 (入口 1: 主 Tab; 懒加载 + 发布/恢复后失效重拉) ============
const policyView = ref<PolicyViewVO | null>(null)
const policyViewLoading = ref(false)
const policyViewLoaded = ref(false)
/** 「高级预览」/ 发布弹窗链接预置差异态 — 通过 remountKey 让内核重读 initialScope. */
const policyInitialScope = ref<PolicyScopeKey>('published')
const policyRemountKey = ref(0)

async function ensurePolicyView(force = false) {
  // 守卫: tab watch 与「高级预览」按钮可能同拍触发, in-flight 去重
  if (policyViewLoading.value && !force) return
  if (policyViewLoaded.value && !force) return
  policyViewLoading.value = true
  try {
    policyView.value = await permApi.getPolicyView()
    policyViewLoaded.value = true
  } catch (e) {
    handle(e)
  } finally {
    policyViewLoading.value = false
  }
}

/** 发布 / 丢弃 / 恢复后: 视图数据失效 — 若在策略视图 tab 立即重拉. */
function invalidatePolicyView() {
  policyViewLoaded.value = false
  if (activeTab.value === 'policy') ensurePolicyView()
}

/** 双口径 p 数据源 (策略视图 tab); draft 恒存在 (PV4) — 快照详情场景 draft=null. */
const policyDual = computed(() => ({
  published: policyView.value?.published?.p ?? [],
  draft: policyView.value
    ? { hasDraft: policyView.value.draft.hasDraft, p: policyView.value.draft.p }
    : null
}))

const policyViewMeta = computed(() => ({
  source: '实时策略视图',
  diffLabel: '草稿 ↔ 生效'
}))

/** 高级预览入口: 切策略视图 tab + 预置口径 (差异稳定从状态栏/发布弹窗进入). */
function openPolicyPreview(scope: PolicyScopeKey) {
  activeTab.value = 'policy'
  policyInitialScope.value = scope
  policyRemountKey.value++
  ensurePolicyView()
}

watch(activeTab, (tab) => {
  if (tab === 'policy' && !policyViewLoaded.value) ensurePolicyView()
})

// ---- diff 抽屉 ----
const diffDrawerVisible = ref(false)
const diffLoading = ref(false)

async function openDiffDrawer() {
  diffDrawerVisible.value = true
  diffLoading.value = true
  await reloadDraft()
  diffLoading.value = false
}

function diffTagType(item: DraftDiffItem): 'success' | 'danger' | 'warning' | 'info' {
  switch (normalizeChangeType(item.changeType)) {
    case 'ADD':
      return 'success'
    case 'REMOVE':
      return 'danger'
    case 'MODIFY':
      return 'warning'
    default:
      return 'info'
  }
}

function diffTagLabel(item: DraftDiffItem): string {
  switch (normalizeChangeType(item.changeType)) {
    case 'ADD':
      return '新增'
    case 'REMOVE':
      return '移除'
    case 'MODIFY':
      return '变更'
    default:
      return item.changeType ?? '-'
  }
}

// ---- 发布 (PV8: 可选 remark + 零变化提示 + 策略视图入口) ----
const publishing = ref(false)
const publishConfirmVisible = ref(false)
const publishRemark = ref('')
const publishResultVisible = ref(false)
const publishResult = ref<PublishResultVO | null>(null)

/** 零内容变化发布判定 (SPEC §3: added=0 && removed=0 → 提示快照未新增但备注仍入审计). */
const publishNoChange = computed(
  () =>
    !!publishResult.value &&
    (publishResult.value.added?.length ?? 0) === 0 &&
    (publishResult.value.removed?.length ?? 0) === 0
)

async function onPublish() {
  await reloadDraft()
  publishRemark.value = ''
  publishConfirmVisible.value = true
}

async function onConfirmPublish() {
  publishing.value = true
  try {
    publishResult.value = await permApi.publishDraft(publishRemark.value)
    publishConfirmVisible.value = false
    publishResultVisible.value = true
    invalidatePolicyView()
    await Promise.all([reloadDraft(), reloadSelectedRoleGrants(), reloadCatalogQuietly()])
  } catch (e) {
    handle(e)
  } finally {
    publishing.value = false
  }
}

// ---- 丢弃草稿 ----
async function onDiscardDraft() {
  try {
    await ElMessageBox.confirm(
      '丢弃草稿区全部未发布变更 (不影响当前生效集)。确认丢弃?',
      '丢弃草稿',
      { type: 'warning', confirmButtonText: '确认丢弃', cancelButtonText: '取消' }
    )
  } catch (e) {
    if (isCancelError(e)) return
    handle(e)
    return
  }
  try {
    await permApi.discardDraft()
    ElMessage.success('草稿已丢弃')
    invalidatePolicyView()
    await Promise.all([reloadDraft(), reloadSelectedRoleGrants()])
  } catch (e) {
    handle(e)
  }
}

// ---- 快照 (SPEC_POLICY_INSPECTOR §4.5: kind/operator 列 + 预览 + 手动创建 + 改备注) ----
const snapshotDrawerVisible = ref(false)
const snapshotsLoading = ref(false)
const snapshots = ref<SnapshotVO[]>([])
const restoringSnapshot = ref(false)

/** kind 徽标 (SPEC PV12; 未知值兜底原文). */
const SNAPSHOT_KIND_META: Record<SnapshotKind, { label: string; type: 'primary' | 'info' | 'warning' }> = {
  PUBLISH_HEAD: { label: '发布点', type: 'primary' },
  AUTO_PRE_PUBLISH: { label: '自动备份', type: 'info' },
  MANUAL: { label: '手动', type: 'warning' }
}

function snapshotKindMeta(kind: SnapshotKind | undefined): { label: string; type: 'primary' | 'info' | 'warning' } {
  return (kind && SNAPSHOT_KIND_META[kind]) ?? { label: kind ?? '—', type: 'info' }
}

async function openSnapshotDrawer() {
  snapshotDrawerVisible.value = true
  snapshotsLoading.value = true
  try {
    snapshots.value = await permApi.listSnapshots()
  } catch (e) {
    handle(e)
  } finally {
    snapshotsLoading.value = false
  }
}

async function reloadSnapshots() {
  try {
    snapshots.value = await permApi.listSnapshots()
  } catch (e) {
    handle(e)
  }
}

// ---- 快照预览 (入口 2: 80% Dialog, 默认对照当前生效差异态) ----
const snapshotPreviewVisible = ref(false)
const snapshotPreviewLoading = ref(false)
const snapshotPreview = ref<SnapshotDetailVO | null>(null)

const snapshotPreviewMeta = computed(() => ({
  source: `快照: ${snapshotPreview.value?.name ?? ''}`,
  time: snapshotPreview.value?.createTime ?? null,
  checksum: snapshotPreview.value?.checksum ?? null,
  remark: snapshotPreview.value?.description ?? null,
  diffLabel: '快照 ↔ 当前生效'
}))

async function openSnapshotPreview(snap: SnapshotVO) {
  snapshotPreviewVisible.value = true
  snapshotPreviewLoading.value = true
  snapshotPreview.value = null
  try {
    // 快照详情不携带 model — 模型信息取用 policy-view 的同一份 (静态, 全局同源)
    await ensurePolicyView()
    snapshotPreview.value = await permApi.getSnapshotDetail(snap.id)
  } catch (e) {
    handle(e)
  } finally {
    snapshotPreviewLoading.value = false
  }
}

// ---- 手动创建快照 (PV10) ----
const createSnapshotVisible = ref(false)
const createSnapshotSaving = ref(false)
const createSnapshotForm = reactive({ name: '', description: '' })

function openCreateSnapshot() {
  createSnapshotForm.name = ''
  createSnapshotForm.description = ''
  createSnapshotVisible.value = true
}

async function onCreateSnapshot() {
  createSnapshotSaving.value = true
  try {
    await permApi.createSnapshot({
      name: createSnapshotForm.name || null,
      description: createSnapshotForm.description || null
    })
    ElMessage.success('快照已创建')
    createSnapshotVisible.value = false
    await reloadSnapshots()
  } catch (e) {
    handle(e)
  } finally {
    createSnapshotSaving.value = false
  }
}

// ---- 改备注 (PV11: 仅 name/description) ----
const remarkDialogVisible = ref(false)
const remarkSaving = ref(false)
const remarkTarget = ref<SnapshotVO | null>(null)
const remarkForm = reactive({ name: '', description: '' })

function openRemarkDialog(snap: SnapshotVO) {
  remarkTarget.value = snap
  remarkForm.name = snap.name ?? ''
  remarkForm.description = snap.description ?? ''
  remarkDialogVisible.value = true
}

async function onSaveRemark() {
  const snap = remarkTarget.value
  if (!snap) return
  remarkSaving.value = true
  try {
    await permApi.updateSnapshotMeta(snap.id, {
      name: remarkForm.name || null,
      description: remarkForm.description || null
    })
    ElMessage.success('备注已更新')
    remarkDialogVisible.value = false
    await reloadSnapshots()
  } catch (e) {
    handle(e)
  } finally {
    remarkSaving.value = false
  }
}

async function onRestoreSnapshot(snap: Pick<SnapshotVO, 'id' | 'name'>) {
  try {
    await ElMessageBox.confirm(
      `恢复快照「${snap.name}」到草稿区 (不直接生效)? 恢复后需在状态栏再点「发布」。当前已有草稿将被覆盖。`,
      '恢复快照',
      { type: 'warning', confirmButtonText: '恢复到草稿', cancelButtonText: '取消' }
    )
  } catch (e) {
    if (isCancelError(e)) return
    handle(e)
    return
  }
  restoringSnapshot.value = true
  try {
    await permApi.restoreSnapshot(snap.id)
    ElMessage.success('已恢复到草稿区, 请检查后发布')
    snapshotPreviewVisible.value = false
    snapshotDrawerVisible.value = false
    invalidatePolicyView()
    await Promise.all([reloadDraft(), reloadSelectedRoleGrants()])
  } catch (e) {
    handle(e)
  } finally {
    restoringSnapshot.value = false
  }
}

async function reloadSelectedRoleGrants() {
  const role = selectedRole.value
  if (role) await loadGrants(role)
}

// ============ 数据加载 (角色 / 目录 / 各角色父继承 — 卡片墙数据源) ============
const roles = ref<RoleVO[]>([])
const catalog = ref<CatalogTreeVO[]>([])
const rolesLoading = ref(false)
const catalogLoading = ref(false)

/** 角色码 → 父角色列表 (生效口径 g 行; 卡片"继承自 X" + 授权页头) */
const parentsByCode = ref<Record<string, ParentRole[]>>({})

/** 卡片"继承自"文本 — 多父拼接, 无继承显式标注 (继承链结构透明度, v3 C 任务) */
function parentsLabel(code: string | undefined): string {
  if (!code) return '无继承'
  const ps = parentsByCode.value[code] ?? []
  if (isAdminRole(code)) return '— (超管链锁定)'
  if (!ps.length) return '无继承'
  return ps.map((p) => p.name ?? p.code ?? '').filter(Boolean).join(' + ')
}

async function reloadAll() {
  rolesLoading.value = true
  catalogLoading.value = true
  try {
    roles.value = await permApi.listRoles()
  } catch (e) {
    handle(e)
  } finally {
    rolesLoading.value = false
  }
  try {
    catalog.value = await permApi.getCatalog()
  } catch (e) {
    handle(e)
  } finally {
    catalogLoading.value = false
  }
  await loadAllParents()
}

/** 逐个角色拉父继承; 单角色失败静默兜底为空数组 (不炸整面墙). */
async function loadAllParents() {
  const map: Record<string, ParentRole[]> = {}
  await Promise.all(
    (roles.value ?? []).map(async (r) => {
      const code = r.code
      if (!code) return
      try {
        const vo = await permApi.getRoleParents(code)
        map[code] = [...(vo.parents ?? [])]
      } catch {
        map[code] = []
      }
    })
  )
  parentsByCode.value = map
}

// ============ 授权树 (v3 B 任务: own 草稿口径 + inherited 置灰展示) ============
interface GrantTreeNode {
  key: string
  label: string
  /** 仅叶子: 经父链继承 (且非 own) 时置灰禁编辑 + 徽标来源; own/未授权为 null */
  inherited?: InheritedGrant | null
  children?: GrantTreeNode[]
}

const selectedRole = ref<RoleVO | null>(null)
const grantTreeRef = ref<TreeInstance>()
const grantsLoading = ref(false)
const grantSaving = ref(false)

/** permCode → 继承来源 (仅"非 own"的继承点; 加载授权时刷新) */
const inheritedByPerm = ref<Map<string, InheritedGrant>>(new Map())

const grantTreeData = computed<GrantTreeNode[]>(() =>
  catalog.value.map((group) => ({
    key: `group:${group.group}`,
    label: group.group,
    children: (group.points ?? []).map((p) => {
      const code = p.code ?? ''
      return {
        key: code,
        label: `${p.name} (${code})`,
        inherited: inheritedByPerm.value.get(code) ?? null
      }
    })
  }))
)

/** 进入授权编辑模式 — 拉 own (草稿口径) + inherited (生效口径) + 草稿行集. */
async function openGrants(role: RoleVO) {
  selectedRole.value = role
  await loadGrants(role)
}

async function loadGrants(role: RoleVO) {
  grantsLoading.value = true
  try {
    const [grants, lines] = await Promise.all([
      permApi.getRoleGrants(role.code),
      permApi.getDraftLines()
    ])
    const own = grants.permCodes ?? []
    const ownSet = new Set(own)
    // own 优先: 与 own 重合的继承点不置灰 (own 草稿语义不变, V5)
    const inh = (grants.inherited ?? []).filter((i) => i.permCode && !ownSet.has(i.permCode))
    inheritedByPerm.value = new Map(inh.map((i) => [i.permCode, i]))
    // el-tree 级联语义: 只 set 叶子 key — own (可编辑) + 继承点 (disabled 仍显示勾选)
    grantTreeRef.value?.setCheckedKeys([...own, ...inheritedByPerm.value.keys()])
    draftLines.value = lines
  } catch (e) {
    handle(e)
  } finally {
    grantsLoading.value = false
  }
}

async function onSaveGrants() {
  const role = selectedRole.value
  if (!role || !grantTreeRef.value) return
  // 叶子 key 即权限点编码; 分组节点 key 带 group: 前缀, 过滤掉防御
  const leafKeys = grantTreeRef.value
    .getCheckedKeys(true)
    .filter((k): k is string => typeof k === 'string' && !k.startsWith('group:'))
  // 保存只写 own — 剔除置灰的继承点 (继承由父角色/parents 管理)
  const ownKeys = leafKeys.filter((k) => !inheritedByPerm.value.has(k))
  grantSaving.value = true
  try {
    await permApi.updateRoleGrants(role.code, ownKeys)
    ElMessage.success(`已存入草稿: ${role.code} (${ownKeys.length} 项), 发布后生效`)
    // 状态栏 + 授权概览需要同步
    reloadDraft()
    reloadCatalogQuietly()
  } catch (e) {
    handle(e)
  } finally {
    grantSaving.value = false
  }
}

// ---- 树搜索 + 只看有变更 (v3 B 任务) ----
const grantSearch = ref('')
const onlyChanged = ref(false)

/** 选中角色的草稿变更权限点集合 (新增 + 移除; 数据来自全局 diff 中该角色的行) */
const changedPermCodes = computed<Set<string>>(() => {
  const role = selectedRole.value
  const set = new Set<string>()
  if (!role) return set
  for (const item of draft.value.items ?? []) {
    if (roleCodeOf(item.subCode) === role.code && item.objCode) set.add(item.objCode)
  }
  return set
})

/** 含变更子孙的分组 key 集合 (父节点过滤豁免 — el-tree 父可见即子可见路径) */
const changedGroupKeys = computed<Set<string>>(() => {
  const set = new Set<string>()
  for (const group of catalog.value) {
    if ((group.points ?? []).some((p) => changedPermCodes.value.has(p.code ?? ''))) {
      set.add(`group:${group.group}`)
    }
  }
  return set
})

watch([grantSearch, onlyChanged], () => {
  grantTreeRef.value?.filter('')
})

function grantFilterNode(_value: string, data: Record<string, unknown>): boolean {
  const node = data as unknown as GrantTreeNode
  const key = String(node.key)
  const isGroup = key.startsWith('group:')
  const q = grantSearch.value.trim().toLowerCase()
  if (q && !node.label.toLowerCase().includes(q)) return false
  if (onlyChanged.value) {
    return isGroup ? changedGroupKeys.value.has(key) : changedPermCodes.value.has(key)
  }
  return true
}

async function reloadCatalogQuietly() {
  try {
    catalog.value = await permApi.getCatalog()
  } catch (e) {
    handle(e, { silent: true })
  }
}

// ============ 角色 CRUD ============
const roleDialogVisible = ref(false)
const roleDialogMode = ref<'create' | 'edit'>('create')
const editingRole = ref<RoleVO | null>(null)
const roleSaving = ref(false)
const roleFormRef = ref<FormInstance>()
const roleForm = reactive({
  code: '',
  name: '',
  description: '',
  enabled: true
})

const roleFormRules: FormRules = {
  code: [
    { required: true, message: '请输入角色码', trigger: 'blur' },
    {
      pattern: /^[A-Z][A-Z0-9_]{1,63}$/,
      message: '大写字母/数字/下划线, 2-64 位',
      trigger: 'blur'
    }
  ],
  name: [
    { required: true, message: '请输入名称', trigger: 'blur' },
    { max: 64, message: '不超过 64 字', trigger: 'blur' }
  ]
}

function openCreate() {
  roleDialogMode.value = 'create'
  editingRole.value = null
  roleDialogVisible.value = true
}

function openEdit(role: RoleVO) {
  roleDialogMode.value = 'edit'
  editingRole.value = role
  roleForm.code = role.code
  roleForm.name = role.name
  roleForm.description = role.description ?? ''
  roleForm.enabled = role.status === 1
  roleDialogVisible.value = true
}

function resetRoleForm() {
  roleForm.code = ''
  roleForm.name = ''
  roleForm.description = ''
  roleForm.enabled = true
  roleFormRef.value?.clearValidate()
}

async function onSubmitRole() {
  try {
    await roleFormRef.value?.validate()
  } catch {
    return
  }
  roleSaving.value = true
  try {
    if (roleDialogMode.value === 'create') {
      const req: RoleCreateRequest = {
        code: roleForm.code,
        name: roleForm.name,
        description: roleForm.description || undefined
      }
      await permApi.createRole(req)
      ElMessage.success('角色已创建')
    } else if (editingRole.value) {
      await permApi.updateRole(editingRole.value.code, {
        name: roleForm.name,
        description: roleForm.description || undefined,
        status: roleForm.enabled ? 1 : 0
      })
      ElMessage.success('角色已更新')
    }
    roleDialogVisible.value = false
    reloadAll()
  } catch (e) {
    handle(e, { silent: true })
  } finally {
    roleSaving.value = false
  }
}

async function onDeleteRole(role: RoleVO) {
  try {
    await ElMessageBox.confirm(
      `确定删除角色 ${role.name} (${role.code})? 其授权与绑定将被级联清理并记审计。`,
      '删除角色',
      { type: 'warning', confirmButtonText: '确认删除', cancelButtonText: '取消' }
    )
  } catch (e) {
    if (isCancelError(e)) return
    handle(e)
    return
  }
  try {
    await permApi.deleteRole(role.code)
    ElMessage.success('角色已删除')
    if (selectedRole.value?.code === role.code) selectedRole.value = null
    reloadAll()
  } catch (e) {
    handle(e)
  }
}

// ============ 继承设置 (v3: parents 全量替换; 环 43_048 / ADMIN 链 43_046+43_049) ============
const parentsDialogVisible = ref(false)
const parentsTarget = ref<RoleVO | null>(null)
const parentsLoading = ref(false)
const parentsSaving = ref(false)
const parentsSelected = ref<string[]>([])

interface ParentOption {
  code: string
  name: string
  builtin: boolean
  disabled: boolean
}

/** 父角色候选 = 全部角色; ADMIN (43_049) 与自身置灰禁选并标注原因. */
const parentOptions = computed<ParentOption[]>(() =>
  (roles.value ?? []).map((r) => {
    const code = r.code ?? ''
    return {
      code,
      name: r.name ?? code,
      builtin: !!r.builtin,
      disabled: code === ADMIN_ROLE_CODE || code === parentsTarget.value?.code
    }
  })
)

async function openParentsDialog(role: RoleVO) {
  if (isAdminRole(role.code)) return // ADMIN 卡片无入口, 双保险
  parentsTarget.value = role
  parentsDialogVisible.value = true
  parentsLoading.value = true
  try {
    const vo = await permApi.getRoleParents(role.code)
    parentsSelected.value = (vo.parents ?? []).map((p) => p.code).filter((c): c is string => !!c)
  } catch (e) {
    handle(e)
  } finally {
    parentsLoading.value = false
  }
}

async function onSaveParents() {
  const role = parentsTarget.value
  if (!role) return
  parentsSaving.value = true
  try {
    await permApi.setRoleParents(role.code, [...parentsSelected.value])
    ElMessage.success(`继承已更新: ${role.code}`)
    parentsDialogVisible.value = false
    // 卡片墙"继承自"标签即时刷新 (生效口径, 不进草稿)
    await loadAllParents()
    // 若正在编辑该角色授权, 继承展示 (置灰点) 同步刷新
    if (selectedRole.value?.code === role.code) await loadGrants(role)
  } catch (e) {
    if ((e as { code?: number } | null)?.code === ROLE_INHERIT_CYCLE_CODE) {
      ElMessage.error('不允许成环继承')
    } else {
      handle(e)
    }
  } finally {
    parentsSaving.value = false
  }
}

// ============ ABAC 条件编辑 (Phase 3) ============
/** 草稿乐观锁冲突业务码 (POLICY_DRAFT_CONFLICT). */
const DRAFT_CONFLICT_CODE = 43055

const attrMetadata = ref<AttributeMetadataVO | null>(null)
/** 草稿口径完整 p 行集 (选中角色时加载; 条件保存的唯一重构来源). */
const draftLines = ref<DraftPolicyLine[]>([])
const conditionDialogVisible = ref(false)
const conditionTargetPerm = ref('')
const conditionEditNode = ref<ConditionNode | null>(null)
const conditionSaving = ref(false)

/** 选中角色下带 ABAC 条件的权限点编码集 (树叶子徽标数据源). */
const conditionedCodes = computed(() => {
  const code = selectedRole.value?.code
  if (!code) return new Set<string>()
  return new Set(
    draftLines.value
      .filter((l) => l.roleCode === code && l.conditionJson != null)
      .map((l) => l.objCode)
  )
})

async function loadDraftLinesQuietly() {
  try {
    draftLines.value = await permApi.getDraftLines()
  } catch (e) {
    handle(e, { silent: true })
  }
}

async function openConditionDialog(permCode: string) {
  const role = selectedRole.value
  if (!role) return
  // 条件只能挂在已授权的行上
  const granted = grantTreeRef.value?.getCheckedKeys(true).includes(permCode) ?? false
  if (!granted) {
    ElMessage.warning('先勾选此权限点, 再配置条件')
    return
  }
  conditionTargetPerm.value = permCode
  // tree 勾选可能尚未存入草稿 — conditionJson 仅以已落库的行为源
  const line = draftLines.value.find((l) => l.roleCode === role.code && l.objCode === permCode)
  conditionEditNode.value = line?.conditionJson ?? null
  conditionDialogVisible.value = true
}

async function onSaveCondition() {
  const role = selectedRole.value
  if (!role) return
  conditionSaving.value = true
  try {
    const normalized = conditionEditNode.value
      ? normalizeTree(conditionEditNode.value, attrMetadata.value?.functions ?? [])
      : null

    // 整集重构: 目标行换成新版本, 其余行原样保留 (条件回显/他人编辑不丢)
    const target: DraftPolicyLine = {
      roleCode: role.code,
      objCode: conditionTargetPerm.value,
      ...(normalized
        ? { conditionJson: normalized }
        : { ruleExpr: 'no_rule' })
    }
    const lines = draftLines.value.map((l) =>
      l.roleCode === role.code && l.objCode === conditionTargetPerm.value ? target : l
    )
    if (!lines.some((l) => l.roleCode === role.code && l.objCode === conditionTargetPerm.value)) {
      lines.push(target)
    }

    await permApi.saveDraft(lines, draft.value.draftToken ?? '')
    ElMessage.success(normalized ? '条件已存入草稿, 发布后生效' : '已清除条件 (no_rule), 发布后生效')
    conditionDialogVisible.value = false
    await Promise.all([reloadDraft(), loadDraftLinesQuietly()])
  } catch (e) {
    if ((e as { code?: number } | null)?.code === DRAFT_CONFLICT_CODE) {
      ElMessageBox.alert('草稿已被其他操作更新 (乐观锁冲突), 已为你刷新最新草稿, 请重试。', '草稿冲突', {
        type: 'warning',
        confirmButtonText: '好的'
      })
      await Promise.all([reloadDraft(), loadDraftLinesQuietly()])
      conditionDialogVisible.value = false
    } else {
      handle(e, { silent: true })
    }
  } finally {
    conditionSaving.value = false
  }
}

// ============ catalog 只读视图行 (分组行 + 点行, 树形表) ============
interface CatalogRow {
  code: string
  label: string
  isGroup: boolean
  grantedRoleCodes: string[]
  children?: CatalogRow[]
}

const catalogRows = computed<CatalogRow[]>(() =>
  catalog.value.map((group) => ({
    code: `group:${group.group}`,
    label: group.group,
    isGroup: true,
    grantedRoleCodes: [],
    children: (group.points ?? []).map((p) => ({
      code: p.code ?? '',
      label: `${p.name} (${p.code})`,
      isGroup: false,
      grantedRoleCodes: p.grantedRoleCodes ?? []
    }))
  }))
)

onMounted(() => {
  reloadAll()
  reloadDraft()
  permApi
    .getAttributesMetadata()
    .then((md) => {
      attrMetadata.value = md
    })
    .catch((e) => handle(e, { silent: true }))
})
</script>

<style scoped>
.page-body {
  padding: var(--sp-space-6);
}

.role-perm__tabs {
  margin-bottom: var(--sp-space-4);
}

/* ============ 角色卡片墙 (v3 C 任务) ============ */
.role-wall__toolbar {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: var(--sp-space-3);
  margin-bottom: var(--sp-space-3);
}

.role-wall__grid {
  display: grid;
  grid-template-columns: repeat(auto-fill, minmax(300px, 1fr));
  gap: var(--sp-space-3);
}

.role-card {
  display: flex;
  flex-direction: column;
  gap: var(--sp-space-2);
  padding: var(--sp-space-3);
  border: 1px solid var(--sp-border);
  border-radius: var(--sp-radius-md);
  background: var(--sp-surface-raised);
  transition: box-shadow 0.15s ease;
}

.role-card:hover {
  box-shadow: var(--sp-shadow-sm);
}

.role-card--admin {
  background: var(--sp-danger-soft, #fef0f0);
  border-color: var(--sp-danger, #f56c6c);
}

.role-card--disabled {
  opacity: 0.72;
}

.role-card__head {
  display: flex;
  align-items: center;
  flex-wrap: wrap;
  gap: var(--sp-space-1);
}

.role-card__name {
  font-weight: 600;
  color: var(--sp-text-primary);
}

.role-card__code {
  font-family: var(--sp-font-mono, monospace);
  font-size: var(--sp-font-size-xs);
  color: var(--sp-text-muted);
}

.role-card__desc {
  font-size: var(--sp-font-size-sm);
  color: var(--sp-text-secondary);
  min-height: 34px;
}

.role-card__sensitive-note {
  font-size: var(--sp-font-size-xs);
  color: var(--sp-danger, #f56c6c);
  line-height: 1.5;
}

.role-card__inherit {
  font-size: var(--sp-font-size-xs);
  color: var(--sp-text-muted);
}

.role-card__inherit b {
  color: var(--sp-text-secondary);
}

.role-card__actions {
  display: flex;
  align-items: center;
  gap: var(--sp-space-1);
  margin-top: auto;
  padding-top: var(--sp-space-1);
  border-top: 1px dashed var(--sp-border);
}

/* ============ 授权编辑 ============ */
.grant-panel__header {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: var(--sp-space-3);
  margin-bottom: var(--sp-space-3);
}

.grant-panel__title {
  display: inline-flex;
  align-items: center;
  gap: var(--sp-space-2);
}

.grant-panel__inherit {
  font-size: var(--sp-font-size-xs);
}

.grant-panel__filters {
  display: flex;
  align-items: center;
  gap: var(--sp-space-3);
  margin-bottom: var(--sp-space-2);
}

.grant-panel__search {
  max-width: 320px;
}

.grant-panel__only-changed {
  display: inline-flex;
  align-items: center;
  gap: var(--sp-space-1);
  font-size: var(--sp-font-size-sm);
  color: var(--sp-text-secondary);
  white-space: nowrap;
}

.grant-panel__tree {
  max-height: 60vh;
  overflow: auto;
  border: 1px solid var(--sp-border);
  border-radius: var(--sp-radius-md);
  padding: var(--sp-space-2);
}

.grant-panel__hint {
  margin-top: var(--sp-space-2);
}

.granted-tag {
  margin-right: var(--sp-space-1);
}

/* ============ 草稿状态栏 / 发布 ============ */
.draft-bar {
  display: flex;
  align-items: center;
  gap: var(--sp-space-3);
  margin-bottom: var(--sp-space-4);
}

.draft-bar .el-alert {
  flex: 1;
}

.draft-bar__content {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: var(--sp-space-3);
  width: 100%;
}

.draft-bar__actions {
  display: inline-flex;
  gap: var(--sp-space-2);
  flex-shrink: 0;
}

.draft-bar__snapshots {
  flex-shrink: 0;
}

.rule-expr {
  font-family: var(--sp-font-mono, monospace);
  font-size: var(--sp-font-size-sm);
}

.publish-result__hint {
  margin-top: var(--sp-space-3);
}

/* ============ 发布确认 (PV8) ============ */
.publish-confirm__summary {
  margin: 0 0 var(--sp-space-3);
  color: var(--sp-text-secondary);
  font-size: var(--sp-font-size-sm);
  line-height: 1.6;
}

.publish-confirm__remark {
  margin-bottom: var(--sp-space-2);
}

.publish-confirm__preview-link {
  font-size: var(--sp-font-size-sm);
}

/* ============ 快照抽屉 / 备注 Dialog ============ */
.snapshot-drawer__toolbar {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: var(--sp-space-3);
  margin-bottom: var(--sp-space-3);
}

.snapshot-drawer__create {
  flex-shrink: 0;
}

.snapshot-dialog__hint {
  margin-bottom: var(--sp-space-3);
}

.grant-tree-node {
  display: inline-flex;
  align-items: center;
  gap: var(--sp-space-1);
}

.grant-tree-node__tag {
  margin-left: var(--sp-space-1);
}

.grant-tree-node__cond-btn {
  visibility: hidden;
  padding: 0 var(--sp-space-1);
  height: 20px;
}

.el-tree-node__content:hover .grant-tree-node__cond-btn {
  visibility: visible;
}

.condition-dialog__hint {
  margin-bottom: var(--sp-space-3);
}

/* ============ 继承设置 Dialog ============ */
.parents-dialog__hint {
  margin-bottom: var(--sp-space-3);
}

.parents-dialog__select {
  width: 100%;
}

.parents-dialog__option-name {
  margin-right: var(--sp-space-2);
}

.parents-dialog__select :deep(.el-select-dropdown__item .el-tag) {
  margin-left: var(--sp-space-2);
}

.muted {
  color: var(--sp-text-muted);
  font-size: var(--sp-font-size-sm);
}
</style>
