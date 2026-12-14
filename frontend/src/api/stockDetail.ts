import { protectedChange } from './auth'
import type { Selection } from '@/types/stockDetail'

type Confirmation = { selectionVersion: number }
const endpoint = '/stocks/detail-subscription'
export function selectStockDetail(selection: Selection) {
  return protectedChange<Confirmation>('put', endpoint, selection)
}

export function requestStockHistory(selection: Selection, syncVersion: number, before: string) {
  const { streamEpoch, selectionVersion } = selection
  return protectedChange<Confirmation>('post', endpoint + '/history', { streamEpoch, selectionVersion, syncVersion, before })
}

export function releaseStockDetail(selection: Selection) {
  const { streamEpoch, selectionVersion } = selection
  return protectedChange<Confirmation>('delete', endpoint, { streamEpoch, selectionVersion })
}
