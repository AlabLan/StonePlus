import { describe, expect, it } from 'vitest'
import { FROM_TARGETS, resolveFromLabel, resolveFromPath } from './taskFromTargets'

describe('resolveFromLabel — 返回按钮文案', () => {
  it('已登记来源 → 对应「返回 xxx」文案', () => {
    expect(resolveFromLabel('scheduled-tasks')).toBe('返回调度详情')
    expect(resolveFromLabel('process')).toBe('返回服务详情')
    expect(resolveFromLabel('systemd')).toBe('返回服务详情')
    expect(resolveFromLabel('process-list')).toBe('返回服务列表')
    expect(resolveFromLabel('systemd-list')).toBe('返回 systemd 服务')
    expect(resolveFromLabel('account')).toBe('返回账号详情')
    expect(resolveFromLabel('account-list')).toBe('返回账号列表')
    expect(resolveFromLabel('host')).toBe('返回主机详情')
    expect(resolveFromLabel('op-collect')).toBe('返回采集作业')
    expect(resolveFromLabel('op-check')).toBe('返回校验作业')
    expect(resolveFromLabel('op-expire')).toBe('返回过期查询')
    expect(resolveFromLabel('op-reset-expiry')).toBe('返回密码延期')
    expect(resolveFromLabel('account-expiring')).toBe('返回临期账号')
    expect(resolveFromLabel('account-service-refs')).toBe('返回服务引用账号')
    expect(resolveFromLabel('change-password')).toBe('返回批量改密')
    expect(resolveFromLabel('check-task')).toBe('返回原校验任务')
  })

  it('未登记 / 空值 → 回退「返回」', () => {
    expect(resolveFromLabel(undefined)).toBe('返回')
    expect(resolveFromLabel('')).toBe('返回')
    expect(resolveFromLabel('future-source')).toBe('返回')
  })
})

describe('resolveFromPath — 返回目标路径', () => {
  it('业务实体来源: 带 fromId 拼详情页路径', () => {
    expect(resolveFromPath('scheduled-tasks', 'sched-1')).toBe('/scheduled-tasks/sched-1')
    expect(resolveFromPath('process', 'p-1')).toBe('/process/detail/p-1')
    expect(resolveFromPath('systemd', 's-1')).toBe('/systemd/detail/s-1')
    expect(resolveFromPath('account', 'a-1')).toBe('/account/detail/a-1')
    expect(resolveFromPath('host', 'h-1')).toBe('/host/detail/h-1')
  })

  it('作业 / 列表来源: 不需要 fromId, 返回固定页面', () => {
    expect(resolveFromPath('process-list', undefined)).toBe('/process/list')
    expect(resolveFromPath('systemd-list', undefined)).toBe('/systemd/list')
    expect(resolveFromPath('account-list', undefined)).toBe('/account/list')
    expect(resolveFromPath('op-collect', undefined)).toBe('/op/collect')
    expect(resolveFromPath('op-check', undefined)).toBe('/op/check')
    expect(resolveFromPath('op-expire', undefined)).toBe('/op/expire')
    expect(resolveFromPath('op-reset-expiry', undefined)).toBe('/op/reset-expiry')
    expect(resolveFromPath('account-expiring', undefined)).toBe('/account/expiring')
    expect(resolveFromPath('account-service-refs', undefined)).toBe('/account/service-refs')
  })

  it('topo 来源: fromId 携带回程完整路径 (发布单元/集群详情/服务集详情), 缺省回矩阵', () => {
    expect(resolveFromPath('topo', '/topo/clusters/c1/services/s1')).toBe('/topo/clusters/c1/services/s1')
    expect(resolveFromPath('topo', undefined)).toBe('/topo')
  })

  it('未登记 / 空值 → null (调用方回退浏览器后退)', () => {
    expect(resolveFromPath(undefined, undefined)).toBeNull()
    expect(resolveFromPath('', 'x')).toBeNull()
    expect(resolveFromPath('future-source', 'x')).toBeNull()
  })
})

describe('FROM_TARGETS — 注册表完整性', () => {
  it('覆盖全部 18 个来源, 每个都有非空 label 与 path', () => {
    const keys = Object.keys(FROM_TARGETS)
    expect(keys).toHaveLength(18)
    for (const [from, target] of Object.entries(FROM_TARGETS)) {
      expect(target.label.length).toBeGreaterThan(0)
      expect(target.path('dummy')).toBeTruthy()
      // label 与 resolveFromLabel 行为一致 (labelOf 来源不带 fromId 时回退静态 label)
      expect(resolveFromLabel(from)).toBe(target.label)
    }
  })

  it('topo 来源按回程路径动态命名 (发布单元/服务集详情/集群详情/兜底台账)', () => {
    expect(resolveFromLabel('topo', '/topo/clusters/c1/services/s1')).toBe('返回发布单元')
    expect(resolveFromLabel('topo', '/topo/services/s1')).toBe('返回服务集详情')
    expect(resolveFromLabel('topo', '/topo/clusters/c1')).toBe('返回集群详情')
    expect(resolveFromLabel('topo', '/topo')).toBe('返回服务台账')
    expect(resolveFromLabel('topo', undefined)).toBe('返回服务台账')
    expect(resolveFromLabel('topo', '/process/list')).toBe('返回服务台账')
  })
})
