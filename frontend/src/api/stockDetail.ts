import { protectedChange } from './auth'
import type { HistoryPurpose, Selection } from '@/types/stockDetail'

type Confirmation = { selectionVersion: number }
type HistoryConfirmation = Confirmation & { resultTraceId?: string | null }
const endpoint = '/stocks/detail-subscription'
export function selectStockDetail(selection: Selection) {
  return protectedChange<Confirmation>('put', endpoint, selection)
}

export function requestStockHistory(selection: Selection, syncVersion: number, before: string, key: 'before' | 'beforeTime' | 'gapId' = 'before', gapBefore?: string, purpose: HistoryPurpose = 'DISPLAY') {
  const { streamEpoch, selectionVersion } = selection
  return protectedChange<HistoryConfirmation>('post', endpoint + '/history', { streamEpoch, selectionVersion, syncVersion, [key]: before,
    ...(gapBefore ? { gapBefore } : {}), ...(purpose === 'CONTEXT' ? { purpose } : {}) })
}

export function retryStockCorrection(selection: Selection, syncVersion: number) {
  const { streamEpoch, selectionVersion } = selection
  return protectedChange<Confirmation>('post', endpoint + '/correction-retry', { streamEpoch, selectionVersion, syncVersion })
}

export function releaseStockDetail(selection: Selection) {
  const { streamEpoch, selectionVersion } = selection
  return protectedChange<Confirmation>('delete', endpoint, { streamEpoch, selectionVersion })
}
