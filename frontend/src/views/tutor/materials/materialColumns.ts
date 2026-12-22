import type { MaterialKind, MaterialRow } from '@/types/tutor'
import { actionLabels, formatPercent, formatShares, formatSignedWon, formatWon, orderTypeLabels } from '../tutorFormat'

type ValueFormat = 'won' | 'signedWon' | 'shares' | 'percent' | 'side' | 'orderType' | 'period' | 'businessDay' | 'text' | 'number'

export interface MaterialColumn {
  field: string
  label: string
  format: ValueFormat
}

export interface MaterialLayout {
  title: string
  /** 한 행을 항목 목록으로 보여 주는 화면(주문 확인창 등)은 card */
  layout: 'table' | 'card'
  columns: MaterialColumn[]
  sort?: (left: MaterialRow, right: MaterialRow) => number
}

const byNumber = (field: string, direction: 1 | -1) => (left: MaterialRow, right: MaterialRow) =>
  (Number(left[field]) - Number(right[field])) * direction
const byText = (field: string) => (left: MaterialRow, right: MaterialRow) =>
  String(left[field]).localeCompare(String(right[field]))

export const materialLayouts: Record<MaterialKind, MaterialLayout> = {
  QUOTE: { title: '시세표', layout: 'table', columns: [
    { field: 'price', label: '현재가', format: 'won' },
    { field: 'previousClose', label: '전일 종가', format: 'won' },
    { field: 'changeRate', label: '등락률', format: 'percent' },
  ] },
  ORDER_BOOK: { title: '호가창', layout: 'table', sort: byNumber('price', -1), columns: [
    { field: 'side', label: '구분', format: 'side' },
    { field: 'price', label: '호가', format: 'won' },
    { field: 'quantity', label: '잔량', format: 'shares' },
    { field: 'priority', label: '접수 순서', format: 'number' },
  ] },
  ORDER_HISTORY: { title: '주문 내역', layout: 'table', columns: [
    { field: 'time', label: '주문 시각', format: 'text' },
    { field: 'ordered', label: '주문 수량', format: 'shares' },
    { field: 'filled', label: '체결 수량', format: 'shares' },
    { field: 'remaining', label: '미체결 수량', format: 'shares' },
  ] },
  ORDER_CONFIRM: { title: '주문 확인', layout: 'card', columns: [
    { field: 'side', label: '주문 구분', format: 'side' },
    { field: 'orderType', label: '주문 방식', format: 'orderType' },
    { field: 'quantity', label: '주문 수량', format: 'shares' },
    { field: 'limitPrice', label: '주문 가격', format: 'won' },
  ] },
  BALANCE: { title: '잔고', layout: 'table', columns: [
    { field: 'symbol', label: '종목', format: 'text' },
    { field: 'quantity', label: '보유 수량', format: 'shares' },
    { field: 'reservedQuantity', label: '매도 대기', format: 'shares' },
    { field: 'availableQuantity', label: '매도 가능', format: 'shares' },
    { field: 'cash', label: '현금', format: 'won' },
    { field: 'reservedCash', label: '주문 대기 현금', format: 'won' },
    { field: 'availableCash', label: '주문 가능액', format: 'won' },
  ] },
  STATEMENT: { title: '정산 명세', layout: 'card', columns: [
    { field: 'grossProfit', label: '매매 차익', format: 'signedWon' },
    { field: 'fee', label: '수수료', format: 'won' },
    { field: 'tax', label: '세금', format: 'won' },
    { field: 'netProfit', label: '실제 손익', format: 'signedWon' },
  ] },
  CALENDAR: { title: '영업일 달력', layout: 'table', sort: byText('date'), columns: [
    { field: 'date', label: '날짜', format: 'text' },
    { field: 'isBusinessDay', label: '영업일 여부', format: 'businessDay' },
  ] },
  WITHDRAWAL: { title: '출금', layout: 'card', columns: [
    { field: 'date', label: '기준일', format: 'text' },
    { field: 'availableCash', label: '주문 가능 금액', format: 'won' },
    { field: 'withdrawableCash', label: '출금 가능 금액', format: 'won' },
  ] },
  ASSET_GRAPH: { title: '자산 그래프', layout: 'table', columns: [
    { field: 'time', label: '시각', format: 'text' },
    { field: 'label', label: '항목', format: 'text' },
    { field: 'amount', label: '금액', format: 'won' },
    { field: 'baseAmount', label: '기준 금액', format: 'won' },
    { field: 'weight', label: '비중', format: 'percent' },
  ] },
  CANDLE: { title: '캔들 차트', layout: 'table', sort: byText('date'), columns: [
    { field: 'date', label: '날짜', format: 'text' },
    { field: 'period', label: '기간', format: 'period' },
    { field: 'open', label: '시가', format: 'won' },
    { field: 'high', label: '고가', format: 'won' },
    { field: 'low', label: '저가', format: 'won' },
    { field: 'close', label: '종가', format: 'won' },
    { field: 'volume', label: '거래량', format: 'shares' },
    { field: 'movingAverage', label: '이동평균', format: 'won' },
  ] },
}

export function formatMaterialValue(value: MaterialRow[string] | undefined, format: ValueFormat): string {
  if (value === undefined || value === null) return '-'
  if (typeof value === 'boolean') return value ? '영업일' : '휴일'
  if (typeof value === 'number') {
    if (format === 'won') return formatWon(value)
    if (format === 'signedWon') return formatSignedWon(value)
    if (format === 'shares') return formatShares(value)
    if (format === 'percent') return formatPercent(value)
    return String(value)
  }
  if (format === 'side' && (value === 'BUY' || value === 'SELL')) return actionLabels[value]
  if (format === 'orderType' && (value === 'MARKET' || value === 'LIMIT')) return orderTypeLabels[value]
  if (format === 'period') return value === 'WEEK' ? '주봉' : value === 'DAY' ? '일봉' : value
  return value
}

/** 자료에 실제로 있는 열만 보여 준다. 선택 열(이동평균, 지정가 등)은 비어 있으면 숨긴다. */
export function visibleColumns(layout: MaterialLayout, rows: MaterialRow[]): MaterialColumn[] {
  return layout.columns.filter((column) => rows.some((row) => row[column.field] !== undefined && row[column.field] !== null))
}
