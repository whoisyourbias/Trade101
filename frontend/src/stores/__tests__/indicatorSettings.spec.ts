import { createPinia, setActivePinia } from 'pinia'
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'
import { nextTick } from 'vue'
import { defaultSettings, settingFields, useIndicatorSettingsStore } from '../indicatorSettings'

const key = 'trade101.stockDetail.indicators.v2'
const legacyKey = 'trade101.stockDetail.indicators.v1'
const allOff = defaultSettings()
const legacyOff = { version: 1, ma: { 5: false, 20: false, 60: false, 120: false }, bollinger: false, rsi: false, macd: false }

beforeEach(() => {
  localStorage.clear()
  setActivePinia(createPinia())
})
afterEach(() => vi.restoreAllMocks())

describe('보조지표 구성', () => {
  it('처음에는 17종 모두 꺼져 있다', () => {
    const indicators = useIndicatorSettingsStore()

    expect(indicators.settings.version).toBe(2)
    expect(Object.values(indicators.settings.ma)).toEqual([false, false, false, false])
    expect(Object.keys(settingFields)).toHaveLength(16)
    for (const field of Object.values(settingFields)) expect(indicators.settings[field]).toBe(false)
    expect(indicators.enabledKinds).toEqual([])
  })

  it('이동평균은 기간별로, 나머지는 종류별로 켜고 저장 필드 이름 대응을 따른다', () => {
    const indicators = useIndicatorSettingsStore()

    indicators.toggleMa(20)
    indicators.toggle('RSI')
    indicators.toggle('WILLIAMS_R')
    indicators.toggle('VOLUME_PROFILE')

    expect(indicators.settings.ma).toEqual({ 5: false, 20: true, 60: false, 120: false })
    expect(indicators.settings.rsi).toBe(true)
    expect(indicators.settings.williamsR).toBe(true)
    expect(indicators.settings.volumeProfile).toBe(true)
    expect(indicators.enabledKinds).toEqual(['MA', 'VOLUME_PROFILE', 'RSI', 'WILLIAMS_R'])
  })
})

describe('보조지표 구성 브라우저 저장', () => {
  it('켜고 끌 때마다 전체 구성을 v2로 저장하고 새로 열면 복원한다', async () => {
    const indicators = useIndicatorSettingsStore()
    indicators.toggleMa(20)
    indicators.toggle('ICHIMOKU')
    await nextTick()

    const expected = { ...allOff, ma: { ...allOff.ma, 20: true }, ichimoku: true }
    expect(JSON.parse(localStorage.getItem(key)!)).toEqual(expected)
    setActivePinia(createPinia())
    expect(useIndicatorSettingsStore().settings).toEqual(expected)
  })

  it('v2가 없고 013 형식만 있으면 기존 선택을 유지하고 새 지표는 끈 채 v2로 옮긴다', () => {
    const legacy = { ...legacyOff, ma: { ...legacyOff.ma, 20: true }, rsi: true }
    localStorage.setItem(legacyKey, JSON.stringify(legacy))

    const settings = useIndicatorSettingsStore().settings

    const expected = { ...allOff, ma: { ...allOff.ma, 20: true }, rsi: true }
    expect(settings).toEqual(expected)
    expect(JSON.parse(localStorage.getItem(key)!)).toEqual(expected)
    expect(JSON.parse(localStorage.getItem(legacyKey)!)).toEqual(legacy)
  })

  it('저장값이 하나도 없으면 기본값을 쓰고 저장하지 않는다', () => {
    expect(useIndicatorSettingsStore().settings).toEqual(allOff)
    expect(localStorage.getItem(key)).toBeNull()
  })

  it('013 형식이 손상됐으면 기본값으로 시작한다', () => {
    localStorage.setItem(legacyKey, '{')

    expect(useIndicatorSettingsStore().settings).toEqual(allOff)
  })

  it.each([
    ['깨진 JSON', '{'],
    ['다른 버전', JSON.stringify({ ...allOff, version: 3, rsi: true })],
    ['새 필드 누락', JSON.stringify({ ...legacyOff, version: 2 })],
    ['타입 불일치', JSON.stringify({ ...allOff, obv: 'yes' })],
  ])('v2가 %s이면 013 형식을 보지 않고 기본값으로 덮어쓴다', (_, stored) => {
    localStorage.setItem(legacyKey, JSON.stringify({ ...legacyOff, rsi: true }))
    localStorage.setItem(key, stored)

    expect(useIndicatorSettingsStore().settings).toEqual(allOff)
    expect(JSON.parse(localStorage.getItem(key)!)).toEqual(allOff)
  })

  it('저장할 수 없어도 화면 구성은 유지한다', async () => {
    vi.spyOn(Storage.prototype, 'setItem').mockImplementation(() => {
      throw new DOMException('quota', 'QuotaExceededError')
    })
    const indicators = useIndicatorSettingsStore()

    indicators.toggle('MACD')
    await nextTick()

    expect(indicators.settings.macd).toBe(true)
  })
})
