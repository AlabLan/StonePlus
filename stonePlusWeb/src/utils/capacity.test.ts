import { describe, expect, it } from 'vitest'
import { formatDiskGb, formatHostSpec, formatMemoryMb } from './capacity'

/**
 * 容量单位的展示契约.
 *
 * 取值多数取自生产库实测值 (351 台主机的真实 `memory_total_mb` / `disk_total_gb`),
 * 保证"换单位后仍然是运维认得的那个规格"。
 */
describe('formatMemoryMb', () => {
  it('不足 1 GB 仍按 MB 显示 (512 MB 比 0.5 TB 直观)', () => {
    expect(formatMemoryMb(512)).toBe('512 MB')
    expect(formatMemoryMb(1023)).toBe('1023 MB')
  })

  it('达到 1 GB 换单位, 且整数不带小数尾巴', () => {
    expect(formatMemoryMb(1024)).toBe('1 GB')
    expect(formatMemoryMb(2048)).toBe('2 GB')
  })

  it('生产实测值: 64G / 128G / 376G / 512G / 768G 机器', () => {
    expect(formatMemoryMb(64_265)).toBe('62.8 GB')
    expect(formatMemoryMb(127_989)).toBe('125 GB')
    expect(formatMemoryMb(385_191)).toBe('376.2 GB')
    expect(formatMemoryMb(514_961)).toBe('502.9 GB')
    expect(formatMemoryMb(783_977)).toBe('765.6 GB')
  })

  it('上到 TB 档 (极端值不越界)', () => {
    expect(formatMemoryMb(1024 * 1024)).toBe('1 TB')
    expect(formatMemoryMb(1024 * 1024 * 1.5)).toBe('1.5 TB')
  })
})

describe('formatDiskGb', () => {
  it('不足 1 TB 仍按 GB 显示', () => {
    expect(formatDiskGb(310)).toBe('310 GB')
    expect(formatDiskGb(1023)).toBe('1023 GB')
  })

  it('达到 1 TB 换单位', () => {
    expect(formatDiskGb(1024)).toBe('1 TB')
    expect(formatDiskGb(2048)).toBe('2 TB')
  })

  it('生产实测值: 3.7T / 56T / 101T / 110T 盘', () => {
    expect(formatDiskGb(3_798)).toBe('3.7 TB')
    expect(formatDiskGb(56_325)).toBe('55 TB')
    expect(formatDiskGb(103_388)).toBe('101 TB')
    expect(formatDiskGb(112_655)).toBe('110 TB')
  })
})

describe('无效值与边界', () => {
  it('null / undefined / NaN / 负数 → "-" (与详情页其余字段同口径)', () => {
    expect(formatMemoryMb(null)).toBe('-')
    expect(formatMemoryMb(undefined)).toBe('-')
    expect(formatMemoryMb(Number.NaN)).toBe('-')
    expect(formatMemoryMb(-1)).toBe('-')
    expect(formatDiskGb(null)).toBe('-')
    expect(formatDiskGb(undefined)).toBe('-')
    expect(formatDiskGb(Number.NaN)).toBe('-')
    expect(formatDiskGb(-1)).toBe('-')
  })

  it('0 是合法值, 显示 0 而不是 "-"', () => {
    expect(formatMemoryMb(0)).toBe('0 MB')
    expect(formatDiskGb(0)).toBe('0 GB')
  })
})

/**
 * 主机规格摘要 (资产列表「配置」列).
 *
 * 单列承载 CPU / 内存 / 磁盘三件, 所以"部分缺失怎么办"与"内存磁盘单位撞车怎么办"是本函数的
 * 真正契约 —— 逐项加分而不是整列回退, 否则只采到一半的机器会看起来像完全没采集;
 * 内存与磁盘各自智能换单位, 单位相同就分不出归属, 必须带标签。
 */
describe('formatHostSpec', () => {
  it('三项齐全 → 用 " · " 连接, 内存/磁盘带标签', () => {
    expect(formatHostSpec({ cpuLogicalCores: 32, memoryTotalMb: 64_265, diskTotalGb: 3_798 }))
      .toBe('32 核 · 内存 62.8 GB · 磁盘 3.7 TB')
  })

  it('内存与磁盘单位撞车时靠标签区分 (小磁盘机器的真实困惑点)', () => {
    // 64G 内存 + 50G 盘: 两者都落在 GB 档, 裸值并排就是 `62.8 GB · 50 GB`, 谁是谁看不出来
    expect(formatHostSpec({ cpuLogicalCores: 16, memoryTotalMb: 64_265, diskTotalGb: 50 }))
      .toBe('16 核 · 内存 62.8 GB · 磁盘 50 GB')
  })

  it('缺项跳过而不是整列变 "-" (只采到部分的机器仍要有信息)', () => {
    expect(formatHostSpec({ cpuLogicalCores: 16, memoryTotalMb: null, diskTotalGb: 1_024 }))
      .toBe('16 核 · 磁盘 1 TB')
    expect(formatHostSpec({ cpuLogicalCores: null, memoryTotalMb: 64_265, diskTotalGb: null }))
      .toBe('内存 62.8 GB')
  })

  it('三项全缺 (未采集) → "-"', () => {
    expect(formatHostSpec({ cpuLogicalCores: null, memoryTotalMb: null, diskTotalGb: null })).toBe('-')
    expect(formatHostSpec({})).toBe('-')
  })

  it('CPU 为 0 / NaN 不显示 (0 核不是合法规格)', () => {
    expect(formatHostSpec({ cpuLogicalCores: 0, memoryTotalMb: 1_024, diskTotalGb: null })).toBe('内存 1 GB')
    expect(formatHostSpec({ cpuLogicalCores: Number.NaN, memoryTotalMb: null, diskTotalGb: null })).toBe('-')
  })

  it('沿用底层单值的换单位与无效值口径', () => {
    expect(formatHostSpec({ cpuLogicalCores: 73, memoryTotalMb: 127_989, diskTotalGb: 112_655 }))
      .toBe('73 核 · 内存 125 GB · 磁盘 110 TB')
    expect(formatHostSpec({ cpuLogicalCores: -1, memoryTotalMb: -1, diskTotalGb: -1 })).toBe('-')
  })
})
