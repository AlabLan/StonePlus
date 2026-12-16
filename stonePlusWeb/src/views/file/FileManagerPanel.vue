<template>
  <div class="fm">
    <!-- ========== 上下文提示条 ========== -->
    <el-alert
      v-if="scopeInfo?.homeUnresolved"
      type="warning"
      :closable="false"
      show-icon
      class="fm-alert"
      title="无法确定该账号的主目录，已从根目录 / 开始浏览"
      description="这台机器的主目录解析失败（账号可能被限制登录），你仍可以从根目录找到需要的文件。"
    />
    <el-alert
      v-if="list?.truncated"
      type="warning"
      :closable="false"
      show-icon
      class="fm-alert"
      :title="`目录过大，共约 ${list.estimatedTotal} 项（未完整统计），仅显示前 ${list.entries.length} 项`"
      description="筛选框只匹配当前目录这一层条目的名称（含目录），结果分页显示；要在更多内容里找，请使用远程终端的 find 命令。"
    />
    <!--
      高权限浏览会话横幅 — 会话由"进入动作"产生 (撞墙重试 / 菜单高权限浏览), 绑定子树根.
      必须常驻醒目: 此刻列表与点名字打开都在以 root 身份执行, 用户要知道这一点并能一键退出.
      type 用 warning 而非 error: 这是"身份状态提醒", 红色 ❌ 会被当成出错了 (用户实测反馈).
      文案第一句讲用户得到了什么, 第二句讲边界 — 不用"执行身份"这类实现词汇.
    -->
    <el-alert
      v-if="elevatedBrowseRoot"
      type="warning"
      :closable="false"
      show-icon
      class="fm-alert"
    >
      <template #title>
        <div class="fm-elevated-bar">
          <span>
            正在以 root 身份浏览 {{ elevatedBrowseRoot }}（相当于在终端 sudo 进入该目录）——
            可以查看普通账号无权访问的内容；但上传 / 下载 / 复制 / 移动 / 改名 / 删除
            仍按登录账号的权限执行。
          </span>
          <el-button
            link
            type="primary"
            size="small"
            @click="exitElevatedBrowse"
          >
            退出高权限浏览
          </el-button>
        </div>
      </template>
    </el-alert>

    <!--
      撞墙反应式入口: 浏览目录遇 30_111 且账号可提权 → 就地给一键重试, 不弹 toast.
      这里的按钮是"进入高权限浏览会话"的唯一反应式入口 (V13.5.1 移除了面板级开关).
    -->
    <el-alert
      v-if="deniedDir"
      type="warning"
      :closable="false"
      show-icon
      class="fm-alert"
    >
      <template #title>
        <div class="fm-elevated-bar">
          <span>当前账号没有进入 {{ deniedDir }} 的权限。</span>
          <el-button
            type="primary"
            size="small"
            @click="browseElevated(deniedDir)"
          >
            以 sudo 高权限浏览
          </el-button>
        </div>
      </template>
    </el-alert>

    <!-- ========== 工具栏 ========== -->
    <div class="fm-toolbar">
      <div
        v-if="switchable"
        class="fm-toolbar__scope"
      >
        <el-radio-group
          v-model="currentScope"
          size="small"
          @change="onScopeSwitch"
        >
          <el-radio-button value="PROCESS_DEPLOY">
            服务部署目录
          </el-radio-button>
          <el-radio-button value="HOST">
            整台机器（从主目录开始）
          </el-radio-button>
        </el-radio-group>
      </div>

      <!--
        地址栏跳转 (2026-11-28) — 与 FileMoveCopyDialog 的跳转输入同款交互:
        输入/粘贴绝对路径, 回车或「跳转」按钮直达任意层级 (后端 GET /files/list
        本来就收任意绝对路径, PathGuard 全套校验兜底)。导航仍收口在 navigate(),
        高权限子树退出 / URL 回写 / 面包屑重算全部复用既有语义。
      -->
      <el-input
        ref="pathInputRef"
        v-model="pathInput"
        size="small"
        class="fm-toolbar__path"
        placeholder="输入或粘贴绝对路径，回车跳转"
        :prefix-icon="Link"
        @keydown.enter.prevent="jumpToPath"
        @focus="onPathFocus"
      >
        <template #append>
          <el-button @click="jumpToPath">
            跳转
          </el-button>
        </template>
      </el-input>

      <!--
        面包屑: 逐级可点, 当前级不高亮. 位置在工具栏第二行 (CSS order + flex-basis, 见样式).
        V13.5.1: 列表加载失败 (如 30_111 撞墙提示条) 时**必须照常显示** ——
        这是用户"不想提权、换个地方去"的唯一导航, 靠 list 响应渲染就会在失败态消失,
        把用户困死在中转页. 兜底: 从 currentPath 逐级拼出.
      -->
      <el-breadcrumb
        v-if="crumbs.length"
        class="fm-toolbar__crumbs"
        separator="/"
      >
        <el-breadcrumb-item
          v-for="(crumb, i) in crumbs"
          :key="crumb.path"
        >
          <!-- 当前级是纯文本不可点 — "能点的是前面的层级", 比全可点更易读 -->
          <el-link
            v-if="i < crumbs.length - 1"
            underline="hover"
            type="info"
            @click="navigate(crumb.path)"
          >
            {{ crumb.label }}
          </el-link>
          <span
            v-else
            class="fm-crumbs__current"
          >{{ crumb.label }}</span>
        </el-breadcrumb-item>
      </el-breadcrumb>

      <div class="fm-toolbar__actions">
        <el-input
          v-model="nameFilter"
          size="small"
          clearable
          placeholder="按名称模糊搜索当前目录"
          class="fm-toolbar__filter"
          :prefix-icon="Search"
        />
        <el-tooltip
          content="返回上一级目录"
          placement="top"
        >
          <span>
            <el-button
              size="small"
              :icon="Top"
              :disabled="!canGoUp"
              @click="goUp"
            >
              上级
            </el-button>
          </span>
        </el-tooltip>
        <el-button
          size="small"
          :icon="Refresh"
          :loading="loading"
          @click="reload"
        >
          刷新
        </el-button>
        <el-button
          size="small"
          :icon="FolderAdd"
          @click="onMkdir"
        >
          新建文件夹
        </el-button>
        <el-button
          size="small"
          type="primary"
          :icon="Upload"
          @click="uploadVisible = true"
        >
          上传文件
        </el-button>
        <el-tooltip
          content="打开这台机器的远程终端（同一账号），跑 find / sudo 等文件管理做不了的操作"
          placement="bottom"
        >
          <el-button
            size="small"
            :icon="Monitor"
            @click="goTerminal"
          >
            终端
          </el-button>
        </el-tooltip>
      </div>
    </div>

    <!-- ========== 文件列表 ========== -->
    <!--
      大目录渲染保护 (2026-10-28): 1232 行实测 TTFB 后仅渲染就卡 2s+ ——
      行内 el-dropdown 默认 persistent=true, 每行菜单(+7 个 item + popper)
      未打开也在挂载, 全量 1232 行 ≈ 2.5 万组件实例. 因此:
      ① 表格只挂当前页 (pagedEntries, 每页 PAGE_SIZE 条);
      ② 行内 dropdown/tooltip 全部 persistent=false, 内容首次打开才渲染.
      条目数 ≤ 单页上限时分页条不显示, 小目录观感与原来完全一致.
    -->
    <el-table
      v-loading="loading"
      :data="pagedEntries"
      row-key="path"
      size="small"
      class="fm-table"
      empty-text="此目录为空"
    >
      <el-table-column
        label="名称"
        min-width="260"
      >
        <template #default="{ row }">
          <span class="fm-name">
            <el-icon
              class="fm-name__icon"
              :class="rowClass(row as FileEntry)"
            >
              <Folder v-if="isDisplayDirectory(row as FileEntry)" />
              <Document v-else />
            </el-icon>
            <el-link
              :underline="false"
              class="fm-name__link"
              @click="onNameClick(row as FileEntry)"
            >
              {{ row.name }}
            </el-link>
            <el-tag
              v-if="row.symbolicLink"
              size="small"
              type="info"
            >
              软链
            </el-tag>
          </span>
        </template>
      </el-table-column>
      <el-table-column
        label="大小"
        width="100"
      >
        <template #default="{ row }">
          {{ isDisplayDirectory(row as FileEntry) ? '—' : formatFileSize((row as FileEntry).size) }}
        </template>
      </el-table-column>
      <el-table-column
        label="权限"
        width="120"
      >
        <template #default="{ row }">
          <code class="fm-perm">{{ row.permissions }}</code>
        </template>
      </el-table-column>
      <el-table-column
        label="属主 / 属组"
        width="150"
      >
        <template #default="{ row }">
          {{ (row as FileEntry).owner || '—' }} : {{ (row as FileEntry).group || '—' }}
        </template>
      </el-table-column>
      <el-table-column
        label="修改时间"
        width="170"
      >
        <template #default="{ row }">
          <el-tooltip
            :content="formatUtc((row as FileEntry).modifyTime, settings.timezone)"
            :persistent="false"
            placement="top"
          >
            <span>{{ fromNow((row as FileEntry).modifyTime) }}</span>
          </el-tooltip>
        </template>
      </el-table-column>
      <el-table-column
        label="操作"
        width="150"
        fixed="right"
      >
        <template #default="{ row }">
          <div class="fm-actions">
            <!-- 下载 (文件) / 打开由点名字完成 (目录) -->
            <template v-if="!isDisplayDirectory(row as FileEntry)">
              <span v-if="!row.readable">
                <el-tooltip
                  content="当前账号没有读取权限（按 POSIX 权限判定）；如账号具备 sudo，可在「更多」菜单里使用「高权限预览 / 高权限编辑」"
                  :persistent="false"
                >
                  <el-button
                    link
                    type="primary"
                    size="small"
                    disabled
                  >
                    下载
                  </el-button>
                </el-tooltip>
              </span>
              <el-button
                v-else
                link
                type="primary"
                size="small"
                @click="download(row as FileEntry)"
              >
                下载
              </el-button>
            </template>
            <!--
              「更多」永远可点, 各条目按自身需要的能力逐项置灰。
              以前是"没有写权限就把整个菜单藏起来" —— 但复制只要求**源可读**, 隐藏式门控会让
              它天然不可用; 而且"入口消失了"没法解释原因, 用户只会以为这功能没做。
            -->
            <el-dropdown
              trigger="click"
              :persistent="false"
              @command="(cmd: string) => onRowAction(cmd, row as FileEntry)"
            >
              <el-button
                link
                type="primary"
                size="small"
              >
                更多
              </el-button>
              <template #dropdown>
                <el-dropdown-menu>
                  <el-dropdown-item
                    v-if="!isDisplayDirectory(row as FileEntry)"
                    command="preview"
                    :disabled="!row.readable"
                  >
                    预览
                  </el-dropdown-item>
                  <el-dropdown-item
                    v-if="!isDisplayDirectory(row as FileEntry)"
                    command="edit"
                    :disabled="!row.writable"
                  >
                    在线编辑
                  </el-dropdown-item>
                  <!--
                    高权限预览 / 编辑 (V13.5) — 与上面两项并列, 但走 sudo (root 身份).
                    置灰只看账号类型 (与后端 30_125 同口径), 不看该文件的 POSIX 权限 ——
                    高权限通道存在的意义就是"登录账号读不了也能读".
                  -->
                  <el-dropdown-item
                    v-if="!isDisplayDirectory(row as FileEntry)"
                    command="sudo-preview"
                    :disabled="!sudoCapable"
                  >
                    高权限预览
                  </el-dropdown-item>
                  <el-dropdown-item
                    v-if="!isDisplayDirectory(row as FileEntry)"
                    command="sudo-edit"
                    :disabled="!sudoCapable"
                  >
                    高权限编辑
                  </el-dropdown-item>
                  <!--
                    高权限浏览 (V13.5.1) — 目录版提权入口, 取代原面板级开关:
                    以 root 列出该目录并进入高权限浏览会话 (子树内点文件名自动走高权限).
                  -->
                  <el-dropdown-item
                    v-if="isDisplayDirectory(row as FileEntry)"
                    command="sudo-browse"
                    :disabled="!sudoCapable"
                  >
                    高权限浏览
                  </el-dropdown-item>
                  <el-dropdown-item
                    command="copy"
                    :disabled="!row.readable"
                  >
                    复制到…
                  </el-dropdown-item>
                  <el-dropdown-item
                    command="move"
                    :disabled="!row.writable"
                  >
                    移动到…
                  </el-dropdown-item>
                  <el-dropdown-item
                    command="rename"
                    :disabled="!row.writable"
                  >
                    重命名
                  </el-dropdown-item>
                  <el-dropdown-item
                    command="chmod"
                    :disabled="!row.writable"
                  >
                    修改权限
                  </el-dropdown-item>
                  <el-dropdown-item
                    command="delete"
                    divided
                    :disabled="!row.writable"
                  >
                    <span class="fm-danger">删除</span>
                  </el-dropdown-item>
                  <!--
                    置灰原因写在这里而不是 tooltip: disabled 的 el-dropdown-item 不会派发鼠标事件,
                    el-tooltip 根本挂不上去
                  -->
                  <el-dropdown-item
                    v-if="!row.readable || !row.writable || !sudoCapable"
                    disabled
                    divided
                  >
                    <span class="fm-menu-note">{{ permissionNote(row as FileEntry) }}</span>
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

    <!-- 分页: 对齐全站统一格式 (layout/page-sizes/.pagination 通用样式, 默认 size 10)。
         客户端筛选先于分页, 搜索仍作用于全量; 换目录/筛选回第 1 页 -->
    <div class="pagination">
      <el-pagination
        v-model:current-page="page.current"
        v-model:page-size="page.size"
        :total="filteredEntries.length"
        :page-sizes="[10, 20, 50, 100]"
        layout="total, sizes, prev, pager, next"
        @size-change="page.current = 1"
      />
    </div>

    <!-- ========== 对话框群 ========== -->
    <PreviewModeDialog
      v-model="previewChoiceVisible"
      :entry="previewChoiceEntry"
      :elevated="previewChoiceElevated"
      @choose="onPreviewChoose"
    />

    <FileEditorDialog
      v-model="editorVisible"
      :base="baseParams"
      :path="editorPath"
      :mode="editorMode"
      :elevated="editorElevated"
      @saved="reload"
      @request-download="p => downloadByPath(p)"
      @request-tail="p => openTail(p, editorElevated)"
    />

    <FileTailDialog
      v-model="tailVisible"
      :base="baseParams"
      :path="tailPath"
      :elevated="tailElevated"
      @request-download="p => downloadByPath(p)"
    />

    <FileChmodDialog
      v-model="chmodVisible"
      :base="baseParams"
      :entry="chmodTarget"
      @saved="reload"
    />

    <FileUploadDrawer
      v-model="uploadVisible"
      :base="baseParams"
      :target-dir="currentPath"
      @uploaded="reload"
    />

    <FileDeleteConfirmDialog
      v-model="deleteVisible"
      :base="baseParams"
      :target-path="deleteTarget?.path ?? ''"
      :target-name="deleteTarget?.name ?? ''"
      @deleted="reload"
    />

    <FileMoveCopyDialog
      v-model="moveCopyVisible"
      :base="baseParams"
      :entry="moveCopyTarget"
      :mode="moveCopyMode"
      @done="reload"
    />
  </div>
</template>

<script setup lang="ts">
import { computed, onMounted, reactive, ref, watch } from 'vue'
import { useRouter } from 'vue-router'
import { ElMessage, ElMessageBox, type InputInstance } from 'element-plus'
import { Document, Folder, FolderAdd, Link, Monitor, Refresh, Search, Top, Upload } from '@element-plus/icons-vue'
import {
  getFileScope,
  listFiles,
  getDownloadTicket,
  triggerTicketDownload,
  mkdirFile,
  renameFile,
  type FileEntry,
  type FileListResponse,
  type FileScopeParams,
  type FileScopeResponse,
  type ScopeKind
} from '@/api/file'
import { fileNameValidationError, formatFileSize, isDisplayDirectory } from '@/utils/fileFormat'
import { formatUtc, fromNow } from '@/utils/datetime'
import { canElevate, type AccountType } from '@/constants/enums'
import { FILE_CODE } from '@/constants/fileErrorCodes'
import { getAccount } from '@/api/account'
import { AppError } from '@/utils/errors'
import { useSettingsStore } from '@/stores/settings'
import { useErrorHandler } from '@/composables/useErrorHandler'
import EmptyState from '@/components/common/EmptyState.vue'
import FileEditorDialog from '@/components/business/FileEditorDialog.vue'
import FileTailDialog from '@/components/business/FileTailDialog.vue'
import PreviewModeDialog from '@/components/business/PreviewModeDialog.vue'
import FileChmodDialog from '@/components/business/FileChmodDialog.vue'
import FileUploadDrawer from '@/components/business/FileUploadDrawer.vue'
import FileDeleteConfirmDialog from '@/components/business/FileDeleteConfirmDialog.vue'
import FileMoveCopyDialog from '@/components/business/FileMoveCopyDialog.vue'

/**
 * 远端文件管理面板 (SPEC_FILE_MANAGEMENT) — 可嵌入使用的完整浏览器:
 * 地址栏 + 面包屑 + 列表 + 预览/编辑/下载/上传/新建/重命名/改权限/两阶段删除.
 *
 * 权限是远端真实权限 (登录账号身份), 服务端给出近似预判定 (readable/writable),
 * 前端据此置灰按钮 + tooltip 解释 — 避免点了才报错, 也说明判定局限 (§11.2.3).
 *
 * 无独立目录树: 地址栏直达 + 面包屑逐级跳转已覆盖导航; 主机入口允许上溯到 /,
 * 固定目录树反而表达不了"越界"语义 — 大目录场景配合筛选框 + 截断提示使用.
 */
const props = defineProps<{
  hostId: string
  accountId: string
  /** 初始入口类型 */
  scope: ScopeKind
  /** 服务入口 (PROCESS_DEPLOY) 时的纳管 id */
  scopeId?: string
  /** 初始路径 (深链 / 刷新还原); 缺省从入口根目录开始 */
  initialPath?: string
  /**
   * 深链直达文件名 (2026-09-10, process 详情页「查看启动日志」入口) —
   * 面板加载完成后自动以预览模式打开 initialPath (缺省 scope root) 下该文件。
   * 仅初始打开一次, 不参与后续导航。
   */
  initialFile?: string
  /** 允许在「服务部署目录 / 整台机器」之间切换 (服务详情页入口用) */
  switchable?: boolean
}>()

const emit = defineEmits<{
  /** 路径变化 — 父组件同步到 URL query, 刷新/分享不丢位置 (§11.2.2) */
  (e: 'path-change', path: string): void
  (e: 'scope-change', scope: ScopeKind): void
}>()

const settings = useSettingsStore()
const { handle } = useErrorHandler()
const router = useRouter()

const currentScope = ref<ScopeKind>(props.scope)
const scopeInfo = ref<FileScopeResponse | null>(null)
const list = ref<FileListResponse | null>(null)
const currentPath = ref('')
const loading = ref(false)
const nameFilter = ref('')

/**
 * 高权限浏览会话 (V13.5.1) — 取代原面板级"sudo 高权限"开关。
 *
 * 交互模型: sudo 是**针对特定目标的动作**, 不是持续的模式 ——
 * - 反应式入口: 浏览目录撞 30_111 → 就地提示条「以 sudo 高权限浏览」一键进入;
 * - 预知式入口: 目录行「更多」→「高权限浏览」;
 * - 会话绑定**进入时那条目录为根的子树**: 子树内继续 root 列表 / 点文件名自动走高权限,
 *   面包屑 / 上级 / 切 scope 跳出子树 → 自动退出 (elevatedBrowseRoot 置 null)。
 *
 * 作用范围刻意收窄 — 只改"看见"与"打开": 列表与点文件名打开以 root 执行;
 * 上传 / 下载 / 复制 / 移动 / 重命名 / 改权限 / 删除仍是登录账号身份,
 * 条目上的 readable / writable (按登录账号算) 照旧准确置灰。
 * 单文件提权另有「高权限预览 / 高权限编辑」两条无状态入口。
 */
const elevatedBrowseRoot = ref<string | null>(null)
/** 撞上 30_111 的目录 — 就地提示条提供一键高权限浏览 (成功进入后清空) */
const deniedDir = ref<string | null>(null)

/** 账号类型 — 驱动高权限入口是否可用 (只读一次, 与后端 30_125 同口径) */
const accountType = ref<AccountType | null>(null)
const sudoCapable = computed(() => canElevate(accountType.value))

/** path 是否位于高权限浏览会话的子树内 (根目录本身算在内) */
function isUnderElevatedRoot(path: string): boolean {
  const root = elevatedBrowseRoot.value
  return root != null && (path === root || path.startsWith(root + '/'))
}

const baseParams = computed<FileScopeParams>(() => ({
  hostId: props.hostId,
  accountId: props.accountId,
  scope: currentScope.value,
  scopeId: currentScope.value === 'PROCESS_DEPLOY' ? props.scopeId : undefined
}))

// 面包屑: 后端给逐级路径, 这里只算显示名 (最后一段; 根目录按入口语义显示).
// V13.5.1: 列表为 null (加载失败 / 撞墙提示条) 时从 currentPath 兜底拼接 —— 失败态也必须能导航.
const crumbs = computed(() => {
  const path = currentPath.value
  if (!path) return []
  const root = (list.value?.root ?? scopeInfo.value?.root ?? '').replace(/\/+$/, '')
  let levels = list.value?.breadcrumbs
    ?? ['/', ...path.split('/').filter(Boolean).map((_, i, arr) => '/' + arr.slice(0, i + 1).join('/'))]
  // 服务入口锁死部署目录 (PathGuard 30_114): 后端 breadcrumbs 恒以 "/" 开头,
  // 部署入口下那些祖先层级 (/、/home、…) 点了一定撞 30_114 — 直接不渲染。
  // 与 canGoUp 排除入口根是同一条语义的两半, 漏了这半就会出现"能点但点了报错"。
  if (currentScope.value === 'PROCESS_DEPLOY' && root) {
    levels = levels.filter((p) => {
      const norm = p.replace(/\/+$/, '')
      return norm === root || norm.startsWith(root + '/')
    })
  }
  return levels.map((p) => ({
    path: p,
    label: p === root
      ? (currentScope.value === 'PROCESS_DEPLOY' ? '部署目录' : p === '/' ? '/' : '主目录')
      : p.split('/').filter(Boolean).pop() ?? p
  }))
})

const scopeRoot = computed(() => list.value?.root ?? scopeInfo.value?.root ?? '')

/** 上级按钮: 根目录 / 入口根不可再上 (部署目录入口锁死, 上去必然 30114) */
const canGoUp = computed(() =>
  !!currentPath.value && currentPath.value !== '/' && currentPath.value !== scopeRoot.value
)

function goUp() {
  if (!canGoUp.value) return
  const segs = currentPath.value.split('/').filter(Boolean)
  segs.pop()
  void navigate('/' + segs.join('/'))
}

const filteredEntries = computed(() => {
  const kw = nameFilter.value.trim().toLowerCase()
  if (!kw) return list.value?.entries ?? []
  return (list.value?.entries ?? []).filter((e) => e.name.toLowerCase().includes(kw))
})

/**
 * 分页渲染 (2026-10-28) — 纯展示层切片, 不改数据获取:
 * el-table 一次性挂载上千行 (行内含 persistent 默认 true 的 dropdown) 会阻塞
 * 主线程秒级. 每页只挂 page.size 条; 筛选/换目录回到第 1 页.
 * 格式对齐全站列表页 (ProcessListView/HostListView 等): 默认 size 10 + 可选
 * [10,20,50,100] + layout "total, sizes, prev, pager, next" + .pagination 样式.
 */
const page = reactive({ current: 1, size: 10 })
const pagedEntries = computed(() => {
  const start = (page.current - 1) * page.size
  return filteredEntries.value.slice(start, start + page.size)
})
watch([nameFilter, list], () => {
  page.current = 1
})

function rowClass(entry: FileEntry): string {
  return isDisplayDirectory(entry) ? 'is-dir' : 'is-file'
}

// ---------- 加载 ----------

async function resolveScope(path?: string) {
  scopeInfo.value = await getFileScope({ ...baseParams.value })
  currentPath.value = path ?? scopeInfo.value.root
}

async function loadList() {
  loading.value = true
  deniedDir.value = null
  try {
    list.value = await listFiles({
      ...baseParams.value,
      path: currentPath.value,
      elevated: isUnderElevatedRoot(currentPath.value)
    })
    emit('path-change', currentPath.value)
  } catch (e) {
    // 任何失败都清旧列表 — currentPath 已指向新目录, 留着旧行会让"路径与内容"对不上。
    // 原先只清 30_111 一种; 地址栏手输路径后, 撞"不存在 / 越界 / 黑名单"是高频事件,
    // 同一条理由必须对全部错误码成立。面包屑有从 currentPath 兜底拼接的降级, 失败态仍可导航。
    list.value = null
    // 撞墙反应式: 浏览被 30_111 拒且账号可提权 → 就地提示条给一键重试, 不弹 toast.
    if (e instanceof AppError && e.code === FILE_CODE.PERMISSION_DENIED && sudoCapable.value) {
      deniedDir.value = currentPath.value
      return
    }
    handle(e)
  } finally {
    loading.value = false
  }
}

function reload() {
  return loadList()
}

onMounted(async () => {
  try {
    // 账号类型决定高权限入口是否可用 —— 与后端 30_125 同一判据 (后端每次请求还会再复核一次)
    await loadAccountType()
    await resolveScope(props.initialPath)
    await loadList()
    // 深链直达文件 (2026-09-10): 打开部署目录下指定文件的预览 (e.g. 调试启动日志)
    if (props.initialFile) {
      const base = currentPath.value.endsWith('/')
        ? currentPath.value.slice(0, -1)
        : currentPath.value
      openEditor(`${base}/${props.initialFile}`, 'view', false)
    }
  } catch (e) {
    handle(e)
  }
})

/** 拉账号类型 — 失败不阻断浏览 (高权限入口保守置灰即可) */
async function loadAccountType() {
  if (!props.accountId) return
  try {
    const account = await getAccount(props.accountId)
    accountType.value = account.accountType ?? null
  } catch {
    accountType.value = null
  }
}

// ---------- 导航 ----------

/** 跳到远程终端 — 同一 (主机, 账号) 开会话, 补齐文件管理做不了的 find / sudo 场景 */
function goTerminal() {
  router.push({
    path: '/terminal',
    query: { hostId: props.hostId, accountId: props.accountId }
  })
}

async function navigate(path: string) {
  // 跳出高权限子树 → 会话自动结束; 子树内 (含根本身) → 保持
  if (!isUnderElevatedRoot(path)) elevatedBrowseRoot.value = null
  currentPath.value = path
  nameFilter.value = ''
  await loadList()
}

// ---------- 地址栏 (2026-11-28) ----------

/**
 * 地址栏草稿 — 单向跟随 currentPath: 任何来源的导航 (面包屑/上级/点目录名/跳转)
 * 都会同步进来; 编辑只改草稿, 回车或「跳转」按钮才提交。
 */
const pathInputRef = ref<InputInstance>()
const pathInput = ref('')
watch(currentPath, (p) => { pathInput.value = p }, { immediate: true })

/** 聚焦全选 — 地址栏惯例, 粘贴覆盖一步到位 */
function onPathFocus() {
  pathInputRef.value?.select()
}

/**
 * 地址栏跳转 — 口径与 FileMoveCopyDialog.jumpToPath 一致: 必须绝对路径
 * (后端 PathGuard 同样拒相对路径, 前端先拦给出更短的解释)。
 * 尾部多余斜杠先剥掉再提交, currentPath 与 URL query 保持规范形态。
 */
function jumpToPath() {
  const raw = pathInput.value.trim()
  if (!raw) return
  const target = raw.replace(/\/+$/, '') || '/'
  if (!target.startsWith('/')) {
    ElMessage.warning('请输入绝对路径（以 / 开头）')
    return
  }
  pathInput.value = target
  void navigate(target)
}

/** 进入高权限浏览会话 — 反应式提示条与「更多」菜单共用的入口 */
function browseElevated(path: string) {
  elevatedBrowseRoot.value = path
  deniedDir.value = null
  void navigate(path)
}

/** 手动退出高权限浏览 — 退出后以登录账号身份重拉当前目录 */
function exitElevatedBrowse() {
  elevatedBrowseRoot.value = null
  void loadList()
}

function onNameClick(entry: FileEntry) {
  if (isDisplayDirectory(entry)) {
    void navigate(entry.path)
  } else {
    // 点名字 = "看这个文件": 与「预览」同一入口 (先选看头/看尾),
    // 高权限子树内自动走 root 身份 (不然"进去也读不了"就没意义了)
    void openPreview(entry, isUnderElevatedRoot(entry.path))
  }
}

function onScopeSwitch() {
  // 只上报, 不自加载: FileManagerView 的 panelKey 含 scope, 切换即重挂本组件,
  // onMounted 会统一 resolveScope + loadList。这里若再自跑异步, 旧实例会在卸载后
  // 带着过期 props 迟到 — 切回 PROCESS_DEPLOY 时旧 props.scopeId 已被清成 undefined,
  // 幽灵请求打后端 30113, 弹出与真实状态无关的「路径不合法」误报。
  // (若未来有父组件不按 scope 重挂本面板, 需在切换处自行处理加载)
  emit('scope-change', currentScope.value)
}

// ---------- 下载 (一次性票据 → 浏览器原生下载槽) ----------

async function downloadByPath(path: string) {
  try {
    const t = await getDownloadTicket({ ...baseParams.value, path })
    triggerTicketDownload(t.ticket)
  } catch (e) {
    handle(e)
  }
}

function download(entry: FileEntry) {
  return downloadByPath(entry.path)
}

// ---------- 新建 / 重命名 ----------

async function onMkdir() {
  let name: string
  try {
    const r = await ElMessageBox.prompt(
      `将在 ${currentPath.value} 下新建文件夹`,
      '新建文件夹',
      {
        inputPlaceholder: '文件夹名称',
        inputValidator: (v: string) => fileNameValidationError(v) === true || (fileNameValidationError(v) as string),
        confirmButtonText: '创建',
        cancelButtonText: '取消'
      }
    )
    name = r.value.trim()
  } catch {
    return
  }
  try {
    await mkdirFile({ ...baseParams.value, parent: currentPath.value, name })
    ElMessage.success(`文件夹「${name}」已创建`)
    await loadList()
  } catch (e) {
    handle(e)
  }
}

async function onRename(entry: FileEntry) {
  let newName: string
  try {
    const r = await ElMessageBox.prompt(
      '重命名不会改变所在位置（不能移动到其他目录）',
      `重命名「${entry.name}」`,
      {
        inputValue: entry.name,
        inputValidator: (v: string) => {
          const err = fileNameValidationError(v)
          return err === true || (err as string)
        },
        confirmButtonText: '确定',
        cancelButtonText: '取消'
      }
    )
    newName = r.value.trim()
  } catch {
    return
  }
  try {
    await renameFile({ ...baseParams.value, path: entry.path, newName })
    ElMessage.success('已重命名')
    await loadList()
  } catch (e) {
    handle(e)
  }
}

// ---------- 行内更多操作 ----------

const editorVisible = ref(false)
const editorPath = ref<string | null>(null)
const editorMode = ref<'view' | 'edit'>('view')
/** 本次打开是否走 sudo 高权限通道 — 与 editorPath / editorMode 同一次快照, 不随后续开关变化 */
const editorElevated = ref(false)
/** 大日志末尾快照 (PROPOSAL_FILE_TAIL §9) — 与 editor 三态同一次快照 */
const tailVisible = ref(false)
const tailPath = ref<string | null>(null)
const tailElevated = ref(false)
const chmodVisible = ref(false)
const chmodTarget = ref<FileEntry | null>(null)
const uploadVisible = ref(false)
const deleteVisible = ref(false)
const deleteTarget = ref<FileEntry | null>(null)
const moveCopyVisible = ref(false)
const moveCopyTarget = ref<FileEntry | null>(null)
const moveCopyMode = ref<'copy' | 'move'>('copy')

function openEditor(path: string, mode: 'view' | 'edit', elevated: boolean) {
  editorPath.value = path
  editorMode.value = mode
  editorElevated.value = elevated
  editorVisible.value = true
}

/** 打开末尾快照 — 预览选择框与 FileEditorDialog 截断告警共用这一个入口 */
function openTail(path: string, elevated: boolean) {
  tailPath.value = path
  tailElevated.value = elevated
  tailVisible.value = true
}

/** 预览方式选择对话框 (V13.6) — 三个入口 (预览/高权限预览/点文件名) 共用同一份快照 */
const previewChoiceVisible = ref(false)
const previewChoiceEntry = ref<FileEntry | null>(null)
const previewChoiceElevated = ref(false)

/**
 * 预览入口 — 先选「看末尾还是看开头」(V13.6, PreviewModeDialog)。
 *
 * 不做日志特判: 任何文本文件都可能有两种读法 (日志该看尾, 大 dump 该看头),
 * 靠扩展名猜必错一半 — 让用户选。推荐/回车默认/文案都在对话框组件里。
 */
function openPreview(entry: FileEntry, elevated: boolean) {
  previewChoiceEntry.value = entry
  previewChoiceElevated.value = elevated
  previewChoiceVisible.value = true
}

/** 卡片/回车选择后 — head 走老预览, tail 走末尾快照 (elevated 沿用本次打开身份) */
function onPreviewChoose(mode: 'head' | 'tail') {
  const entry = previewChoiceEntry.value
  previewChoiceVisible.value = false
  if (!entry) return
  if (mode === 'tail') openTail(entry.path, previewChoiceElevated.value)
  else openEditor(entry.path, 'view', previewChoiceElevated.value)
}

function onRowAction(cmd: string, entry: FileEntry) {
  switch (cmd) {
    case 'preview':
      void openPreview(entry, isUnderElevatedRoot(entry.path))
      break
    case 'edit':
      openEditor(entry.path, 'edit', isUnderElevatedRoot(entry.path))
      break
    // 单文件提权入口: 无状态按次提权, "看得见但动不了"的文件随时可用 (高权限通道存在的意义)
    case 'sudo-preview':
      void openPreview(entry, true)
      break
    case 'sudo-edit':
      openEditor(entry.path, 'edit', true)
      break
    // 目录版提权入口 (V13.5.1): 进入以 root 列表的高权限浏览会话
    case 'sudo-browse':
      browseElevated(entry.path)
      break
    case 'copy':
    case 'move':
      moveCopyTarget.value = entry
      moveCopyMode.value = cmd === 'copy' ? 'copy' : 'move'
      moveCopyVisible.value = true
      break
    case 'rename':
      void onRename(entry)
      break
    case 'chmod':
      chmodTarget.value = entry
      chmodVisible.value = true
      break
    case 'delete':
      deleteTarget.value = entry
      deleteVisible.value = true
      break
  }
}

/**
 * 「更多」菜单底部那行"为什么置灰"。
 * <p>
 * 为什么不用 tooltip: disabled 的 el-dropdown-item 不派发鼠标事件, el-tooltip 挂不上去 ——
 * 所以原因必须落在菜单里的一行文字上. 判定口径与后端一致 (POSIX 近似, 未考虑 ACL / SELinux),
 * 且**只解释不阻断**: 真实结论永远以服务端为准.
 * <p>
 * V13.5: 追加"账号无 sudo 所以高权限入口不可用"这一条 —— 它和 POSIX 权限是两回事
 * (一个文件的权限再宽, NORMAL 账号也用不了高权限通道).
 */
function permissionNote(entry: FileEntry): string {
  const parts: string[] = []
  if (!entry.readable && !entry.writable) {
    parts.push('当前账号对该项无读 / 写权限，相关菜单已置灰')
  } else if (!entry.readable) {
    parts.push('当前账号对该项无读取权限，预览 / 复制 / 下载已置灰')
  } else if (!entry.writable) {
    parts.push('当前账号对该项无写权限，编辑 / 移动 / 改名 / 删除已置灰')
  }
  if (!sudoCapable.value) {
    parts.push(`该账号类型为 ${accountType.value ?? '未知'}，无 sudo/root 权限，「高权限预览 / 编辑 / 浏览」不可用`)
  }
  return parts.join('；')
}
</script>

<style scoped>
.fm-alert {
  margin-bottom: 10px;
}

/**
 * 两行排布 (2026-11-28 加地址栏): Row 1 = scope 切换 + 地址栏 + 筛选/操作,
 * 地址栏 flex:1 吃掉剩余宽度 (长路径靠输入框内横向滚动, 行高恒定);
 * Row 2 = 面包屑 (order 2 + flex-basis 100% 独占整行) —— 深路径整行折行,
 * 不再挤压操作按钮, 且编辑地址时面包屑仍可见 (方位参照)。
 */
.fm-toolbar {
  display: flex;
  flex-wrap: wrap;
  align-items: center;
  gap: 12px;
  margin-bottom: 10px;
}

/** 地址栏: 与 FileMoveCopyDialog 的跳转输入同款交互 */
.fm-toolbar__path {
  flex: 1;
  min-width: 240px;
}

.fm-toolbar__scope {
  flex-shrink: 0;
}

/** 高权限横幅 / 提示条: 文案与按钮同行, 两端对齐 */
.fm-elevated-bar {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 12px;
  width: 100%;
}

/** 面包屑第二行: order 2 排到操作按钮之后 + 独占整行, 折行只发生在自己身上 */
.fm-toolbar__crumbs {
  order: 2;
  flex-basis: 100%;
  line-height: 1.6;
}

/* 当前级: 纯文本加粗, 与可点的前级形成对比 —— "能点的是前面的层级" */
.fm-crumbs__current {
  font-size: 13px;
  font-weight: 600;
  color: var(--el-text-color-primary);
}

/* 不用 margin-left:auto: auto 边距会先于 flex-grow 吸走剩余空间, 地址栏的 flex:1 就失效了;
   靠地址栏 flex:1 撑开, 操作簇自然靠右 */
.fm-toolbar__actions {
  display: flex;
  align-items: center;
  gap: 8px;
}

.fm-toolbar__filter {
  width: 180px;
}

.fm-table {
  width: 100%;
}

.fm-name {
  display: inline-flex;
  align-items: center;
  gap: 6px;
}

.fm-name__icon.is-dir {
  color: var(--el-color-warning);
}

.fm-name__icon.is-file {
  color: var(--el-color-info);
}

.fm-name__link {
  word-break: break-all;
}

.fm-perm {
  font-family: monospace;
  color: var(--el-text-color-secondary);
}

.fm-actions {
  display: inline-flex;
  align-items: center;
  gap: 4px;
}

.fm-danger {
  color: var(--el-color-danger);
}

.fm-menu-note {
  color: var(--el-text-color-secondary);
  font-size: 12px;
  line-height: 1.5;
  white-space: normal;
}
</style>
