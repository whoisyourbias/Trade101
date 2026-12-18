import { expect, it } from 'vitest'
import { isStockCode } from '../stockCode'

it.each(['005930', '0008Z0'])('%s는 종목코드다', (code) => {
  expect(isStockCode(code)).toBe(true)
})

it.each([null, '', '12-34', '5930', 'a05930', '0059300'])('%s는 종목코드가 아니다', (code) => {
  expect(isStockCode(code)).toBe(false)
})
