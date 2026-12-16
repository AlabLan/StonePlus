/**
 * 业务错误码 → 面向用户的友好文案.
 *
 * <p>大多数码后端 message 已足够, 这里只覆盖"用户能行动"的少数码.
 * 不在表的码 → 走后端 message → fallback 兜底.
 * <p><b>例外</b>: 文件域 30_11x 打开 {@link ResultCodeMeta.preferMessage} ——
 * 后端 message 是三要素文案 (账号 + 动词 + 路径 + 远端原因, SPEC_FILE_MANAGEMENT §5.1),
 * 比这里的固定文案更有信息量, 固定文案只留 hint 做第二行引导、message 为空时兜底.
 *
 * <p>后端码定义见 {@code io.github.alablan.stoneplus.common.response.ResultCode}.
 */

/**
 * 友好文案配置.
 *
 * - {@link friendly}: 必填, 简短文案, 第一行.
 * - {@link hint}: 可选, 引导用户下一步操作, 拼到第二行.
 * - {@link preferMessage}: 可选, true 时后端 message 优先做第一行 (friendly 退为兜底).
 * - {@link dynamicHint}: 可选, 按后端 message 内容动态生成 hint ——
 *   同一个码在不同目标 (文件 vs 目录) 下的下一步操作不同时使用 (30111 实证).
 */
export interface ResultCodeMeta {
  friendly: string
  hint?: string
  preferMessage?: boolean
  dynamicHint?: (message: string) => string
}

/**
 * 已知码 → 文案. key = {@link ResultCode} 的 int 值 (去掉下划线).
 *
 * <p>保持按 1xxxx (通用) / 3xxxx (主机/SSH) 分组, 与后端 {@code ResultCode} 一一对应.
 */
export const RESULT_CODE_META: Record<number, ResultCodeMeta> = {
  // ============ 1xxxx 通用 ============
  // 10002 复用于两种场景 (后端 ResultCode.UNAUTHORIZED 防枚举):
  //   会话过期/未带 token (message='未登录或登录已过期') vs 登录失败 (message='用户名或密码错误').
  // 后端 message 已区分且自解释, preferMessage 直出; 登录失败不再附"会话过期"误导 hint.
  [10002]: {
    friendly: '请先登录',
    hint: '会话已过期或未登录, 请刷新页面重新登录',
    preferMessage: true,
    dynamicHint: (message) =>
      message.includes('密码') ? '' : '请刷新页面重新登录'
  },
  [10003]: { friendly: '当前角色暂未包含此功能', hint: '如需使用请联系管理员开通' },
  [10004]: { friendly: '资源不存在', hint: '可能已被删除, 请刷新后重试' },
  [10008]: { friendly: '请求过于频繁', hint: '请稍候片刻再试' },
  // ============ 3xxxx 主机 / SSH ============
  [30001]: { friendly: '主机 IP 已存在', hint: '请确认是否重复录入' },
  [30011]: { friendly: '该机器上已存在同名账号' },
  [30012]: { friendly: '账号类型必填' },
  [30020]: {
    friendly: '当前主机没有可执行特权操作的账号',
    hint: '请先添加一个 Root / 免密 Sudo 账号'
  },
  [30031]: { friendly: 'Excel 文件无效或无数据', hint: '请按模板填写后重新上传' },
  [30041]: { friendly: '标签名称已存在' },
  [30051]: {
    friendly: '该任务不可重试',
    hint: '仅失败状态且未达最大重试次数的任务可重试'
  },
  [30052]: {
    friendly: '该任务不可取消',
    hint: '仅运行中或等待中的任务可取消'
  },
  [30055]: { friendly: '任务配置无效' },
  [30100]: { friendly: 'SSH 连接失败', hint: '请检查主机 IP / 端口 / 网络连通性' },
  [30101]: { friendly: 'SSH 认证失败', hint: '请检查账号密码是否正确' },
  [30102]: { friendly: 'SSH 操作超时', hint: '请稍后重试或检查网络' },
  [30104]: { friendly: '主机权限不足', hint: '请使用具备更高权限的账号' },
  [30200]: { friendly: '密码解密失败', hint: '请联系管理员检查密钥配置' },
  // ============ 30_11x 文件管理 ============
  // preferMessage: 后端三要素文案优先 (见文件头例外说明)
  [30110]: { friendly: '文件或目录不存在', hint: '可能已被删除或移动, 请刷新后重试', preferMessage: true },
  [30111]: {
    friendly: '权限不足',
    hint: '当前账号对该目标没有操作权限；如账号具备 sudo，目录浏览可打开工具栏的「sudo 高权限」开关，文件可用「更多」里的高权限预览 / 高权限编辑',
    preferMessage: true,
    // 后端 message 的动词区分目标类型: "无法遍历" = 目录 (浏览被挡), 其余 = 文件操作.
    // 引导必须指向真实存在的入口 (V13.5): 目录靠工具栏开关, 文件靠「更多」菜单两项.
    dynamicHint: (message) => {
      if (message.includes('遍历')) {
        // 目录浏览被 30_111 拒: 有 sudo 的账号已被面板的就地提示条拦截 (不弹本 toast),
        // 走到这里的多半是无 sudo 账号 — 措辞必须对两种情况都成立
        return '账号具备 sudo 时，可在页面提示条中一键「以 sudo 高权限浏览」；无 sudo 时请通过远程终端处理'
      }
      return '当前账号对该文件没有操作权限；如账号具备 sudo，可在「更多」菜单里使用「高权限预览 / 高权限编辑」'
    }
  },
  [30112]: { friendly: '文件操作失败', hint: '请稍后重试, 若持续失败请检查远端主机状态', preferMessage: true },
  [30113]: { friendly: '路径不合法', hint: '请检查路径拼写, 不支持 .. 之类的相对写法', preferMessage: true },
  [30114]: {
    friendly: '路径超出允许范围',
    hint: '服务部署目录入口已锁死, 软链指向目录外时会被拦截; 如需全盘浏览请从 SSH 账号入口进入',
    preferMessage: true
  },
  [30115]: { friendly: '同名文件或目录已存在', hint: '换一个名称, 或确认后选择覆盖', preferMessage: true },
  [30116]: { friendly: '这是二进制文件, 无法在线查看/编辑', hint: '可下载后使用本地工具打开', preferMessage: true },
  [30117]: {
    friendly: '无法判断此文件是否为文本文件',
    hint: '为避免损坏文件已阻止在线编辑; 可下载后本地处理',
    preferMessage: true
  },
  [30118]: {
    friendly: '文件自打开后已被修改',
    hint: '保存被中止以避免覆盖他人的改动; 可选择放弃改动查看最新版本, 或保留为本地草稿',
    preferMessage: true
  },
  [30119]: {
    friendly: '文件过大',
    hint: '请压缩拆分后重试, 或改用远程终端 / 专业传输工具处理',
    preferMessage: true
  },
  [30120]: { friendly: '待删除内容过多', hint: '请通过远程终端处理', preferMessage: true },
  [30121]: { friendly: '删除确认词不正确', hint: '请按提示输入确认词后再执行', preferMessage: true },
  [30122]: { friendly: '远端磁盘空间不足', hint: '请清理远端主机磁盘后重试', preferMessage: true },
  [30123]: { friendly: '远端主机不支持此操作', hint: '可能未启用 SFTP 服务, 请联系管理员确认', preferMessage: true },
  [30124]: {
    friendly: '无法确定入口根目录',
    hint: '账号主目录解析失败, 已从根目录开始浏览',
    preferMessage: true
  },
  // ============ 30_14x 文件分发 ============
  // 后端错误文案均为三要素点名式 (哪一行 / 哪台主机 / 什么问题), 一律 preferMessage
  [30140]: { friendly: '分发任务不存在', hint: '可能已被删除, 请刷新列表', preferMessage: true },
  [30141]: { friendly: '当前状态不允许此操作', hint: '请刷新后查看任务最新状态', preferMessage: true },
  [30142]: { friendly: 'Excel 文件无效', hint: '请从功能页下载最新模板填写后重试', preferMessage: true },
  [30143]: { friendly: '请先完成预检再提交执行', hint: '在草稿页点击「预检」, 预检结束后即可提交', preferMessage: true },
  [30144]: { friendly: '没有可执行的行', hint: '请修正或删除无效行后重新上传 Excel', preferMessage: true },
  [30145]: { friendly: '分发行不存在', hint: '任务可能已被重新上传覆盖, 请刷新后重试', preferMessage: true },
  // ============ 30_16x 服务发版 (SPEC_RELEASE_ROLLBACK) ============
  // 后端 message 多带动态上下文 (在途单号 / 拦截原因 / 漂移行摘要), 一律 preferMessage
  [30160]: { friendly: '制品不存在', hint: '可能已被删除, 请刷新后重试', preferMessage: true },
  [30161]: { friendly: '同服务集版本号已存在', hint: '换一个版本号, 或确认该版本是否已登记过', preferMessage: true },
  [30162]: { friendly: '制品仍在使用, 无法删除', hint: '有在途发布单引用它, 或它仍是某些实例的当前版本', preferMessage: true },
  [30163]: { friendly: '该服务集已有在途发布单', hint: '同一服务集同时只允许一张在途发布单, 待其完成或取消后再发', preferMessage: true },
  [30164]: { friendly: '发布单状态不允许该操作', hint: '请刷新后查看发布单最新状态', preferMessage: true },
  [30165]: { friendly: '发版范围为空', hint: '所选范围内没有可用实例 (已停用或不存在的会被排除)', preferMessage: true },
  [30166]: { friendly: '发版范围非法', hint: '范围不能跨服务集、不能含已停用实例且不能超出台数上限', preferMessage: true },
  [30167]: { friendly: '实况已变化, 请重新探测', hint: '远端文件与探测结果已不一致, 请回到「落位与解析」重新探测后再生成发布单', preferMessage: true },
  [30168]: { friendly: '没有可回滚的实例', hint: '范围内没有任何可回滚行 (无制品来源也无备份)', preferMessage: true },
  [30169]: { friendly: '批次状态不允许该操作', hint: '请刷新后查看批次最新状态', preferMessage: true },
  [30170]: { friendly: '存量制品无文件, 不能用于发版', hint: '该版本是存量登记 (平台无制品文件), 请上传制品后再发版', preferMessage: true },
  // ============ 30_07x/30_08x 进程纳管 ============
  [30087]: {
    friendly: '部署路径不可修改',
    hint: '部署路径是实例身份的一部分; 如需迁移目录, 请删除本实例后重新纳管'
  },
  [30088]: {
    friendly: '部署路径已被占用',
    hint: '该主机该账号下已有服务纳管了此部署路径; 请更换路径, 或先删除占用它的实例'
  },
  // ============ 4xxxx 用户 / RBAC ============
  [40000]: { friendly: '用户不存在' },
  [40001]: { friendly: '用户名已存在', hint: '请换一个用户名' },
  [40002]: { friendly: '邮箱已被注册', hint: '请换一个邮箱' },
  [40003]: { friendly: '手机号已被注册', hint: '请换一个手机号' },
  [40010]: { friendly: '用户名格式不合法', hint: '以字母开头, 4-20 位字母数字下划线短横线' },
  [40011]: {
    friendly: '密码强度不足',
    hint: '至少 8 位, 必须同时包含字母和数字'
  },
  [40012]: { friendly: '邮箱格式不合法' },
  [40013]: { friendly: '手机号格式不合法' },
  [40020]: { friendly: '该用户不处于待审核状态', hint: '可能已被审批或锁定' },
  [40021]: { friendly: '不能批准为管理员角色', hint: '请移除管理员角色后重试' },
  [40022]: { friendly: '不能锁定自己的账号' },
  [40023]: { friendly: '不能强制下线自己' },
  // 40024/40025 已随后端角色 v3（绑定统一走 g 行, 自杀保护迁 43_044）退役, 不再映射
  [40040]: { friendly: '原密码错误', hint: '请重新输入当前密码' }
}

export const DEFAULT_ERROR_FALLBACK = '请求失败, 请稍后重试'

export interface ErrorInput {
  code?: number | null
  message?: string | null
}

/**
 * 把 {@link ErrorInput} 格式化为最终展示给用户的消息.
 *
 * <p>优先级:
 * <ol>
 *   <li>已知码且<b>未</b>开 {@code preferMessage} → canned {@code friendly} (+hint)</li>
 *   <li>已知码开了 {@code preferMessage} (文件域 30_11x) → 后端 message 优先 (+hint),
 *       message 为空 / 空白时退回 {@code friendly} (+hint)</li>
 *   <li>未知码 → 后端 message → {@code fallback}</li>
 * </ol>
 *
 * <p>有 {@code hint} 时换行合并 (Element Plus 支持 {@code \n}); 有 {@code dynamicHint}
 * 时按后端 message 动态生成 (message 为空时退回静态 {@code hint}).
 * 空白 message 一律视为空 (trim).
 *
 * @param input    错误信息 (AppError / 后端 Result / 任意 Error 抽取出的 code+message)
 * @param fallback 所有信息都为空时的兜底文案
 */
export function formatErrorMessage(
  input: ErrorInput | null | undefined,
  fallback: string = DEFAULT_ERROR_FALLBACK
): string {
  if (!input) return fallback
  const meta = input.code != null ? RESULT_CODE_META[input.code] : undefined
  if (meta) {
    const msg = input.message?.trim()
    const hint = msg && meta.dynamicHint ? meta.dynamicHint(msg) : meta.hint
    if (meta.preferMessage && msg) {
      return hint ? `${msg}\n${hint}` : msg
    }
    return hint ? `${meta.friendly}\n${hint}` : meta.friendly
  }
  const msg = input.message?.trim()
  return msg || fallback
}