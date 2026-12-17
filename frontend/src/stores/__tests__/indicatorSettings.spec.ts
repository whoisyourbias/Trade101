import { createPinia, setActivePinia } from 'pinia'
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'
import { nextTick } from 'vue'
import { useIndicatorSettingsStore } from '../indicatorSettings'

const key = 'trade101.stockDetail.indicators.v1'
const allOff = { version: 1, ma: { 5: false, 20: false, 60: false, 120: false }, bollinger: false, rsi: false, macd: false }

describe('보조지표 구성', () => {
  beforeEach(() => {
    localStorage.clear()
    setActivePinia(createPinia())
  })
  afterEach(() => vi.restoreAllMocks())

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

describe('보조지표 구성 브라우저 저장', () => {
  beforeEach(() => {
    localStorage.clear()
    setActivePinia(createPinia())
  })
  afterEach(() => vi.restoreAllMocks())

  it('켜고 끌 때마다 전체 구성을 저장하고 새로 열면 복원한다', async () => {
    const indicators = useIndicatorSettingsStore()
    indicators.toggleMa(20)
    indicators.toggle('RSI')
    await nextTick()

    expect(JSON.parse(localStorage.getItem(key)!)).toEqual({ ...allOff, ma: { ...allOff.ma, 20: true }, rsi: true })
    setActivePinia(createPinia())
    expect(useIndicatorSettingsStore().settings).toEqual({ ...allOff, ma: { ...allOff.ma, 20: true }, rsi: true })
  })

  it.each([
    ['깨진 JSON', '{'],
    ['다른 버전', JSON.stringify({ ...allOff, version: 2, rsi: true })],
    ['필드 누락', JSON.stringify({ version: 1, ma: allOff.ma, bollinger: false, rsi: true })],
    ['타입 불일치', JSON.stringify({ ...allOff, ma: { ...allOff.ma, 5: 'yes' } })],
  ])('%s이면 기본값을 쓰고 기본값으로 덮어쓴다', (_, stored) => {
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
