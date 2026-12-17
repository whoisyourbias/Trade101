import { createPinia, setActivePinia } from 'pinia'
import { beforeEach, describe, expect, it } from 'vitest'
import { useIndicatorSettingsStore } from '../indicatorSettings'

describe('보조지표 구성', () => {
  beforeEach(() => setActivePinia(createPinia()))

  it('처음에는 모든 지표가 꺼져 있다', () => {
    const indicators = useIndicatorSettingsStore()

    expect(indicators.settings).toEqual({
      version: 1, ma: { 5: false, 20: false, 60: false, 120: false }, bollinger: false, rsi: false, macd: false,
    })
    expect(indicators.enabledKinds).toEqual([])
  })

  it('이동평균은 기간별로 켜고 끄며 나머지 지표는 종류별로 켠다', () => {
    const indicators = useIndicatorSettingsStore()

    indicators.toggleMa(20)
    indicators.toggleMa(120)
    indicators.toggle('RSI')
    indicators.toggleMa(120)

    expect(indicators.settings.ma).toEqual({ 5: false, 20: true, 60: false, 120: false })
    expect(indicators.settings.rsi).toBe(true)
    expect(indicators.enabledKinds).toEqual(['MA', 'RSI'])
  })
})
