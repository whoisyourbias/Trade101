import { defineStore } from 'pinia'
import { computed, ref, watch } from 'vue'
import type { IndicatorKind, IndicatorSettings, MaPeriod } from '@/types/stockDetail'

type PanelKind = Exclude<IndicatorKind, 'MA'>

const settingKeys = { BOLLINGER: 'bollinger', RSI: 'rsi', MACD: 'macd' } as const satisfies Record<PanelKind, keyof IndicatorSettings>

function defaultSettings(): IndicatorSettings {
  return { version: 1, ma: { 5: false, 20: false, 60: false, 120: false }, bollinger: false, rsi: false, macd: false }
}

const storageKey = 'trade101.stockDetail.indicators.v1'

function isSettings(value: unknown): value is IndicatorSettings {
  if (typeof value !== 'object' || value === null) return false
  const candidate = value as Record<string, unknown>
  const ma = candidate.ma as Record<string, unknown> | null | undefined
  return candidate.version === 1 && typeof ma === 'object' && ma !== null
    && [5, 20, 60, 120].every(period => typeof ma[period] === 'boolean')
    && ['bollinger', 'rsi', 'macd'].every(key => typeof candidate[key] === 'boolean')
}

// 사생활 보호 모드나 용량 초과로 저장소를 쓸 수 없어도 화면 구성은 메모리로 유지한다.
function save(settings: IndicatorSettings) {
  try {
    localStorage.setItem(storageKey, JSON.stringify(settings))
  } catch {
    // 저장 실패는 다음 방문의 기본값으로만 이어진다.
  }
}

function load(): IndicatorSettings {
  let stored: unknown
  try {
    stored = JSON.parse(localStorage.getItem(storageKey) ?? 'null')
  } catch {
    stored = undefined
  }
  if (stored === null) return defaultSettings()
  if (isSettings(stored)) {
    const { ma } = stored
    return { version: 1, ma: { 5: ma[5], 20: ma[20], 60: ma[60], 120: ma[120] },
      bollinger: stored.bollinger, rsi: stored.rsi, macd: stored.macd }
  }
  const fallback = defaultSettings()
  save(fallback)
  return fallback
}

export const useIndicatorSettingsStore = defineStore('indicatorSettings', () => {
  const settings = ref<IndicatorSettings>(load())
  watch(settings, save, { deep: true })

  const enabledKinds = computed(() => {
    const kinds: IndicatorKind[] = []
    if (Object.values(settings.value.ma).some(Boolean)) kinds.push('MA')
    for (const [kind, key] of Object.entries(settingKeys) as [PanelKind, typeof settingKeys[PanelKind]][]) {
      if (settings.value[key]) kinds.push(kind)
    }
    return kinds
  })

  function toggleMa(period: MaPeriod) {
    settings.value.ma[period] = !settings.value.ma[period]
  }

  function toggle(kind: PanelKind) {
    const key = settingKeys[kind]
    settings.value[key] = !settings.value[key]
  }

  return { settings, enabledKinds, toggleMa, toggle }
})
