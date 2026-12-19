import { defineStore } from 'pinia'
import { computed, ref, watch } from 'vue'
import type { IndicatorKind, IndicatorSettings, IndicatorSettingsV1, IndicatorToggle, MaPeriod } from '@/types/stockDetail'

export type ToggleKind = Exclude<IndicatorKind, 'MA'>

// 지표 종류와 저장 필드 이름의 대응. 저장 형식(v2)의 필드 이름은 바꾸지 않는다.
export const settingFields = {
  BOLLINGER: 'bollinger', ENVELOPE: 'envelope', ICHIMOKU: 'ichimoku', SAR: 'sar', VOLUME_PROFILE: 'volumeProfile',
  VWAP: 'vwap', VOLUME_MA: 'volumeMa', RSI: 'rsi', MACD: 'macd', STOCHASTIC: 'stochastic', DMI: 'dmi', OBV: 'obv',
  CCI: 'cci', DISPARITY: 'disparity', WILLIAMS_R: 'williamsR', PSYCHOLOGY: 'psychology',
} as const satisfies Record<ToggleKind, IndicatorToggle>

const toggleFields = Object.values(settingFields) as IndicatorToggle[]
const maKeys = [5, 20, 60, 120] as const

export function defaultSettings(): IndicatorSettings {
  const settings = { version: 2, ma: { 5: false, 20: false, 60: false, 120: false } } as IndicatorSettings
  for (const field of toggleFields) settings[field] = false
  return settings
}

const storageKey = 'trade101.stockDetail.indicators.v2'
const legacyKey = 'trade101.stockDetail.indicators.v1'

function hasMa(candidate: Record<string, unknown>) {
  const ma = candidate.ma as Record<string, unknown> | null | undefined
  return typeof ma === 'object' && ma !== null && maKeys.every(period => typeof ma[period] === 'boolean')
}

function isSettings(value: unknown): value is IndicatorSettings {
  if (typeof value !== 'object' || value === null) return false
  const candidate = value as Record<string, unknown>
  return candidate.version === 2 && hasMa(candidate) && toggleFields.every(field => typeof candidate[field] === 'boolean')
}

function isLegacySettings(value: unknown): value is IndicatorSettingsV1 {
  if (typeof value !== 'object' || value === null) return false
  const candidate = value as Record<string, unknown>
  return candidate.version === 1 && hasMa(candidate)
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

function read(key: string): unknown {
  try {
    return JSON.parse(localStorage.getItem(key) ?? 'null')
  } catch {
    return undefined
  }
}

function copyOf(stored: IndicatorSettings): IndicatorSettings {
  const settings = defaultSettings()
  for (const period of maKeys) settings.ma[period] = stored.ma[period]
  for (const field of toggleFields) settings[field] = stored[field]
  return settings
}

// 013에서 저장한 구성은 켜 둔 선택을 유지하고 새 지표만 꺼진 상태로 더한다.
function migrated(legacy: IndicatorSettingsV1): IndicatorSettings {
  const settings = defaultSettings()
  for (const period of maKeys) settings.ma[period] = legacy.ma[period]
  settings.bollinger = legacy.bollinger
  settings.rsi = legacy.rsi
  settings.macd = legacy.macd
  return settings
}

function load(): IndicatorSettings {
  const stored = read(storageKey)
  if (isSettings(stored)) return copyOf(stored)
  if (stored === null) {
    const legacy = read(legacyKey)
    if (!isLegacySettings(legacy)) return defaultSettings()
    const settings = migrated(legacy)
    save(settings)
    return settings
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
    for (const [kind, field] of Object.entries(settingFields) as [ToggleKind, IndicatorToggle][]) {
      if (settings.value[field]) kinds.push(kind)
    }
    return kinds
  })

  function toggleMa(period: MaPeriod) {
    settings.value.ma[period] = !settings.value.ma[period]
  }

  function toggle(kind: ToggleKind) {
    const field = settingFields[kind]
    settings.value[field] = !settings.value[field]
  }

  return { settings, enabledKinds, toggleMa, toggle }
})
