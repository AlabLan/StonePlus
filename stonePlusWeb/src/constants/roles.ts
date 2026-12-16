import type { TagProps } from 'element-plus'

/** Element Plus Tag type 联合 (与 constants/enums.ts 私人定义同源). */
type TagType = NonNullable<TagProps['type']>

/**
 * 预设角色展示元数据 (角色体系 v3, SPEC_PERMISSION_SYSTEM §0.2 V1/V2).
 *
 * <p><b>镜像后端 {@code BuiltinRoles.PRESET}</b> — 仅作展示投影 (名称/徽标),
 * 授权与继承的权威数据一律走 {@code /admin/permission/roles} 接口现拉;
 * 自定义角色与后端未知名一律 fallback 显示原始 code, 绝不伪造展示名.
 *
 * <p>两层模型:
 * <ul>
 *   <li>ADMIN — 唯一超管 (通配授权, 不可删/不可改/授权与继承链全部锁定)</li>
 *   <li>预设 11 角色与自定义角色同层 (builtin=1 仅防删 + 「预置」徽标, 授权可编辑)</li>
 * </ul>
 */

/** 超管角色码 — 唯一特殊角色, 前后端共享的硬编码锚点. */
export const ADMIN_ROLE_CODE = 'ADMIN'

/** 高危预设角色 — 含批量改密等高敏操作点, 卡片墙打「高危」徽标. */
export const HIGH_RISK_ROLE_CODES: ReadonlySet<string> = new Set(['OPS_OPERATOR'])

/** 涉敏预设角色 — 卡片墙打「涉敏」徽标 + 说明语 (不预挂岗位, 按需单独授予). */
export const SENSITIVE_ROLE_CODES: ReadonlySet<string> = new Set(['SENSITIVE_DATA'])

export interface PresetRoleMeta {
  /** 中文展示名 (镜像 BuiltinRoles.PRESET 的 name). */
  name: string
  /** 简短说明 (镜像 BuiltinRoles.PRESET 的 description; 卡片墙/下拉补充展示). */
  description: string
  /** el-tag 类型 — 仅视觉分组, 无权限语义. */
  tagType: TagType
}

export const PRESET_ROLE_META: Readonly<Record<string, PresetRoleMeta>> = {
  ADMIN: { name: '超管', description: '系统保底超级权限 (通配 *), 不可编辑', tagType: 'danger' },
  BASE: { name: '基础权限包', description: '工作台 + 个人资料/密码自助; 岗位角色统一继承本包', tagType: 'info' },
  OPS_READONLY: { name: '只读运维', description: '全模块只读查看 + 个人自助', tagType: 'info' },
  TERMINAL_OPERATOR: { name: '终端操作员', description: 'WebShell 远程终端', tagType: 'primary' },
  FILE_OPERATOR: { name: '文件操作员', description: '文件管理与文件分发', tagType: 'primary' },
  ASSET_OPERATOR: { name: '资产操作员', description: '主机资产维护与信息采集', tagType: 'primary' },
  ACCOUNT_OPERATOR: { name: '账号操作员', description: '主机账号维护与 SSH 校验', tagType: 'primary' },
  OPS_OPERATOR: { name: '运维操作员', description: '批量改密/密码延期 + 定时任务', tagType: 'warning' },
  SERVICE_OPERATOR: { name: '服务操作员', description: '进程与 systemd 纳管', tagType: 'primary' },
  TASK_OPERATOR: { name: '任务操作员', description: '异步任务查询与处置', tagType: 'primary' },
  FULL_OPERATOR: { name: '全岗位操作员', description: '8 个岗位角色授权并集', tagType: 'success' },
  SENSITIVE_DATA: {
    name: '涉敏数据',
    description: '账号导出/明文密码查看/API 文档; 不预挂任何岗位, 按需单独授予',
    tagType: 'danger'
  }
}

/** 角色码 → 展示名. 预设走 PRESET_ROLE_META, 自定义/未知返回原始 code. */
export function roleDisplayName(code: string): string {
  return PRESET_ROLE_META[code]?.name ?? code
}

/** 角色码 → tag 类型. 预设走 PRESET_ROLE_META, 自定义/未知 info 中性色. */
export function roleTagType(code: string): TagType {
  return PRESET_ROLE_META[code]?.tagType ?? 'info'
}

/** 是否超管角色 (授权/继承链编辑全部锁定). */
export function isAdminRole(code: string | null | undefined): boolean {
  return code === ADMIN_ROLE_CODE
}
