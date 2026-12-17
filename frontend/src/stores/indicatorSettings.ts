import { defineStore } from 'pinia'
import { computed, ref } from 'vue'
import type { IndicatorKind, IndicatorSettings, MaPeriod } from '@/types/stockDetail'

type PanelKind = Exclude<IndicatorKind, 'MA'>

const settingKeys = { BOLLINGER: 'bollinger', RSI: 'rsi', MACD: 'macd' } as const satisfies Record<PanelKind, keyof IndicatorSettings>

function defaultSettings(): IndicatorSettings {
  return { version: 1, ma: { 5: false, 20: false, 60: false, 120: false }, bollinger: false, rsi: false, macd: false }
}

export const useIndicatorSettingsStore = defineStore('indicatorSettings', () => {
  const settings = ref<IndicatorSettings>(defaultSettings())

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
