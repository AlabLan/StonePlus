import { defineStore } from 'pinia'
import { ref } from 'vue'
import { DEFAULT_TIMEZONE } from '@/constants/timezones'

const STORAGE_KEY = 'stone-plus:settings'

interface PersistedSettings {
  timezone: string
  /**
   * 终端「选中即复制 + 双击粘贴」一体开关 — 默认开.
   * 开 = 拖选/双击/三击选中文本自动进剪贴板 + 双击屏幕上的词立即输入到光标处.
   */
  copyOnSelect: boolean
}

function loadFromStorage(): PersistedSettings {
  try {
    const raw = localStorage.getItem(STORAGE_KEY)
    if (raw) return JSON.parse(raw) as PersistedSettings
  } catch {
    // ignore
  }
  return { timezone: DEFAULT_TIMEZONE, copyOnSelect: true }
}

function persist(settings: PersistedSettings) {
  localStorage.setItem(STORAGE_KEY, JSON.stringify(settings))
}

export const useSettingsStore = defineStore('settings', () => {
  const initial = loadFromStorage()
  const timezone = ref<string>(initial.timezone)
  // 老持久化数据 (开关上线前) 缺 copyOnSelect 字段 → undefined, 兜底默认开;
  // 显式持久化过 false (用户自己关的) 则尊重用户选择保持关
  const copyOnSelect = ref<boolean>(initial.copyOnSelect ?? true)

  function setTimezone(tz: string) {
    timezone.value = tz
    persist({ timezone: tz, copyOnSelect: copyOnSelect.value })
  }

  function setCopyOnSelect(v: boolean) {
    copyOnSelect.value = v
    persist({ timezone: timezone.value, copyOnSelect: v })
  }

  return { timezone, setTimezone, copyOnSelect, setCopyOnSelect }
})
