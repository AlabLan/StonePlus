import { describe, expect, it } from 'vitest'
import {
  getOperationGroupOf,
  getOperationMeta,
  OPERATION_GROUPS,
  OPERATION_OPTIONS,
  formatOperationName,
  TARGET_MODE_DEFINITIONS
} from './operationLabel'

describe('formatOperationName', () => {
  it.each([
    ['collectHostInfo', '主机信息采集'],
    ['checkSsh', 'SSH账号登录校验'],
    ['getExpireTime', 'SSH账号过期时间查询'],
    ['resetExpiry', 'SSH账号密码延期'],
    ['processHealthCheck', '进程探活']
  ])('maps %s to a business label', (value, label) => {
    expect(formatOperationName(value)).toBe(label)
  })

  it('falls back to the original value for a future operation', () => {
    expect(formatOperationName('futureOperation')).toBe('futureOperation')
  })

  it('returns a product-friendly fallback for missing operation names', () => {
    expect(formatOperationName(undefined)).toBe('未知作业')
  })

  it('exposes stable filter options using backend values', () => {
    expect(OPERATION_OPTIONS).toEqual([
      { value: 'collectHostInfo', label: '主机信息采集' },
      { value: 'checkSsh', label: 'SSH账号登录校验' },
      { value: 'getExpireTime', label: 'SSH账号过期时间查询' },
      { value: 'resetExpiry', label: 'SSH账号密码延期' },
      { value: 'changePassword', label: 'SSH账号密码修改' },
      { value: 'processStart', label: '进程启动' },
      { value: 'processStop', label: '进程停止' },
      { value: 'processRestart', label: '进程重启' },
      { value: 'processHealthCheck', label: '进程探活' },
      { value: 'processDetailCollect', label: '进程扩展信息采集' },
      { value: 'processStartBatch', label: '服务批量启动' },
      { value: 'processStopBatch', label: '服务批量停止' },
      { value: 'processRestartBatch', label: '服务批量重启' },
      { value: 'processBindBatch', label: '服务批量自动绑定' },
      { value: 'systemdStart', label: 'systemd 服务启动' },
      { value: 'systemdStop', label: 'systemd 服务停止' },
      { value: 'systemdRestart', label: 'systemd 服务重启' },
      { value: 'systemdStatusSync', label: 'systemd 服务探活' }
    ])
  })
})

describe('OPERATION_GROUPS — 可调度作业元数据', () => {
  it('按账号 / 主机 / 服务三类分组，覆盖全部 9 个可调度 op', () => {
    expect(OPERATION_GROUPS.map((g) => g.label)).toEqual(['账号类', '主机类', '服务类'])
    const all = OPERATION_GROUPS.flatMap((g) => g.ops.map((op) => op.value))
    expect(all).toEqual([
      'checkSsh',
      'getExpireTime',
      'resetExpiry',
      'collectHostInfo',
      'processHealthCheck',
      'processDetailCollect',
      'processRestart',
      'systemdStatusSync',
      'systemdRestart'
    ])
  })

  it('目标模式矩阵与后端 validateTargetFilter 契约一致', () => {
    const modesOf = (value: string) => getOperationMeta(value)?.targetModes ?? []
    // 进程 / systemd 类仅 ALL / SPECIFY（标签 / 临期语义无意义）
    expect(modesOf('processHealthCheck')).toEqual(['ALL', 'SPECIFY'])
    expect(modesOf('processDetailCollect')).toEqual(['ALL', 'SPECIFY'])
    expect(modesOf('processRestart')).toEqual(['ALL', 'SPECIFY'])
    expect(modesOf('systemdStatusSync')).toEqual(['ALL', 'SPECIFY'])
    expect(modesOf('systemdRestart')).toEqual(['ALL', 'SPECIFY'])
    // 临期账号模式仅密码延期可用
    expect(modesOf('resetExpiry')).toEqual(['ALL', 'SPECIFY', 'LABEL', 'EXPIRING_WITHIN'])
    expect(modesOf('checkSsh')).toEqual(['ALL', 'SPECIFY', 'LABEL', 'SERVICE_REFERENCED'])
    expect(modesOf('getExpireTime')).toEqual(['ALL', 'SPECIFY', 'LABEL'])
    expect(modesOf('collectHostInfo')).toEqual(['ALL', 'SPECIFY', 'LABEL'])
    // 服务引用账号模式仅 SSH 登录校验可用（与后端 validateTargetFilter 对称于 EXPIRING_WITHIN）
    expect(OPERATION_GROUPS.flatMap((g) => g.ops).filter((op) => op.targetModes.includes('SERVICE_REFERENCED')).map((op) => op.value))
      .toEqual(['checkSsh'])
  })

  it('新目标模式文案对齐 SPEC：服务引用账号含已禁用主机语义', () => {
    expect(TARGET_MODE_DEFINITIONS.SERVICE_REFERENCED).toContain('服务引用的账号')
    expect(TARGET_MODE_DEFINITIONS.SERVICE_REFERENCED).toContain('已禁用主机')
    expect(TARGET_MODE_DEFINITIONS.EXPIRING_WITHIN).toContain('密码延期')
  })

  it('每个 op 都有 ALL 语义说明与一句话描述', () => {
    for (const group of OPERATION_GROUPS) {
      for (const op of group.ops) {
        expect(op.allSemantics.length).toBeGreaterThan(0)
        expect(op.description.length).toBeGreaterThan(0)
      }
    }
  })

  it('getOperationGroupOf 返回所属分组，未登记返回 undefined', () => {
    expect(getOperationGroupOf('checkSsh')?.key).toBe('account')
    expect(getOperationGroupOf('processRestart')?.key).toBe('process')
    expect(getOperationGroupOf('futureOp')).toBeUndefined()
    expect(getOperationMeta(undefined)).toBeUndefined()
  })
})
