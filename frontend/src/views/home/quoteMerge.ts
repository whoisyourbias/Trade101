import type { PopularStock, PopularStockSnapshot, Trade } from '@/types/stock'

// Date.parse가 버리는 밀리초 아래 자릿수까지 비교한다.
export function compareTime(left: string, right: string) {
  const fraction = (value: string) => Number(/\.(\d+)/.exec(value)?.[1]?.padEnd(9, '0') ?? 0)
  return Date.parse(left) - Date.parse(right) || fraction(left) - fraction(right)
}

export function validTrade(value: Trade | null): value is Trade {
  return (
    typeof value?.stockCode === 'string' &&
    typeof value.observedAt === 'string' &&
    Number.isFinite(Date.parse(value.observedAt)) &&
    (value.currentPrice === null || value.currentPrice >= 0) &&
    [value.currentPrice, value.changeAmount, value.changeRatePercent].every(
      (n) => n === null || Number.isFinite(n),
    )
  )
}

export function mergeTrade(stock: PopularStock, trade: Trade) {
  if (
    stock.stockCode !== trade.stockCode ||
    (stock.quoteCheckedAt && compareTime(trade.observedAt, stock.quoteCheckedAt) < 0)
  )
    return false
  const { currentPrice, changeAmount, changeRatePercent, observedAt } = trade
  Object.assign(stock, {
    currentPrice,
    changeAmount,
    changeRatePercent,
    quoteCheckedAt: observedAt,
    quoteStatus: [currentPrice, changeAmount, changeRatePercent].includes(null)
      ? 'PARTIAL'
      : 'AVAILABLE',
  })
  return true
}

export function mergeRanking(next: PopularStockSnapshot, previous?: PopularStockSnapshot) {
  const seen = new Set<string>()
  const items = [...next.items]
    .sort((a, b) => a.rank - b.rank)
    .filter((item) => {
      if (seen.has(item.stockCode)) return false
      seen.add(item.stockCode)
      return true
    })
    .slice(0, 20)
  for (const row of items) {
    const old = previous?.items.find((item) => item.stockCode === row.stockCode)
    if (
      old?.quoteCheckedAt &&
      (!row.quoteCheckedAt || compareTime(old.quoteCheckedAt, row.quoteCheckedAt) >= 0)
    ) {
      const { currentPrice, changeAmount, changeRatePercent, quoteCheckedAt, quoteStatus } = old
      Object.assign(row, {
        currentPrice,
        changeAmount,
        changeRatePercent,
        quoteCheckedAt,
        quoteStatus,
      })
    }
  }
  return { ...next, items }
}
