export type ProfitTone = 'gain' | 'loss'

/** 손익 방향을 전역 `.gain`·`.loss` 클래스로 바꾼다. 0과 값 없음은 중립이다. */
export function profitTone(value: number | null): ProfitTone | undefined {
  if (value === null || value === 0) return undefined
  return value > 0 ? 'gain' : 'loss'
}
