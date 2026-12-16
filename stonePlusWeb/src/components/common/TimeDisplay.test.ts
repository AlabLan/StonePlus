import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'
import { mount } from '@vue/test-utils'
import { createPinia, setActivePinia } from 'pinia'
import ElementPlus, { ElTooltip } from 'element-plus'
import TimeDisplay from './TimeDisplay.vue'
import { useSettingsStore } from '@/stores/settings'

const FIXED_NOW = new Date('2026-07-19T12:00:00Z')

function mountAt(iso: string | null | undefined, props: Record<string, unknown> = {}) {
  const pinia = createPinia()
  setActivePinia(pinia)
  const settings = useSettingsStore()
  settings.timezone = 'UTC'
  return mount(TimeDisplay, {
    props: { iso, ...props },
    global: { plugins: [pinia, ElementPlus] }
  })
}

describe('TimeDisplay', () => {
  beforeEach(() => {
    vi.useFakeTimers()
    vi.setSystemTime(FIXED_NOW)
  })

  afterEach(() => {
    vi.useRealTimers()
  })

  it('displays "刚刚" within 5 minutes', () => {
    const wrapper = mountAt('2026-07-19T11:57:00Z') // 3 minutes ago
    expect(wrapper.text()).toBe('刚刚')
  })

  it('displays "X 分钟前" between 5 minutes and 1 hour', () => {
    const wrapper = mountAt('2026-07-19T11:50:00Z') // 10 minutes ago
    expect(wrapper.text()).toBe('10 分钟前')
  })

  it('displays "X 小时前" between 1 and 24 hours', () => {
    const wrapper = mountAt('2026-07-19T10:00:00Z') // 2 hours ago
    expect(wrapper.text()).toBe('2 小时前')
  })

  it('displays "X 天前" between 24 hours and 7 days', () => {
    const wrapper = mountAt('2026-07-18T12:00:00Z') // 1 day ago
    expect(wrapper.text()).toBe('1 天前')
  })

  it('keeps "X 天前" beyond 7 days, up to 30 days', () => {
    // 18 天前 — 原实现在此回退绝对时间, 现保持相对 (避免格式跳变, 2026-09-14)
    const wrapper = mountAt('2026-07-01T12:00:00Z')
    expect(wrapper.text()).toBe('18 天前')
  })

  it('renders "-" for null / undefined / empty / invalid iso', () => {
    for (const iso of [null, undefined, '', 'not-a-date'] as const) {
      const wrapper = mountAt(iso)
      expect(wrapper.text()).toBe('-')
    }
  })

  it('refreshes relative label as time passes (every 15s)', async () => {
    const wrapper = mountAt('2026-07-19T11:55:30Z') // 4.5 min ago → "刚刚"

    expect(wrapper.text()).toBe('刚刚')

    // +60s → 5.5 min ago → crosses the 5-minute boundary into "5 分钟前"
    await vi.advanceTimersByTimeAsync(60_000)
    expect(wrapper.text()).toBe('5 分钟前')
  })

  it('does not render ElTooltip when tooltip=false', () => {
    const wrapper = mountAt('2026-07-19T11:55:00Z', { tooltip: false })
    expect(wrapper.findComponent(ElTooltip).exists()).toBe(false)
    expect(wrapper.text()).toBe('5 分钟前')
  })

  it('renders ElTooltip when tooltip=true and iso is valid', () => {
    const wrapper = mountAt('2026-07-19T11:55:00Z')
    expect(wrapper.findComponent(ElTooltip).exists()).toBe(true)
  })

  it('honors custom absolute format (future timestamp path)', () => {
    // 未来时刻是唯一走绝对格式的分支 (时钟漂移)
    const wrapper = mountAt('2026-07-20T12:00:00Z', { format: 'YYYY-MM-DD' })
    expect(wrapper.text()).toBe('2026-07-20')
  })

  it('uses settings store timezone for absolute output (future timestamp path)', () => {
    const pinia = createPinia()
    setActivePinia(pinia)
    const settings = useSettingsStore()
    settings.timezone = 'Asia/Shanghai'

    const wrapper = mount(TimeDisplay, {
      props: { iso: '2026-07-20T12:00:00Z' }, // +1 day → future path
      global: { plugins: [pinia, ElementPlus] }
    })

    // Shanghai is UTC+8, 2026-07-20T12:00:00Z → 2026-07-20T20:00:00+08:00
    expect(wrapper.text()).toBe('2026-07-20 20:00:00')
  })

  it('keeps "X 天前" right up to the 30-day boundary', () => {
    expect(mountAt('2026-06-25T12:00:00Z').text()).toBe('24 天前')
    expect(mountAt('2026-06-20T12:00:00Z').text()).toBe('29 天前')
  })

  it('switches to "X 个月前" from 30 days (30 days counts as 1 month)', () => {
    expect(mountAt('2026-06-19T12:00:00Z').text()).toBe('1 个月前') // 30 天
    expect(mountAt('2026-05-20T12:00:00Z').text()).toBe('2 个月前') // 60 天
    expect(mountAt('2026-04-20T12:00:00Z').text()).toBe('3 个月前') // 90 天
  })

  it('switches to "X 年前" from 365 days', () => {
    expect(mountAt('2025-07-20T12:00:00Z').text()).toBe('12 个月前') // 364 天
    expect(mountAt('2025-07-19T12:00:00Z').text()).toBe('1 年前') // 365 天
    expect(mountAt('2024-07-19T12:00:00Z').text()).toBe('2 年前') // 730 天
  })

  it('stays absolute for future timestamps (clock drift is a diagnostic signal)', () => {
    expect(mountAt('2026-07-19T12:05:00Z').text()).toBe('2026-07-19 12:05:00')
  })
})
