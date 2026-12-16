import { protectedChange } from './auth'
import type { Selection } from '@/types/stockDetail'

type Confirmation = { selectionVersion: number }
type HistoryConfirmation = Confirmation & { resultTraceId?: string | null }
const endpoint = '/stocks/detail-subscription'
export function selectStockDetail(selection: Selection) {
  return protectedChange<Confirmation>('put', endpoint, selection)
}

export function requestStockHistory(selection: Selection, syncVersion: number, before: string, key: 'before' | 'beforeTime' | 'gapId' = 'before', gapBefore?: string) {
  const { streamEpoch, selectionVersion } = selection
  return protectedChange<HistoryConfirmation>('post', endpoint + '/history', { streamEpoch, selectionVersion, syncVersion, [key]: before, ...(gapBefore ? { gapBefore } : {}) })
}

export function retryStockCorrection(selection: Selection, syncVersion: number) {
  const { streamEpoch, selectionVersion } = selection
  return protectedChange<Confirmation>('post', endpoint + '/correction-retry', { streamEpoch, selectionVersion, syncVersion })
}

export function releaseStockDetail(selection: Selection) {
  const { streamEpoch, selectionVersion } = selection
  return protectedChange<Confirmation>('delete', endpoint, { streamEpoch, selectionVersion })
}
