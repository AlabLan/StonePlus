<template>
  <PageHeader
    title="新建发布单"
    subtitle="选可发版版本包 → 定范围 → 逐文件落位与预演 → 按发布单元冻结 (创建即草稿, 详情页分发/重启两段)"
  >
    <template #actions>
      <el-button @click="router.push('/release')">
        返回发版管理
      </el-button>
    </template>
  </PageHeader>

  <div class="page-body">
    <el-steps
      :active="activeStep"
      align-center
      finish-status="success"
      class="wizard-steps"
    >
      <el-step title="制品" />
      <el-step title="范围" />
      <el-step title="落位与预演" />
      <el-step title="发布单元与冻结" />
    </el-steps>

    <!-- ============ Step 1: 制品 (只选 FINALIZED 包) ============ -->
    <div
      v-show="activeStep === 0"
      class="step-panel"
    >
      <el-form
        label-width="96px"
        class="artifact-form"
      >
        <el-form-item
          label="发布单名称"
        >
          <el-input
            v-model="taskName"
            :placeholder="defaultTaskName ? `留空按「${defaultTaskName}」自动命名` : '留空自动命名'"
            :disabled="!serviceId"
            style="width: 380px"
            @input="taskNameTouched = true"
          />
          <div class="form-hint">
            用于发版列表展示; 未手动填写时按「服务集名 · 版本号」自动生成
          </div>
        </el-form-item>
        <el-form-item
          label="业务域"
        >
          <el-select
            v-model="domainFilter"
            clearable
            placeholder="全部域"
            style="width: 280px"
            @change="loadServiceItems"
          >
            <el-option
              v-for="d in domainItems"
              :key="d.id"
              :label="d.label"
              :value="d.id"
            />
          </el-select>
          <div class="form-hint">
            先按域收敛, 再选服务集 (域在服务台账「业务域」维度维护)
          </div>
        </el-form-item>
        <el-form-item
          label="服务集"
          required
        >
          <el-select
            v-model="serviceId"
            filterable
            placeholder="选择要发版的服务集"
            style="width: 380px"
          >
            <el-option
              v-for="s in serviceItems"
              :key="s.id"
              :label="s.label"
              :value="s.id"
            >
              <span>{{ s.label }}</span>
              <span
                v-if="s.attrs?.domainName"
                class="opt-sub"
              >{{ s.attrs.domainName }}</span>
            </el-option>
          </el-select>
        </el-form-item>
        <el-form-item
          label="版本包"
          required
        >
          <el-select
            v-model="artifactId"
            filterable
            clearable
            :loading="artifactsLoading"
            :disabled="!serviceId"
            placeholder="先选服务集, 再选可发版的版本包"
            style="width: 380px"
          >
            <el-option
              v-for="a in usableArtifacts"
              :key="a.id"
              :label="a.artifactVersion || '(未命名版本)'"
              :value="a.id"
            >
              <span>{{ a.artifactVersion }}</span>
              <span class="opt-sub">{{ a.fileCount }} 文件 · {{ formatFileSize(a.totalSize) }}</span>
            </el-option>
          </el-select>
          <div class="form-hint">
            只列出可发版 (已定稿且含文件) 的版本包。需要上传新版本? 请到
            <router-link to="/release">
              发版管理 → 制品库
            </router-link>
            建包、追加文件并定稿。
          </div>
        </el-form-item>
      </el-form>

      <!-- 版本包卡: 文件数 / 总大小 / 入库清单 -->
      <div
        v-if="artifactVo"
        class="artifact-card"
      >
        <div class="artifact-card__head">
          <span class="artifact-card__version">{{ artifactVo.artifactVersion }}</span>
          <el-tag
            type="success"
            size="small"
          >
            可发版
          </el-tag>
        </div>
        <el-descriptions
          :column="4"
          size="small"
          border
        >
          <el-descriptions-item label="文件数">
            {{ artifactVo.fileCount }}
          </el-descriptions-item>
          <el-descriptions-item label="总大小">
            {{ formatFileSize(artifactVo.totalSize) }}
          </el-descriptions-item>
          <el-descriptions-item label="上传人">
            {{ artifactVo.createBy || '-' }}
          </el-descriptions-item>
          <el-descriptions-item label="入库时间">
            <TimeDisplay
              :iso="artifactVo.createTime"
              format="YYYY-MM-DD HH:mm"
            />
          </el-descriptions-item>
          <el-descriptions-item
            label="包内文件"
            :span="4"
          >
            <span class="mono">{{ artifactFileNames.join('、') }}</span>
          </el-descriptions-item>
        </el-descriptions>
      </div>
    </div>

    <!-- ============ Step 2: 范围 ============ -->
    <div
      v-show="activeStep === 1"
      v-loading="instancesLoading"
      class="step-panel"
    >
      <el-form label-width="96px">
        <el-form-item label="发版范围">
          <el-radio-group v-model="scopeType">
            <el-radio-button value="ALL">
              服务全量 ({{ instances.length }} 台)
            </el-radio-button>
            <el-radio-button value="CLUSTER">
              发布单元 (按集群)
            </el-radio-button>
            <el-radio-button value="CUSTOM">
              自定义子集
            </el-radio-button>
          </el-radio-group>
        </el-form-item>
      </el-form>

      <div
        v-if="scopeType === 'CLUSTER'"
        class="scope-panel"
      >
        <template v-if="clusterChips.length">
          <div class="chip-group">
            <el-check-tag
              v-for="c in clusterChips"
              :key="c.id"
              :checked="checkedClusterIdSet.has(c.id)"
              @change="v => toggleCluster(c.id, v === true)"
            >
              {{ c.name }} ({{ c.count }})
            </el-check-tag>
          </div>
          <div
            v-if="unclusteredCount > 0"
            class="form-hint"
          >
            另有 {{ unclusteredCount }} 个实例未加入任何集群, 不在本档可选范围。
          </div>
        </template>
        <div
          v-else
          class="form-hint"
        >
          该服务集的实例还没有集群归属 — 请用「服务全量」或「自定义子集」。
        </div>
      </div>

      <div
        v-if="scopeType === 'CUSTOM'"
        class="scope-panel"
      >
        <el-button
          :icon="Plus"
          @click="customDrawerVisible = true"
        >
          选择实例
        </el-button>
        <span class="form-hint">已选 {{ customIds.length }} 台</span>
        <div
          v-if="customIds.length"
          class="chip-row"
        >
          <el-tag
            v-for="inst in frozenInstances"
            :key="inst.processId"
            closable
            @close="removeCustom(inst.processId)"
          >
            {{ inst.processName || inst.processId }} · {{ inst.ip }}
          </el-tag>
        </div>
      </div>

      <div class="scope-footer">
        <span>将冻结 <b>{{ frozenCount }}</b> 台 · DISABLED 实例已排除</span>
        <span
          v-if="overCap"
          class="danger-text"
        >
          · 超过单张发布单 {{ RELEASE_MAX_ITEMS }} 台上限, 请缩小范围
        </span>
      </div>

      <!-- 选中实例明细 (三档通用; 集群档按单元分组展开) -->
      <div
        v-if="frozenCount > 0"
        class="scope-detail"
      >
        <div class="scope-detail__head">
          <span class="section-title">选中实例 ({{ frozenCount }})</span>
          <el-button
            link
            type="primary"
            size="small"
            @click="detailCollapsed = !detailCollapsed"
          >
            {{ detailCollapsed ? '展开' : '收起' }}
          </el-button>
        </div>
        <template v-if="!detailCollapsed">
          <div
            v-for="group in detailGroups"
            :key="group.key"
            class="scope-detail__group"
          >
            <div class="scope-detail__group-title">
              {{ group.name }}
              <span class="muted">{{ group.instances.length }} 台</span>
            </div>
            <el-table
              :data="group.instances"
              size="small"
              class="scope-detail__table"
            >
              <el-table-column label="实例">
                <template #default="{ row }">
                  <div class="cell-main">
                    {{ row.processName || row.processId }}
                  </div>
                  <div class="cell-sub">
                    {{ row.ip }}
                  </div>
                </template>
              </el-table-column>
              <el-table-column
                label="SSH 账号"
                width="120"
              >
                <template #default="{ row }">
                  <span class="mono">{{ row.username || '-' }}</span>
                </template>
              </el-table-column>
              <el-table-column
                label="部署路径"
                min-width="180"
                show-overflow-tooltip
              >
                <template #default="{ row }">
                  <span class="mono">{{ row.deployPath }}</span>
                </template>
              </el-table-column>
              <el-table-column
                v-if="scopeType !== 'CLUSTER'"
                label="集群"
                min-width="120"
              >
                <template #default="{ row }">
                  {{ clusterText(row as TopoInstanceVO) }}
                </template>
              </el-table-column>
            </el-table>
          </div>
        </template>
      </div>
    </div>

    <!-- ============ Step 3: 落位与探测 (DESIGN §2.1 四块) ============ -->
    <div
      v-show="activeStep === 2"
      class="step-panel"
    >
      <!-- 块 1: 全局落位目录 + 探测 -->
      <div class="placement-panel">
        <div class="panel-title">
          落位目录
        </div>
        <div class="panel-body">
          <div class="dir-row">
            <el-input
              v-model="targetDir"
              size="small"
              placeholder="相对部署路径, 如 WEB-INF/lib; 整条 . 表示部署根"
            />
            <el-button
              type="primary"
              size="small"
              :class="{ 'probe-dirty': dirty }"
              :loading="probing"
              :disabled="!canProbe"
              @click="runProbe()"
            >
              {{ dirty ? '重新探测' : '探测一次' }}
            </el-button>
          </div>
          <div class="form-hint">
            <span v-if="!canProbe">{{ probeDisabledHint }}</span>
            <span v-if="probeAt">上次探测 {{ probeAt }}</span>
          </div>
          <div class="form-hint">
            发版不创建目录 — 目录在目标机上不存在就是路径写错, 会阻断。个别机器部署结构特殊? 在下方实例表格打开「候选位置」, 用「实例目录覆盖」单独指定。
          </div>
        </div>
      </div>

      <!-- 块 2: 逐文件识别特征 (无文件级目录列 — 目录只在块 1/块 3 按"整台"设置) -->
      <div class="block-panel">
        <div class="panel-title">
          包内文件识别特征
          <el-tag
            v-if="probeResult"
            size="small"
            type="info"
          >
            {{ probeResult.items.length }} 台 × {{ artifactFileNames.length }} 文件
          </el-tag>
        </div>
        <div class="probe-hint">
          识别特征缺省按新包名精确匹配; 要匹配到老版本, 改成「确定前缀 + 确定后缀」(如 app-*.jar)。
        </div>
        <el-table
          v-loading="probing"
          :data="fileDrafts"
          size="small"
          class="file-table"
          row-key="artifactFile"
        >
          <el-table-column
            label="包内文件"
            min-width="180"
          >
            <template #default="{ row }">
              <span class="mono">{{ row.artifactFile }}</span>
            </template>
          </el-table-column>
          <el-table-column
            label="识别特征 (缺省精确匹配)"
            min-width="220"
          >
            <template #default="{ row }">
              <div class="pattern-cell">
                <el-input
                  v-model="row.patterns"
                  size="small"
                  clearable
                  placeholder="精确匹配新包名"
                  @input="v => onPatternInput(row.artifactFile, v)"
                />
                <el-button
                  v-if="suggestPattern(row.artifactFile) && row.patterns !== suggestPattern(row.artifactFile)"
                  link
                  type="primary"
                  size="small"
                  @click="adoptPattern(row.artifactFile)"
                >
                  [采用] {{ suggestPattern(row.artifactFile) }}
                </el-button>
              </div>
            </template>
          </el-table-column>
          <el-table-column
            label="将备份"
            width="90"
            align="center"
          >
            <template #default="{ row }">
              <span
                v-if="!probeResult"
                class="muted"
              >-</span>
              <span
                v-else
                :class="fileSummary(row.artifactFile).backup > 0 ? 'result-warn' : 'muted'"
              >{{ fileSummary(row.artifactFile).backup }}</span>
            </template>
          </el-table-column>
          <el-table-column
            label="待确认"
            width="90"
            align="center"
          >
            <template #default="{ row }">
              <el-tag
                v-if="probeResult && fileSummary(row.artifactFile).pending > 0"
                type="warning"
                size="small"
              >
                {{ fileSummary(row.artifactFile).pending }}
              </el-tag>
              <span
                v-else
                class="muted"
              >-</span>
            </template>
          </el-table-column>
        </el-table>
      </div>

      <!-- 块 3: 实例落位明细 (本次落位目录 + 候选位置抽屉内确认) -->
      <div class="block-panel">
        <div class="panel-title">
          实例落位明细
          <span
            v-if="probeResult && probeResult.items.some(i => i.findTruncated)"
            class="muted"
          >部分实例侦察结果较多, 仅显示前 50 条 (平台自身备份已排除)</span>
        </div>
        <el-table
          v-loading="probing"
          :data="instanceRows"
          size="small"
          class="instance-panel-table"
          row-key="processId"
          empty-text="先探测目标机器, 再逐台确认落位"
        >
          <el-table-column type="expand">
            <template #default="{ row }">
              <el-table
                :data="instanceFileRows(row.processId)"
                size="small"
                class="instance-table"
              >
                <el-table-column
                  label="包内文件"
                  min-width="150"
                >
                  <template #default="{ row: r }">
                    <span class="mono">{{ r.artifactFile }}</span>
                  </template>
                </el-table-column>
                <el-table-column
                  label="将备份的老文件"
                  min-width="170"
                  show-overflow-tooltip
                >
                  <template #default="{ row: r }">
                    <span
                      v-if="r.hits.length"
                      class="mono"
                    >{{ hitNames(r.hits) }}</span>
                    <el-tag
                      v-else-if="!r.unresolvedReason"
                      type="warning"
                      size="small"
                    >
                      纯新增 (无老版本)
                    </el-tag>
                    <span
                      v-else
                      class="danger-text"
                    >{{ r.unresolvedReason }}</span>
                  </template>
                </el-table-column>
                <el-table-column
                  label="备份到"
                  min-width="190"
                  show-overflow-tooltip
                >
                  <template #default="{ row: r }">
                    <span
                      v-if="r.hits.length"
                      class="mono"
                    >{{ r.backupTo }}</span>
                    <span
                      v-else
                      class="muted"
                    >—</span>
                  </template>
                </el-table-column>
                <el-table-column
                  label="新文件放到"
                  min-width="200"
                  show-overflow-tooltip
                >
                  <template #default="{ row: r }">
                    <span
                      v-if="r.dirMissing"
                      class="danger-text"
                    >落位目录不存在, 请修正后重新探测</span>
                    <span
                      v-else
                      class="mono"
                    >{{ r.destPath }}</span>
                  </template>
                </el-table-column>
                <el-table-column
                  label="目录来源"
                  width="110"
                >
                  <template #default="{ row: r }">
                    {{ r.dirSource }}
                  </template>
                </el-table-column>
                <el-table-column
                  label="结论"
                  width="130"
                >
                  <template #default="{ row: r }">
                    <el-tag
                      :type="r.unresolvedReason ? 'danger' : r.pending ? 'warning' : r.hits.length ? 'success' : 'primary'"
                      size="small"
                    >
                      {{ r.unresolvedReason ? '未解析' : r.pending ? '匹配到多个, 请勾选' : r.confirmed ? '已确认' : r.hits.length ? '将备份' : '将新增' }}
                    </el-tag>
                    <el-button
                      v-if="r.pending"
                      link
                      type="primary"
                      size="small"
                      @click="openConfirmDrawer(row.processId, r.artifactFile)"
                    >
                      勾选
                    </el-button>
                  </template>
                </el-table-column>
                <el-table-column
                  label="同族但未匹配"
                  min-width="150"
                  show-overflow-tooltip
                >
                  <template #default="{ row: r }">
                    <span
                      v-if="r.coExistWarn.length"
                      class="muted mono"
                    >{{ r.coExistWarn.join('、') }}</span>
                    <span
                      v-else
                      class="muted"
                    >—</span>
                  </template>
                </el-table-column>
              </el-table>
            </template>
          </el-table-column>
          <el-table-column label="实例">
            <template #default="{ row }">
              <div class="cell-main">
                {{ row.processName }}
              </div>
              <div class="cell-sub">
                {{ row.ip }}
              </div>
            </template>
          </el-table-column>
          <el-table-column
            label="本次落位目录"
            min-width="220"
          >
            <template #default="{ row }">
              <span class="mono">{{ row.currentDirAbs }}</span>
              <el-tag
                v-if="row.stale"
                type="warning"
                size="small"
              >
                已改动, 待重新探测
              </el-tag>
              <el-tag
                v-else-if="row.dirExists === false"
                type="danger"
                size="small"
              >
                目录不存在
              </el-tag>
              <el-tag
                v-else-if="row.dirVerified && row.ledgerMatched"
                type="success"
                size="small"
              >
                与平台记录一致
              </el-tag>
            </template>
          </el-table-column>
          <el-table-column
            label="候选位置"
            width="130"
          >
            <template #default="{ row }">
              <el-button
                link
                type="primary"
                size="small"
                :disabled="!probeResult"
                @click="openCandidateDrawer(row.processId)"
              >
                候选位置{{ probeResult ? ` ×${row.findRels.length}` : '' }}
              </el-button>
            </template>
          </el-table-column>
          <el-table-column
            label="操作"
            width="100"
            fixed="right"
          >
            <template #default="{ row }">
              <el-button
                link
                type="primary"
                size="small"
                :loading="reconPids.has(row.processId)"
                :disabled="probing || !canProbe"
                @click="runProbe('FIND_ONLY', row.processId)"
              >
                重新侦察
              </el-button>
            </template>
          </el-table-column>
        </el-table>
      </div>

      <!-- 块 4: 分发前确认清单 -->
      <div class="block-panel rehearsal">
        <div class="section-title">
          分发前确认清单
        </div>
        <p>
          将备份 <b>{{ confirmSummary.backupCount }}</b> 个文件 (回滚依据):
          <span class="mono">{{ confirmSummary.backupNames.slice(0, 8).join('、') || '-' }}</span>
          <span v-if="confirmSummary.backupNames.length > 8"> 等 {{ confirmSummary.backupNames.length }} 个</span>
        </p>
        <p
          v-if="confirmSummary.addedNames.length"
          class="warn-text"
        >
          将作为新文件放入 <b>{{ confirmSummary.addedNames.length }}</b> 个:
          <span class="mono">{{ confirmSummary.addedNames.slice(0, 8).join('、') }}</span>
          <span v-if="confirmSummary.addedNames.length > 8"> 等 {{ confirmSummary.addedNames.length }} 个</span>
          — 这些文件没有匹配到老版本, 将直接放入; 回滚时只能删除新文件, 没有旧版本可恢复。
        </p>
        <p
          v-for="r in step3Reasons"
          :key="r"
          class="danger-text"
        >
          需要你处理: {{ r }}
        </p>
        <p
          v-if="!step3Reasons.length"
          class="muted"
        >
          位置与备份清单已确认, 可进入下一步冻结。
        </p>
      </div>
    </div>

    <!-- ============ Step 4: 发布单元 + 冻结 ============ -->
    <div
      v-show="activeStep === 3"
      class="step-panel"
    >
      <el-alert
        type="info"
        :closable="false"
        show-icon
        class="unit-note"
        title="批次按发布单元 (服务集 × 集群) 自动划分, 单元间并发、单元内滚动重启; 不人工划批。"
      />

      <el-form
        :inline="true"
        class="batch-form"
      >
        <el-form-item label="滚动间隔">
          <el-radio-group v-model="rollingInterval">
            <el-radio-button
              v-for="n in RELEASE_ROLLING_INTERVAL_CHOICES"
              :key="n"
              :value="n"
            >
              {{ ROLLING_INTERVAL_LABEL[n] }}
            </el-radio-button>
          </el-radio-group>
        </el-form-item>
        <el-form-item label="启停策略">
          <el-radio-group v-model="stopPreset">
            <el-radio-button
              v-for="(preset, key) in RELEASE_STOP_PRESETS"
              :key="key"
              :value="key"
            >
              {{ preset.label }}
            </el-radio-button>
          </el-radio-group>
          <span class="preset-hint">
            {{ strategyCustomized ? '已按高级设置调整 (当前档位见下方)' : activePreset.hint }}
          </span>
        </el-form-item>
      </el-form>

      <div class="advanced-toggle">
        <el-link
          type="primary"
          :underline="false"
          @click="showAdvanced = !showAdvanced"
        >
          {{ showAdvanced ? '收起高级设置' : '高级设置 · 逐项调整停止与验证策略' }}
        </el-link>
      </div>
      <el-form
        v-show="showAdvanced"
        :inline="true"
        class="batch-form advanced-form"
      >
        <el-form-item label="停止类型">
          <el-radio-group v-model="stopModeChoice">
            <el-radio-button
              v-for="m in RELEASE_STOP_MODE_CHOICES"
              :key="m"
              :value="m"
            >
              {{ RELEASE_STOP_MODE_CHOICE_LABEL[m] }}
            </el-radio-button>
          </el-radio-group>
        </el-form-item>
        <el-form-item label="停止观察窗">
          <el-radio-group v-model="observeChoice">
            <el-radio-button
              v-for="n in RELEASE_OBSERVE_CHOICES"
              :key="n"
              :value="n"
            >
              {{ RELEASE_OBSERVE_LABEL[n] }}
            </el-radio-button>
          </el-radio-group>
        </el-form-item>
        <el-form-item label="验证次数">
          <el-radio-group v-model="verifyChoice">
            <el-radio-button
              v-for="n in RELEASE_VERIFY_CHOICES"
              :key="n"
              :value="n"
            >
              {{ RELEASE_VERIFY_LABEL[n] }}
            </el-radio-button>
          </el-radio-group>
        </el-form-item>
        <div class="advanced-warn">
          「强制停止」直接发 KILL, 跳过停止脚本, 仅用于无状态服务; 观察窗 0 不检测守护拉起。
        </div>
      </el-form>

      <div class="batch-cards">
        <div
          v-for="(u, i) in unitBatches"
          :key="u.clusterId || `ungrouped-${i}`"
          class="batch-card"
        >
          <div class="batch-card__head">
            <span class="batch-card__title">{{ u.name }}</span>
            <el-tag
              size="small"
              type="info"
            >
              {{ u.processIds.length }} 台
            </el-tag>
          </div>
        </div>
      </div>

      <!-- 冻结预览: 逐台的绝对路径 / 将备份 / 将新增 -->
      <el-table
        v-loading="instancesLoading"
        :data="frozenInstances"
        size="small"
        class="freeze-table"
        row-key="processId"
        empty-text="范围未确定"
      >
        <el-table-column type="expand">
          <template #default="{ row }">
            <el-table
              :data="instanceFileRows(row.processId)"
              size="small"
              class="instance-table"
            >
              <el-table-column label="包内文件">
                <template #default="{ row: r }">
                  <span class="mono">{{ r.artifactFile }}</span>
                </template>
              </el-table-column>
              <el-table-column label="新文件放到">
                <template #default="{ row: r }">
                  <span
                    v-if="r.dirMissing"
                    class="danger-text"
                  >落位目录不存在</span>
                  <span
                    v-else
                    class="mono"
                  >{{ r.destPath }}</span>
                </template>
              </el-table-column>
              <el-table-column label="将备份">
                <template #default="{ row: r }">
                  {{ hitNames(r.hits) || '-' }}
                </template>
              </el-table-column>
              <el-table-column
                label="备份位置"
                min-width="200"
                show-overflow-tooltip
              >
                <template #default="{ row: r }">
                  <span
                    v-if="r.hits.length"
                    class="mono"
                  >{{ r.backupTo }}</span>
                  <span
                    v-else
                    class="muted"
                  >—</span>
                </template>
              </el-table-column>
              <el-table-column label="结论">
                <template #default="{ row: r }">
                  {{ r.hits.length ? '备份后替换' : '新增落位' }}
                </template>
              </el-table-column>
            </el-table>
            <div class="form-hint">
              备份位置按发布行隔离: 生成发布单后可在行详情看到准确路径 (此处 &lt;发布行ID&gt; 为占位)。
            </div>
          </template>
        </el-table-column>
        <el-table-column label="实例">
          <template #default="{ row }">
            <div class="cell-main">
              {{ row.processName || row.processId }}
            </div>
            <div class="cell-sub">
              {{ row.ip }}
            </div>
          </template>
        </el-table-column>
        <el-table-column label="发布单元">
          <template #default="{ row }">
            {{ unitNameOf(row.processId) }}
          </template>
        </el-table-column>
        <el-table-column label="当前版本">
          <template #default="{ row }">
            {{ fromVersionInfo(row.processId).label }}
          </template>
        </el-table-column>
        <el-table-column label="目标版本">
          <template #default>
            <span class="cell-main">{{ artifactVersionLabel }}</span>
          </template>
        </el-table-column>
      </el-table>
    </div>

    <!-- ============ 底部导航 ============ -->
    <div class="wizard-footer">
      <el-button
        v-if="activeStep > 0"
        @click="activeStep--"
      >
        上一步
      </el-button>
      <span class="footer-hint">{{ footerHint }}</span>
      <el-button
        v-if="activeStep < 3"
        type="primary"
        :disabled="!canNext"
        @click="goNext"
      >
        下一步
      </el-button>
      <el-button
        v-else
        type="primary"
        :loading="creating"
        :disabled="!!step3Block || frozenCount === 0"
        @click="onCreate"
      >
        生成发布单
      </el-button>
    </div>

    <!-- ============ 候选位置抽屉 (当前安装位置 + 本次选定目录 + 采用/覆盖/重新侦察) ============ -->
    <el-drawer
      v-model="candidateDrawerVisible"
      size="600px"
      :title="candidateDrawerTitle"
      :close-on-click-modal="false"
    >
      <template v-if="candidateRow">
        <!-- 平台记录当前安装位置 (版本账本, 权威) -->
        <div class="drawer-section-title">
          当前安装位置
        </div>
        <div
          v-if="candidateRow.ledgerDir"
          class="ledger-line"
        >
          <span class="mono ledger-dir">{{ candidateRow.ledgerDir === '.' ? '部署根' : candidateRow.ledgerDir }}</span>
          <el-tag
            v-if="candidateRow.ledgerDirExists === true"
            type="success"
            size="small"
          >
            仍存在
          </el-tag>
          <el-tag
            v-else-if="candidateRow.ledgerDirExists === false"
            type="danger"
            size="small"
          >
            已不存在
          </el-tag>
          <div class="form-hint">
            平台版本账本记录 — 该实例上次成功发布的落位目录
          </div>
        </div>
        <span
          v-else
          class="muted"
        >无平台成功发布记录 (首次发布或非本平台发布)</span>

        <!-- 本次选定落位目录 + 实例目录覆盖 -->
        <div class="drawer-section-title">
          本次选定落位目录
        </div>
        <div class="dir-row">
          <el-input
            :model-value="dirOverrides.get(candidateRow.processId) ?? ''"
            size="small"
            placeholder="跟随全局目录"
            clearable
            @update:model-value="v => setInstanceDir(candidateRow!.processId, v)"
          />
        </div>
        <div class="form-hint">
          实例目录覆盖: 对该实例内<b>所有包内文件</b>生效; 修改后需重新探测才会验证。
          当前生效值: <span class="mono">{{ candidateRow.currentDirAbs }}</span>
        </div>

        <!-- 候选位置 (侦察命中, 平台备份已排除) -->
        <div class="drawer-section-title">
          候选位置
          <span
            v-if="candidateRow.findTruncated"
            class="muted"
          >侦察命中较多, 仅显示前 50 条</span>
        </div>
        <el-table
          :data="candidateRow.findRels"
          size="small"
          row-key="dir"
          empty-text="未发现匹配识别特征的已安装文件"
        >
          <el-table-column type="expand">
            <template #default="{ row: rel }">
              <el-table
                :data="hitsOfDir(candidateRow.processId, rel.dir)"
                size="small"
                class="hit-table"
              >
                <el-table-column
                  label="命中文件"
                  min-width="200"
                >
                  <template #default="{ row: h }">
                    <span class="mono">{{ h.name }}</span>
                  </template>
                </el-table-column>
                <el-table-column
                  label="大小"
                  width="90"
                >
                  <template #default="{ row: h }">
                    {{ formatFileSize(h.size) }}
                  </template>
                </el-table-column>
                <el-table-column
                  label="修改时间"
                  width="150"
                >
                  <template #default="{ row: h }">
                    {{ formatMtime(h.mtimeMillis) }}
                  </template>
                </el-table-column>
              </el-table>
            </template>
          </el-table-column>
          <el-table-column
            label="目录"
            min-width="180"
          >
            <template #default="{ row: rel }">
              <span class="mono">{{ rel.dir === '.' ? '部署根' : rel.dir }}</span>
              <el-tag
                v-if="rel.dir === candidateRow.effectiveDir"
                type="primary"
                size="small"
              >
                当前选定
              </el-tag>
              <el-tag
                v-else-if="rel.dir === candidateRow.ledgerDir"
                type="success"
                size="small"
              >
                平台记录位置
              </el-tag>
            </template>
          </el-table-column>
          <el-table-column
            label="命中"
            width="70"
            align="center"
          >
            <template #default="{ row: rel }">
              {{ rel.count }} 个
            </template>
          </el-table-column>
          <el-table-column
            label="最近修改"
            width="150"
          >
            <template #default="{ row: rel }">
              {{ formatMtime(rel.mtime) }}
            </template>
          </el-table-column>
          <el-table-column
            label="操作"
            width="110"
            fixed="right"
          >
            <template #default="{ row: rel }">
              <el-button
                v-if="rel.dir !== candidateRow.effectiveDir"
                link
                type="primary"
                size="small"
                @click="adoptFindDir(candidateRow.processId, rel.dir)"
              >
                选为落位目录
              </el-button>
              <span
                v-else
                class="muted"
              >当前选定</span>
            </template>
          </el-table-column>
        </el-table>
      </template>

      <template #footer>
        <el-button
          v-if="candidateRow"
          type="primary"
          plain
          size="small"
          :loading="reconPids.has(candidateRow.processId)"
          :disabled="probing || !canProbe"
          @click="runProbe('FIND_ONLY', candidateRow.processId)"
        >
          重新侦察本机
        </el-button>
      </template>
    </el-drawer>

    <!-- ============ 多命中确认抽屉 (粒度 = 实例 × 文件) ============ -->
    <el-drawer
      v-model="confirmDrawerVisible"
      size="600px"
      :title="confirmDrawerTitle"
      :close-on-click-modal="false"
    >
      <el-alert
        type="info"
        :closable="false"
        show-icon
        title="该目录命中多个同族文件, 勾选本次要替换/备份的文件; 确认后按这份清单冻结, 其余文件不动。"
      />
      <el-table
        ref="confirmTableRef"
        :data="confirmDrawerHits"
        size="small"
        max-height="55vh"
        class="confirm-table"
        @selection-change="onConfirmSelectionChange"
      >
        <el-table-column
          type="selection"
          width="44"
        />
        <el-table-column
          label="文件名"
          min-width="220"
        >
          <template #default="{ row }">
            <span class="mono">{{ row.name }}</span>
          </template>
        </el-table-column>
        <el-table-column label="大小">
          <template #default="{ row }">
            {{ formatFileSize(row.size) }}
          </template>
        </el-table-column>
        <el-table-column
          label="修改时间"
          width="150"
        >
          <template #default="{ row }">
            {{ formatMtime(row.mtimeMillis) }}
          </template>
        </el-table-column>
      </el-table>
      <template #footer>
        <el-button @click="confirmDrawerVisible = false">
          取消
        </el-button>
        <el-button
          type="primary"
          :disabled="!drawerSelectedNames.length"
          @click="onConfirmMultiHit"
        >
          确认 ({{ drawerSelectedNames.length }})
        </el-button>
      </template>
    </el-drawer>

    <!-- ============ 自定义子集抽屉 ============ -->
    <el-drawer
      v-model="customDrawerVisible"
      title="选择发版实例"
      size="680px"
      :close-on-click-modal="false"
    >
      <el-input
        v-model="customKeyword"
        clearable
        placeholder="服务名 / IP / 部署路径过滤"
        style="width: 280px"
      />
      <span class="form-hint">已选 {{ customIds.length }} 台</span>
      <el-table
        :data="customFiltered"
        size="small"
        height="60vh"
        class="custom-table"
      >
        <el-table-column
          width="44"
          align="center"
        >
          <template #header>
            <el-checkbox
              :model-value="allCustomChecked"
              :indeterminate="someCustomChecked && !allCustomChecked"
              @change="v => toggleAllCustom(v === true)"
            />
          </template>
          <template #default="{ row }">
            <el-checkbox
              :model-value="customIdSet.has(row.processId)"
              @change="v => toggleCustom(row.processId, v === true)"
            />
          </template>
        </el-table-column>
        <el-table-column label="实例">
          <template #default="{ row }">
            <div class="cell-main">
              {{ row.processName || row.processId }}
            </div>
            <div class="cell-sub">
              {{ row.ip }}
            </div>
          </template>
        </el-table-column>
        <el-table-column
          label="部署路径"
          min-width="180"
        >
          <template #default="{ row }">
            <span class="mono">{{ row.deployPath }}</span>
          </template>
        </el-table-column>
        <el-table-column label="集群">
          <template #default="{ row }">
            {{ clusterText(row as TopoInstanceVO) }}
          </template>
        </el-table-column>
      </el-table>
      <template #footer>
        <el-button @click="customDrawerVisible = false">
          完成
        </el-button>
      </template>
    </el-drawer>
  </div>
</template>

<script setup lang="ts">
/**
 * 发布向导四步 (SPEC_RELEASE_ROLLBACK_V2 §9.2, FE2; DESIGN_RELEASE_PLACEMENT_UX §2.1) —
 * ① 只选 FINALIZED 版本包 (上传走制品库 Tab)
 * ② 范围三档 (CLUSTER 多选集群 chips)
 * ③ 落位四块: 单值目录 + 识别特征(建议采用) + 实例明细(整台覆盖/侦察建议/重新侦察) + 确认清单;
 *    一次 previewProbe(FULL) 做三件事, [重新侦察] 单实例 FIND_ONLY; 探测后只清失效勾选
 * ④ 批次按发布单元只读预览 + 滚动间隔档位 + 冻结表 (补备份位置列)
 *
 * <p>门控: 每步禁「下一步」直到当前步校验过; 第 3 步未探测/已脏/目录不存在/未解析/
 * 多命中未确认时阻断, 纯新增只警告不阻断。落位计划 v2 形状 = 单值
 * {targetDir, files:[{artifactFile,patterns}]} — 逐实例目录覆盖经 confirms[].files[].targetDir
 * (整台同值, 后端按 coalesce 一致性校验)。
 */
import { computed, nextTick, onMounted, onUnmounted, reactive, ref, watch } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import { ElMessage, ElMessageBox } from 'element-plus'
import { Plus } from '@element-plus/icons-vue'

import PageHeader from '@/components/common/PageHeader.vue'
import TimeDisplay from '@/components/common/TimeDisplay.vue'
import { useErrorHandler } from '@/composables/useErrorHandler'
import { queryOptions, type OptionItem } from '@/api/options'
import {
  createReleaseTask,
  getReleaseArtifactDetail,
  pageReleaseArtifacts,
  parseArtifactManifest,
  previewReleaseProbe,
  type FileHit,
  type InstanceConfirm,
  type PlacementSpec,
  type ReleaseArtifactVO,
  type ReleaseProbeFileHit,
  type ReleaseProbeItem,
  type ReleaseProbeVO,
  type ScopeSpec
} from '@/api/release'
import { pageTopoInstances, type TopoInstanceVO } from '@/api/topo'
import { formatFileSize } from '@/utils/fileFormat'
import { formatUtc } from '@/utils/datetime'
import { AppError } from '@/utils/errors'
import {
  TARGET_DIR_SOURCE_LABEL,
  buildCreateConfirmMessage,
  buildPlacementSpec,
  buildUnitBatches,
  dirOfInstance,
  fileConfirmKey,
  joinDeployPath,
  manifestFileNames,
  revalidateConfirms,
  step3BlockCounts,
  step3BlockReasons,
  suggestPattern,
  validatePlacementDraft
} from '@/utils/releaseWizard'
import {
  RELEASE_ROLLING_INTERVAL_CHOICES,
  ROLLING_INTERVAL_LABEL,
  RELEASE_STOP_MODE_CHOICES,
  RELEASE_STOP_MODE_CHOICE_LABEL,
  RELEASE_OBSERVE_CHOICES,
  RELEASE_OBSERVE_LABEL,
  RELEASE_VERIFY_CHOICES,
  RELEASE_VERIFY_LABEL,
  RELEASE_STOP_PRESETS,
  type ReleaseRollingInterval,
  type ReleaseStopPresetKey,
  type ReleaseStopModeChoice,
  type ReleaseObserveChoice,
  type ReleaseVerifyChoice
} from '@/constants/enums'
import { useSettingsStore } from '@/stores/settings'

const RELEASE_MAX_ITEMS = 200
const STALE_RESOLVE_CODE = 30167
const PATTERN_DEBOUNCE_MS = 350

const router = useRouter()
const route = useRoute()
const { handle } = useErrorHandler()
const settings = useSettingsStore()

const activeStep = ref(0)

// ============ Step 1: 制品 (只选 FINALIZED) ============
const serviceId = ref('')
const artifactId = ref('')

// 业务域切片 (V35 SPEC_SERVICE_DOMAIN): 域选择只影响服务集候选, 不改已选值
const domainFilter = ref('')
const domainItems = ref<OptionItem[]>([])
async function loadDomainItems() {
  try {
    domainItems.value = await queryOptions('topo-domain')
  } catch (e) {
    handle(e)
    domainItems.value = []
  }
}

/** 服务集候选: 域未选时全量 (cap 1000), 选域后按 domainId 过滤 (attrs 带归属展示) */
type ServiceOptionAttrs = { category?: string | null; domainId?: string | null; domainName?: string | null }
const serviceItems = ref<OptionItem<ServiceOptionAttrs>[]>([])
const serviceLoading = ref(false)

async function loadServiceItems() {
  serviceLoading.value = true
  try {
    serviceItems.value = await queryOptions<ServiceOptionAttrs>(
      'topo-service',
      domainFilter.value ? { domainId: domainFilter.value } : {}
    )
  } catch (e) {
    handle(e)
    serviceItems.value = []
  } finally {
    serviceLoading.value = false
  }
}

// 选了不在当前域切片里的服务集 → 清掉 (防「域显示与实际发版对象不符」)
watch(domainFilter, () => {
  if (
    serviceId.value &&
    !serviceItems.value.some(s => s.id === serviceId.value)
  ) {
    serviceId.value = ''
  }
})

const artifactsLoading = ref(false)
const artifactVos = ref<ReleaseArtifactVO[]>([])
const usableArtifacts = computed(() =>
  artifactVos.value.filter(a => a.status === 'FINALIZED' && a.fileCount > 0 && a.source === 'UPLOADED')
)
const artifactVo = computed(() => artifactVos.value.find(a => a.id === artifactId.value) ?? null)
const artifactVersionLabel = computed(() => artifactVo.value?.artifactVersion ?? '')

// 发布单名称: 未手动编辑时跟随默认「服务集名 · 版本号」; 创建时留空也回退默认名
const taskName = ref('')
const taskNameTouched = ref(false)
const defaultTaskName = computed(() => {
  const svc = serviceItems.value.find(s => s.id === serviceId.value)
  const ver = artifactVo.value?.artifactVersion
  if (!svc?.label || !ver) return ''
  return `${svc.label} · ${ver}`
})
watch(defaultTaskName, v => {
  if (!taskNameTouched.value) taskName.value = v
})
// manifestJson 只在详情端点返回 (2026-11-24 列表 VO 已瘦身) —
// 选中包后异步拉详情补全; 未拉到前包内文件/落位草稿为空, 拉到后 watch 补建
const artifactManifest = computed(() => parseArtifactManifest(artifactVo.value?.manifestJson))
const artifactFileNames = computed(() => manifestFileNames(artifactManifest.value))

async function loadArtifacts() {
  if (!serviceId.value) {
    artifactVos.value = []
    return
  }
  artifactsLoading.value = true
  try {
    const r = await pageReleaseArtifacts({ current: 1, size: 1000 }, { serviceId: serviceId.value })
    artifactVos.value = r.records
  } catch (e) {
    handle(e)
    artifactVos.value = []
  } finally {
    artifactsLoading.value = false
  }
}

/** 选中包的详情补全 (manifestJson) — manifest 不影响「已选定包」本身, 失败仅提示 */
const detailLoading = ref(false)
async function loadArtifactDetail() {
  const id = artifactId.value
  if (!id || !artifactVo.value) return
  if (artifactVo.value.manifestJson) return   // 已有 (深链重进等) 不重复拉
  detailLoading.value = true
  try {
    const d = await getReleaseArtifactDetail(id)
    // 只回填 manifest, 不覆盖列表行其余字段 (避免详情期间列表刷新造成错位)
    const row = artifactVos.value.find(a => a.id === id)
    if (row) row.manifestJson = d.artifact.manifestJson
  } catch (e) {
    handle(e)
  } finally {
    detailLoading.value = false
  }
}

// 选中变化: 先补详情再建落位草稿 (initFileDrafts 依赖 artifactFileNames)
watch(artifactId, async () => {
  probeResult.value = null
  probedSig.value = ''
  probeAt.value = ''
  if (artifactId.value) {
    await loadArtifactDetail()
  }
  initFileDrafts()
})

// ============ Step 2: 范围 ============
const instancesLoading = ref(false)
const instances = ref<TopoInstanceVO[]>([])
const instancesTotal = ref(0)
const scopeType = ref<'ALL' | 'CLUSTER' | 'CUSTOM'>('ALL')
const checkedClusterIds = ref<string[]>([])
const customIds = ref<string[]>([])
const customDrawerVisible = ref(false)
const customKeyword = ref('')

async function loadInstances() {
  if (!serviceId.value) {
    instances.value = []
    instancesTotal.value = 0
    return
  }
  instancesLoading.value = true
  try {
    const r = await pageTopoInstances(
      { current: 1, size: RELEASE_MAX_ITEMS },
      { serviceId: serviceId.value, bound: true, status: 'ENABLED' }
    )
    instances.value = r.records
    instancesTotal.value = r.total
  } catch (e) {
    handle(e)
    instances.value = []
    instancesTotal.value = 0
  } finally {
    instancesLoading.value = false
  }
}

const clusterChips = computed(() => {
  const m = new Map<string, { id: string; name: string; count: number }>()
  for (const inst of instances.value) {
    const ids = inst.clusterIds ?? []
    const names = inst.clusterNames ?? []
    ids.forEach((id, i) => {
      const e = m.get(id)
      if (e) e.count++
      else m.set(id, { id, name: names[i] ?? id, count: 1 })
    })
  }
  return [...m.values()]
})
const checkedClusterIdSet = computed(() => new Set(checkedClusterIds.value))
const unclusteredCount = computed(() => instances.value.filter(it => !(it.clusterIds ?? []).length).length)
const overCap = computed(() => instancesTotal.value > RELEASE_MAX_ITEMS)
const frozenInstances = computed<TopoInstanceVO[]>(() => {
  if (scopeType.value === 'ALL') return instances.value
  if (scopeType.value === 'CLUSTER') {
    const checked = checkedClusterIdSet.value
    return instances.value.filter(it => (it.clusterIds ?? []).some(id => checked.has(id)))
  }
  const sel = new Set(customIds.value)
  return instances.value.filter(it => it.processId && sel.has(it.processId))
})
const frozenCount = computed(() => frozenInstances.value.length)
const frozenIds = computed(() => frozenInstances.value.map(i => i.processId).filter(Boolean) as string[])

const scopeSpec = computed<ScopeSpec>(() => {
  if (scopeType.value === 'CLUSTER') return { type: 'CLUSTER', clusterIds: checkedClusterIds.value }
  if (scopeType.value === 'CUSTOM') return { type: 'CUSTOM', processIds: customIds.value }
  return { type: 'ALL' }
})

function toggleCluster(id: string, on: boolean) {
  checkedClusterIds.value = on
    ? [...checkedClusterIds.value, id]
    : checkedClusterIds.value.filter(c => c !== id)
}
function toggleCustom(pid: string, on: boolean) {
  customIds.value = on ? [...customIds.value, pid] : customIds.value.filter(c => c !== pid)
}
function removeCustom(pid: string) {
  customIds.value = customIds.value.filter(c => c !== pid)
}
const customIdSet = computed(() => new Set(customIds.value))
const customFiltered = computed(() => {
  const kw = customKeyword.value.trim().toLowerCase()
  if (!kw) return instances.value
  return instances.value.filter(it =>
    [it.processName, it.ip, it.deployPath].some(v => v && v.toLowerCase().includes(kw))
  )
})
const allCustomChecked = computed(
  () => customFiltered.value.length > 0 && customFiltered.value.every(r => customIdSet.value.has(r.processId))
)
const someCustomChecked = computed(() => customFiltered.value.some(r => customIdSet.value.has(r.processId)))
function toggleAllCustom(on: boolean) {
  const ids = customFiltered.value.map(r => r.processId).filter(Boolean) as string[]
  customIds.value = on ? [...new Set([...customIds.value, ...ids])] : customIds.value.filter(c => !ids.includes(c))
}
const clusterText = (row: TopoInstanceVO) => (row.clusterNames ?? []).join('、') || '未分组'

// ============ 范围明细 (三档通用; 集群档按单元分组) ============
const detailCollapsed = ref(false)

interface DetailGroup {
  key: string
  name: string
  instances: TopoInstanceVO[]
}

/** 集群档: 按所选集群逐单元分组 (保留 chips 勾选顺序); 其余档单组平铺 */
const detailGroups = computed<DetailGroup[]>(() => {
  const list = frozenInstances.value
  if (scopeType.value !== 'CLUSTER') {
    return [{ key: 'all', name: '全部', instances: list }]
  }
  const groups: DetailGroup[] = []
  for (const chip of clusterChips.value) {
    if (!checkedClusterIdSet.value.has(chip.id)) continue
    const instances = list.filter(it => (it.clusterIds ?? []).includes(chip.id))
    if (instances.length) groups.push({ key: chip.id, name: chip.name, instances })
  }
  return groups
})

// ============ Step 3: 落位与探测 (DESIGN §2.1 四块) ============
/** 全局落位目录单值 (D2); 空 = 未填, 探测按钮会带着「请先填写落位目录」提示禁用 */
const targetDir = ref('')
/** 逐实例整台目录覆盖 (D4; 载体 = confirms[].files[].targetDir, 整台同值) */
const dirOverrides = reactive(new Map<string, string>())

interface FileDraft {
  artifactFile: string
  /** 用户实时输入 (用于表单, 单串); 空 = 缺省按新包名精确匹配 (D6) */
  patterns: string
  /** 停顿 350ms 后的值 (下发用 string[], 空表 = 精确匹配) */
  debouncedPatterns: string[]
}
const fileDrafts = ref<FileDraft[]>([])
const patternTimers = new Map<string, ReturnType<typeof setTimeout>>()

function initFileDrafts() {
  clearPatternTimers()
  fileDrafts.value = artifactFileNames.value.map(fileName => ({
    artifactFile: fileName,
    patterns: '',
    debouncedPatterns: []
  }))
  confirms.clear()
  dirOverrides.clear()
}

function clearPatternTimers() {
  for (const t of patternTimers.values()) clearTimeout(t)
  patternTimers.clear()
}
onUnmounted(clearPatternTimers)

/** 350ms 停顿: 只更新下发值, 不发任何请求 */
function onPatternInput(fileName: string, value: string) {
  const draft = fileDrafts.value.find(f => f.artifactFile === fileName)
  if (!draft) return
  draft.patterns = value
  const old = patternTimers.get(fileName)
  if (old) clearTimeout(old)
  patternTimers.set(fileName, setTimeout(() => {
    draft.debouncedPatterns = value.trim() ? [value.trim()] : []
    patternTimers.delete(fileName)
  }, PATTERN_DEBOUNCE_MS))
}

/** 一键采用灰显建议 (D6: 建议不自动生效) */
function adoptPattern(fileName: string) {
  const p = suggestPattern(fileName)
  const draft = fileDrafts.value.find(f => f.artifactFile === fileName)
  if (!p || !draft) return
  draft.patterns = p
  draft.debouncedPatterns = [p]
  patternTimers.delete(fileName)
}

function setInstanceDir(pid: string, dir: string) {
  const v = dir.trim()
  if (v) dirOverrides.set(pid, v)
  else dirOverrides.delete(pid)
}

/** 探测出参 (D11 三合一: 目录清单 + 落位解析 + 侦察建议, 一次调用) */
const probeResult = ref<ReleaseProbeVO | null>(null)
const probing = ref(false)
const probeAt = ref('')
const staleFocus = ref(false)

const placementSpec = computed<PlacementSpec>(() =>
  buildPlacementSpec({
    targetDir: targetDir.value,
    files: fileDrafts.value.map(f => ({
      artifactFile: f.artifactFile,
      patterns: f.debouncedPatterns.length ? f.debouncedPatterns : undefined
    }))
  })
)
const placementProblems = computed(() => validatePlacementDraft({
  targetDir: targetDir.value,
  files: fileDrafts.value.map(f => ({ artifactFile: f.artifactFile, patterns: f.debouncedPatterns }))
}))

/**
 * 逐实例确认回传 (probe 与 create 共用): 逐实例目录覆盖整台同值 (coalesce 全等的
 * 前提) + 多命中确认清单; patterns 不重复下发 (placementDraft 已带)。
 */
const instanceConfirms = computed<InstanceConfirm[]>(() =>
  frozenIds.value.map(pid => ({
    processId: pid,
    multiHitConfirmed: true,
    files: artifactFileNames.value.map(name => ({
      fileName: name,
      targetDir: dirOverrides.get(pid) || undefined,
      confirmedFiles: confirms.get(fileConfirmKey(pid, name)) ?? []
    }))
  }))
)

const planSig = computed(() => JSON.stringify([
  scopeSpec.value,
  artifactId.value,
  targetDir.value,
  fileDrafts.value.map(f => [f.artifactFile, f.patterns]),
  [...dirOverrides.entries()],
  [...confirms.entries()]
]))
const probedSig = ref('')
const dirty = computed(() => probeResult.value !== null && probedSig.value !== planSig.value)
const canProbe = computed(
  () => !!serviceId.value && !!artifactId.value && frozenCount.value > 0 && placementProblems.value.length === 0
)
const probeDisabledHint = computed(() => {
  if (!serviceId.value) return '先在第 1 步选择服务集'
  if (!artifactId.value) return '先在第 1 步选择可发版版本包'
  if (frozenCount.value === 0) return '先在第 2 步确定发版范围'
  return placementProblems.value[0] ?? ''
})

/** 行级重新侦察中的实例 (Set 响应式 — 行内 loading, 不再全局禁用) */
const reconPids = reactive(new Set<string>())

/**
 * 统一探测 (D11): mode 缺省 FULL 一次做三件事; FIND_ONLY + 单实例 CUSTOM = 行级重新侦察,
 * 只更新该实例的侦察位置 (§4.4)。行级侦察只锁该行按钮, 不触发整表 loading。
 */
async function runProbe(mode: 'FULL' | 'FIND_ONLY' = 'FULL', onlyPid?: string) {
  if (!canProbe.value) return
  const rowLevel = mode === 'FIND_ONLY' && !!onlyPid
  if (rowLevel) {
    reconPids.add(onlyPid as string)
  } else {
    probing.value = true
  }
  try {
    const res = await previewReleaseProbe({
      serviceId: serviceId.value,
      scope: onlyPid ? { type: 'CUSTOM', processIds: [onlyPid] } : scopeSpec.value,
      artifactId: artifactId.value,
      placementDraft: placementSpec.value,
      confirms: instanceConfirms.value,
      mode
    })
    if (mode === 'FIND_ONLY') {
      const hit = res.items[0]
      const items = probeResult.value?.items ?? []
      const idx = items.findIndex(i => i.processId === onlyPid)
      if (hit && idx >= 0) {
        const next = [...items]
        next[idx] = { ...next[idx], findHits: hit.findHits, findTruncated: hit.findTruncated }
        probeResult.value = { ...(probeResult.value as ReleaseProbeVO), items: next }
      }
    } else {
      probeResult.value = res
      probedSig.value = planSig.value
      staleFocus.value = false
      probeAt.value = formatUtc(res.probedAt ?? new Date().toISOString(), settings.timezone, 'HH:mm:ss')
      // 只清失效勾选 (§2.2④): 旧勾选仍是新命中集合子集的保留, 其余清键并提示
      const r = revalidateConfirms(res.items, new Map(confirms))
      for (const key of [...confirms.keys()]) {
        if (!r.confirms.has(key)) confirms.delete(key)
      }
      if (r.invalidated > 0) {
        ElMessage.warning(`${r.invalidated} 处要替换的文件已变化, 请重新勾选`)
      }
    }
  } catch (e) {
    handle(e)
  } finally {
    if (rowLevel) {
      reconPids.delete(onlyPid as string)
    } else {
      probing.value = false
    }
  }
}

// 确认粒度 = (processId, artifactFile)
const confirms = reactive(new Map<string, string[]>())

const probeMap = computed(() => {
  const m = new Map<string, ReleaseProbeItem>()
  for (const item of probeResult.value?.items ?? []) m.set(item.processId, item)
  return m
})

/** 实例生效落位目录 (覆盖优先, 否则全局单值; 镜像后端 coalesce) */
const effectiveDirOf = (pid: string) => dirOfInstance(targetDir.value, dirOverrides.get(pid))

/** 侦察命中按相对目录聚合 (同一目录多文件只显示一行; mtime = 目录内最近修改) */
interface FindRel {
  dir: string
  count: number
  mtime: number
}

function findRelsOf(item: ReleaseProbeItem): FindRel[] {
  const m = new Map<string, { count: number; mtime: number }>()
  for (const h of item.findHits ?? []) {
    const e = m.get(h.relDir) ?? { count: 0, mtime: -1 }
    e.count++
    e.mtime = Math.max(e.mtime, h.mtimeMillis ?? -1)
    m.set(h.relDir, e)
  }
  return [...m.entries()].map(([dir, e]) => ({ dir, count: e.count, mtime: e.mtime }))
}

/**
 * 块 3 行模型 (probe 出参 + 本地覆盖态投影):
 * currentDirAbs 永远跟随当前输入 (全局/实例覆盖), 不拿上次探测的 dirAbs 冒充 —
 * dirExists 只在「上次探测目录 == 当前输入目录」时有效, 否则行标 stale 要求重新探测.
 */
interface InstanceRow {
  processId: string
  processName: string
  ip: string
  deployPath: string
  effectiveDir: string
  currentDirAbs: string
  /** 上次探测结论对该目录仍有效 (未改动且已探测) */
  dirVerified: boolean
  dirExists?: boolean
  stale: boolean
  ledgerDir?: string
  ledgerDirExists?: boolean
  /** 本次选定目录与平台账本记录一致 */
  ledgerMatched: boolean
  findRels: FindRel[]
  findHits: ReleaseProbeFileHit[]
  findTruncated: boolean
}

const instanceRows = computed<InstanceRow[]>(() =>
  (probeResult.value?.items ?? []).map(item => {
    const effectiveDir = effectiveDirOf(item.processId)
    const currentDirAbs = joinDeployPath(item.deployPath || '', effectiveDir)
    const probedAbs = item.dir?.absPath
    const dirVerified = !dirty.value && !!probedAbs && probedAbs === currentDirAbs
    return {
      processId: item.processId,
      processName: item.processName || item.processId,
      ip: item.ip || '',
      deployPath: item.deployPath || '',
      effectiveDir,
      currentDirAbs,
      dirVerified,
      dirExists: dirVerified ? item.dir?.exists : undefined,
      stale: dirty.value,
      ledgerDir: item.ledgerDir,
      ledgerDirExists: item.ledgerDirExists,
      ledgerMatched: !!item.ledgerDir && item.ledgerDir === effectiveDir,
      findRels: findRelsOf(item),
      findHits: item.findHits ?? [],
      findTruncated: !!item.findTruncated
    }
  })
)

/** 候选位置抽屉 (粒度 = 实例; 当前安装位置/选定目录/采用/覆盖/重新侦察都收在这里) */
const candidateDrawerVisible = ref(false)
const candidatePid = ref('')
const candidateRow = computed<InstanceRow | null>(
  () => instanceRows.value.find(r => r.processId === candidatePid.value) ?? null
)
const candidateDrawerTitle = computed(() => {
  const r = candidateRow.value
  return r ? `落位确认 — ${r.processName} · ${r.ip}` : '落位确认'
})

function openCandidateDrawer(pid: string) {
  candidatePid.value = pid
  candidateDrawerVisible.value = true
}

/** 抽屉内按目录取命中明细 (展开「查看命中文件」) */
function hitsOfDir(pid: string, relDir: string): ReleaseProbeFileHit[] {
  return probeMap.value.get(pid)?.findHits?.filter(h => h.relDir === relDir) ?? []
}

/** 采用侦察位置 (D5: 只填值不自动生效 — 全局 dirty 门控要求重新探测; 顺手刷新本机候选) */
function adoptFindDir(pid: string, relDir: string) {
  setInstanceDir(pid, relDir)
  ElMessage.success('已选为落位目录, 需重新探测后生效')
  void runProbe('FIND_ONLY', pid)
}

/**
 * 逐实例逐文件明细行 (块 3 展开 + 第 4 步冻结预览共用):
 * hits = 生效命中集合 (多命中已确认取确认子集), 备份位置按规则化路径展示。
 */
interface InstanceFileRow {
  artifactFile: string
  hits: FileHit[]
  backupTo: string
  destPath: string
  dirMissing: boolean
  dirSource: string
  coExistWarn: string[]
  pending: boolean
  confirmed: boolean
  unresolvedReason?: string
}

/** 命中文件名列表展示 (模板里嵌套表 row 无类型, 收口到这里) */
const hitNames = (hits: FileHit[]) => hits.map(h => h.name).join('、')

function instanceFileRows(pid: string): InstanceFileRow[] {  const item = probeMap.value.get(pid)
  const deployPath = item?.deployPath || frozenInstances.value.find(i => i.processId === pid)?.deployPath || ''
  const dir = effectiveDirOf(pid)
  const dirAbs = item?.dir?.absPath || joinDeployPath(deployPath, dir)
  const dirMissing = item?.dir ? item.dir.exists === false : false
  return artifactFileNames.value.map(name => {
    const rf = item?.resolved?.files?.find(f => f.artifactFile === name)
    const key = fileConfirmKey(pid, name)
    const confirmedList = confirms.get(key)
    const effective = rf?.multiHit && confirmedList?.length
      ? (rf.hitFiles ?? []).filter(h => confirmedList.includes(h.name))
      : (rf?.hitFiles ?? [])
    const first = effective[0]?.name ?? name
    return {
      artifactFile: name,
      hits: effective,
      // 备份根按发布行隔离; 向导阶段行 ID 未生成 → 规则化占位 (§2.2)
      backupTo: `${deployPath}/.stoneplus-rel-bak/<发布行ID>/${first}`,
      destPath: `${dirAbs}/${name}`,
      dirMissing,
      dirSource: dirOverrides.get(pid) ? '这台机器单独设置' : TARGET_DIR_SOURCE_LABEL.EXPLICIT,
      coExistWarn: rf?.coExistWarn ?? [],
      pending: !!rf?.multiHit && !confirmedList?.length,
      confirmed: !!rf?.multiHit && !!confirmedList?.length,
      unresolvedReason: rf?.unresolvedReason ?? undefined
    }
  })
}

/** 块 2 文件行汇总 (将备份台数 / 待确认台数, 基于 probe 出参) */
function fileSummary(fileName: string): { backup: number; pending: number } {
  let backup = 0
  let pending = 0
  for (const item of probeResult.value?.items ?? []) {
    const rf = item.resolved?.files?.find(f => f.artifactFile === fileName)
    if (!rf || rf.unresolvedReason) continue
    const confirmedList = confirms.get(fileConfirmKey(item.processId, fileName))
    const effective = rf.multiHit && confirmedList?.length
      ? (rf.hitFiles ?? []).filter(h => confirmedList.includes(h.name))
      : (rf.hitFiles ?? [])
    if (effective.length) backup++
    if (rf.multiHit && !confirmedList?.length) pending++
  }
  return { backup, pending }
}

/** 块 4 确认清单 (§2.2⑤ 三段): 备份点名 / 纯新增黄警告 / 门控三项 */
const confirmSummary = computed(() => {
  const backupNames: string[] = []
  const addedNames: string[] = []
  let backupCount = 0
  for (const item of probeResult.value?.items ?? []) {
    for (const f of item.resolved?.files ?? []) {
      const confirmedList = confirms.get(fileConfirmKey(item.processId, f.artifactFile))
      const effective = f.multiHit && confirmedList?.length
        ? (f.hitFiles ?? []).filter(h => confirmedList.includes(h.name))
        : (f.hitFiles ?? [])
      if (effective.length) {
        backupCount += effective.length
        for (const h of effective) if (!backupNames.includes(h.name)) backupNames.push(h.name)
      } else if (!f.unresolvedReason && f.targetDirSource !== 'NONE') {
        if (!addedNames.includes(f.artifactFile)) addedNames.push(f.artifactFile)
      }
    }
  }
  return { backupCount, backupNames, addedNames }
})

// 多命中确认抽屉
const confirmDrawerVisible = ref(false)
const confirmDrawerItem = ref<{ processId: string; processName: string; artifactFile: string; hits: FileHit[] } | null>(null)
const confirmTableRef = ref()
const drawerSelectedNames = ref<string[]>([])
const confirmDrawerTitle = computed(() => {
  const it = confirmDrawerItem.value
  return it ? `匹配到多个, 请勾选 — ${it.processName} · ${it.artifactFile}` : '匹配到多个, 请勾选'
})
const confirmDrawerHits = computed(() => confirmDrawerItem.value?.hits ?? [])

function openConfirmDrawer(processId: string, artifactFile: string) {
  const item = probeMap.value.get(processId)
  const rf = item?.resolved?.files?.find(f => f.artifactFile === artifactFile)
  if (!item || !rf) return
  confirmDrawerItem.value = {
    processId,
    processName: item.processName || processId,
    artifactFile,
    hits: rf.hitFiles ?? []
  }
  drawerSelectedNames.value = []
  confirmDrawerVisible.value = true
  void nextTick(() => {
    const pre = new Set(confirms.get(fileConfirmKey(processId, artifactFile)) ?? [])
    for (const hit of rf.hitFiles ?? []) {
      confirmTableRef.value?.toggleRowSelection(hit, pre.has(hit.name))
    }
  })
}
function onConfirmSelectionChange(rows: Array<{ name?: string }>) {
  drawerSelectedNames.value = rows.map(r => r.name).filter(Boolean) as string[]
}
function onConfirmMultiHit() {
  const row = confirmDrawerItem.value
  if (!row || !drawerSelectedNames.value.length) return
  confirms.set(fileConfirmKey(row.processId, row.artifactFile), [...drawerSelectedNames.value])
  confirmDrawerVisible.value = false
  ElMessage.success('已确认, 该实例该文件按所选清单冻结')
}

const fromVersionInfo = (pid: string | undefined): { label: string } => {
  if (!pid) return { label: '-' }
  const rf = probeMap.value.get(pid)?.resolved?.files?.[0]
  const check = rf?.fromVersionCheck
  if (!check || check === 'NO_BASELINE') return { label: '未登记' }
  if (check === 'DRIFT') return { label: '已登记 · 有漂移' }
  return { label: '已登记' }
}
const formatMtime = (ms: number | undefined) => {
  if (ms == null || ms < 0) return '-'
  return formatUtc(new Date(ms).toISOString(), settings.timezone, 'YYYY-MM-DD HH:mm')
}

// ============ Step 4: 发布单元 / 滚动间隔 / 启停策略 ============
const unitBatches = computed(() => buildUnitBatches(frozenInstances.value))
const rollingInterval = ref<ReleaseRollingInterval>(0)

/** 启停策略: 预设一键填三个值; 高级逐项覆盖 ('DEFAULT' 哨兵 = 提交时不传 = 跟随系统默认) */
const stopPreset = ref<ReleaseStopPresetKey>('STANDARD')
const showAdvanced = ref(false)
const stopModeChoice = ref<ReleaseStopModeChoice>('DEFAULT')
const observeChoice = ref<ReleaseObserveChoice>('DEFAULT')
const verifyChoice = ref<ReleaseVerifyChoice>('DEFAULT')

const activePreset = computed(() => RELEASE_STOP_PRESETS[stopPreset.value])
// 预设变更 → 三个档位同步 (用户可在高级里再逐项覆盖)
watch(stopPreset, (key) => {
  const p = RELEASE_STOP_PRESETS[key]
  stopModeChoice.value = p.stopMode ?? 'DEFAULT'
  observeChoice.value = (p.stopObserveSeconds ?? 'DEFAULT') as ReleaseObserveChoice
  verifyChoice.value = (p.verifyProbeCount ?? 'DEFAULT') as ReleaseVerifyChoice
}, { immediate: true })
// 高级逐项改动 → 预设高亮切到自定义 (用一个临时标记提示已偏离预设, 不影响提交)
const strategyCustomized = computed(() => {
  const p = activePreset.value
  return stopModeChoice.value !== (p.stopMode ?? 'DEFAULT')
    || observeChoice.value !== (p.stopObserveSeconds ?? 'DEFAULT')
    || verifyChoice.value !== (p.verifyProbeCount ?? 'DEFAULT')
})

/** 提交值: 'DEFAULT' 哨兵 → 不传 (undefined), 后端 NULL 回退; 显式档位 → 具体值 */
function strategyPayload() {
  return {
    stopMode: stopModeChoice.value === 'DEFAULT' ? undefined : stopModeChoice.value,
    stopObserveSeconds: observeChoice.value === 'DEFAULT' ? undefined : observeChoice.value,
    verifyProbeCount: verifyChoice.value === 'DEFAULT' ? undefined : verifyChoice.value
  }
}

const unitOf = computed(() => {
  const m = new Map<string, { name: string }>()
  for (const u of unitBatches.value) {
    for (const pid of u.processIds) m.set(pid, { name: u.name })
  }
  return m
})
const unitNameOf = (pid: string) => unitOf.value.get(pid)?.name ?? '-'

// ============ 步骤门控 (§2.3: 未探测/已脏/目录不存在/未解析/多命中未确认; 纯新增不阻断) ============
const step3Counts = computed(() =>
  step3BlockCounts(probeResult.value?.items ?? [], new Set(confirms.keys()))
)
const step3Reasons = computed<string[]>(() => {
  if (!probeResult.value) return ['请先探测目标机器']
  if (dirty.value) return ['落位信息已改动，请重新探测']
  if (placementProblems.value.length) return [placementProblems.value[0]]
  return step3BlockReasons(step3Counts.value)
})
const step3Block = computed(() => step3Reasons.value[0] ?? '')
const canNext = computed(() => {
  if (activeStep.value === 0) return !!serviceId.value && !!artifactId.value
  if (activeStep.value === 1) return frozenCount.value > 0 && frozenCount.value <= RELEASE_MAX_ITEMS
  if (activeStep.value === 2) return !step3Block.value
  return false
})
const footerHint = computed(() => {
  if (activeStep.value === 0) {
    if (!serviceId.value) return '请选择服务集'
    if (!artifactId.value) return '请选择可发版版本包 (上传请到制品库 Tab)'
    return `已选 ${artifactVo.value?.fileCount ?? 0} 个文件的版本包`
  }
  if (activeStep.value === 1) {
    if (instancesLoading.value) return '实例加载中…'
    if (overCap.value) return `超过单张发布单 ${RELEASE_MAX_ITEMS} 台上限, 请缩小范围`
    if (frozenCount.value === 0) return '所选范围没有可用实例'
    return `将冻结 ${frozenCount.value} 台`
  }
  if (activeStep.value === 2) return step3Block.value || '落位预演通过, 进入发布单元冻结'
  return `按 ${unitBatches.value.length} 个发布单元发布 ${frozenCount.value} 台 · 间隔 ${ROLLING_INTERVAL_LABEL[rollingInterval.value]}`
})
function goNext() {
  if (!canNext.value) return
  activeStep.value++
}

// ============ 生成发布单 ============
const creating = ref(false)
/** 冻结清单 = 逐实例确认回传 (probe 同一来源, 含整台目录覆盖与多命中确认) */
const confirmList = instanceConfirms

async function onCreate() {
  if (step3Block.value || frozenCount.value === 0) return
  const driftCount = (probeResult.value?.items ?? [])
    .filter(it => (it.resolved?.files ?? []).some(f => f.fromVersionCheck === 'DRIFT')).length
  try {
    await ElMessageBox.confirm(
      buildCreateConfirmMessage({
        version: artifactVersionLabel.value,
        count: frozenCount.value,
        batchCount: unitBatches.value.length,
        driftCount,
        rollingIntervalSeconds: rollingInterval.value
      }),
      '生成发布单',
      { confirmButtonText: '生成发布单', cancelButtonText: '再想想', type: 'warning' }
    )
  } catch {
    return
  }
  creating.value = true
  try {
    const task = await createReleaseTask({
      serviceId: serviceId.value,
      artifactId: artifactId.value,
      kind: 'DEPLOY',
      name: taskName.value.trim() || defaultTaskName.value || undefined,
      scope: scopeSpec.value,
      placementDefault: placementSpec.value,
      confirms: confirmList.value,
      rollingIntervalSeconds: rollingInterval.value,
      ...strategyPayload()
    })
    ElMessage.success('发布单已生成 (草稿), 可在详情页「分发文件」')
    void router.push(`/release/tasks/${task.id}`)
  } catch (e) {
    if (e instanceof AppError && e.code === STALE_RESOLVE_CODE) {
      await ElMessageBox.alert(
        '远端文件实况与探测结果已不一致, 请重新探测后再生成发布单。',
        '实况已变化, 请重新探测',
        { confirmButtonText: '回落位与探测', type: 'warning' }
      )
      activeStep.value = 2
      staleFocus.value = true
      probedSig.value = ''
    } else {
      handle(e)
    }
  } finally {
    creating.value = false
  }
}

// ============ 服务集切换 / 深链 ============
watch(serviceId, () => {
  artifactId.value = ''
  scopeType.value = 'ALL'
  checkedClusterIds.value = []
  customIds.value = []
  probeResult.value = null
  probedSig.value = ''
  probeAt.value = ''
  confirms.clear()
  dirOverrides.clear()
  targetDir.value = ''
  fileDrafts.value = []
  void Promise.all([loadInstances(), loadArtifacts()]).then(applyDeepLinkCluster)
})

// watch(artifactId) 上移至 loadArtifactDetail 定义处 — 先补详情再建落位草稿

const pendingClusterId = ref('')
function applyDeepLinkCluster() {
  if (!pendingClusterId.value) return
  if (clusterChips.value.some(c => c.id === pendingClusterId.value)) {
    scopeType.value = 'CLUSTER'
    checkedClusterIds.value = [pendingClusterId.value]
  }
  pendingClusterId.value = ''
}

onMounted(() => {
  void loadDomainItems()
  void loadServiceItems()
  const q = route.query
  const sid = typeof q.serviceId === 'string' ? q.serviceId : ''
  const cid = typeof q.clusterId === 'string' ? q.clusterId : ''
  if (sid) {
    serviceId.value = sid
    if (cid) pendingClusterId.value = cid
  }
})
</script>

<style scoped>
.wizard-steps {
  margin-bottom: 20px;
}

.step-panel {
  min-height: 320px;
}

.muted {
  color: var(--el-text-color-secondary);
  font-size: 12px;
}

.mono {
  font-family: 'JetBrains Mono', Menlo, Consolas, monospace;
  font-size: 12px;
}

.danger-text,
.result-warn {
  color: var(--el-color-danger);
  font-size: 12px;
}

.form-hint {
  color: var(--el-text-color-secondary);
  font-size: 12px;
  line-height: 1.7;
  margin-left: 8px;
}

.cell-main {
  font-weight: 500;
}

.cell-sub {
  font-size: 12px;
  color: var(--el-text-color-secondary);
}

.opt-sub {
  color: var(--el-text-color-secondary);
  font-size: 12px;
  margin-left: 8px;
}

.section-title {
  font-weight: 600;
  margin: 12px 0 8px;
}

.artifact-form {
  max-width: 640px;
}

.artifact-card {
  margin-top: 8px;
  border: 1px solid var(--el-border-color);
  border-radius: 6px;
  padding: 12px 16px;
  max-width: 900px;
}

.artifact-card__head {
  display: flex;
  align-items: center;
  gap: 8px;
  margin-bottom: 10px;
}

.artifact-card__version {
  font-weight: 600;
  font-size: 15px;
}

.scope-panel {
  border: 1px solid var(--el-border-color-lighter);
  border-radius: 6px;
  padding: 12px 16px;
  margin-bottom: 12px;
}

.chip-group,
.chip-row {
  display: flex;
  flex-wrap: wrap;
  gap: 8px;
}

.scope-footer {
  padding: 10px 16px;
  background: var(--el-fill-color-lighter);
  border-radius: 6px;
  font-size: 13px;
}

.scope-footer b {
  color: var(--el-color-primary);
}

.scope-detail {
  margin-top: 12px;
  border: 1px solid var(--el-border-color-lighter);
  border-radius: 6px;
  padding: 10px 14px 14px;
}

.scope-detail__head {
  display: flex;
  align-items: center;
  justify-content: space-between;
}

.scope-detail__head .section-title {
  margin: 0;
}

.scope-detail__group {
  margin-top: 10px;
}

.scope-detail__group-title {
  font-size: 13px;
  font-weight: 600;
  margin-bottom: 6px;
}

.scope-detail__table {
  width: 100%;
}

.placement-panel {
  border: 1px solid var(--el-border-color);
  border-radius: 6px;
  margin-bottom: 12px;
}

.block-panel {
  border: 1px solid var(--el-border-color);
  border-radius: 6px;
  margin-bottom: 12px;
}

.panel-title {
  padding: 10px 14px;
  font-weight: 600;
  font-size: 13px;
  border-bottom: 1px solid var(--el-border-color);
  display: flex;
  align-items: center;
  justify-content: space-between;
  background: var(--el-fill-color-lighter);
}

.panel-body {
  padding: 12px 14px;
}

.dir-row {
  display: flex;
  gap: 8px;
  margin-bottom: 6px;
}

.dir-row .el-input {
  flex: 1;
  max-width: 420px;
}

.pattern-cell {
  display: flex;
  align-items: center;
  gap: 8px;
}

.pattern-cell .el-input {
  flex: 1;
}

/* ============ 候选位置抽屉 ============ */
.drawer-section-title {
  margin: 18px 0 8px;
  font-weight: 600;
  font-size: 13px;
  display: flex;
  align-items: center;
  gap: 8px;
}

.drawer-section-title:first-child {
  margin-top: 0;
}

.ledger-line {
  display: flex;
  align-items: center;
  flex-wrap: wrap;
  gap: 8px;
}

.ledger-dir {
  font-weight: 600;
}

.hit-table {
  margin: 4px 0 4px 24px;
  width: calc(100% - 24px);
}

.warn-text {
  color: var(--el-color-warning);
  font-size: 12px;
  line-height: 1.8;
  margin: 2px 0;
}

.probe-dirty {
  animation: probe-pulse 1.6s ease-in-out infinite;
}

@keyframes probe-pulse {
  0%,
  100% {
    box-shadow: 0 0 0 0 var(--el-color-primary-light-5);
  }
  50% {
    box-shadow: 0 0 0 6px transparent;
  }
}

.probe-hint {
  padding: 8px 14px;
  border-bottom: 1px solid var(--el-border-color-lighter);
  font-size: 12px;
  color: var(--el-text-color-secondary);
}

.file-table {
  margin: 8px 14px 0;
  width: auto;
}

.rehearsal {
  padding: 8px 14px 14px;
}

.instance-table {
  margin-top: 6px;
}

.rehearsal {
  border-top: 1px dashed var(--el-border-color);
  font-size: 12px;
  line-height: 1.8;
}

.rehearsal p {
  margin: 2px 0;
}

.unit-note {
  margin-bottom: 12px;
}

.batch-form {
  margin-bottom: 12px;
}

.preset-hint {
  margin-left: 10px;
  font-size: 12px;
  color: var(--el-text-color-secondary);
}

.advanced-toggle {
  margin: 4px 0 10px;
}

.advanced-form {
  padding: 12px;
  background: var(--el-fill-color-lighter);
  border-radius: 4px;
}

.advanced-warn {
  flex-basis: 100%;
  font-size: 12px;
  color: var(--el-color-warning);
}

.batch-cards {
  display: flex;
  flex-wrap: wrap;
  gap: 12px;
  margin-bottom: 12px;
}

.batch-card {
  border: 1px solid var(--el-border-color);
  border-radius: 6px;
  padding: 10px 14px;
  min-width: 230px;
}

.batch-card__head {
  display: flex;
  align-items: center;
  gap: 8px;
  margin-bottom: 8px;
}

.batch-card__title {
  font-weight: 600;
  font-size: 13px;
}

.freeze-table {
  width: 100%;
}

.wizard-footer {
  display: flex;
  align-items: center;
  gap: 12px;
  margin-top: 16px;
  padding-top: 12px;
  border-top: 1px solid var(--el-border-color-lighter);
}

.footer-hint {
  flex: 1;
  color: var(--el-text-color-secondary);
  font-size: 12px;
}
</style>
