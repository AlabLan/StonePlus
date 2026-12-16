<template>
  <div v-loading="loading">
    <PageHeader :title="detail?.name ?? '服务详情'">
      <template #subtitle>
        <span
          class="subtitle-line"
        >
          <StatusTag
            :value="detail?.businessState"
            :meta-map="PROCESS_BUSINESS_STATE_META"
          />
          <el-tag
            v-if="detail?.debugRunning === true"
            size="small"
            type="warning"
            effect="dark"
          >
            DEBUG
          </el-tag>
          <span
            v-if="detail?.lastChangeCode"
            class="subtitle-change"
          >
            {{ LAST_CHANGE_CODE_META[detail.lastChangeCode]?.label ?? detail.lastChangeCode }}
          </span>
        </span>
      </template>
      <template #actions>
        <!-- 来源回程按钮 (2026-11-10): 服务台账 (发布单元/服务集详情) 点服务名跳来时带 from=topo&fromId=回程路径,
             与任务详情的 taskFromTargets 机制同一套映射; 直接打开/其他来源不显示 -->
        <el-button
          v-if="backTarget"
          :icon="Back"
          @click="goBackFrom"
        >
          {{ resolveFromLabel(fromSource, fromSourceId) }}
        </el-button>
        <template v-if="detail">
          <el-tooltip
            :disabled="!!detail.deployPath"
            content="该服务没有填写部署目录，无法打开部署目录视图；请先在编辑中补全"
            placement="bottom"
          >
            <el-button
              v-if="canOpenFileManager"
              :icon="FolderOpened"
              :disabled="!detail.deployPath"
              @click="onOpenFileManager"
            >
              文件
            </el-button>
          </el-tooltip>
          <el-tooltip
            :disabled="!!detail.deployPath"
            content="该服务没有填写部署目录，无法直接进入部署目录；请先在编辑中补全"
            placement="bottom"
          >
            <el-button
              v-if="canOpenTerminal"
              :icon="Monitor"
              :disabled="!detail.deployPath"
              @click="onOpenTerminal"
            >
              终端
            </el-button>
          </el-tooltip>
          <el-button
            :icon="Edit"
            @click="openEdit"
          >
            编辑
          </el-button>
          <el-button
            :icon="Filter"
            @click="goToPatternWizard"
          >
            特征匹配
          </el-button>
          <el-button
            v-if="canStart"
            type="primary"
            :icon="VideoPlay"
            :loading="acting"
            @click="act('start')"
          >
            启动
          </el-button>
          <el-button
            v-if="isBindable"
            type="primary"
            :icon="Link"
            :loading="binding"
            @click="doConfirmBind"
          >
            确认绑定 PID
          </el-button>
          <!-- v4 (2026-10-26): 停止/重启 二级化 — 一级下拉触发器, 二级项挂 kill 语义悬停解释;
               选择后确认弹窗仍是第二道门 (与列表页共用 PROCESS_ACTION_HELP 文案) -->
          <el-dropdown
            v-if="detail.businessState === 'ACTIVE'"
            trigger="click"
            @command="(cmd) => act(cmd as ProcessAction)"
          >
            <el-button
              :icon="VideoPause"
              :loading="acting"
            >
              停止<el-icon class="btn-caret">
                <ArrowDown />
              </el-icon>
            </el-button>
            <template #dropdown>
              <el-dropdown-menu>
                <el-dropdown-item command="stop">
                  <el-tooltip
                    :content="PROCESS_ACTION_HELP.gracefulStop"
                    placement="right"
                    :hide-after="0"
                  >
                    <span>优雅停止</span>
                  </el-tooltip>
                </el-dropdown-item>
                <el-dropdown-item command="force-stop">
                  <el-tooltip
                    :content="PROCESS_ACTION_HELP.forceStop"
                    placement="right"
                    :hide-after="0"
                  >
                    <span>强制停止</span>
                  </el-tooltip>
                </el-dropdown-item>
              </el-dropdown-menu>
            </template>
          </el-dropdown>
          <el-dropdown
            v-if="canRestart"
            trigger="click"
            @command="(cmd) => act(cmd as ProcessAction)"
          >
            <el-button
              :icon="RefreshRight"
              :loading="acting"
            >
              重启<el-icon class="btn-caret">
                <ArrowDown />
              </el-icon>
            </el-button>
            <template #dropdown>
              <el-dropdown-menu>
                <el-dropdown-item command="restart">
                  <el-tooltip
                    :content="PROCESS_ACTION_HELP.gracefulRestart"
                    placement="right"
                    :hide-after="0"
                  >
                    <span>优雅重启</span>
                  </el-tooltip>
                </el-dropdown-item>
                <el-dropdown-item command="force-restart">
                  <el-tooltip
                    :content="PROCESS_ACTION_HELP.forceRestart"
                    placement="right"
                    :hide-after="0"
                  >
                    <span>强制重启</span>
                  </el-tooltip>
                </el-dropdown-item>
              </el-dropdown-menu>
            </template>
          </el-dropdown>
          <el-button
            v-if="detail.businessState === 'ACTIVE'"
            :icon="FirstAidKit"
            :loading="checking"
            @click="doHealthCheck"
          >
            立即探活
          </el-button>
          <el-button
            :icon="Delete"
            @click="doDelete"
          >
            删除
          </el-button>
        </template>
      </template>
    </PageHeader>

    <div class="page-body">
      <!-- 调试启动运行中 banner (2026-09-10): debug_running=true 时常驻 —
           软提醒不硬拦截, 给"查看日志 / 恢复正常启动"两个出口 -->
      <div
        v-if="detail?.debugRunning === true"
        class="debug-banner"
      >
        <div class="debug-banner__body">
          <div class="debug-banner__title">
            <el-tag
              size="small"
              type="warning"
              effect="dark"
              class="debug-banner__tag"
            >
              DEBUG
            </el-tag>
            当前进程以调试模式启动
          </div>
          <div class="debug-banner__desc">
            控制台输出重定向至部署目录 <code>{{ DEBUG_LOG_NAME }}</code>（每次调试启动覆盖写）。
            排障完成后请停止并以正常模式重新启动——长期运行时该日志会随输出持续增长占用磁盘。
          </div>
        </div>
        <div class="debug-banner__action">
          <el-button
            v-if="canOpenFileManager && detail.deployPath"
            :icon="Document"
            @click="onOpenStartLog"
          >
            查看启动日志
          </el-button>
          <el-button
            type="primary"
            :loading="acting"
            @click="act('restart-normal')"
          >
            恢复正常启动
          </el-button>
        </div>
      </div>

      <!-- 待绑定 / 追踪丢失 引导卡: 告诉用户为什么是这个状态 + 下一步动作 (入口前置, 不再藏在特征匹配对话框) -->
      <div
        v-if="detail && (detail.businessState === 'READY' || detail.businessState === 'UNTRACKED')"
        class="bind-guide"
        :class="detail.businessState === 'UNTRACKED' ? 'bind-guide--untracked' : ''"
      >
        <div class="bind-guide__icon">
          <el-icon>
            <Link />
          </el-icon>
        </div>
        <div class="bind-guide__body">
          <!-- READY: 候选唯一, 可先查看进程信息确认, 再绑定 -->
          <template v-if="detail.businessState === 'READY'">
            <div class="bind-guide__title">
              已发现进程在运行，等待确认绑定
            </div>
            <div class="bind-guide__desc">
              特征匹配到唯一进程，未执行启动命令。可进入「特征匹配」查看候选进程信息（PID / 命令行等）确认无误，再确认绑定完成接管，进入运行中状态。
            </div>
          </template>
          <!-- UNTRACKED: 候选=N, 需要继续调整特征确定唯一目标 -->
          <template v-else>
            <div class="bind-guide__title">
              检测到 {{ detail.lastMatchCount ?? '多' }} 个匹配进程，追踪丢失
            </div>
            <div class="bind-guide__desc">
              当前特征匹配到多个进程，无法确定唯一目标。请调整 / 添加特征（如端口、启动参数）使候选唯一，再确认绑定恢复追踪。
            </div>
          </template>
        </div>
        <div class="bind-guide__action">
          <!-- READY: 查看进程信息确认 + 直接绑定 -->
          <template v-if="detail.businessState === 'READY'">
            <el-button
              :icon="Filter"
              @click="goToPatternWizard"
            >
              查看进程信息
            </el-button>
            <el-button
              type="primary"
              :icon="Link"
              :loading="binding"
              @click="doConfirmBind"
            >
              确认绑定 PID
            </el-button>
          </template>
          <!-- UNTRACKED: 进特征匹配向导调整特征 (候选唯一后回详情页绑定) -->
          <template v-else>
            <el-button
              type="primary"
              :icon="Filter"
              @click="goToPatternWizard"
            >
              调整特征
            </el-button>
          </template>
        </div>
      </div>

      <el-card
        v-if="detail"
        shadow="never"
        class="detail-card"
      >
        <template #header>
          <span class="card-title">基本信息</span>
        </template>
        <el-descriptions
          :column="2"
          border
        >
          <el-descriptions-item label="当前状态">
            <StatusTag
              :value="detail.businessState"
              :meta-map="PROCESS_BUSINESS_STATE_META"
            />
          </el-descriptions-item>
          <el-descriptions-item label="入口模式">
            <StatusTag
              :value="detail.entryMode"
              :meta-map="PROCESS_ENTRY_MODE_META"
            />
          </el-descriptions-item>
          <el-descriptions-item label="部署主机">
            <!-- username/hostIp 由后端 VO 直带 (2026-11-13); miss = 归属记录已删, 不再裸渲染 id -->
            <span v-if="detail.hostIp">{{ detail.hostIp }}</span>
            <el-tooltip
              v-else
              :content="`主机记录 ${detail.hostId}`"
              placement="top"
            >
              <span class="muted">未知主机</span>
            </el-tooltip>
          </el-descriptions-item>
          <el-descriptions-item label="启动账号">
            <span v-if="detail.username">{{ detail.username }}</span>
            <el-tooltip
              v-else
              :content="`账号记录 ${detail.accountId}`"
              placement="top"
            >
              <span class="muted">未知账号</span>
            </el-tooltip>
          </el-descriptions-item>
          <el-descriptions-item label="部署路径">
            <TerminalText
              :text="detail.deployPath"
              title="部署路径"
              wrap
            />
          </el-descriptions-item>
          <el-descriptions-item label="PID">
            <span v-if="detail.mainPid">{{ detail.mainPid }}</span>
            <span
              v-else
              class="muted"
            >未绑定</span>
          </el-descriptions-item>
          <el-descriptions-item>
            <template #label>
              <el-tooltip
                content="最近一次探活执行时刻（手动探活与定时探活均刷新；仅记录真正拿到结论的探测，连接失败不计）。从未探活显示 -"
                placement="top"
              >
                <span class="desc-label">
                  最近探活
                  <el-icon class="desc-label__hint">
                    <QuestionFilled />
                  </el-icon>
                </span>
              </el-tooltip>
            </template>
            <span v-if="detail.lastHealthCheckAt"><TimeDisplay :iso="detail.lastHealthCheckAt" /></span>
            <span
              v-else
              class="muted"
            >-</span>
          </el-descriptions-item>
          <el-descriptions-item
            label="启动命令"
            :span="2"
          >
            <TerminalText
              :text="detail.execStart"
              title="启动命令"
              wrap
            />
          </el-descriptions-item>
          <el-descriptions-item
            label="停止命令"
            :span="2"
          >
            <TerminalText
              :text="detail.execStop"
              title="停止命令"
              empty-text="平台自动停止（通知退出 → 超时强制结束）"
              wrap
            />
          </el-descriptions-item>
          <!-- 匹配特征 (v2.2): 包含/排除/期望工作目录三组同属一个语义整体,
               收进一个格子的迷你表格展示 —— 与特征匹配页的「进程匹配特征」容器同构 -->
          <el-descriptions-item
            label="匹配特征"
            :span="2"
          >
            <div class="feature-grid">
              <div class="feature-grid__row">
                <span class="feature-grid__label">包含特征</span>
                <span class="feature-grid__value">
                  <el-tag
                    v-for="(p, i) in detail.matchPatterns ?? []"
                    :key="i"
                    size="small"
                    class="pattern-chip"
                  >
                    {{ p }}
                  </el-tag>
                  <span
                    v-if="!(detail.matchPatterns ?? []).length"
                    class="muted"
                  >-</span>
                </span>
              </div>
              <div class="feature-grid__row">
                <span class="feature-grid__label">排除特征</span>
                <span class="feature-grid__value">
                  <el-tag
                    v-for="(p, i) in detail.excludePatterns ?? []"
                    :key="`ex-${i}`"
                    size="small"
                    type="danger"
                    class="pattern-chip"
                  >
                    {{ p }}
                  </el-tag>
                  <span
                    v-if="!(detail.excludePatterns ?? []).length"
                    class="muted"
                  >未配置</span>
                </span>
              </div>
              <div class="feature-grid__row">
                <span class="feature-grid__label">期望工作目录</span>
                <span class="feature-grid__value">
                  <el-tag
                    v-if="detail.cwdPattern"
                    size="small"
                    type="warning"
                    class="pattern-chip"
                  >
                    {{ detail.cwdPattern }}
                  </el-tag>
                  <span
                    v-else
                    class="muted"
                  >未配置</span>
                </span>
              </div>
            </div>
          </el-descriptions-item>
          <el-descriptions-item
            label="服务标签"
            :span="2"
          >
            <el-tag
              v-for="lid in detail.labelIds ?? []"
              :key="lid"
              size="small"
              class="pattern-chip"
              :color="labelMap[lid]?.color"
              effect="dark"
            >
              {{ labelName(lid) }}
            </el-tag>
            <span
              v-if="!(detail.labelIds ?? []).length"
              class="muted"
            >未绑定标签</span>
          </el-descriptions-item>
          <!-- 服务台账关联 (V32 增量, topology:view 才反查): 两格布局与其他 descriptions 行一致;
               服务集/集群渲染为紧凑可点击 chip (图标+浅底+hover 亮主色) 直达台账详情页,
               与矩阵行头点击同路由; 口径对齐清单列: 未指定集群 warning tag -->
          <el-descriptions-item
            v-if="canViewTopo"
            label="所属服务集"
          >
            <template v-if="topoBinding">
              <span
                class="topo-chip"
                title="点击进入服务集详情"
                @click="goTopoService"
              >
                <el-icon class="topo-chip__icon"><Collection /></el-icon>
                <span class="topo-chip__text">{{ topoBinding.serviceName || topoBinding.serviceId }}</span>
              </span>
              <!-- 调整/移出入口收敛在台账页 (详情实例表/清单行), 进程详情页只读展示 -->
            </template>
            <template v-else>
              <span class="muted">未加入服务集</span>
              <el-button
                v-if="canOperateTopo"
                link
                type="primary"
                size="small"
                class="topo-action"
                @click="goJoinService"
              >
                去加入
              </el-button>
            </template>
          </el-descriptions-item>
          <el-descriptions-item
            v-if="canViewTopo"
            label="所在集群"
          >
            <template v-if="topoBinding">
              <template v-if="topoBinding.clusterIds.length">
                <span
                  v-for="(cid, i) in topoBinding.clusterIds"
                  :key="cid"
                  class="topo-chip is-cluster"
                  title="点击进入集群详情"
                  @click="goTopoCluster(cid)"
                >
                  <el-icon class="topo-chip__icon"><OfficeBuilding /></el-icon>
                  <span class="topo-chip__text">{{ topoBinding.clusterNames[i] ?? cid }}</span>
                </span>
              </template>
              <el-tag
                v-else
                size="small"
                type="warning"
                effect="plain"
              >
                未指定集群
              </el-tag>
            </template>
            <span
              v-else
              class="muted"
            >-</span>
          </el-descriptions-item>
        </el-descriptions>
      </el-card>

      <el-card
        v-if="detail && isActive && hasProcessIdentity(detail)"
        shadow="never"
        class="detail-card"
      >
        <template #header>
          <span class="card-title">进程身份</span>
        </template>
        <el-descriptions
          :column="2"
          border
        >
          <el-descriptions-item>
            <template #label>
              <el-tooltip
                content="进程实际运行的系统用户（如 root / appuser），绑定 PID 或探活时由主机读取"
                placement="top"
              >
                <span class="desc-label">
                  进程用户
                  <el-icon class="desc-label__hint">
                    <QuestionFilled />
                  </el-icon>
                </span>
              </el-tooltip>
            </template>
            {{ detail.processUser ?? '-' }}
          </el-descriptions-item>
          <el-descriptions-item>
            <template #label>
              <el-tooltip
                content="进程当前工作目录，从 /proc/&lt;pid&gt;/cwd 读取——即进程启动时所在的部署目录。配置了期望工作目录特征时，橙色部分即命中的目录段"
                placement="top"
              >
                <span class="desc-label">
                  实际工作目录
                  <el-icon class="desc-label__hint">
                    <QuestionFilled />
                  </el-icon>
                </span>
              </el-tooltip>
            </template>
            <TerminalText
              :text="detail.processCwd"
              :html="processCwdHtml"
              title="工作目录"
              wrap
            />
          </el-descriptions-item>
          <el-descriptions-item>
            <template #label>
              <el-tooltip
                content="进程实际启动的时刻（UTC 存储，按你的时区显示）；绑定 PID 或探活时从主机读取（date +%s − ps etimes 计算）"
                placement="top"
              >
                <span class="desc-label">
                  启动时间
                  <el-icon class="desc-label__hint">
                    <QuestionFilled />
                  </el-icon>
                </span>
              </el-tooltip>
            </template>
            <span v-if="detail.processStartTime"><TimeDisplay :iso="detail.processStartTime" /></span>
            <span
              v-else
              class="muted"
            >-</span>
          </el-descriptions-item>
          <el-descriptions-item>
            <template #label>
              <el-tooltip
                content="PID 重绑（漂移自动重绑 / 手动重启后再次绑定）的累计次数；进程未必真的重启"
                placement="top"
              >
                <span class="desc-label">
                  漂移重绑次数
                  <el-icon class="desc-label__hint">
                    <QuestionFilled />
                  </el-icon>
                </span>
              </el-tooltip>
            </template>
            {{ detail.lastRestartCount ?? 0 }}
          </el-descriptions-item>
          <el-descriptions-item>
            <template #label>
              <el-tooltip
                content="进程正在监听的端口（仅展示）。显示「未知」表示当前未监听（未探活、采集失败或进程没有 TCP 监听）"
                placement="top"
              >
                <span class="desc-label">
                  监听端口
                  <el-icon class="desc-label__hint">
                    <QuestionFilled />
                  </el-icon>
                </span>
              </el-tooltip>
            </template>
            <!-- 身份卡只在 ACTIVE 渲染, 不传 state (组件省掉非 ACTIVE 分支) -->
            <ListeningPortChips :ports="detail.listeningPorts" />
          </el-descriptions-item>
          <el-descriptions-item>
            <template #label>
              <el-tooltip
                content="最近一次 PID 重绑时间（探活漂移自动重绑 / 手动重启后再次绑定）；进程未必真的重启"
                placement="top"
              >
                <span class="desc-label">
                  上次漂移重绑
                  <el-icon class="desc-label__hint">
                    <QuestionFilled />
                  </el-icon>
                </span>
              </el-tooltip>
            </template>
            <span v-if="detail.lastRestartAt"><TimeDisplay :iso="detail.lastRestartAt" /></span>
            <span
              v-else
              class="muted"
            >-</span>
          </el-descriptions-item>
          <el-descriptions-item :span="2">
            <template #label>
              <el-tooltip
                content="进程完整启动命令行，从 /proc/&lt;pid&gt;/cmdline 读取——可与纳管配置的启动命令对照确认进程身份"
                placement="top"
              >
                <span class="desc-label">
                  完整命令行
                  <el-icon class="desc-label__hint">
                    <QuestionFilled />
                  </el-icon>
                </span>
              </el-tooltip>
            </template>
            <TerminalText
              :text="detail.pinnedCmdline"
              :html="pinnedCmdlineHtml"
              title="完整命令行"
              wrap
            />
          </el-descriptions-item>
        </el-descriptions>
      </el-card>

      <el-card
        v-if="detail?.lastChangeCode || detail?.lastChangeMessage"
        shadow="never"
        class="detail-card"
      >
        <template #header>
          <span class="card-title">最近变更</span>
        </template>
        <el-descriptions
          :column="1"
          border
        >
          <el-descriptions-item label="变更原因">
            <template v-if="detail.lastChangeCode">
              <StatusTag
                :value="detail.lastChangeCode"
                :meta-map="LAST_CHANGE_CODE_META"
              />
            </template>
            <span
              v-else
              class="muted"
            >-</span>
          </el-descriptions-item>
          <el-descriptions-item label="变更详情">
            {{ detail.lastChangeMessage ?? '-' }}
          </el-descriptions-item>
        </el-descriptions>
      </el-card>

      <!-- 扩展信息 (V40, 展示专用): 打开即读存量快照秒显, 「刷新采集」同步采一次并落库 (仅 ACTIVE);
           双语标签 = 中文展示名 + 原始 /proc key; 快照与身份链路完全解耦, 不随后端状态清理 -->
      <el-card
        v-if="detail"
        shadow="never"
        class="detail-card"
      >
        <template #header>
          <div class="extra-header">
            <span class="card-title">扩展信息</span>
            <div class="extra-header__meta">
              <span
                v-if="extra?.collectedAt"
                class="extra-meta__time"
              >
                采集于 <TimeDisplay :iso="extra.collectedAt" /><template v-if="extra?.pid != null"> · PID {{ extra.pid }}</template>
              </span>
              <el-tooltip
                :disabled="isActive"
                content="仅运行中（ACTIVE）的服务可立即采集"
                placement="top"
              >
                <span>
                  <el-button
                    size="small"
                    type="primary"
                    plain
                    :icon="Refresh"
                    :loading="collecting"
                    :disabled="!isActive"
                    @click="doCollectDetail"
                  >
                    刷新采集
                  </el-button>
                </span>
              </el-tooltip>
            </div>
          </div>
        </template>

        <template v-if="extra && extraHasContent">
          <div class="extra-section__title is-first">
            进程画像
          </div>
          <el-descriptions
            v-if="procCells.length || extra.process?.exe || extra.process?.cgroup"
            :column="3"
            border
          >
            <el-descriptions-item
              v-for="c in procCells"
              :key="c.raw"
            >
              <template #label>
                <span class="desc-label">
                  <span class="bilingual">
                    <span class="bilingual__zh">{{ c.zh }}</span>
                    <span class="bilingual__raw">{{ c.raw }}</span>
                  </span>
                  <el-tooltip
                    v-if="c.tip"
                    :content="c.tip"
                    placement="top"
                  >
                    <el-icon class="desc-label__hint">
                      <QuestionFilled />
                    </el-icon>
                  </el-tooltip>
                </span>
              </template>
              {{ c.value }}
            </el-descriptions-item>
            <el-descriptions-item
              v-if="extra.process?.exe"
              :span="3"
            >
              <template #label>
                <span class="bilingual">
                  <span class="bilingual__zh">可执行文件</span>
                  <span class="bilingual__raw">/proc/pid/exe</span>
                </span>
              </template>
              <div class="exe-line">
                <TerminalText
                  :text="extra.process.exe"
                  title="可执行文件"
                  wrap
                />
                <el-tooltip
                  content="内核标记二进制已被删除 / 替换——发版覆盖后进程未重启的直接证据，建议择机重启"
                  placement="top"
                >
                  <el-tag
                    v-if="extra.process.exeDeleted === true"
                    size="small"
                    type="danger"
                    effect="plain"
                  >
                    (deleted) 二进制已被替换
                  </el-tag>
                </el-tooltip>
              </div>
            </el-descriptions-item>
            <el-descriptions-item
              v-if="extra.process?.cgroup"
              :span="3"
            >
              <template #label>
                <span class="bilingual">
                  <span class="bilingual__zh">容器归属</span>
                  <span class="bilingual__raw">/proc/pid/cgroup</span>
                </span>
              </template>
              <TerminalText
                :text="extra.process.cgroup"
                title="cgroup"
                wrap
              />
            </el-descriptions-item>
          </el-descriptions>

          <div class="extra-section__title">
            主机画像
          </div>
          <el-descriptions
            v-if="hostCells.length"
            :column="3"
            border
          >
            <el-descriptions-item
              v-for="c in hostCells"
              :key="c.raw"
            >
              <template #label>
                <span class="desc-label">
                  <span class="bilingual">
                    <span class="bilingual__zh">{{ c.zh }}</span>
                    <span class="bilingual__raw">{{ c.raw }}</span>
                  </span>
                  <el-tooltip
                    v-if="c.tip"
                    :content="c.tip"
                    placement="top"
                  >
                    <el-icon class="desc-label__hint">
                      <QuestionFilled />
                    </el-icon>
                  </el-tooltip>
                </span>
              </template>
              {{ c.value }}
            </el-descriptions-item>
          </el-descriptions>

          <div
            v-if="extra.env != null"
            class="extra-section__title"
          >
            环境变量
            <span class="env-meta">共 {{ envRows.length }} 条</span>
            <el-tag
              v-if="extra.env.truncated === true"
              size="small"
              type="warning"
              effect="plain"
            >
              超限已截断
            </el-tag>
          </div>
          <el-table
            v-if="envRows.length"
            :data="envRows"
            size="small"
            max-height="420"
            class="env-table"
          >
            <el-table-column
              label="KEY"
              min-width="220"
            >
              <template #default="{ row }">
                <span class="env-mono">{{ row.k }}</span>
              </template>
            </el-table-column>
            <el-table-column
              label="VALUE"
              min-width="480"
            >
              <template #default="{ row }">
                <template v-if="row.masked">
                  <el-tag
                    size="small"
                    type="warning"
                    effect="plain"
                  >{{ row.v }}</el-tag>
                  <span class="env-hint">敏感项已按名单脱敏</span>
                </template>
                <span
                  v-else
                  class="env-mono"
                >{{ row.v }}{{ row.truncated ? ' …(超 2KB 已截断)' : '' }}</span>
              </template>
            </el-table-column>
          </el-table>
          <div
            v-else
            class="muted"
          >
            环境变量读取失败或内容为空（无权限 / 进程恰退出 / 保险丝截空）
          </div>
        </template>
        <el-empty
          v-else-if="!extra"
          description="尚未采集扩展信息。运行中（ACTIVE）的服务可点击右上角「刷新采集」立即采集；也可在「定时调度」配置周期采集（建议与探活错峰）"
          :image-size="72"
        />
        <div
          v-else
          class="muted"
        >
          本次快照无有效内容（进程可能已退出或无读取权限）
        </div>
      </el-card>
    </div>

    <!-- 特征匹配对话框已移除 (v2, 2026-09-22): 编辑入口收口到独立向导页 /process/:id/patterns
         (三组特征 + 分步引导); 详情页保留「确认绑定 PID」— 绑定走服务端再匹, 用已保存特征 -->

    <!-- 编辑对话框 -->
    <el-dialog
      v-model="editVisible"
      title="编辑纳管配置"
      width="760px"
      destroy-on-close
    >
      <el-form
        ref="editFormRef"
        :model="editForm"
        :rules="editRules"
        label-width="110px"
      >
        <el-form-item
          label="服务名"
          prop="name"
        >
          <el-input
            v-model="editForm.name"
            maxlength="128"
            show-word-limit
            placeholder="服务名（同主机同 SSH 账号下唯一，可随时修改）"
          />
        </el-form-item>
        <el-form-item label="入口模式">
          <el-radio-group v-model="editForm.entryMode">
            <el-radio-button value="RUNNING">
              纳管已运行
            </el-radio-button>
            <el-radio-button value="PENDING">
              纳管后启动
            </el-radio-button>
          </el-radio-group>
        </el-form-item>
        <el-form-item label="部署路径">
          <el-input
            v-model="editForm.deployPath"
            disabled
          >
            <template #append>
              <el-button
                :disabled="!canOpenFileManager"
                :loading="checkingPath"
                @click="onCheckDeployPath"
              >
                路径是否存在
              </el-button>
            </template>
          </el-input>
          <div class="form-tip">
            部署路径是实例身份的一部分，不可修改；如需迁移请删除本实例后重新纳管。
          </div>
        </el-form-item>
        <el-form-item
          label="启动命令"
          prop="execStart"
        >
          <CommandInputField
            v-model="editForm.execStart"
            kind="start"
            :deploy-path="editForm.deployPath"
          />
        </el-form-item>
        <el-form-item label="停止命令">
          <CommandInputField
            v-model="editForm.execStop"
            kind="stop"
            placeholder="留空 = 平台自动停止（通知退出 → 超时强制结束）; 也可填自己的停止脚本，${MAIN_PID} 代表进程号"
          />
        </el-form-item>
        <el-form-item label="服务标签">
          <el-select
            v-model="editForm.labelIds"
            multiple
            filterable
            clearable
            placeholder="选择服务标签 (可多选)"
            style="width: 100%"
          >
            <el-option
              v-for="l in labels"
              :key="l.id"
              :label="l.labelName"
              :value="l.id"
            >
              <span class="option-label">
                <span
                  class="option-dot"
                  :style="{ background: l.color }"
                />{{ l.labelName }}
              </span>
            </el-option>
          </el-select>
          <div
            class="form-tip"
          >
            标签 1:n 绑定，保存时全量替换
          </div>
        </el-form-item>
      </el-form>
      <template #footer>
        <el-button @click="editVisible = false">
          取消
        </el-button>
        <el-button
          type="primary"
          :loading="savingEdit"
          @click="saveEdit"
        >
          保存
        </el-button>
      </template>
    </el-dialog>
  </div>
</template>

<script setup lang="ts">
import { computed, onMounted, reactive, ref } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import {
  Delete,
  Edit,
  VideoPlay,
  VideoPause,
  ArrowDown,
  RefreshRight,
  Refresh,
  Filter,
  FirstAidKit,
  QuestionFilled,
  Link,
  FolderOpened,
  Document,
  Monitor,
  Collection,
  OfficeBuilding,
  Back
} from '@element-plus/icons-vue'
import { ElMessage, type FormInstance, type FormRules } from 'element-plus'
import PageHeader from '@/components/common/PageHeader.vue'
import StatusTag from '@/components/common/StatusTag.vue'
import TimeDisplay from '@/components/common/TimeDisplay.vue'
import TerminalText from '@/components/business/TerminalText.vue'
import CommandInputField from '@/components/business/CommandInputField.vue'
import {
  getProcess,
  updateProcess,
  updateProcessLabels,
  deleteProcess,
  confirmBindProcess,
  startProcess,
  stopProcess,
  restartProcess,
  healthCheckProcess,
  checkDeployPath,
  getProcessExtraInfo,
  collectProcessDetail,
  type ProcessManagedVO,
  type ProcessExtraInfoVO,
  type DeployPathCheckResult
} from '@/api/process'
import { pageTopoInstances } from '@/api/topo'
import { resolveFromLabel, resolveFromPath } from '@/utils/taskFromTargets'
import { useProcessLabelOptions } from '@/composables/useOptions'
import {
  PROCESS_BUSINESS_STATE,
  PROCESS_BUSINESS_STATE_META,
  PROCESS_ENTRY_MODE_META,
  LAST_CHANGE_CODE_META,
  type ProcessEntryMode
} from '@/constants/enums'
import { useErrorHandler } from '@/composables/useErrorHandler'
import { isCancelError } from '@/utils/errors'
import { useAuthStore } from '@/stores/auth'
import { PROCESS_ACTION_HELP } from '@/constants/processActionHelp'
import { highlightPatterns } from '@/utils/highlight'
import { highlightCwdMatch } from '@/utils/processPattern'
import ListeningPortChips from '@/components/business/ListeningPortChips.vue'
import { confirmDeleteWithKeyword } from '@/utils/deleteConfirm'
import {
  confirmStartProcess,
  confirmStopProcess,
  confirmRestartProcess,
  processProbeToast,
  DEBUG_LOG_NAME
} from '@/utils/processActionConfirm'

const route = useRoute()
const router = useRouter()
const { handle } = useErrorHandler()
const auth = useAuthStore()

/** 文件管理入口: 后端 FileController 类级 @RequiresRole 拒 GUEST — 非 GUEST 才显示 */
const canOpenFileManager = computed(() =>
  auth.hasPermission('file:view')
)

/** 终端入口: 与终端页路由同权限点 (terminal:use) */
const canOpenTerminal = computed(() =>
  auth.hasPermission('terminal:use')
)

const id = route.params.id as string

// ============== 来源回程 (taskFromTargets 机制) ==============
// 服务台账 (发布单元/服务集详情/集群详情实例表) 点服务名跳来时带 from=topo&fromId=回程路径;
// 终端按钮跳转用的键是 fromPath (路径语义), 不走这套映射 — 两键互不干扰
const fromSource = computed(() => (typeof route.query.from === 'string' ? route.query.from : ''))
const fromSourceId = computed(() => (typeof route.query.fromId === 'string' ? route.query.fromId : ''))
const backTarget = computed(() => resolveFromPath(fromSource.value, fromSourceId.value))

function goBackFrom(): void {
  if (!backTarget.value) return
  router.push(backTarget.value)
}

const loading = ref(false)
const detail = ref<ProcessManagedVO | null>(null)
const acting = ref(false)
const checking = ref(false)
const binding = ref(false)

/** 服务标签候选 — OPTIONS 通道投影 (labelName←label / color←attrs.color) */
const { items: processLabelItems } = useProcessLabelOptions()
const labels = computed(() =>
  processLabelItems.value.map((l) => ({ id: l.id, labelName: l.label, color: l.attrs.color ?? undefined }))
)

/** 服务标签 id → 标签对象 映射 (详情页展示 + 编辑回显) */
const labelMap = computed(() => {
  const m: Record<string, (typeof labels.value)[number]> = {}
  for (const l of labels.value) m[l.id] = l
  return m
})
function labelName(id: string): string {
  return labelMap.value[id]?.labelName ?? id
}

/** 打开该服务的文件管理 — 默认浏览部署目录 (锁死不可越界), 也可切到整台机器 */
function onOpenFileManager(): void {
  if (!detail.value) return
  router.push({
    path: '/files',
    query: {
      hostId: detail.value.hostId,
      accountId: detail.value.accountId,
      scope: 'PROCESS_DEPLOY',
      scopeId: detail.value.id,
      switchable: '1'
    }
  })
}

/**
 * 打开该服务的远程终端 — 一键接入部署主机并自动进入部署目录, 终端里可一键返回本页.
 * 后端零改动 (V13.1「文件」按钮同思路): cwd/fromPath 走 /terminal URL query,
 * 会话建立后由前端向 shell 注入 cd; fromPath 是回程路径, 终端工具条渲染「返回服务详情」.
 * 键名用 fromPath 而非 from: query.from 保留给 taskFromTargets 来源枚举 (返回按钮), 避免双语义.
 */
function onOpenTerminal(): void {
  if (!detail.value) return
  router.push({
    path: '/terminal',
    query: {
      hostId: detail.value.hostId,
      accountId: detail.value.accountId,
      cwd: detail.value.deployPath,
      fromPath: route.path,
      fromTitle: '服务详情'
    }
  })
}

/**
 * 深链打开部署目录下的调试启动日志 (2026-09-10) — 复用文件管理能力:
 * PROCESS_DEPLOY scope root 即部署目录, file query 参数让面板加载后自动打开该文件 preview。
 * 后端零改动 (preview/download 已有); 日志过大时 preview 自动截断, 也可在面板里下载。
 */
function onOpenStartLog(): void {
  if (!detail.value) return
  router.push({
    path: '/files',
    query: {
      hostId: detail.value.hostId,
      accountId: detail.value.accountId,
      scope: 'PROCESS_DEPLOY',
      scopeId: detail.value.id,
      file: DEBUG_LOG_NAME
    }
  })
}
const isActive = computed(() => detail.value?.businessState === PROCESS_BUSINESS_STATE.ACTIVE)
/** READY (启动后候选唯一待确认) — 页头显示「确认绑定 PID」; UNTRACKED 候选≠1, 需先调整特征 (引导卡引导) */
const isBindable = computed(() => detail.value?.businessState === PROCESS_BUSINESS_STATE.READY)
/** DRAFT / STOPPED / FAILED / UNTRACKED(追踪丢失, 转移与 DRAFT 一致) 可启动; READY 启动后端自动转重启, 列表不显示"启动" */
const canStart = computed(() => {
  const s = detail.value?.businessState
  return (
    s === PROCESS_BUSINESS_STATE.DRAFT ||
    s === PROCESS_BUSINESS_STATE.STOPPED ||
    s === PROCESS_BUSINESS_STATE.FAILED ||
    s === PROCESS_BUSINESS_STATE.UNTRACKED
  )
})
/** READY / ACTIVE 可重启 (STOPPED/FAILED 用启动; DRAFT 无进程可重启) */
const canRestart = computed(() => {
  const s = detail.value?.businessState
  return s === PROCESS_BUSINESS_STATE.READY || s === PROCESS_BUSINESS_STATE.ACTIVE
})

/** 完整命令行 — 按已保存特征多色高亮 (与特征匹配表格一致, 多特征不同色) */
const pinnedCmdlineHtml = computed(() =>
  highlightPatterns(detail.value?.pinnedCmdline, detail.value?.matchPatterns))

/**
 * 身份卡工作目录 — 配置了工作目录特征时, 命中的目录段用琥珀色前缀高亮 (2026-09-22),
 * 与特征匹配表格的实际工作目录列同款; 未配置 → highlightCwdMatch 返回纯转义原文, 走纯文本渲染等价
 */
const processCwdHtml = computed(() =>
  highlightCwdMatch(detail.value?.processCwd, detail.value?.cwdPattern))

/** 身份卡片显示条件: 仅 ACTIVE 且至少一个身份字段有值 (v3 不变量对齐 —
 *  非 ACTIVE 后端已清空身份, 此处状态条件是前端双保险: 存量残留 / 未来后端回归都不展示幽灵身份;
 *  hasProcessIdentity 兜住 ACTIVE 换绑后身份待探活补齐的空窗, 避免渲染全 "-" 卡片) */
function hasProcessIdentity(d: ProcessManagedVO): boolean {
  return !!d.processUser || !!d.processCwd || !!d.processStartTime || !!d.pinnedCmdline
      || !!d.listeningPorts
}

async function reload() {
  loading.value = true
  try {
    detail.value = await getProcess(id)
    // 服务台账关联反查: 独立于主数据失败 (台账接口挂了不该挡住详情页), 清单列同款 fire-and-forget
    void loadTopoBinding()
  } catch (e) {
    handle(e)
  } finally {
    loading.value = false
  }
}

// ============== 服务台账关联 (V32 增量): 所属服务集 / 所在集群 ==============

/** 台账列/操作权限 (对齐清单页): view 控展示, operate 控行为可用 (后端每次独立复核) */
const canViewTopo = computed(() => auth.hasPermission('topology:view'))
const canOperateTopo = computed(() => auth.hasPermission('topology:operate'))

/**
 * 本服务在台账的绑定摘要; null = 未加入服务集.
 * clusterIds 与 clusterNames 由后端 TopologyServiceImpl.toInstanceVOs 保证同序一一对应,
 * 前端按索引配对渲染跳转 (TopoInstanceTable 只用 names 展示, 这里多一步链接到台账详情页).
 */
const topoBinding = ref<{
  instanceId: string
  serviceId: string
  serviceName: string
  clusterIds: string[]
  clusterNames: string[]
} | null>(null)

/** 单服务反查 — 复用清单「所属服务集」列同一通道 (processIds csv + bound=true 必须显式传) */
async function loadTopoBinding() {
  if (!canViewTopo.value) {
    topoBinding.value = null
    return
  }
  try {
    const r = await pageTopoInstances({ current: 1, size: 10 }, { processIds: [id], bound: true })
    const it = r.records?.[0]
    topoBinding.value = it?.id
      ? {
          instanceId: it.id,
          serviceId: it.serviceId ?? '',
          serviceName: it.serviceName ?? '',
          clusterIds: it.clusterIds ?? [],
          clusterNames: it.clusterNames ?? []
        }
      : null
  } catch (e) {
    handle(e)
  }
}

/** 服务集名 → 台账服务集详情 (路由同矩阵行头点击) */
function goTopoService(): void {
  if (topoBinding.value?.serviceId) router.push(`/topo/services/${topoBinding.value.serviceId}`)
}

/** 集群名 → 台账集群详情 */
function goTopoCluster(cid: string): void {
  router.push(`/topo/clusters/${cid}`)
}

/** 未绑引导 — 与清单批量栏同款接力: 勾选经 sessionStorage 携带 (纳管 id, 批量页读后即清) */
function goJoinService(): void {
  sessionStorage.setItem('topo-bind-batch-ids', JSON.stringify([id]))
  router.push({ path: '/topo/bind-batch', query: { mode: 'svc', from: 'process' } })
}

// ============== 启停操作 ==============

type ProcessAction = 'start' | 'stop' | 'force-stop' | 'restart' | 'force-restart' | 'restart-normal'

async function act(action: ProcessAction) {
  if (!detail.value) return
  const d = detail.value
  acting.value = true
  try {
    if (action === 'force-stop') {
      // 强制停止 — 确认层与列表页共用 (危险语义由标题 + 确认按钮 + "不等待退出通知" 文案承担)
      const c = await confirmStopProcess(d, { force: true })
      if (!c.confirmed) return
      const r = await stopProcess(id, true, c.reviveWatchSeconds)
      ElMessage.success(`已提交强制停止任务: ${r.id}`)
      // 跳任务详情跟踪执行; 任务详情页可"返回服务详情" (from=process)
      router.push(`/task/${r.id}?from=process&fromId=${id}`)
    } else if (action === 'start') {
      // 启动确认 — 正常 / 调试排障二选一 (2026-09-10 调试启动); 确认层与列表页共用
      const c = await confirmStartProcess(d)
      if (!c.confirmed) return
      const r = await startProcess(id, c.debug)
      ElMessage.success(c.debug
        ? `已提交调试启动任务: ${r.id} — 失败时可在部署目录 ${DEBUG_LOG_NAME} 查看输出`
        : `已提交启动任务: ${r.id}`)
      // 跳任务详情跟踪执行; 任务详情页可"返回服务详情" (from=process)
      router.push(`/task/${r.id}?from=process&fromId=${id}`)
    } else if (action === 'stop') {
      // 停止确认 — 按 execStop 展示实际停止策略 + 观察选项 radio (默认不观察); 确认层与列表页共用
      const c = await confirmStopProcess(d)
      if (!c.confirmed) return
      const r = await stopProcess(id, false, c.reviveWatchSeconds)
      ElMessage.success(`已提交停止任务: ${r.id}`)
      // 跳任务详情跟踪执行; 任务详情页可"返回服务详情" (from=process)
      router.push(`/task/${r.id}?from=process&fromId=${id}`)
    } else if (action === 'force-restart') {
      // v4 强制重启: 停止阶段 kill -9 — 确认弹窗策略行同步讲清破坏性
      const confirmed = await confirmRestartProcess(d, { force: true })
      if (!confirmed) return
      const r = await restartProcess(id, false, true)
      ElMessage.success(`已提交强制重启任务: ${r.id}`)
      // 跳任务详情跟踪执行; 任务详情页可"返回服务详情" (from=process)
      router.push(`/task/${r.id}?from=process&fromId=${id}`)
    } else {
      // 重启确认 — 先停后启, 服务短暂中断; 确认层与列表页共用
      // 'restart-normal' = 调试 banner 的「恢复正常启动」: debug=false 重启, 关闭日志采集
      const toNormal = action === 'restart-normal'
      const confirmed = await confirmRestartProcess(d, { toNormal })
      if (!confirmed) return
      // 普通重启按钮在调试模式下同样回到正常启动 (与 banner 语义一致);
      // 调试期间重启验证 (保持日志采集) 的入口是 start 的调试模式 — restart debug 参数预留给后续 UI
      const r = await restartProcess(id, false)
      ElMessage.success(`已提交${toNormal ? '恢复正常启动' : '重启'}任务: ${r.id}`)
      // 跳任务详情跟踪执行; 任务详情页可"返回服务详情" (from=process)
      router.push(`/task/${r.id}?from=process&fromId=${id}`)
    }
  } catch (e) {
    if (!isCancelError(e)) handle(e)
  } finally {
    acting.value = false
  }
}

async function doDelete() {
  if (!detail.value) return
  const active = detail.value.businessState === 'ACTIVE'
  // v4: 任何状态可强制删除 — GitHub 式输入「删除」确认; ACTIVE 时提示孤儿语义
  const ok = await confirmDeleteWithKeyword({
    title: active ? '强制删除纳管' : '删除纳管',
    message: `删除纳管 ${detail.value.name} 后无法恢复，平台将不再管理该服务。`
      + (active ? '当前进程仍在运行，强制删除后平台不再接管，进程不会被自动停止。' : '')
  })
  if (!ok) return
  try {
    await deleteProcess(id)
    ElMessage.success('已删除')
    router.push('/process/list')
  } catch (e) {
    if (!isCancelError(e)) handle(e)
  }
}

/* ============== 监听端口弹窗 (2026-09-01 统一可点击列交互) ============== */
/* 2026-11-11 弹窗与 chip 渲染收编进 ListeningPortChips 组件, 此处不再自持状态 */

/** 手动探活 (同步) — 返回探活状态并刷新详情 */
async function doHealthCheck() {
  if (!detail.value) return
  checking.value = true
  try {
    const r = await healthCheckProcess(id)
    // toast 类型/文案由共享层判定 (与列表页同源) — 失败走 warning
    ElMessage(processProbeToast({ status: r.status, message: r.message }))
    reload()
  } catch (e) {
    handle(e)
  } finally {
    checking.value = false
  }
}

// ============== 扩展信息 (V40, 展示专用): 打开读存量快照秒显 + 「刷新采集」同步采一次 ==============

const extra = ref<ProcessExtraInfoVO | null>(null)
const collecting = ref(false)

/** 读存量快照 — 辅助信息读取失败静默 (不 toast 打扰详情主体), 保持"尚未采集"态 */
async function loadExtra(): Promise<void> {
  try {
    extra.value = await getProcessExtraInfo(id)
  } catch {
    /* 静默 — 扩展信息失败不影响详情页其余内容 */
  }
}

/** 立即采集 (同步 SSH + 落库) — 仅 ACTIVE 可用, 非 ACTIVE 后端拒 43_063 (按钮已按状态禁用) */
async function doCollectDetail(): Promise<void> {
  collecting.value = true
  try {
    extra.value = await collectProcessDetail(id)
    ElMessage.success('扩展信息采集完成')
  } catch (e) {
    handle(e)
  } finally {
    collecting.value = false
  }
}

// ---- 双语格子 (数据驱动渲染): zh=中文展示名 / raw=原始 /proc·命令 key / tip=可选解释 ----

interface ExtraCell {
  zh: string
  raw: string
  value: string
  tip?: string
}

/** 单字段 fail-soft 的统一占位 (与后端"读不到→null"口径对齐) */
const UNKNOWN = '未知'

/** 1 位小数去尾 .0 (对齐 utils/capacity.ts) */
function trimNum(v: number): string {
  const fixed = v.toFixed(1)
  return fixed.endsWith('.0') ? fixed.slice(0, -2) : fixed
}

/** KB → 人类可读 (1024 进制, 对齐 utils/capacity.ts 口径): 524288 → 512 MB */
function fmtKb(kb: number | null | undefined): string {
  if (kb == null || Number.isNaN(kb) || kb < 0) return UNKNOWN
  if (kb >= 1024 * 1024) return `${trimNum(kb / (1024 * 1024))} GB`
  if (kb >= 1024) return `${trimNum(kb / 1024)} MB`
  return `${kb} KB`
}

/** 字节 → 人类可读 (/proc/pid/io read_bytes/write_bytes 是原始字节) */
function fmtBytes(b: number | null | undefined): string {
  if (b == null || Number.isNaN(b) || b < 0) return UNKNOWN
  if (b >= 1024 ** 3) return `${trimNum(b / 1024 ** 3)} GB`
  if (b >= 1024 ** 2) return `${trimNum(b / 1024 ** 2)} MB`
  if (b >= 1024) return `${trimNum(b / 1024)} KB`
  return `${b} B`
}

function fmtPct(p: number | null | undefined): string {
  if (p == null || Number.isNaN(p)) return UNKNOWN
  return `${trimNum(p)}%`
}

function fmtNum(v: number | null | undefined): string {
  return v == null ? UNKNOWN : `${v}`
}

function fmtUptime(sec: number | null | undefined): string {
  if (sec == null || Number.isNaN(sec) || sec < 0) return UNKNOWN
  const d = Math.floor(sec / 86400)
  const h = Math.floor((sec % 86400) / 3600)
  const m = Math.floor((sec % 3600) / 60)
  if (d > 0) return `${d} 天 ${h} 小时`
  if (h > 0) return `${h} 小时 ${m} 分`
  return `${m} 分`
}

const procCells = computed<ExtraCell[]>(() => {
  const p = extra.value?.process
  if (!p) return []
  const pctSuffix = (v?: number | null) => (v == null ? '' : ` · ${trimNum(v)}%`)
  return [
    { zh: '进程状态', raw: 'State', value: p.state ?? UNKNOWN,
      tip: 'R=运行 / S=可中断睡眠 / D=不可中断睡眠（IO 卡死信号）/ Z=僵尸 / T=暂停' },
    { zh: 'CPU 占用率', raw: 'utime+stime', value: fmtPct(p.cpuPercent),
      tip: '相邻两次采集的累计 CPU tick 差分 ÷ 间隔；首次采集、间隔超 24h 或进程重启（tick 倒退）时不产出' },
    { zh: '线程数', raw: 'Threads', value: fmtNum(p.threads) },
    { zh: '常驻内存', raw: 'VmRSS',
      value: p.vmRssKb != null ? `${fmtKb(p.vmRssKb)}${pctSuffix(p.rssPercent)}` : UNKNOWN,
      tip: '· 后为占主机物理内存比例（RSS / MemTotal）' },
    { zh: '内存峰值', raw: 'VmHWM', value: fmtKb(p.vmHwmKb),
      tip: '历史峰值——与当前值对比可看内存回落 / 爬升（泄漏诊断）' },
    { zh: '虚拟内存', raw: 'VmSize', value: fmtKb(p.vmSizeKb) },
    { zh: '虚拟内存峰值', raw: 'VmPeak', value: fmtKb(p.vmPeakKb) },
    { zh: '换出内存', raw: 'VmSwap', value: fmtKb(p.vmSwapKb),
      tip: '被换出到 swap 的部分——「进程变慢」的直接证据' },
    { zh: '文件句柄 / 上限', raw: 'fd / Max open files',
      value: p.fdCount != null || p.fdLimitSoft != null
        ? `${p.fdCount ?? UNKNOWN} / ${fmtNum(p.fdLimitSoft)}${pctSuffix(p.fdUsagePercent)}`
        : UNKNOWN,
      tip: '当前打开的文件描述符数 / fd 上限（limits 的 Max open files soft 值）· 后为使用率' },
    { zh: 'OOM 调整权重', raw: 'oom_score_adj', value: fmtNum(p.oomScoreAdj),
      tip: '-1000 ~ 1000，越高越先被 OOM killer 选中' },
    { zh: '调度优先级', raw: 'nice', value: fmtNum(p.nice) },
    { zh: '被跟踪进程', raw: 'TracerPid',
      value: p.tracerPid == null ? UNKNOWN : p.tracerPid === 0 ? '无' : `${p.tracerPid}`,
      tip: '非 0 表示正被 gdb / strace 等 ptrace 调试' },
    { zh: '累计磁盘读', raw: 'read_bytes', value: fmtBytes(p.ioReadBytes) },
    { zh: '累计磁盘写', raw: 'write_bytes', value: fmtBytes(p.ioWriteBytes) }
  ]
})

const hostCells = computed<ExtraCell[]>(() => {
  const hs = extra.value?.host
  if (!hs) return []
  const load = hs.load1 != null || hs.load5 != null || hs.load15 != null
    ? ([['1 分钟', hs.load1], ['5 分钟', hs.load5], ['15 分钟', hs.load15]] as const)
      .map(([label, v]) => `${label} ${v == null ? UNKNOWN : v.toFixed(2)}`)
      .join(' · ')
    : UNKNOWN
  const avail = hs.memAvailableKb != null
    ? `${hs.memAvailableApprox === true ? '≈' : ''}${fmtKb(hs.memAvailableKb)}`
    : UNKNOWN
  /** df 格子 — KB 块走人类化, inode 保持原始计数; usePercent 是 df Capacity 列 */
  const diskCell = (d: typeof hs.disk, inode: boolean): string => {
    if (!d || (d.total == null && d.usePercent == null)) return UNKNOWN
    const pct = d.usePercent != null ? `已用 ${trimNum(d.usePercent)}%` : UNKNOWN
    const size = d.total != null && d.used != null
      ? (inode ? ` · ${d.used} / ${d.total}` : ` · ${fmtKb(d.used)} / ${fmtKb(d.total)}`)
      : ''
    return `${pct}${size}`
  }
  return [
    { zh: '系统负载', raw: 'loadavg', value: load,
      tip: '平均负载超过 CPU 核数说明任务在排队' },
    { zh: 'CPU 逻辑核数', raw: '_NPROCESSORS_ONLN', value: fmtNum(hs.cores) },
    { zh: '主机 CPU 占用率', raw: '/proc/stat cpu', value: fmtPct(hs.cpuPercent),
      tip: 'busy 差分 ÷ 总差分（busy 不含 idle / iowait，iowait 属"等 IO"而非"算不动"）' },
    { zh: '物理内存总量', raw: 'MemTotal', value: fmtKb(hs.memTotalKb) },
    { zh: '可用内存', raw: 'MemAvailable', value: avail,
      tip: '≈ 前缀 = kernel < 3.14 无 MemAvailable，按 MemFree + Buffers + Cached 老公式近似' },
    { zh: '完全空闲内存', raw: 'MemFree', value: fmtKb(hs.memFreeKb) },
    { zh: '块设备缓冲', raw: 'Buffers', value: fmtKb(hs.buffersKb) },
    { zh: '页缓存', raw: 'Cached', value: fmtKb(hs.cachedKb) },
    { zh: 'Swap 总量', raw: 'SwapTotal', value: fmtKb(hs.swapTotalKb) },
    { zh: 'Swap 剩余', raw: 'SwapFree', value: fmtKb(hs.swapFreeKb) },
    { zh: '部署盘空间', raw: 'df -kP', value: diskCell(hs.disk, false) },
    { zh: '部署盘 inode', raw: 'df -iP', value: diskCell(hs.diskInode, true) },
    { zh: '主机开机时长', raw: 'uptime', value: fmtUptime(hs.uptimeSec) }
  ]
})

interface EnvRow {
  k: string
  v: string
  masked: boolean
  truncated: boolean
}

const envRows = computed<EnvRow[]>(() =>
  (extra.value?.env?.vars ?? []).map((v) => ({
    k: v.k ?? '',
    v: v.v ?? '',
    masked: v.masked === true,
    truncated: v.truncated === true
  }))
)

/** 快照是否有可渲染内容 (三块全空 = 采集全失败, 显示兜底文案) */
const extraHasContent = computed(() =>
  procCells.value.length > 0
  || !!extra.value?.process?.exe || !!extra.value?.process?.cgroup
  || hostCells.value.length > 0
  || extra.value?.env != null
)

// ============== 特征匹配 (v2: 编辑收口到独立向导页) ==============

/** 进入特征匹配向导 — 三组特征分步编辑, 保存后返回详情页 */
function goToPatternWizard(): void {
  router.push(`/process/${id}/patterns`)
}

async function doConfirmBind() {
  // 绑定走服务端再匹, 用的是已保存特征 (向导保存后自动返回详情页并刷新)
  binding.value = true
  try {
    // v3 强绑: 任意状态可绑 (追踪乱后兜底恢复); message 由后端生成, 前端直接展示
    // (no-op = ACTIVE 命中同 PID, 后端未落库, info 提示即可)
    const r = await confirmBindProcess(id)
    if (r.noop) {
      ElMessage.info(r.message)
    } else {
      ElMessage.success(r.message)
    }
    reload()
  } catch (e) {
    handle(e)
  } finally {
    binding.value = false
  }
}

// ============== 编辑对话框 ==============

const editVisible = ref(false)
const editFormRef = ref<FormInstance>()
const savingEdit = ref(false)

// ============== 部署目录检测 (编辑对话框, 结果仅提示不影响保存) ==============

const checkingPath = ref(false)

function showCheckResult(r: DeployPathCheckResult): void {
  const typeMap: Record<DeployPathCheckResult['status'], 'success' | 'warning' | 'error'> = {
    EXISTS: 'success',
    NOT_FOUND: 'warning',
    NO_ACCESS: 'warning',
    INVALID: 'warning',
    UNREACHABLE: 'warning'
  }
  ElMessage({ type: typeMap[r.status] ?? 'warning', message: r.message, duration: 6000, showClose: true })
}

async function onCheckDeployPath(): Promise<void> {
  // 部署路径只读 (V31) — 检测的是现有路径, 不依赖 editForm
  const currentPath = detail.value?.deployPath?.trim()
  if (!detail.value || !currentPath) {
    ElMessage.warning('该服务没有填写部署路径')
    return
  }
  checkingPath.value = true
  try {
    // hostId/accountId 用纳管自身的归属 (编辑对话框不允许改归属)
    showCheckResult(await checkDeployPath(detail.value.hostId, detail.value.accountId, currentPath))
  } catch (e) {
    handle(e)
  } finally {
    checkingPath.value = false
  }
}
const editForm = reactive<{
  name: string
  entryMode: ProcessEntryMode
  deployPath: string
  execStart: string
  execStop: string
  labelIds: string[]
}>({ name: '', entryMode: 'RUNNING', deployPath: '', execStart: '', execStop: '', labelIds: [] })

const editRules: FormRules = {
  name: [
    { required: true, message: '服务名必填', trigger: 'blur' },
    { max: 128, message: '服务名最长 128 字符', trigger: 'blur' }
  ]
  // deployPath 无规则: 只读字段 (V31) 不参与校验, 也不随 saveEdit 提交
}

function openEdit() {
  if (!detail.value) return
  const d = detail.value
  editForm.name = d.name ?? ''
  editForm.entryMode = (d.entryMode ?? 'RUNNING') as ProcessEntryMode
  editForm.deployPath = d.deployPath ?? ''
  editForm.execStart = d.execStart ?? ''
  editForm.execStop = d.execStop ?? ''
  editForm.labelIds = [...(d.labelIds ?? [])]
  editVisible.value = true
}

async function saveEdit() {
  try {
    await editFormRef.value?.validate()
  } catch {
    return
  }
  savingEdit.value = true
  try {
    await updateProcess(id, {
      name: editForm.name.trim() || undefined,
      entryMode: editForm.entryMode,
      // deployPath 不提交 (V31 只读) — 传同值虽放行, 但避免 editForm 因 detail 未就绪
      // 为空串 → 空串 ≠ 原值 → 误触发 30_087
      execStart: editForm.execStart || undefined,
      execStop: editForm.execStop || undefined
    })
    // 服务标签 (1:n, 全量替换) — 独立于配置更新, 任意业务态均可绑定
    await updateProcessLabels(id, editForm.labelIds)
    ElMessage.success('配置已更新')
    editVisible.value = false
    reload()
  } catch (e) {
    handle(e)
  } finally {
    savingEdit.value = false
  }
}

onMounted(() => {
  // 详情数据不依赖映射 — 立即拉; 主机/账号/标签映射由 useOptions composable 自动并行拉取,
  // 迟到后响应式自动补全名称, 缺失时显示 id 兜底
  reload()
  // 扩展信息快照并行读 (fire-and-forget, 失败静默) — 秒显存量, 刷新采集手动拉新
  void loadExtra()
})
</script>

<style scoped>
/* 台账关联 chip: 尺寸向全站 el-tag 靠拢 (紧凑 padding/4px 圆角) 避免块面过大衬得格子空,
   保留图标 + 浅底 + hover 亮主色传达可点 (对齐可点元素 hover 反馈公约) */
.topo-chip {
  display: inline-flex;
  align-items: center;
  gap: 4px;
  max-width: 100%;
  padding: 2px 8px;
  font-size: 13px;
  line-height: 18px;
  color: var(--el-color-primary);
  background: var(--el-color-primary-light-9);
  border: 1px solid var(--el-color-primary-light-7);
  border-radius: 4px;
  cursor: pointer;
  user-select: none;
  transition: border-color 0.15s, background-color 0.15s, color 0.15s;
}

.topo-chip:hover {
  background: var(--el-color-primary-light-8);
  border-color: var(--el-color-primary);
  transform: translateY(-1px);
}

/* 集群 chip 静默态用 info 灰蓝 (对齐台账实例表集群 chips), hover 才亮主色提示可点 */
.topo-chip.is-cluster {
  color: var(--el-color-info);
  background: var(--el-color-info-light-9);
  border-color: var(--el-color-info-light-7);
}

.topo-chip.is-cluster:hover {
  color: var(--el-color-primary);
  background: var(--el-color-primary-light-9);
  border-color: var(--el-color-primary);
}

.topo-chip__icon {
  font-size: 13px;
  flex-shrink: 0;
}

.topo-chip__text {
  font-weight: 500;
}

/* chip 之间 / chip 与「去加入」链接之间留 8px; 换行时 chip 下缘留 2px 防贴行 */
.topo-chip + .topo-chip,
.topo-action {
  margin-left: 8px;
}

.topo-chip {
  margin-bottom: 2px;
}

.subtitle-line {
  display: inline-flex;
  align-items: center;
  gap: var(--sp-space-2);
}

/* 停止/重启 二级下拉触发按钮的箭头 (v4 二级化) */
.btn-caret {
  margin-left: 4px;
  font-size: 12px;
}

.subtitle-change {
  color: var(--sp-text-muted);
  font-size: var(--sp-font-size-sm);
}

.detail-card {
  margin-bottom: var(--sp-space-4);
}

/* 待绑定 / 追踪丢失 引导卡 — 状态解释 + 绑定入口前置 */
.bind-guide {
  display: flex;
  align-items: center;
  gap: 14px;
  margin-bottom: var(--sp-space-4);
  padding: 14px 18px;
  border: 1px solid var(--sp-border);
  border-left: 4px solid var(--sp-brand-primary);
  border-radius: var(--sp-radius-md);
  background: var(--sp-surface-raised);
}

.bind-guide--untracked {
  border-left-color: #E6A23C;
}

.bind-guide__icon {
  display: inline-flex;
  align-items: center;
  justify-content: center;
  flex-shrink: 0;
  width: 36px;
  height: 36px;
  border-radius: 50%;
  font-size: 18px;
  color: var(--sp-brand-primary);
  background: var(--sp-bg-brand-soft, #eef4ff);
}

.bind-guide--untracked .bind-guide__icon {
  color: #E6A23C;
  background: #fdf6ec;
}

.bind-guide__body {
  flex: 1;
  min-width: 0;
}

.bind-guide__title {
  font-weight: 600;
  font-size: 14px;
  color: var(--sp-text-primary);
}

.bind-guide__desc {
  margin-top: 2px;
  font-size: var(--sp-font-size-sm);
  color: var(--sp-text-secondary);
  line-height: 1.6;
}

.bind-guide__action {
  flex-shrink: 0;
}

/* 调试启动运行中 banner (2026-09-10) — 琥珀色软提醒, 与 bind-guide--untracked 同族 */
.debug-banner {
  display: flex;
  align-items: center;
  gap: 14px;
  margin-bottom: var(--sp-space-4);
  padding: 14px 18px;
  border: 1px solid #faecd8;
  border-left: 4px solid #e6a23c;
  border-radius: var(--sp-radius-md);
  background: #fdf6ec;
}

.debug-banner__body {
  flex: 1;
  min-width: 0;
}

.debug-banner__title {
  display: flex;
  align-items: center;
  gap: 8px;
  font-weight: 600;
  font-size: 14px;
  color: var(--sp-text-primary);
}

.debug-banner__tag {
  flex-shrink: 0;
}

.debug-banner__desc {
  margin-top: 4px;
  font-size: var(--sp-font-size-sm);
  color: var(--sp-text-secondary);
  line-height: 1.6;
}

.debug-banner__action {
  display: flex;
  flex-shrink: 0;
  gap: 8px;
}

.card-title {
  font-weight: 600;
}

/* ============== 扩展信息卡 (V40) ============== */

.extra-header {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 12px;
}

.extra-header__meta {
  display: flex;
  align-items: center;
  gap: 12px;
}

.extra-meta__time {
  font-size: 12px;
  color: var(--sp-text-muted);
}

/* 三段分区标题 */
.extra-section__title {
  display: flex;
  align-items: center;
  gap: 8px;
  margin: var(--sp-space-4) 0 var(--sp-space-2);
  font-weight: 600;
  font-size: 14px;
  color: var(--sp-text-primary);
}

.extra-section__title.is-first {
  margin-top: 0;
}

/* 双语格子标签: 中文在上, 原始 /proc·命令 key 小号等宽在下 (专业名可对照检索) */
.bilingual {
  display: inline-flex;
  flex-direction: column;
  line-height: 1.35;
}

.bilingual__zh {
  font-size: 13px;
}

.bilingual__raw {
  font-size: 11px;
  font-family: var(--sp-font-mono, ui-monospace, SFMono-Regular, Menlo, monospace);
  color: var(--sp-text-muted);
}

/* exe 行: 路径 (TerminalText) + (deleted) 警示徽标 */
.exe-line {
  display: flex;
  align-items: center;
  gap: 8px;
  flex-wrap: wrap;
}

.env-meta {
  font-weight: 400;
  font-size: 12px;
  color: var(--sp-text-muted);
}

/* 环境变量表: key/value 等宽 + 长值换行 */
.env-table .env-mono {
  font-family: var(--sp-font-mono, ui-monospace, SFMono-Regular, Menlo, monospace);
  font-size: 12px;
  word-break: break-all;
  white-space: pre-wrap;
}

.env-hint {
  margin-left: 8px;
  font-size: 12px;
  color: var(--sp-text-muted);
}

/* 描述项 label + 解释图标 — 小 ? 灰字, hover 主色, 不喧宾夺主 */
.desc-label {
  display: inline-flex;
  align-items: center;
  gap: 4px;
}

.desc-label__hint {
  font-size: 12px;
  color: var(--sp-text-muted);
  cursor: help;
  transition: color 0.15s;
}

.desc-label:hover .desc-label__hint {
  color: var(--sp-brand-primary);
}

.pattern-chip {
  margin-right: 4px;
}

/* 匹配特征迷你表格 — 基本信息卡内一个格子承载三组特征 (v2.2):
   行分隔 + 标签列底色, 观感对齐 el-descriptions border 风格 */
.feature-grid {
  display: flex;
  flex-direction: column;
  border: 1px solid var(--el-border-color-lighter);
  border-radius: 6px;
  overflow: hidden;
}

.feature-grid__row {
  display: flex;
  align-items: baseline;
}

.feature-grid__row + .feature-grid__row {
  border-top: 1px solid var(--el-border-color-lighter);
}

.feature-grid__label {
  flex-shrink: 0;
  width: 110px;
  padding: 8px 12px;
  background: var(--el-fill-color-light);
  color: var(--el-text-color-secondary);
  font-size: 13px;
}

.feature-grid__value {
  flex: 1;
  min-width: 0;
  padding: 8px 12px;
  line-height: 1.7;
}

/* 标签下拉选项: 色点 + 名称 */
.option-label {
  display: inline-flex;
  align-items: center;
  gap: 6px;
}

.option-dot {
  display: inline-block;
  width: 10px;
  height: 10px;
  border-radius: 50%;
}

.form-tip {
  margin-top: 4px;
  color: var(--sp-text-muted);
  font-size: var(--sp-font-size-sm);
}

.muted {
  color: var(--sp-text-muted);
}

code {
  font-family: var(--sp-font-mono, ui-monospace, SFMono-Regular, Menlo, monospace);
  font-size: 12px;
  background: var(--sp-bg-code, #f6f7f9);
  padding: 2px 6px;
  border-radius: 4px;
  word-break: break-all;
  white-space: pre-wrap;
}
</style>
