import { describe, expect, it } from 'vitest'
import {
  CPU_CORE_BUCKETS,
  DISK_BUCKETS,
  FAILURE_CATEGORY,
  FAILURE_CATEGORY_META,
  FAILURE_CATEGORY_ORDER,
  HOST_BUCKET_UNKNOWN_LABEL,
  MEMORY_BUCKETS,
  TASK_TRIGGER_REASON,
  TASK_TRIGGER_REASON_META
} from './enums'

/**
 * 枚举元数据的完整性契约.
 *
 * <p>`META` 有 {@code Record<Enum, ...>} 的类型约束 (漏了编译不过), 但
 * **`FAILURE_CATEGORY_ORDER` 没有** —— 它的类型只是 `readonly FailureCategory[]`,
 * 少写一项 TS 不会报错, 结果就是某个分类在柱状图里"凭空消失".
 * 这类"静默缺项"正是本测试要盯住的东西 (2026-09-17 新增 STATE_UNKNOWN 时补)。
 */
describe('FAILURE_CATEGORY 元数据', () => {
  it('ORDER 与常量表逐项对齐, 不漏不多', () => {
    const all = Object.values(FAILURE_CATEGORY).sort()
    expect([...FAILURE_CATEGORY_ORDER].sort()).toEqual(all)
  })

  it('ORDER 无重复项', () => {
    expect(new Set(FAILURE_CATEGORY_ORDER).size).toBe(FAILURE_CATEGORY_ORDER.length)
  })

  it('每个分类都有中文 label', () => {
    for (const key of Object.values(FAILURE_CATEGORY)) {
      expect(FAILURE_CATEGORY_META[key].label.length).toBeGreaterThan(0)
    }
  })

  it('STATE_UNKNOWN (改密矛盾态) 三处都在', () => {
    expect(FAILURE_CATEGORY.STATE_UNKNOWN).toBe('STATE_UNKNOWN')
    expect(FAILURE_CATEGORY_META.STATE_UNKNOWN.label).toContain('人工核实')
    expect(FAILURE_CATEGORY_ORDER).toContain('STATE_UNKNOWN')
  })
})

describe('TASK_TRIGGER_REASON 元数据', () => {
  it('常量表的每个值都有展示文案 (含改密与历史遗留大写值)', () => {
    for (const key of Object.values(TASK_TRIGGER_REASON)) {
      expect(TASK_TRIGGER_REASON_META[key]).toBeDefined()
      expect(TASK_TRIGGER_REASON_META[key].label.length).toBeGreaterThan(0)
    }
  })

  it('主机侧改密与库内自动重查是两个不同值 (语义方向相反, 不能合并)', () => {
    expect(TASK_TRIGGER_REASON.MANUAL_HOST_CHANGE_PASSWORD).toBe('MANUAL_HOST_CHANGE_PASSWORD')
    expect(TASK_TRIGGER_REASON.MANUAL_HOST_CHANGE_PASSWORD)
      .not.toBe(TASK_TRIGGER_REASON.PASSWORD_CHANGE_AUTO)
  })

  it('历史遗留大写值保持原样 (数据是事实, 代码迁就数据)', () => {
    expect(TASK_TRIGGER_REASON.MANUAL_PROCESS_OP).toBe('MANUAL_PROCESS_OP')
    expect(TASK_TRIGGER_REASON.MANUAL_SYSTEMD_OP).toBe('MANUAL_SYSTEMD_OP')
  })
})

/**
 * 主机采集维度分桶档位的完整性契约 (工作台主机面板三张分桶图的数据源).
 *
 * <p>这三组数组是**前后端之间唯一没有类型约束的接缝**: 后端 `HostMapper` 的
 * `CASE WHEN ... THEN '<key>'` 是裸字符串, 前端这里也是 `string[]` —— key 写歪一个字
 * (例如 `17_32` 写成 `17-32`) 既不报 TS 错也不报 SQL 错, 只会让那一档**静默消失**,
 * 图上少一根柱子而没人知道。所以逐字锁定。
 */
describe('主机采集维度分桶档位', () => {
  const groups = [
    {
      name: 'CPU_CORE_BUCKETS',
      buckets: CPU_CORE_BUCKETS,
      expected: ['LE16', '17_32', '33_48', '49_72', 'GT72', 'UNKNOWN']
    },
    {
      name: 'MEMORY_BUCKETS',
      buckets: MEMORY_BUCKETS,
      expected: ['LT100G', '100_200G', '200_320G', '320_450G', 'GT450G', 'UNKNOWN']
    },
    {
      name: 'DISK_BUCKETS',
      buckets: DISK_BUCKETS,
      expected: ['LT1T', '1_10T', '10_32T', '32_64T', 'GT64T', 'UNKNOWN']
    }
  ]

  it.each(groups)('$name: key 与后端 CASE WHEN 字面量逐字一致且顺序不变', ({ buckets, expected }) => {
    expect(buckets.map((b) => b.key)).toEqual(expected)
  })

  it.each(groups)('$name: key 无重复, 每档都有中文 label', ({ buckets }) => {
    expect(new Set(buckets.map((b) => b.key)).size).toBe(buckets.length)
    for (const b of buckets) {
      expect(b.label.length).toBeGreaterThan(0)
    }
  })

  it.each(groups)('$name: 末位必是未采集档 (它是一档真实数据, 少了分母对不上 total)', ({ buckets }) => {
    const last = buckets[buckets.length - 1]
    expect(last.key).toBe('UNKNOWN')
    expect(last.label).toBe(HOST_BUCKET_UNKNOWN_LABEL)
  })
})
