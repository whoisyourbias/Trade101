import { toRaw } from 'vue'
import type { Bar, Interval } from '@/types/stockDetail'

export const chartHistoryByteLimit = 32 * 1024 * 1024

const chartHistoryRowLimit: Record<Interval, number> = {
  SECOND: 131_072, MINUTE: 8_192, HOUR: 4_096,
  DAY: 8_192, WEEK: 2_048, MONTH: 1_024,
}

// Chrome 159.0.8154.59, scripts/chart-heap-calibration.mjs. Max per type
// across six post-GC samples plus 25%. Keep the larger array header reserve.
const arrayHeader = 64
const arraySlot = 8
const mapHeader = 115
const mapEntry = 36
const setHeader = 95
const setEntry = 26
const barObject = 120
const proxy = 20
const stringHeader = 15

export function withinChartHistoryBytes(used: number, reserved: number, views: readonly ArrayBufferView[] = []) {
  if (used < 0 || reserved < 0) return false
  let bytes = used + reserved
  if (views.length) {
    const sources = new Set(views.map(view => view.buffer))
    for (const buffer of sources) bytes += buffer.byteLength
  }
  return bytes <= chartHistoryByteLimit
}

const groupEstimates = new WeakMap<readonly Bar[], number>()

function rowBytes(row: Bar) {
  const objects = barObject + proxy + (row.time == null ? 3 : 4) * stringHeader
  return objects + 2 * (row.startDate.length + row.endDate.length + row.status.length + (row.time?.length ?? 0))
}

function estimateGroup(group: readonly Bar[]) {
  const cached = groupEstimates.get(group)
  if (cached !== undefined) return cached
  const estimate = group.reduce((amount, row) => amount + rowBytes(row), arrayHeader + group.length * arraySlot)
  groupEstimates.set(group, estimate)
  return estimate
}

export function chartHistoryFits(interval: Interval, groups: readonly (readonly Bar[])[], pendingRows: readonly Bar[] = [],
  views: readonly ArrayBufferView[] = []) {
  const liveRows = groups[0]?.length ?? 0
  const olderRows = groups[1]?.length ?? 0
  const incomingRows = groups.slice(3).reduce((count, part) => count + part.length, pendingRows.length)
  const rowCount = liveRows + olderRows + incomingRows
  if (rowCount > chartHistoryRowLimit[interval]) return false
  // Retain source arrays while rebuilding older bars and the combined
  // viewport. The incoming page also needs assembly, sorting and a Map.
  const merge = 3 * (arrayHeader + rowCount * arraySlot)
  const assembly = 2 * (arrayHeader + incomingRows * arraySlot) + mapHeader + incomingRows * mapEntry
  const indexes = mapHeader + rowCount * mapEntry + mapHeader + groups.length * mapEntry
  const reserved = merge + assembly + indexes + setHeader + (groups.length + 1) * setEntry
  const all = [...new Set([...groups, pendingRows].map(group => toRaw(group)))]
  const total = all.reduce((sum, group) => sum + estimateGroup(group), 0)
  if (withinChartHistoryBytes(total, reserved, views)) return true

  // Recovery holds a sorted snapshot of the earlier view. Avoid allocating
  // a second index of every retained row when already near the limit.
  const previous = groups[2] && toRaw(groups[2])
  if (!previous?.length) return false
  const current = [...new Set(groups.slice(0, 2).map(group => toRaw(group)))]
  if (current.includes(previous)) return false
  const offsets = current.map(() => 0)
  let shared = 0
  for (const row of previous) {
    const key = row.time ?? row.startDate
    const reused = current.some((rows, i) => {
      let index = offsets[i]!
      while (index < rows.length && (rows[index]!.time ?? rows[index]!.startDate) < key) index++
      offsets[i] = index
      return index < rows.length && toRaw(rows[index]!) === toRaw(row)
    })
    if (reused) shared += rowBytes(row)
  }
  return withinChartHistoryBytes(total - shared, reserved, views)
}
