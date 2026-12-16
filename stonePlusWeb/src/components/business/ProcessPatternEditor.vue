<template>
  <!-- eslint-disable vue/no-v-html — highlight() 先 escapeHtml 再替换 <mark>, 无 XSS 风险 -->
  <div class="pattern-editor">
    <!-- 三组特征容器 (v2.2): 包含/排除/期望工作目录同属一个语义整体, 用外层容器组织在一起;
         刻意弃用 el-form —— 它没有校验职责, 而 el-form-item content 默认 flex row + wrap
         正是宽屏下"区块头/引导句挤成一行"的排版根因。
         v2.3 UI: 去掉容器标题条 (与页面标题/副标题重复讲同一句话), 区块头一行化 ——
         图标 + 标题 + 徽标 + 一句短规则, 完整场景引导收进「?」气泡按需阅读, 语义不丢、堆叠感减半 -->
    <div class="pe-root">
      <!-- ① 包含特征 -->
      <div class="pe-inc">
        <div class="pe-section__head">
          <span class="pe-section__icon pe-section__icon--inc">
            <el-icon><Aim /></el-icon>
          </span>
          <span class="pe-section__title">包含特征</span>
          <span class="pe-section__badge pe-section__badge--required">必填</span>
          <span class="pe-section__rule">命令行同时包含每一条，才算命中</span>
          <el-tooltip
            effect="dark"
            placement="top-start"
            popper-class="pe-rule-tip"
          >
            <template #content>
              进程的 ps 整行必须同时出现每一条特征，全部满足才算命中。
              先用最少的特征定位目标 —— 应用名、jar 包名、启动参数都常用。
            </template>
            <el-icon class="pe-section__help">
              <QuestionFilled />
            </el-icon>
          </el-tooltip>
        </div>
        <div
          v-if="recommendPatterns.length"
          class="pattern-editor__recommend"
        >
          <span class="pattern-editor__recommend-label">推荐特征</span>
          <el-tag
            v-for="(r, i) in recommendPatterns"
            :key="i"
            size="small"
            class="pattern-editor__recommend-chip"
            :title="r.value"
            @click="addRecommend(r)"
          >
            {{ r.label }}
          </el-tag>
        </div>
        <div class="pattern-editor__list">
          <div
            v-for="(p, idx) in patterns"
            :key="idx"
            class="pattern-editor__item"
            :class="{
              'is-dragging': dragIdx === idx,
              'is-drag-over': dragOverIdx === idx
            }"
          >
            <span
              class="pattern-editor__drag"
              draggable="true"
              title="拖拽调整顺序"
              @dragstart="onDragStart(idx, $event)"
              @dragover.prevent="onDragOver(idx)"
              @drop="onDrop(idx)"
              @dragend="onDragEnd"
            >
              <el-icon>
                <Rank />
              </el-icon>
            </span>
            <span class="pattern-editor__seq">{{ idx + 1 }}</span>
            <el-input
              :model-value="p"
              placeholder="如 java / -jar / myapp.jar"
              clearable
              @update:model-value="(v: string) => updateAt(idx, v)"
              @keyup.enter="test"
            />
            <!-- 行内次要操作: 默认隐藏, 悬停/聚焦该行才出现 —— 默认状态只有"序号 + 输入框", 视觉干净 -->
            <span class="pattern-editor__row-actions">
              <el-button
                :icon="ArrowUp"
                text
                :disabled="idx === 0"
                aria-label="上移特征"
                @click="moveAt(idx, -1)"
              />
              <el-button
                :icon="ArrowDown"
                text
                :disabled="idx === patterns.length - 1"
                aria-label="下移特征"
                @click="moveAt(idx, 1)"
              />
              <el-button
                :icon="Delete"
                text
                aria-label="删除特征"
                @click="removeAt(idx)"
              />
            </span>
          </div>
          <el-button
            :icon="Plus"
            class="pattern-editor__add"
            @click="addPattern"
          >
            添加特征
          </el-button>
        </div>
      </div>

      <!-- ② 高级特征折叠 (v2.1): 排除特征 + 期望工作目录收进一个默认收起的区块 ——
           多数场景只填包含特征即可命中; 折叠头展示配置状态摘要, 有已保存值时自动展开.
           折叠只是展示层: 实时测试始终携带全部已配置特征, 与保存后的真实语义一致 -->
      <div
        v-if="showExclude || showCwd"
        class="pe-adv"
      >
        <div
          class="pe-adv__head"
          :aria-expanded="advancedExpanded"
          @click="toggleAdvanced"
        >
          <el-icon
            class="pe-adv__arrow"
            :class="{ 'is-open': advancedExpanded }"
          >
            <ArrowRight />
          </el-icon>
          <span class="pe-adv__title">高级特征</span>
          <span class="pe-section__badge">可选</span>
          <span
            v-if="excludeCount > 0"
            class="pe-adv__state"
          >排除特征 {{ excludeCount }} 条</span>
          <span
            v-if="cwdConfigured"
            class="pe-adv__state"
          >期望工作目录已设置</span>
        </div>
        <div
          v-show="advancedExpanded"
          class="pe-adv__body"
        >
          <div
            v-if="showExclude"
            class="pe-adv__sub"
          >
            <div class="pe-section__head">
              <span class="pe-section__icon pe-section__icon--exclude">
                <el-icon><CircleClose /></el-icon>
              </span>
              <span class="pe-adv__sub-title">排除特征</span>
              <span class="pe-section__rule">命中任何一条，就直接剔除</span>
              <el-tooltip
                effect="dark"
                placement="top-start"
                popper-class="pe-rule-tip"
              >
                <template #content>
                  命令行包含其中任何一条的进程会被直接剔除。比如 myapp 和 myapp-1
                  总是一起被找到、只想管理 myapp 时，把 myapp-1 独有的内容填进来。
                </template>
                <el-icon class="pe-section__help">
                  <QuestionFilled />
                </el-icon>
              </el-tooltip>
            </div>
            <div class="pattern-editor__list">
              <div
                v-for="(p, idx) in excludePatterns"
                :key="`ex-${idx}`"
                class="pattern-editor__item"
              >
                <span class="pattern-editor__seq pattern-editor__seq--exclude">{{ idx + 1 }}</span>
                <el-input
                  :model-value="p"
                  placeholder="如 myapp-1 / debug —— 不想匹配到的内容"
                  clearable
                  @update:model-value="(v: string) => updateExcludeAt(idx, v)"
                  @keyup.enter="test"
                />
                <span class="pattern-editor__row-actions">
                  <el-button
                    :icon="Delete"
                    text
                    aria-label="删除排除特征"
                    @click="removeExcludeAt(idx)"
                  />
                </span>
              </div>
              <el-button
                :icon="Plus"
                class="pattern-editor__add"
                @click="addExclude"
              >
                添加排除特征
              </el-button>
            </div>
          </div>

          <div
            v-if="showCwd"
            class="pe-adv__sub pe-adv__sub--cwd"
            :class="{ 'pe-adv__sub--divided': showExclude }"
          >
            <div class="pe-section__head">
              <span class="pe-section__icon pe-section__icon--cwd">
                <el-icon><Folder /></el-icon>
              </span>
              <span class="pe-adv__sub-title">期望工作目录</span>
              <span class="pe-section__rule">只保留该目录（含子目录）内的进程</span>
              <el-tooltip
                effect="dark"
                placement="top-start"
                popper-class="pe-rule-tip"
              >
                <template #content>
                  从 /proc 读取进程真实运行目录，只在该目录或其子目录内的进程保留；
                  读不到运行目录的进程不会被保留。适用于命令行区分不开、按部署目录区分的场景；
                  与纳管的「部署路径」无关 —— 这里期望的是进程运行时所在的目录。
                </template>
                <el-icon class="pe-section__help">
                  <QuestionFilled />
                </el-icon>
              </el-tooltip>
            </div>
            <div class="pattern-editor__list">
              <el-input
                :model-value="cwdPattern"
                placeholder="绝对路径，如 /opt/myapp"
                clearable
                @update:model-value="setCwd"
                @keyup.enter="test"
              />
              <div
                v-if="cwdSuggestions.length"
                class="pattern-editor__recommend"
              >
                <span class="pattern-editor__recommend-label">从候选进程观测到</span>
                <el-tag
                  v-for="s in cwdSuggestions"
                  :key="s"
                  size="small"
                  class="pattern-editor__recommend-chip"
                  :title="s"
                  @click="setCwd(s)"
                >
                  {{ s }}
                </el-tag>
              </div>
            </div>
          </div>
        </div>
      </div>
    </div>

    <div class="pattern-editor__actions">
      <el-button
        type="primary"
        :icon="Refresh"
        :loading="testing"
        :disabled="!canTest"
        @click="test"
      >
        实时测试
      </el-button>
      <el-button
        text
        :icon="QuestionFilled"
        class="pattern-editor__help-btn"
        @click="helpVisible = true"
      >
        帮助
      </el-button>
      <span
        v-if="!processId"
        class="muted"
      >
        保存草稿后可实时测试
      </span>
    </div>

    <template v-if="result !== null">
      <el-divider />
      <div class="pattern-editor__result">
        <div class="pattern-editor__result-head">
          <span
            class="pattern-editor__badge"
            :class="matchBadgeClass"
          >
            {{ result.matchCount }} 个候选
          </span>
          <span class="pattern-editor__hint">
            {{ matchHintText }}
          </span>
          <el-tooltip
            v-if="showBind && result.matchUnique"
            :disabled="patternsSaved || sameAsBound"
            content="特征有未保存的修改，保存后才可绑定 PID（绑定使用服务端已保存的特征）"
            placement="top"
          >
            <span>
              <el-button
                :type="sameAsBound ? 'info' : 'success'"
                :icon="Link"
                :disabled="!patternsSaved || sameAsBound"
                @click="emit('confirm-bind')"
              >
                {{ bindButtonLabel }}
              </el-button>
            </span>
          </el-tooltip>
          <!-- v2.3 UI: 去掉「可在本页下方直接绑定接管」提示 —— 底部操作条就在正下方,
               按钮本体即指引, 不再用一行文字复述 -->
        </div>

        <el-table
          :data="result.candidates"
          border
          empty-text="无匹配进程"
          class="pattern-editor__table"
        >
          <el-table-column
            prop="pid"
            label="PID"
            width="84"
          >
            <template #header>
              <el-tooltip
                content="进程 ID，用于唯一标识进程"
                placement="top"
              >
                <span class="col-header">
                  PID
                  <el-icon class="col-header__hint">
                    <QuestionFilled />
                  </el-icon>
                </span>
              </el-tooltip>
            </template>
            <template #default="{ row }">
              <span
                class="pid-cell"
                v-html="highlight(String(row.pid))"
              />
            </template>
          </el-table-column>
          <el-table-column
            prop="ppid"
            label="PPID"
            width="64"
          >
            <template #header>
              <el-tooltip
                content="父进程 ID——若父进程也在候选列表，说明匹配到了父子进程，需加特征区分"
                placement="top"
              >
                <span class="col-header">
                  PPID
                  <el-icon class="col-header__hint">
                    <QuestionFilled />
                  </el-icon>
                </span>
              </el-tooltip>
            </template>
            <template #default="{ row }">
              <span v-html="highlight(row.ppid == null ? '-' : String(row.ppid))" />
            </template>
          </el-table-column>
          <el-table-column
            prop="user"
            label="USER"
            width="84"
          >
            <template #header>
              <el-tooltip
                content="运行该进程的系统用户"
                placement="top"
              >
                <span class="col-header">
                  USER
                  <el-icon class="col-header__hint">
                    <QuestionFilled />
                  </el-icon>
                </span>
              </el-tooltip>
            </template>
            <template #default="{ row }">
              <span v-html="highlight(row.user)" />
            </template>
          </el-table-column>
          <el-table-column
            prop="cwd"
            label="ps 工作目录"
            min-width="110"
          >
            <template #header>
              <el-tooltip
                content="ps 输出的工作目录原始值（部分系统会显示 '-'，不一定准确）"
                placement="top"
              >
                <span class="col-header">
                  ps 工作目录
                  <el-icon class="col-header__hint">
                    <QuestionFilled />
                  </el-icon>
                </span>
              </el-tooltip>
            </template>
            <template #default="{ row }">
              <div
                v-if="row.cwd"
                class="cwd-cell cell-clickable"
                title="点击查看完整值"
                @click="openDetail('ps 工作目录', row.cwd, true)"
              >
                <span v-html="highlight(row.cwd)" />
              </div>
              <span
                v-else
                class="muted"
              >-</span>
            </template>
          </el-table-column>
          <el-table-column
            prop="realCwd"
            label="实际工作目录"
            min-width="130"
          >
            <template #header>
              <el-tooltip
                content="从 /proc 读取的进程真实运行目录（权威值）。配置了期望工作目录时以它判定是否符合（含子目录）；读不到运行目录的进程不会被该特征保留"
                placement="top"
              >
                <span class="col-header">
                  实际工作目录
                  <el-icon class="col-header__hint">
                    <QuestionFilled />
                  </el-icon>
                </span>
              </el-tooltip>
            </template>
            <template #default="{ row }">
              <div
                v-if="row.realCwd"
                class="cwd-cell cell-clickable"
                title="点击查看完整值"
                @click="openDetail('实际工作目录', row.realCwd, cwdCheckEnabled, cwdCheckEnabled)"
              >
                <span
                  class="cwd-text"
                  v-html="realCwdHtml(row.realCwd)"
                />
                <el-tag
                  v-if="cwdCheckEnabled"
                  :type="matchesCwdPattern(row.realCwd, cwdPattern) ? 'success' : 'danger'"
                  size="small"
                  class="cwd-check"
                >
                  {{ matchesCwdPattern(row.realCwd, cwdPattern) ? '在期望目录内' : '不在期望目录内' }}
                </el-tag>
              </div>
              <template v-else>
                <el-tag
                  v-if="cwdCheckEnabled"
                  type="danger"
                  size="small"
                  class="cwd-check"
                >
                  目录未知（不会被期望工作目录保留）
                </el-tag>
                <span
                  v-else
                  class="muted"
                >-</span>
              </template>
            </template>
          </el-table-column>
          <el-table-column
            prop="listeningPorts"
            label="监听端口"
            min-width="130"
          >
            <template #header>
              <el-tooltip
                content="进程正在监听的端口（仅展示）。显示「未知」表示当前未监听（未探活、采集失败或进程没有 TCP 监听）"
                placement="top"
              >
                <span class="col-header">
                  监听端口
                  <el-icon class="col-header__hint">
                    <QuestionFilled />
                  </el-icon>
                </span>
              </el-tooltip>
            </template>
            <template #default="{ row }">
              <div class="port-cell">
                <!-- 未知 = 未采集(null) 或 确认无监听([]) 合并显示 (2026-11-10 UI 口径, 同清单列) -->
                <template v-if="!Array.isArray(row.listeningPorts) || row.listeningPorts.length === 0">
                  <span class="muted">未知</span>
                </template>
                <template v-else>
                  <!-- 只展示第一个端口; 更多折叠为 +N chip, 点击弹窗看全部 -->
                  <el-tag
                    v-for="p in portPreview(row.listeningPorts).shown"
                    :key="`${p.ip ?? '?'}:${p.port ?? 0}`"
                    size="small"
                    class="port-chip cell-clickable"
                    effect="plain"
                    :title="`点击查看全部监听端口（共 ${portPreview(row.listeningPorts).total} 个）`"
                    @click="openPortsDialog(row.listeningPorts)"
                  >
                    {{ formatPortLabel(p) }}
                  </el-tag>
                  <el-tag
                    v-if="portPreview(row.listeningPorts).extra > 0"
                    size="small"
                    class="port-more cell-clickable"
                    effect="plain"
                    :title="`点击查看全部监听端口（共 ${portPreview(row.listeningPorts).total} 个）`"
                    @click="openPortsDialog(row.listeningPorts)"
                  >
                    +{{ portPreview(row.listeningPorts).extra }} 更多
                  </el-tag>
                </template>
              </div>
            </template>
          </el-table-column>
          <el-table-column
            prop="startTime"
            label="START"
            width="150"
          >
            <template #header>
              <el-tooltip
                content="进程启动时间（目标主机本地时间, ps lstart 输出；与探活/身份卡按 UTC 存储的值可能显示不同）"
                placement="top"
              >
                <span class="col-header">
                  START
                  <el-icon class="col-header__hint">
                    <QuestionFilled />
                  </el-icon>
                </span>
              </el-tooltip>
            </template>
            <template #default="{ row }">
              <span v-html="highlight(row.startTime)" />
            </template>
          </el-table-column>
          <el-table-column
            prop="cmdline"
            label="CMDLINE"
            min-width="240"
          >
            <template #header>
              <el-tooltip
                content="完整命令行；点击单元格可查看全文"
                placement="top"
              >
                <span class="col-header">
                  CMDLINE
                  <el-icon class="col-header__hint">
                    <QuestionFilled />
                  </el-icon>
                </span>
              </el-tooltip>
            </template>
            <template #default="{ row }">
              <div
                class="cmd-cell cell-clickable"
                :title="'点击查看完整命令'"
                @click="openCmd(row.cmdline)"
                v-html="highlight(row.cmdline)"
              />
            </template>
          </el-table-column>
        </el-table>

        <!-- v2.3.2: 移除图例行 (命中包含特征/期望目录命中/点击看全文) ——
             多特征多色按填写顺序配色, 单一色点图例本来就讲不准; 各列语义在列头 ? tooltip
             与帮助弹窗有权威解释, 深色块 hover 反馈自解释可点击 -->

        <div
          v-if="parentHints.length"
          class="pattern-editor__hints"
        >
          <el-alert
            v-for="h in parentHints"
            :key="h.child"
            type="info"
            :closable="false"
            show-icon
            :title="`PID ${h.child} 的父进程 PID=${h.parent} 也命中候选 — 请加特征绑定入口进程 (如加 '-Xmx2g' 区分)`"
          />
        </div>
      </div>
    </template>

    <!-- 完整命令/工作目录查看弹窗 -->
    <el-dialog
      v-model="cmdDialogVisible"
      :title="cmdDialogTitle"
      width="720px"
      top="8vh"
      append-to-body
      destroy-on-close
    >
      <div class="cmd-detail">
        <pre
          v-if="cmdDialogHighlight"
          class="cmd-detail__body"
          v-html="activeCmdHtml"
        />
        <pre
          v-else
          class="cmd-detail__body"
        >{{ activeCmd }}</pre>
      </div>
      <template #footer>
        <el-button
          :icon="CopyDocument"
          @click="copyCmd"
        >
          复制命令
        </el-button>
        <el-button
          type="primary"
          @click="cmdDialogVisible = false"
        >
          关闭
        </el-button>
      </template>
    </el-dialog>

    <!-- 监听端口弹窗 — 仿 TerminalText 风格, 每行端口可独立复制 (2026-09-01) -->
    <PortsDialog
      v-model="portsDialogVisible"
      :ports="portsDialogList"
    />

    <!-- 匹配原理帮助对话框 -->
    <el-dialog
      v-model="helpVisible"
      title="特征匹配原理"
      width="860px"
      append-to-body
      destroy-on-close
    >
      <div class="match-help">
        <div class="match-help__sec">
          <h4 class="match-help__sec-title">
            匹配原理
          </h4>
          <p class="match-help__p">
            平台在目标主机上对全部进程做<strong>三级筛选</strong>，逐级收窄：
          </p>
          <ul class="match-help__list">
            <li>
              <strong>第 1 级 · 包含特征</strong> —— 每条特征都必须出现在进程的 ps 行上（链式 <code>grep</code>，全部命中才通过）；ps 整行参与匹配，命中任何一列（PID、用户、工作目录、时间、命令行）都算命中
            </li>
            <li>
              <strong>第 2 级 · 排除特征</strong>（配置了才做）—— 命令行里包含其中任何一条的进程直接剔除（<code>grep -v</code>）
            </li>
            <li>
              <strong>第 3 级 · 期望工作目录</strong>（配置了才做）—— 从 <code>/proc/&lt;pid&gt;/cwd</code> 读取进程真实运行目录，只有在该目录内（含子目录）的进程保留；读不到运行目录的进程不保留
            </li>
          </ul>
        </div>

        <div class="match-help__sec">
          <h4 class="match-help__sec-title">
            示例 1 · 包含特征
          </h4>
          <p class="match-help__p">
            特征填 <code>java</code> 和 <code>myapp.jar</code>，平台实际执行的命令等价于：
          </p>
          <pre
            class="match-help__term"
            v-html="TERM_EXAMPLE_HIT"
          />
          <p class="match-help__p">
            若某个特征没有进程命中：
          </p>
          <pre
            class="match-help__term"
            v-html="TERM_EXAMPLE_MISS"
          />
        </div>

        <div class="match-help__sec">
          <h4 class="match-help__sec-title">
            示例 2 · 排除特征
          </h4>
          <p class="match-help__p">
            <code>java</code> + <code>myapp</code> 同时命中 myapp.jar 和 myapp-1.jar 两个进程，
            排除特征填 <code>myapp-1</code> 把不要的那个剔除：
          </p>
          <pre
            class="match-help__term"
            v-html="TERM_EXAMPLE_EXCLUDE"
          />
        </div>

        <div class="match-help__sec">
          <h4 class="match-help__sec-title">
            示例 3 · 期望工作目录
          </h4>
          <p class="match-help__p">
            两个进程命令行完全相同、只是部署目录不同 —— 命令行区分不开，用期望工作目录区分。
            期望工作目录填 <code>/opt/myapp</code>：
          </p>
          <pre
            class="match-help__term"
            v-html="TERM_EXAMPLE_CWD"
          />
        </div>

        <div class="match-help__sec">
          <h4 class="match-help__sec-title">
            表格各列与匹配的关系
          </h4>
          <el-table
            :data="COLUMN_HELP"
            size="small"
            border
            class="match-help__table"
          >
            <el-table-column
              prop="col"
              label="列"
              width="150"
            />
            <el-table-column
              prop="desc"
              label="说明"
            />
            <el-table-column
              prop="role"
              label="参与匹配"
              width="100"
            >
              <template #default="{ row }">
                <el-tag
                  :type="row.role === '是' ? 'success' : row.role === '配置后' ? 'warning' : 'info'"
                  size="small"
                >
                  {{ row.role }}
                </el-tag>
              </template>
            </el-table-column>
          </el-table>
        </div>

        <div class="match-help__sec">
          <h4 class="match-help__sec-title">
            高亮与实用技巧
          </h4>
          <ul class="match-help__list">
            <li>
              <strong>黄色高亮</strong> = 该格内容命中了包含特征（视觉提示）；<strong>橙色高亮</strong> = 运行目录落在工作目录特征之内（配置了工作目录才出现）
            </li>
            <li>
              <strong>PID / PPID / START 不建议作特征</strong>——这些值每次启动都会变化，用它做特征容易误匹配、且进程重启后就失效；特征应选稳定标识：命令行中的应用名、jar 包、端口参数、部署路径、运行用户
            </li>
            <li>
              特征越具体，候选越少——可追加 <code>-jar</code>、端口参数（如
              <code>--server.port=8080</code>）、部署路径等；命令行还是区分不开时，再用排除特征 / 期望工作目录收尾
            </li>
            <li>
              期望工作目录填<strong>部署根目录</strong>即可：进程运行目录在该目录或其子目录下都会保留，<code>/proc/&lt;pid&gt;/cwd</code> 读到的是软链解析后的真实路径
            </li>
            <li>
              候选<strong>唯一</strong>时徽章变绿，即可「绑定此进程」（任意状态均可强绑恢复追踪）
            </li>
            <li>
              若父进程（PPID）也出现在候选列表，说明命中了父子两个进程，需要再加特征区分入口进程
            </li>
          </ul>
        </div>
      </div>
      <template #footer>
        <el-button
          type="primary"
          @click="helpVisible = false"
        >
          知道了
        </el-button>
      </template>
    </el-dialog>
  </div>
</template>

<script setup lang="ts">
import { computed, ref, watch } from 'vue'
import { Delete, Plus, Refresh, Link, CopyDocument, QuestionFilled, ArrowUp, ArrowDown, Rank, ArrowRight, Aim, CircleClose, Folder } from '@element-plus/icons-vue'
import { ElMessage } from 'element-plus'
import { testProcessPatterns, type ProcessPatternsPayload, type TestPatternsResponse } from '@/api/process'
import { useErrorHandler } from '@/composables/useErrorHandler'
import { formatPortLabel, portPreview, type PortBinding } from '@/utils/portFormat'
import { highlightPatterns, escapeHtml } from '@/utils/highlight'
import { matchesCwdPattern, highlightCwdMatch } from '@/utils/processPattern'
import PortsDialog from '@/components/business/PortsDialog.vue'

const props = withDefaults(defineProps<{
  /** 纳管 ID; null = 创建模式 (尚未保存, 无法调 /test-patterns) */
  processId: string | null
  modelValue: string[]
  /** 推荐特征 (固定文案 label + 填入值 value), 点击仅填入输入框, 测试由用户触发 */
  recommendPatterns?: { label: string; value: string }[]
  /**
   * 当前特征是否已保存到服务端 (父组件维护, 详情页 = !patternDraftChanged).
   * false 时绑定按钮禁用 — 绑定走服务端再匹, 用的是已保存特征, 未保存的草稿特征绑不了.
   */
  patternsSaved?: boolean
  /**
   * 当前绑定的 PID (父组件传 detail.mainPid; v3 强绑扩展, 2026-09-09).
   * 用于绑定按钮三态: 命中 PID == boundPid → 幂等提示 (无需绑定) / boundPid 非空且不同 → 改绑 / 空 → 绑定.
   * 后端 confirm-bind 在 ACTIVE 命中同 PID 时也幂等兜底 (noop=true), 此处为测试层预判.
   */
  boundPid?: number | null
  /** 是否提供「高级特征」折叠块中的排除特征 (v2.1: 默认收起; false=创建页保持只有包含特征) */
  showExclude?: boolean
  /** 是否提供「高级特征」折叠块中的工作目录 (v2.1) */
  showCwd?: boolean
  /** 是否显示「绑定此进程」按钮 (向导内绑定留在服务详情页完成 → 传 false 隐藏; 默认显示) */
  showBind?: boolean
  /** 排除特征 (v-model:excludePatterns) — 每个都必须"不"出现在进程命令行所在行 */
  excludePatterns?: string[]
  /** 工作目录特征 (v-model:cwdPattern) — 进程真实工作目录等于该目录或位于其下 */
  cwdPattern?: string
}>(), {
  recommendPatterns: () => [],
  patternsSaved: true,
  boundPid: null,
  showExclude: false,
  showCwd: false,
  showBind: true,
  excludePatterns: undefined,
  cwdPattern: undefined
})

const emit = defineEmits<{
  'update:modelValue': [value: string[]]
  'update:excludePatterns': [value: string[]]
  'update:cwdPattern': [value: string]
  'confirm-bind': []
  tested: [resp: TestPatternsResponse | null]
}>()

const { handle } = useErrorHandler()

const patterns = computed<string[]>({
  get: () => props.modelValue,
  set: (v) => emit('update:modelValue', v)
})

/** 排除特征本地可变副本 (v-model 双向; 未接入时保持空列表) */
const excludePatterns = computed<string[]>({
  get: () => props.excludePatterns ?? [],
  set: (v) => emit('update:excludePatterns', v)
})

const cwdPattern = computed<string>({
  get: () => props.cwdPattern ?? '',
  set: (v) => emit('update:cwdPattern', v)
})

const testing = ref(false)
const result = ref<TestPatternsResponse | null>(null)

/** 详情弹窗 — CMD / ps 工作目录按包含特征高亮; 实际工作目录按工作目录特征前缀高亮 (cwdMode) */
const cmdDialogVisible = ref(false)
const cmdDialogTitle = ref('完整命令')
const cmdDialogHighlight = ref(true)
/** 弹窗高亮模式: false=包含特征多色高亮 (highlightPatterns), true=工作目录前缀高亮 (highlightCwdMatch) */
const cmdDialogCwdMode = ref(false)
const activeCmd = ref('')

function openDetail(title: string, text: string | undefined, highlight = false, cwdMode = false) {
  cmdDialogTitle.value = title
  cmdDialogHighlight.value = highlight
  cmdDialogCwdMode.value = cwdMode
  activeCmd.value = text ?? ''
  cmdDialogVisible.value = true
}

function openCmd(cmd: string | undefined) {
  openDetail('完整命令', cmd, true)
}

/* ============== 监听端口弹窗 (2026-09-01 统一可点击列交互) ============== */

/** 弹窗当前展示的端口列表; v-model 控制可见性 */
const portsDialogVisible = ref(false)
const portsDialogList = ref<PortBinding[]>([])

/** 任意 chip 点击 — 打开弹窗, 一次性展示所有监听端口 (每行可独立复制, 复制为规范地址) */
function openPortsDialog(ports: PortBinding[] | undefined) {
  if (!ports || ports.length === 0) return
  portsDialogList.value = ports
  portsDialogVisible.value = true
}

async function copyCmd() {
  try {
    await navigator.clipboard.writeText(activeCmd.value)
    ElMessage.success('命令已复制')
  } catch {
    ElMessage.warning('复制失败，请手动选择复制')
  }
}

// ============== 特征命中高亮 ==============
// 委托全局 utils/highlight.ts (多特征多色, 先 escapeHtml 防 XSS; 颜色按特征输入顺序分配)

/**
 * 在文本中高亮与匹配特征相同的子串 (grep 式高亮, 多特征多色).
 * 与详情页「完整命令行」共用 highlightPatterns — 表格/弹窗/详情高亮观感一致.
 */
function highlight(text: string | undefined): string {
  return highlightPatterns(text, patterns.value)
}

/** 完整命令弹窗内的高亮版 — 按打开时的列分流: 实际工作目录用前缀高亮, 其余用包含特征多色高亮 */
const activeCmdHtml = computed(() =>
  cmdDialogCwdMode.value
    ? highlightCwdMatch(activeCmd.value, cwdPattern.value)
    : highlight(activeCmd.value)
)

/** 表格内实际工作目录单元格: 配置了工作目录特征时高亮命中前缀, 否则原文转义 (不吃包含特征高亮) */
function realCwdHtml(realCwd: string): string {
  return cwdCheckEnabled.value ? highlightCwdMatch(realCwd, cwdPattern.value) : escapeHtml(realCwd)
}

/** 匹配原理帮助对话框 */
const helpVisible = ref(false)

/** 模拟终端演示 — 命中示例 (与后端 ps -eww + 链式 grep 形态一致; 命中特征已包 mark 高亮) */
const TERM_EXAMPLE_HIT = `$ ps -eww -o pid,ppid,user,cwd,start,etime,cmd --no-headers \\
    | grep '[j]ava' | grep '[m]yapp.jar'

命中 1 个候选:
  PID   PPID  USER  CMD
  8085  1     appuser  <mark class="cmd-hl-0">java</mark> -jar /opt/myapp/<mark class="cmd-hl-1">myapp.jar</mark> --server.port=8080`

/** 模拟终端演示 — 未命中示例 */
const TERM_EXAMPLE_MISS = `$ ps -eww -o pid,ppid,user,cwd,start,etime,cmd --no-headers \\
    | grep '[j]ava' | grep '[n]o-such-app'

候选: 0 个 —— 没有任何进程的命令行同时包含全部特征`

/** 模拟终端演示 — 排除特征示例 (v2.1): myapp-1 的行被 grep -v 剔除 */
const TERM_EXAMPLE_EXCLUDE = `$ ps -eww -o pid,ppid,user,cwd,start,etime,cmd --no-headers \\
    | grep '[j]ava' | grep '[m]yapp' | grep -v '[m]yapp-1'

myapp.jar 与 myapp-1.jar 都命中了 java + myapp,
排除特征 myapp-1 把不要的那个剔除:

  PID   PPID  USER  CMD
  8085  1     appuser  java -jar /opt/myapp/myapp.jar --server.port=8080
  （PID 8086  java -jar /opt/myapp-1/myapp-1.jar —— 已被剔除）`

/** 模拟终端演示 — 工作目录示例 (v2.1): 命令行相同, 按真实运行目录区分 */
const TERM_EXAMPLE_CWD = `  PID   USER  CMD                    /proc/<pid>/cwd
  8085  appuser  java -jar myapp.jar    /opt/myapp
  8086  appuser  java -jar myapp.jar    /opt/myapp-backup

工作目录填 /opt/myapp → 只保留 8085；
运行目录在其子目录下（如 /opt/myapp/bin）的进程同样保留,
/opt/myapp-backup 下的进程不会被误保留`

/** 表格各列与匹配的关系说明 (realCwd: 配置了期望工作目录才参与保留判定) */
const COLUMN_HELP: { col: string; desc: string; role: '是' | '否' | '配置后' }[] = [
  { col: 'CMDLINE', desc: '完整命令行——推荐特征来源（应用名 / jar 包 / 端口参数）', role: '是' },
  { col: 'PID / PPID', desc: '进程 / 父进程 ID——会参与过滤，但每次启动都会变化，不建议作特征', role: '是' },
  { col: 'USER', desc: '运行用户——可作特征（如 appuser）', role: '是' },
  { col: 'ps 工作目录', desc: 'ps 输出的原始值（部分系统显示 -，不一定准确），命中也会通过过滤', role: '是' },
  { col: '实际工作目录', desc: '/proc 权威读取的真实运行目录；配置了期望工作目录时作为保留依据（含子目录），读不到则不保留', role: '配置后' },
  { col: '监听端口', desc: '进程正在监听的端口（仅展示，不参与匹配）；「未知」=当前未监听（未探活、采集失败或进程没有 TCP 监听）', role: '否' },
  { col: 'START', desc: '启动时间——会参与过滤，但随每次启动变化，不建议作特征', role: '是' }
]

const canTest = computed(() => !!props.processId && patterns.value.length > 0)

/** 候选数状态徽章: 0=未命中(红) / 1=唯一(绿) / N=待区分(琥珀), 给即时语义反馈 */
const matchBadgeClass = computed(() => {
  const count = result.value?.matchCount ?? 0
  if (count === 0) return 'is-empty'
  if (count === 1) return 'is-unique'
  return 'is-multi'
})

/**
 * v3 强绑三态 (2026-09-09): 候选=1 时按命中 PID vs 当前绑定 PID 分流.
 * sameAsBound = 命中的就是当前追踪进程 → 按钮置灰提示无需绑定 (后端 confirm-bind 幂等兜底).
 */
const sameAsBound = computed(() => {
  const pid = result.value?.candidates?.[0]?.pid
  return props.boundPid != null && pid != null && pid === props.boundPid
})

const bindButtonLabel = computed(() => {
  if (sameAsBound.value) return '当前已绑定此进程'
  return props.boundPid != null ? '改绑到此进程' : '绑定此进程'
})

const matchHintText = computed(() => {
  const count = result.value?.matchCount ?? 0
  if (count === 0) return '未匹配到进程，检查或调整特征'
  if (count === 1) {
    if (sameAsBound.value) return '命中的就是当前追踪的进程，无需绑定'
    return props.boundPid != null ? '候选唯一，可改绑到此进程' : '候选唯一，可绑定'
  }
  return '候选不唯一，继续添加特征区分'
})

function addPattern() {
  patterns.value = [...patterns.value, '']
  // 匹配条件变化 → 旧结果失效 (与 removeAt/updateAt 一致, 防"改特征后旧候选/绑定按钮误导")
  result.value = null
}

/** 推荐特征: 点击只填入输入框 (不自动测试, 测试始终由用户触发); 已存在则不重复填 */
function addRecommend(r: { label: string; value: string }) {
  const v = r.value?.trim()
  if (!v || patterns.value.includes(v)) return
  patterns.value = [...patterns.value, v]
  // 匹配条件变化 → 旧结果失效
  result.value = null
}

function updateAt(idx: number, v: string) {
  const next = [...patterns.value]
  next[idx] = v
  patterns.value = next
  // 特征值变化 → 旧结果失效 (防"改了特征还显示旧候选/绑定按钮"误导)
  result.value = null
}

function removeAt(idx: number) {
  const next = patterns.value.filter((_, i) => i !== idx)
  patterns.value = next
  // 特征变更后旧结果失效 — 避免"已改特征但还显示旧候选"误导
  result.value = null
}

/** 调整特征顺序 — AND 交集与顺序无关, 候选结果保留 (仅顺序变, 匹配条件没变) */
function moveAt(idx: number, delta: number) {
  const to = idx + delta
  if (to < 0 || to >= patterns.value.length) return
  const next = [...patterns.value]
  const tmp = next[idx]
  next[idx] = next[to]
  next[to] = tmp
  patterns.value = next
}

/* ============== 排除特征 / 工作目录特征 (v2, 2026-09-22) ============== */

/** 高级折叠块状态摘要: 已配置的排除条数 / 工作目录是否已设置 (折叠头徽章数据源) */
const excludeCount = computed(() => excludePatterns.value.filter((p) => p.trim() !== '').length)
const cwdConfigured = computed(() => cwdPattern.value.trim() !== '')

/**
 * 高级折叠块展开状态 (v2.1): 默认收起; 有已保存值时自动展开 (老用户回来迭代不用先找入口).
 * 用户手动收起后 (advancedAutoExpand=false) 不再自动展开, 避免编辑时被强行弹开.
 */
const advancedExpanded = ref(false)
let advancedAutoExpand = true

function toggleAdvanced() {
  advancedAutoExpand = false
  advancedExpanded.value = !advancedExpanded.value
}

watch(
  () => [props.excludePatterns, props.cwdPattern] as const,
  ([ex, cwd]) => {
    if (!advancedAutoExpand || advancedExpanded.value) return
    const hasExclude = (ex ?? []).some((p) => p.trim() !== '')
    const hasCwd = (cwd ?? '').trim() !== ''
    if (hasExclude || hasCwd) advancedExpanded.value = true
  },
  { immediate: true }
)

function addExclude() {
  excludePatterns.value = [...excludePatterns.value, '']
  result.value = null
}

function updateExcludeAt(idx: number, v: string) {
  const next = [...excludePatterns.value]
  next[idx] = v
  excludePatterns.value = next
  result.value = null
}

function removeExcludeAt(idx: number) {
  excludePatterns.value = excludePatterns.value.filter((_, i) => i !== idx)
  result.value = null
}

function setCwd(v: string) {
  cwdPattern.value = v
  result.value = null
}

/** 工作目录区块启用时的逐候选 ✓/✗ 判定 (与后端 ProcessPatternSpec.matchesCwd 同口径) */
const cwdCheckEnabled = computed(() => props.showCwd && cwdPattern.value.trim() !== '')

/** 工作目录建议: 最近一次测试候选里观测到的真实工作目录 (去重), 点击直接填入 */
const cwdSuggestions = computed(() => {
  const values = (result.value?.candidates ?? [])
    .map((c) => c.realCwd)
    .filter((v): v is string => !!v)
  return [...new Set(values)]
})

/** ============== 拖拽排序 (原生 DnD, 零依赖) ============== */
const dragIdx = ref<number | null>(null)
const dragOverIdx = ref<number | null>(null)

function onDragStart(idx: number, e: DragEvent) {
  dragIdx.value = idx
  if (e.dataTransfer) e.dataTransfer.effectAllowed = 'move'
}

function onDragOver(idx: number) {
  dragOverIdx.value = idx
}

/** 松开: 把拖拽项移动到目标位置 (插入语义) — 候选结果保留 (仅顺序变) */
function onDrop(idx: number) {
  const from = dragIdx.value
  dragIdx.value = null
  dragOverIdx.value = null
  if (from === null || from === idx) return
  const next = [...patterns.value]
  const [moved] = next.splice(from, 1)
  next.splice(idx, 0, moved)
  patterns.value = next
}

function onDragEnd() {
  dragIdx.value = null
  dragOverIdx.value = null
}

/**
 * 父子关系提示: 候选里若存在 ppid 也在候选集, 说明匹配到了父子进程
 * (SPEC §3.6: UI 提示"匹配到 java 子进程, bash 父进程 PID=xxx, 请加特征绑定入口进程").
 */
const parentHints = computed(() => {
  const candidates = result.value?.candidates ?? []
  if (candidates.length < 2) return []
  const pidSet = new Set(candidates.map((c) => c.pid))
  const hints: { child: number; parent: number }[] = []
  for (const c of candidates) {
    if (c.ppid && c.ppid > 0 && pidSet.has(c.ppid) && c.pid !== c.ppid) {
      hints.push({ child: c.pid as number, parent: c.ppid })
    }
  }
  return hints
})

async function test() {
  if (!props.processId) {
    ElMessage.info('请先保存草稿, 再实时测试特征')
    return
  }
  const nonEmpty = patterns.value.filter((p) => p.trim().length > 0)
  if (nonEmpty.length === 0) {
    ElMessage.warning('请至少填写一个特征')
    return
  }
  testing.value = true
  try {
    // v2: 三组特征按当前展示的区块组装 (未展示的区块不参与本次测试)
    const payload: ProcessPatternsPayload = { patterns: nonEmpty }
    if (props.showExclude) {
      payload.excludePatterns = excludePatterns.value.filter((p) => p.trim().length > 0)
    }
    if (props.showCwd && cwdPattern.value.trim() !== '') {
      payload.cwdPattern = cwdPattern.value.trim()
    }
    result.value = await testProcessPatterns(props.processId, payload)
  } catch (e) {
    handle(e)
  } finally {
    testing.value = false
  }
}

/**
 * 结果变化 (含置空) 都通知父组件 — 事件驱动, 避免跨组件读 expose ref 的不可靠性
 * (实测 Vue 3.5: 父组件 JS 访问 expose 的 ref/getter 均无法可靠取值与响应)
 */
watch(result, (v) => {
  emit('tested', v)
})

defineExpose({ result })
</script>

<style scoped>
/* ============ 特征输入区 ============ */
.pattern-editor__recommend {
  display: flex;
  align-items: center;
  flex-wrap: wrap;
  gap: 6px;
  margin-bottom: 10px;
  padding: 7px 10px;
  border-radius: 6px;
  background: var(--el-fill-color-light);
}

.pattern-editor__recommend-label {
  font-size: var(--sp-font-size-sm);
  font-weight: 600;
  color: var(--sp-text-secondary);
}

.pattern-editor__recommend-chip {
  cursor: pointer;
  font-family: ui-monospace, SFMono-Regular, Menlo, Consolas, monospace;
  transition: color 0.12s ease, border-color 0.12s ease;
}

/* chip 悬停反馈 — 替代原「点击填入」提示词, 手型 + 主色描边即自解释 */
.pattern-editor__recommend-chip:hover {
  color: var(--sp-brand-primary);
  border-color: var(--sp-brand-primary);
}

.pattern-editor__list {
  display: flex;
  flex-direction: column;
  gap: 6px;
  width: 100%;
}

.pattern-editor__item {
  display: flex;
  align-items: center;
  gap: 8px;
}

.pattern-editor__item :deep(.el-input) {
  flex: 1;
}

/* 拖拽把手 — 可抓取的排序手柄 (默认淡, 悬停加深: 默认状态不抢视线) */
.pattern-editor__drag {
  display: flex;
  align-items: center;
  cursor: grab;
  color: var(--sp-text-muted);
  padding: 0 2px;
  opacity: 0.5;
  transition: opacity 0.12s ease;
}

.pattern-editor__item:hover .pattern-editor__drag {
  opacity: 1;
}

.pattern-editor__drag:hover {
  color: var(--sp-brand-primary);
}

.pattern-editor__drag:active {
  cursor: grabbing;
}

/* 拖拽过程/落点反馈 */
.pattern-editor__item.is-dragging {
  opacity: 0.4;
}

.pattern-editor__item.is-drag-over {
  outline: 2px dashed var(--sp-brand-primary);
  outline-offset: -2px;
  border-radius: 6px;
}

/* 行内次要操作 (上移/下移/删除): 默认透明, 悬停或键盘聚焦该行才显形 —
   默认状态每行只有"序号 + 输入框", 是这页精致感的来源 */
.pattern-editor__row-actions {
  display: flex;
  align-items: center;
  gap: 2px;
  flex-shrink: 0;
  opacity: 0;
  transition: opacity 0.12s ease;
}

.pattern-editor__item:hover .pattern-editor__row-actions,
.pattern-editor__item:focus-within .pattern-editor__row-actions {
  opacity: 1;
}

/* 序号徽章 — 特征链路顺序一目了然 (排除特征红色变体: 颜色即语义) */
.pattern-editor__seq {
  display: inline-grid;
  place-items: center;
  width: 22px;
  height: 22px;
  flex-shrink: 0;
  border-radius: 6px;
  background: var(--sp-accent-soft);
  color: var(--sp-accent-hover);
  font-size: 12px;
  font-weight: 700;
}

.pattern-editor__seq--exclude {
  background: var(--el-color-danger-light-9, #fcebeb);
  color: var(--el-color-danger);
}

.pattern-editor__add {
  align-self: flex-start;
  color: var(--sp-brand-primary);
}

.pattern-editor__actions {
  display: flex;
  align-items: center;
  gap: var(--sp-space-3);
  /* 与向导底部操作条的上边距保持同一档 (20px), 上下留白对称 */
  margin-top: 20px;
  margin-bottom: 4px;
}

.muted {
  color: var(--sp-text-muted);
  font-size: var(--sp-font-size-sm);
}

/* ============ 结果区 (入场动效) ============ */
.pattern-editor__result {
  animation: pattern-fade-slide 0.28s cubic-bezier(0.2, 0.8, 0.3, 1);
}

@keyframes pattern-fade-slide {
  from {
    opacity: 0;
    transform: translateY(6px);
  }
  to {
    opacity: 1;
    transform: none;
  }
}

.pattern-editor__result-head {
  display: flex;
  align-items: center;
  gap: 12px;
  margin-bottom: 12px;
}

/* 候选数徽章 — 三色状态即时反馈 */
.pattern-editor__badge {
  display: inline-flex;
  align-items: center;
  padding: 3px 12px;
  border-radius: 999px;
  font-size: 13px;
  font-weight: 600;
}

.pattern-editor__badge.is-empty {
  background: #fee2e2;
  color: #b91c1c;
}

.pattern-editor__badge.is-unique {
  background: #dcfce7;
  color: #15803d;
}

.pattern-editor__badge.is-multi {
  background: #fef3c7;
  color: #b45309;
}

.pattern-editor__hint {
  flex: 1;
  color: var(--sp-text-muted);
  font-size: 12.5px;
}

/* ============ 候选表格 — 贴合全局浅色风格, 主色点缀 ============ */
.pattern-editor__table {
  width: 100%;
}

/* 表头: 中性灰 (不用主色) — 主色留给 PID 与关键操作, 一处强调胜过处处强调 */
.pattern-editor__table :deep(.el-table__header th.el-table__cell) {
  color: var(--sp-text-secondary, var(--el-text-color-secondary));
  font-weight: 600;
}

.pattern-editor__table :deep(.el-table__cell) {
  padding: 6px 10px;
  font-size: 13px;
  color: var(--sp-text-primary);
}

/* PID — 等宽加粗, 主色强调 */
.pid-cell {
  font-family: ui-monospace, SFMono-Regular, Menlo, Consolas, monospace;
  font-weight: 700;
  color: var(--sp-brand-primary);
}

/* 表头提示 (工作目录列) */
.col-header {
  display: inline-flex;
  align-items: center;
  gap: 4px;
  cursor: help;
}

.col-header__hint {
  font-size: 12px;
  color: var(--sp-text-muted);
}

/* 可点击单元格基础样式 — 终端式深色块 + hover 反馈; cmd/cwd/realCwd/port-more chip 共用 (2026-09-01 统一) */
.cell-clickable {
  background: #0f172a;
  color: #e2e8f0;
  border-radius: 6px;
  font-family: ui-monospace, SFMono-Regular, Menlo, Consolas, monospace;
  white-space: nowrap;
  overflow: hidden;
  text-overflow: ellipsis;
  cursor: pointer;
  transition: background-color 0.12s ease;
}

.cell-clickable:hover {
  background: #1e293b;
}

/* CMD — 终端式深色块, 单行截断, 点击查看完整命令 */
.cmd-cell {
  padding: 6px 10px;
  font-size: 12.5px;
  line-height: 1.5;
}

/* 完整命令弹窗 — 终端窗口质感 */
.cmd-detail {
  background: #0f172a;
  border-radius: 8px;
  padding: 4px;
}

.cmd-detail__body {
  margin: 0;
  padding: 16px;
  max-height: 420px;
  overflow: auto;
  color: #e2e8f0;
  font-family: ui-monospace, SFMono-Regular, Menlo, Consolas, monospace;
  font-size: 13px;
  line-height: 1.7;
  white-space: pre-wrap;
  word-break: break-all;
}

.cmd-detail__body::-webkit-scrollbar {
  width: 8px;
}

.cmd-detail__body::-webkit-scrollbar-thumb {
  background: #334155;
  border-radius: 4px;
}

/* 特征命中高亮 mark 多色 — 定义于全局 styles/index.scss (弹窗 append-to-body 需全局) */

/* 工作目录 — 与 CMD 共用 cell-clickable (深色块 + hover), 仅 padding/font-size 不同 */
.cwd-cell {
  padding: 4px 8px;
  font-size: 12px;
  line-height: 1.5;
}

/* 工作目录特征启用时, 实际工作目录列的符合/不符合判定 tag */
.cwd-check {
  margin-left: 6px;
}

/* ============ 进程匹配特征容器 (v2.2) ============ */
/* 包含/排除/期望工作目录三组特征同属一个语义整体: 外层容器组织在一起;
   内部全部块级流纵向堆叠 —— 刻意弃用 el-form-item (其 content 默认 flex row + wrap,
   是宽屏下头部/引导句挤成一行的排版根因) */
.pe-root {
  border: 1px solid var(--el-border-color-lighter);
  border-radius: 10px;
  overflow: hidden;
  background: var(--el-bg-color, #fff);
}

/* 包含特征分区 — 标题条下第一块, 主色左缘标识必填主特征 (所有内容左缘对齐到这条轴线) */
.pe-inc {
  padding: 16px 18px 16px 16px;
  border-left: 2px solid var(--el-color-primary);
}

/* 高级特征折叠块 — 与包含特征之间用细分隔线, 不再是独立卡片 (强调"同一组特征的子集") */
.pe-adv {
  border-top: 1px solid var(--el-border-color-lighter);
}

/* 徽标: 必填=蓝 / 可选=灰, 颜色即语义 */
.pe-section__badge {
  flex-shrink: 0;
  font-size: 12px;
  font-weight: 400;
  padding: 1px 8px;
  border-radius: 999px;
  color: var(--sp-text-secondary, var(--el-text-color-secondary));
  background: var(--el-fill-color);
}

.pe-section__badge--required {
  color: var(--sp-brand-primary, var(--el-color-primary));
  background: var(--sp-color-primary-light, var(--el-color-primary-light-9));
}

/* ============ 区块头一行化 (v2.3 UI) ============ */
/* 图标 + 标题 + 徽标 + 一句短规则 + 「?」气泡 —— 原来的"标题行 + 支撑句段落"两层文字
   合成一行, 完整场景引导收进 ? 气泡按需阅读; 图标颜色与区块左轴线同色系 (扫视定位) */
.pe-section__head {
  display: flex;
  align-items: center;
  flex-wrap: wrap;
  column-gap: 8px;
  margin-bottom: 12px;
}

.pe-section__icon {
  display: inline-flex;
  align-items: center;
  justify-content: center;
  width: 22px;
  height: 22px;
  flex-shrink: 0;
  border-radius: 6px;
  font-size: 13px;
}

.pe-section__icon--inc {
  color: var(--el-color-primary);
  background: var(--el-color-primary-light-9);
}

.pe-section__icon--exclude {
  color: var(--el-color-danger);
  background: var(--el-color-danger-light-9);
}

.pe-section__icon--cwd {
  color: var(--el-color-warning);
  background: var(--el-color-warning-light-9);
}

/* 短规则 — 区块语义的一句话版, 12.5px 不抢标题层级 */
.pe-section__rule {
  min-width: 0;
  font-size: 12.5px;
  color: var(--sp-text-secondary, var(--el-text-color-secondary));
}

/* 「?」引导入口 — 悬停主色, 完整场景/示例在气泡里 */
.pe-section__help {
  flex-shrink: 0;
  font-size: 13px;
  color: var(--sp-text-muted, var(--el-text-color-secondary));
  cursor: help;
  transition: color 0.12s ease;
}

.pe-section__help:hover {
  color: var(--sp-brand-primary, var(--el-color-primary));
}

/* 高级折叠块头部 — 常显: 箭头 + 标题 + 可选徽标 + 配置状态摘要 */
.pe-adv__head {
  display: flex;
  align-items: center;
  flex-wrap: wrap;
  column-gap: 8px;
  padding: 12px 18px;
  cursor: pointer;
  user-select: none;
}

.pe-adv__head:hover {
  background: var(--el-fill-color-light);
}

.pe-adv__arrow {
  font-size: 12px;
  color: var(--sp-text-muted, var(--el-text-color-secondary));
  transition: transform 0.15s ease;
}

.pe-adv__arrow.is-open {
  transform: rotate(90deg);
}

.pe-adv__title {
  font-weight: 600;
  font-size: 14px;
  color: var(--sp-text-primary, var(--el-text-color-primary));
}

/* 折叠头的配置状态摘要 — 收起时也能看到配了什么 */
.pe-adv__state {
  font-size: 12px;
  padding: 1px 8px;
  border-radius: 999px;
  color: var(--el-color-warning);
  background: var(--el-color-warning-light-9);
}

.pe-adv__body {
  padding: 2px 18px 16px;
  border-top: 1px solid var(--el-border-color-lighter);
  /* 浅灰底标识"次级区域" — 与上方纯白的包含特征一眼区分; 白色输入框浮在灰底上层次更清楚 */
  background: var(--el-fill-color-lighter, #fafafa);
}

/* 折叠块内两个子分区: 各带一条彩色左轴线 (红=排除 / 琥珀=期望工作目录), 与包含特征的主色轴线同构;
   padding-left 收在子分区自身 —— 标题/支撑句/输入行/添加按钮共用同一条左轴 */
.pe-adv__sub {
  padding: 12px 0 0 12px;
  border-left: 2px solid var(--el-color-danger);
}

.pe-adv__sub--cwd {
  border-left-color: var(--el-color-warning);
}

.pe-adv__sub--divided {
  margin-top: 16px;
}

.pe-adv__sub-title {
  flex-shrink: 0;
  font-weight: 600;
  font-size: 13px;
  color: var(--sp-text-primary, var(--el-text-color-primary));
}

.pe-section__title {
  flex-shrink: 0;
  font-weight: 600;
  font-size: 14px;
  line-height: 1.5;
  color: var(--sp-text-primary, var(--el-text-color-primary));
}

/* 监听端口 — tag 行内排列, 等宽数字 */
.port-cell {
  display: flex;
  flex-wrap: wrap;
  gap: 4px;
}

/* port-chip — el-tag 默认浅色 plain, 覆写为 cell-clickable 深色块风格 (与 cmd/cwd 一致) */
.port-chip.cell-clickable {
  background: #0f172a;
  color: #e2e8f0;
  border-color: transparent;
  padding: 1px 7px;
  font-weight: 500;
}
.port-chip.cell-clickable:hover {
  background: #1e293b;
}

/* +N 更多 — 折叠提示 chip, 蓝色高亮引导点击展开弹窗 */
.port-more.cell-clickable {
  background: var(--sp-color-primary-light, #e6f1fb);
  color: var(--sp-color-primary, #185fa5);
  border-color: transparent;
  padding: 1px 7px;
  font-weight: 500;
  font-family: ui-monospace, SFMono-Regular, Menlo, Consolas, monospace;
}
.port-more.cell-clickable:hover {
  background: var(--sp-color-primary-light-2, #b5d4f4);
  color: var(--sp-color-primary, #185fa5);
}

/* 图例行已移除 (v2.3.2): 多特征多色图例讲不准, 列头 tooltip 与帮助弹窗是权威解释 */

.pattern-editor__hints {
  display: flex;
  flex-direction: column;
  gap: var(--sp-space-2);
  margin-top: var(--sp-space-3);
}

/* ============ 匹配原理帮助对话框 ============ */
/* 帮助入口紧挨「实时测试」(v2.3.1) — 单独飘在最右用户注意不到, 靠着主动作才有被看到的概率 */
.pattern-editor__help-btn {
  padding: 0 8px;
}

.match-help__sec {
  margin-bottom: 18px;
}

.match-help__sec:last-child {
  margin-bottom: 0;
}

.match-help__sec-title {
  margin: 0 0 10px;
  padding-bottom: 6px;
  font-size: 14px;
  font-weight: 600;
  color: var(--sp-text-primary);
  border-bottom: 1px solid var(--sp-divider);
}

.match-help__p {
  margin: 0 0 6px;
  color: var(--sp-text-secondary);
  font-size: 13px;
  line-height: 1.7;
}

.match-help__p strong {
  color: var(--sp-text-primary);
}

.match-help__p code,
.match-help__list code {
  padding: 1px 5px;
  border-radius: 4px;
  background: var(--sp-surface-subtle);
  color: var(--sp-brand-primary-deep);
  font-family: ui-monospace, SFMono-Regular, Menlo, Consolas, monospace;
  font-size: 12px;
}

.match-help__list {
  margin: 6px 0 0;
  padding-left: 18px;
  color: var(--sp-text-secondary);
  font-size: 13px;
  line-height: 1.8;
}

.match-help__list li {
  margin-bottom: 2px;
}

.match-help__list strong {
  color: var(--sp-text-primary);
}

/* 模拟终端块 — 深色等宽, 与 CMD 深色块同质感 */
.match-help__term {
  margin: 6px 0 10px;
  padding: 12px 14px;
  border-radius: 8px;
  background: #0f172a;
  color: #e2e8f0;
  font-family: ui-monospace, SFMono-Regular, Menlo, Consolas, monospace;
  font-size: 12.5px;
  line-height: 1.7;
  white-space: pre-wrap;
  word-break: break-all;
  overflow-x: auto;
}

.match-help__table {
  margin-top: 6px;
}
</style>
