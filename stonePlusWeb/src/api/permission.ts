import { del, get, post, put } from '@/utils/request'
import { API } from '@/constants/api'

import type { components } from './schema'

type R<T> = { [K in keyof T]-?: T[K] }

/** 深度 Required — 本文件 VO 的嵌套数组元素也需要非可选 (纯显式投影, 不手写字段名). */
type RD<T> = T extends (...args: unknown[]) => unknown
  ? T
  : T extends Array<infer U>
    ? Array<RD<U>>
    : T extends object
      ? { [K in keyof T]-?: RD<T[K]> }
      : T

/**
 * 角色与授权管理 API — SPEC_PERMISSION_SYSTEM §5 (Phase 1-3 范围).
 * <p>类型默认从 schema.d.ts 派生 (pnpm gen:api); 定制手写类型仅两类:
 * <ul>
 *   <li><b>ConditionNode 语法树</b> — springdoc 把 Jackson 多态判别名错标成类名
 *       (Simple/Composite/FunctionCall), 运行时契约是 SIMPLE/COMPOSITE/FUNCTION
 *       (后端 {@code ConditionNode} Jackson EXISTING_PROPERTY);
 *       且 {@code Simple.value} 在 schema 退化为 {@code Record<string, never>}</li>
 *   <li><b>ctxOverride / ctxSnapshot</b> — {@code Map<String, Object>} 同上退化,
 *       手写 {@code Record<string, unknown>}</li>
 * </ul>
 * 全部端点类级 {@code admin:role:manage}.
 */

// ============== 基础视图类型 (schema 派生) ==============

/** 角色视图 — schema 派生 */
export type RoleVO = RD<components['schemas']['RoleVO']>

/** 权限点分组树节点 (含每点 PUBLISHED 授权概览) — schema 派生 */
export type CatalogTreeVO = RD<components['schemas']['CatalogTreeVO']>

/**
 * 角色授权集 (v3 SPEC §0.2 V5: 拆 own/inherited).
 * <ul>
 *   <li>{@code permCodes} — own 自有授权点, 草稿口径 (hasDraft=true 时为草稿优先)</li>
 *   <li>{@code inherited} — 继承授权点, <b>PUBLISHED 生效口径</b>
 *       (父链 BFS 闭包; putIfAbsent 标注最近来源 fromRoleCode/fromRoleName)</li>
 *   <li>{@code hasDraft} — 草稿区标记不变</li>
 * </ul>
 * schema 派生
 */
export type RoleGrantsVO = RD<components['schemas']['RoleGrantsVO']>

/** 继承授权点 (fromRole = 最近来源角色) — schema 派生 */
export type InheritedGrant = RD<components['schemas']['InheritedGrant']>

/** 角色父继承视图 (v3 SPEC §0.2 V6) — schema 派生 */
export type RoleParentsVO = RD<components['schemas']['RoleParentsVO']>

/** 父角色引用 (code + name) — schema 派生 */
export type ParentRole = RD<components['schemas']['ParentRole']>

/** 用户-角色绑定视图 (g 行直改直生效) — schema 派生 */
export type UserRolesVO = RD<components['schemas']['UserRolesVO']>

/** 创建角色请求 — schema 派生 */
export type RoleCreateRequest = components['schemas']['RoleCreateRequest']

/** 更新角色请求 (code 不可改; status: 0=禁用 / 1=启用, null 不改) — schema 派生 */
export type RoleUpdateRequest = components['schemas']['RoleUpdateRequest']

// ============== ABAC 条件语法树 (手写, 运行时契约) ==============

/** 比较算子白名单 (与后端 ConditionOperator 枚举同名). */
export type ConditionOperator =
  | 'EQ' | 'NE' | 'GT' | 'GE' | 'LT' | 'LE'
  | 'IN' | 'CONTAINS' | 'STARTS_WITH' | 'ENDS_WITH'

/** 条件函数 (与后端 ConditionFunctionKind 枚举同名). */
export type ConditionFunctionKind = 'IP_MATCH' | 'TIME_BETWEEN' | 'DATE_BETWEEN'

/** Simple.value 合法值域: String / Number / Boolean / List(前三种). */
export type ConditionValue = string | number | boolean | Array<string | number | boolean>

/** 属性二元比较节点. */
export interface ConditionSimple {
  type: 'SIMPLE'
  attr: string
  operator: ConditionOperator
  value: ConditionValue
}

/** AND/OR 组合节点. */
export interface ConditionComposite {
  type: 'COMPOSITE'
  logic: 'AND' | 'OR'
  children: ConditionNode[]
}

/** 函数调用节点 (a/b 为字符串字面量参数: CIDR / HH:mm[:ss] / ISO 日期). */
export interface ConditionFunctionCall {
  type: 'FUNCTION'
  function: ConditionFunctionKind
  attr: string
  a: string
  /** valueArgCount=1 的函数 (ipMatch) 不用 b */
  b?: string
}

/** ABAC 条件语法树节点 (condition_json 契约; 由结构化编辑器产出, 禁自由文本). */
export type ConditionNode = ConditionSimple | ConditionComposite | ConditionFunctionCall

// ============== 草稿 / 发布 / 快照 ==============

/** 草稿 vs 生效 diff — schema 派生; Item.conditionJson 判别字段 springdoc 生成有误, 替换为手写语法树 */
export type DraftDiffVO = Omit<RD<components['schemas']['DraftDiffVO']>, 'items'> & {
  items: DraftDiffItem[]
}
export type DraftDiffItem = Omit<RD<components['schemas']['Item']>, 'conditionJson'> & {
  conditionJson?: ConditionNode
}

/** 草稿策略行 — schema 派生但 conditionJson 替换为手写语法树类型 */
export type DraftPolicyLine = Omit<components['schemas']['DraftPolicyLine'], 'conditionJson'> & {
  conditionJson?: ConditionNode
}

/** 草稿写操作回执 — schema 派生 */
export type DraftStateVO = RD<components['schemas']['DraftStateVO']>

/** 发布回执 — schema 派生 */
export type PublishResultVO = RD<components['schemas']['PublishResultVO']>

/** 快照类型 (SPEC_POLICY_INSPECTOR PV12, V30 新增列; name 前缀硬猜已废). */
export type SnapshotKind = 'AUTO_PRE_PUBLISH' | 'PUBLISH_HEAD' | 'MANUAL'

/**
 * 快照视图 — schema 派生 + SPEC_POLICY_INSPECTOR §1.1 覆盖
 * (kind 收窄为字面量联合; description/operator 运行时可为 null — V30 列).
 */
export type SnapshotVO = Omit<RD<components['schemas']['SnapshotVO']>, 'kind' | 'operator' | 'description'> & {
  kind: SnapshotKind
  operator: string | null
  description: string | null
}

// ============== 仿真 / 反查 / ABAC 元数据 ==============

export type SimulateTargetType = 'USER' | 'ROLE'
export type PolicyScope = 'DRAFT' | 'PUBLISHED'

/** 正向仿真请求 — schema 派生 + ctxOverride 手写覆盖 */
export type SimulateRequest = Omit<components['schemas']['SimulateRequest'], 'ctxOverride'> & {
  targetType: SimulateTargetType
  scope: PolicyScope
  ctxOverride?: Record<string, unknown>
}

/** 正向仿真响应 — schema 派生 + ctxSnapshot 手写覆盖 */
export type SimulateResponse = Omit<RD<components['schemas']['SimulateResponse']>, 'ctxSnapshot'> & {
  ctxSnapshot: Record<string, unknown>
}

/** 权限反查响应 — schema 派生 */
export type EffectiveResponse = RD<components['schemas']['EffectiveResponse']>
export type EffectivePointVO = RD<components['schemas']['EffectivePointVO']>
export type EffectiveMatchedPolicy = RD<components['schemas']['EffectiveMatchedPolicy']>

/** ABAC 条件编辑器元数据 — schema 派生 */
export type AttributeMetadataVO = RD<components['schemas']['AttributeMetadataVO']>
export type AttributeMeta = RD<components['schemas']['AttributeMeta']>
export type FunctionMeta = RD<components['schemas']['FunctionMeta']>

// ============== 权限点目录 ==============

/** 权限点分组树 (含每点当前生效的 PUBLISHED 授权概览). */
export const getCatalog = () => get<CatalogTreeVO[]>(API.PERM_CATALOG)

// ============== 角色 CRUD ==============

/** 角色列表 (内置在前). */
export const listRoles = () => get<RoleVO[]>(API.PERM_ROLES)

/** 创建角色 (code 大写字母/数字/下划线, 2-64 位). */
export const createRole = (req: RoleCreateRequest) => post<RoleVO>(API.PERM_ROLES, req)

/** 更新角色 (builtin 拒改 code; status 启停). */
export const updateRole = (code: string, req: RoleUpdateRequest) =>
  put<RoleVO>(API.PERM_ROLE_UPDATE(code), req)

/** 删除角色 (builtin 拒删; 级联清理 p/g 并审计). */
export const deleteRole = (code: string) => del<void>(API.PERM_ROLE_DELETE(code))

// ============== 角色授权 (Phase 2: 写草稿区, 发布后生效) ==============

/** 查看角色授权 (草稿优先回退 PUBLISHED, 带 hasDraft 标记). */
export const getRoleGrants = (code: string) => get<RoleGrantsVO>(API.PERM_ROLE_GRANTS(code))

/** 写角色授权 (写草稿区; 发布后生效; 覆盖该角色行为 no_rule/allow 行). */
export const updateRoleGrants = (code: string, permCodes: string[]) =>
  put<RoleGrantsVO>(API.PERM_ROLE_GRANTS(code), { permCodes } satisfies UpdateRoleGrantsRequest)

type UpdateRoleGrantsRequest = components['schemas']['UpdateRoleGrantsRequest']

// ============== 角色父继承 (v3 SPEC §0.2 V6: 直改直生效 + REQUIRES_NEW 审计) ==============

/** 继承环冲突业务码 (ROLE_INHERIT_CYCLE) — 前端映射固定文案"不允许成环继承". */
export const ROLE_INHERIT_CYCLE_CODE = 43_048

/** 查看角色父继承 (生效口径, g 行). */
export const getRoleParents = (code: string) => get<RoleParentsVO>(API.PERM_ROLE_PARENTS(code))

/**
 * 全量替换角色父继承 (环检测 43_048; ADMIN 不可作为子或父被编辑 43_046/43_049).
 * <p>继承结构属于"生效配置"与 g 行同口径 (D10 直改直生效), 不进草稿.
 */
export const setRoleParents = (code: string, parentCodes: string[]) =>
  put<RoleParentsVO>(API.PERM_ROLE_PARENTS(code), { parentCodes } satisfies SetRoleParentsRequest)

type SetRoleParentsRequest = components['schemas']['SetRoleParentsRequest']

// ============== 用户-角色分配 ==============

/** 查看用户-角色绑定. */
export const getUserRoles = (userId: string) => get<UserRolesVO>(API.PERM_USER_ROLES(userId))

/** 分配用户-角色 (全量替换; 自杀保护后端兜底). */
export const assignUserRoles = (userId: string, roleCodes: string[]) =>
  put<UserRolesVO>(API.PERM_USER_ROLES(userId), { roleCodes } satisfies AssignUserRolesRequest)

type AssignUserRolesRequest = components['schemas']['AssignUserRolesRequest']

// ============== 草稿 / 发布 / 快照 ==============

/** 草稿 vs 生效 diff (+ 草稿乐观锁 token). */
export const getDraftDiff = () => get<DraftDiffVO>(API.PERM_DRAFT_DIFF)

/** 当前草稿口径完整 p 行集 (草稿优先回退 PUBLISHED; 含 conditionJson 原文 — 编辑器整集重构的唯一来源). */
export const getDraftLines = () => get<DraftPolicyLine[]>(API.PERM_DRAFT_LINES)

/** 保存草稿 (整集覆盖草稿区 + expectedToken 乐观锁; conditionJson 二选一编译为 ruleExpr). */
export const saveDraft = (policies: DraftPolicyLine[], expectedToken: string) =>
  post<DraftStateVO>(API.PERM_DRAFT_SAVE, {
    policies,
    expectedToken
  } satisfies DraftSaveRequest)

type DraftSaveRequest = Omit<components['schemas']['DraftSaveRequest'], 'policies'> & {
  policies: DraftPolicyLine[]
}

/** 丢弃草稿. */
export const discardDraft = () => post<DraftStateVO>(API.PERM_DRAFT_DISCARD)

// ============== 策略检视 (SPEC_POLICY_INSPECTOR; gen:api 已收口, 类型从 schema 派生 + 显式可空覆盖) ==============

/** 模型信息 (PV3: policyTokens 是表头/列序/文本视图的唯一真相源) — schema 派生. */
export type ModelInfoVO = RD<components['schemas']['ModelInfoVO']>

/** 模型函数图例 — schema 派生. */
export type ModelFunctionInfo = RD<components['schemas']['FunctionInfo']>

/**
 * p 行富化显示层 (_display 独立子对象存一切"人话"富化; token 键永不混入派生数据)
 * — schema 派生 + condition 手写 ConditionNode 覆盖
 * (springdoc Jackson 多态判别字段已知坑 Composite/FunctionCall, 运行值 SIMPLE/COMPOSITE/FUNCTION, 同 DraftDiffItem).
 */
export type PolicyLineDisplay = Omit<
  RD<components['schemas']['PolicyDisplay']>,
  'condition' | 'subName' | 'objName'
> & {
  /** 角色名 / username; 用户已删 → null (前端标"已删除") */
  subName: string | null
  /** 目录中文名; 通配 obj → null */
  objName: string | null
  /** D11 编辑态原文 */
  condition: ConditionNode | null
}

/**
 * 策略行视图 — token 键 (sub/obj/rule/eft) = casbin 原值照抄, 以 token 名为键
 * — schema 派生 (组件经 policyColumns 注册表读取, 语法层不硬编码 token 名).
 */
export type PolicyLineView = Omit<RD<components['schemas']['PolicyLineView']>, '_display'> & {
  _display: PolicyLineDisplay
}

/** g 行视图 (kind: subject 前缀 u: → USER_BINDING, r: → ROLE_INHERIT) — schema 派生 + _display 全可空. */
export type GLineView = Omit<RD<components['schemas']['GLineView']>, '_display'> & {
  _display: {
    userName: string | null
    subjectName: string | null
    roleName: string | null
  }
}

/** 行级 diff 三态 (PV6 后端预计算; key = "sub|obj") — schema 派生. */
export type PolicyDiff = RD<components['schemas']['PolicySetDiff']>

/**
 * 策略视图 (PV2/PV3/PV4/PV6) — schema 派生 + 显式化:
 * draft 二态 (PV4, p 可为 null) / diff 可空 / g 用本文件覆盖后的 GLineView / published.p 用 PolicyLineView.
 */
export type PolicyViewVO = Omit<
  RD<components['schemas']['PolicyViewVO']>,
  'published' | 'draft' | 'diff' | 'g'
> & {
  published: { p: PolicyLineView[] }
  /** PV4: hasDraft=false 时 p=null (不回退 PUBLISHED); diff 无草稿时为 null */
  draft: { hasDraft: boolean; diffToken: string; p: PolicyLineView[] | null }
  /** 恒 PUBLISHED (PV5) */
  g: GLineView[]
  diff: PolicyDiff | null
}

/**
 * 快照详情 (PV2/PV6; g 恒 null 语义占位 — 前端据此渲染空态)
 * — schema 派生 + kind 收窄 / 可空字段显式化 / p 覆盖 diffVsPublished 行类型.
 */
export type SnapshotDetailVO = Omit<
  RD<components['schemas']['SnapshotDetailVO']>,
  'kind' | 'operator' | 'description' | 'p' | 'g'
> & {
  kind: SnapshotKind
  operator: string | null
  description: string | null
  p: PolicyLineView[]
  g: null
}

/** POST /publish 请求体 (PV8, 可空) — schema 派生. */
export type PublishRequest = components['schemas']['PublishRequest']

/** POST /snapshots 与 PUT /snapshots/{id} 共用 (name ≤128, description ≤255; 前端空白显式传 null) — schema + null 覆盖. */
export type SnapshotUpsertRequest = Omit<
  components['schemas']['SnapshotUpsertRequest'],
  'name' | 'description'
> & {
  name: string | null
  description: string | null
}

/** 策略视图 (实时双口径 + diff; 类级 admin:role:manage). */
export const getPolicyView = () => get<PolicyViewVO>(API.PERM_POLICY_VIEW)

/** 快照详情 (结构化 p + diffVsPublished; g 恒 null). */
export const getSnapshotDetail = (id: string) => get<SnapshotDetailVO>(API.PERM_SNAPSHOT_DETAIL(id))

/** 手动创建快照 (PV10; name 可留空由后端自动生成; 不含 g — D10). */
export const createSnapshot = (req: SnapshotUpsertRequest) =>
  post<SnapshotVO>(API.PERM_SNAPSHOTS, req)

/** 改快照 name/description (PV11; snapshot_data/checksum 不可变). */
export const updateSnapshotMeta = (id: string, req: SnapshotUpsertRequest) =>
  put<SnapshotVO>(API.PERM_SNAPSHOT_UPDATE(id), req)

/** 发布 (快照→原子替换→enforcer reload, 单事务). PV8: 可选 remark (≤255, 落 head 快照描述 + 审计). */
export const publishDraft = (remark?: string | null) =>
  post<PublishResultVO>(API.PERM_PUBLISH, remark != null && remark !== '' ? { remark } : undefined)

/** 快照列表 (不含 snapshot_data). */
export const listSnapshots = () => get<SnapshotVO[]>(API.PERM_SNAPSHOTS)

/** 恢复快照到草稿区 (不直接生效, 须人工再发布 — D9). */
export const restoreSnapshot = (id: string) => post<DraftStateVO>(API.PERM_SNAPSHOT_RESTORE(id))

// ============== 仿真 / 反查 / ABAC 元数据 ==============

/** 正向仿真 (target × permCode × scope × ctxOverride). */
export const simulate = (req: SimulateRequest) => post<SimulateResponse>(API.PERM_SIMULATE, req)

/** 权限反查 (catalog 全量 × enforce 矩阵 + 命中策略来源). */
export const getEffective = (userId: string, scope: PolicyScope = 'PUBLISHED') =>
  get<EffectiveResponse>(API.PERM_EFFECTIVE, { userId, scope })

/** ABAC 条件编辑器元数据 (三维属性 + 按类型过滤算子 + 函数白名单). */
export const getAttributesMetadata = () => get<AttributeMetadataVO>(API.PERM_ATTRIBUTES_METADATA)
