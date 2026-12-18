import { expect, it } from 'vitest'
import { profitTone } from '../profitTone'

it.each([
  [1, 'gain'],
  [0.01, 'gain'],
  [-0.01, 'loss'],
  [-50000, 'loss'],
])('%s의 손익 색은 %s다', (value, tone) => {
  expect(profitTone(value)).toBe(tone)
})

it.each([0, null])('%s는 손익 색을 두지 않는다', (value) => {
  expect(profitTone(value)).toBeUndefined()
})
