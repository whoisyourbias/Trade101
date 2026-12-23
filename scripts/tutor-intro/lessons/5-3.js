import { box, ease, layer, line, type } from '../draw.js'
import { border, ink, muted, rose } from '../theme.js'

const candles = [
  { date: '2026-12-07', open: 5500, high: 5750, low: 5450, close: 5600 },
  { date: '2026-12-08', open: 5650, high: 5800, low: 5500, close: 5750 },
  { date: '2026-12-09', open: 6000, high: 6100, low: 5800, close: 5900 },
  { date: '2026-12-10', open: 5800, high: 5890, low: 5350, close: 5700 },
  { date: '2026-12-11', open: 5650, high: 5850, low: 5500, close: 5800 },
]
function toWeek(days) {
  return {
    date: days[0].date,
    open: days[0].open,
    high: Math.max(...days.map((row) => row.high)),
    low: Math.min(...days.map((row) => row.low)),
    close: days.at(-1).close,
  }
}
const week = toWeek(candles)
const trades = candles.map(({ date, open, close }) => ({ date: date.slice(5), open, close }))
const closes = trades.map(({ date, close }) => ({ date, close }))
const nextCloses = [...closes.slice(1), { date: '12-14', close: 5850 }]
function mean(days) {
  return days.reduce((sum, day) => sum + day.close, 0) / days.length
}
const average = mean(closes)

// 별도의 5거래일. 매일 시가보다 100원 높게 마치고 이튿날은 200원 낮게 출발한다.
const secondWeek = Array.from({ length: 5 }, (_, i) => {
  const open = 6500 - 100 * i
  return { date: '2026-11-' + (23 + i), open, high: open + 150, low: open - 50, close: open + 100 }
})
const secondTrades = secondWeek.map(({ date, open, close }) => ({
  date: date.slice(5),
  open,
  close,
}))
const downWeek = toWeek(secondWeek)

const changes = [
  ['월요일 첫 거래', '6,500원'],
  ['장중 상승 5번', '+500원'],
  ['다음 날 시가 차이', '−800원'],
  ['금요일 마감', '6,200원'],
]
const weeklyChart = {
  kind: 'CandleChart',
  rows: [downWeek],
  headline: '11월 23일 시작 주봉',
  note: '시가 6,500원 → 종가 6,200원',
}

function weeklyCandle(t) {
  const y = (price) => 129 + (week.high - price) * 0.4
  const body = ease(t, 20.86, 1)
  const wick = ease(t, 24.8, 1.2)
  for (const [value, label, opacity] of [
    [week.high, '주간 고가', wick],
    [week.close, '금요일 종가', 1],
    [week.open, '월요일 시가', 1],
    [week.low, '주간 저가', wick],
  ]) {
    layer(
      0,
      y(value),
      1,
      0,
      () => {
        line(99, 0, 172, 0, border, 3)
        type(label, 187, 0, 22, muted, 650, 'left')
        type(value.toLocaleString('ko-KR') + '원', 416, 0, 27, ink, 850, 'right')
      },
      opacity,
    )
  }
  const h = (y(week.open) - y(week.close)) * body
  line(93, y(week.close), 93, y(week.close) - (y(week.close) - y(week.high)) * wick, rose, 5)
  line(93, y(week.open), 93, y(week.open) + (y(week.low) - y(week.open)) * wick, rose, 5)
  box(51, y(week.open) - h, 84, h + 3, 2, rose)
  line(52, y(week.close), 134, y(week.close), rose, 4)
}

export default {
  title: '5-3   매일 양봉인데 주봉은 음봉?',
  topic: '일봉과 주봉의 방향, 5일선의 변화',
  notice: '가상 시세   ·   일봉과 주봉',
  subject: '별콩',
  seconds: 72,
  posterTime: 6.4,
  captions: [
    [0.17, 4.12, '한 주의 거래를 캔들 하나에 담아 볼까요?'],
    [4.25, 7.86, '하루씩 그린 일봉 다섯 개가 있어요.'],
    [7.98, 12.13, '이걸 한 주 단위로 묶은 게 주봉이에요.'],
    [12.3, 16.21, '이번 주 첫 거래는 월요일 5,500원,'],
    [16.34, 20.45, '마지막 거래는 금요일 5,800원이었어요.'],
    [20.6, 24.41, '이 두 가격으로 주봉의 몸통을 그려요.'],
    [24.57, 26.45, '위아래 꼬리의 끝은'],
    [26.45, 29.52, '한 주의 최고가와 최저가예요.'],
    [29.75, 34.04, '그런데 금요일에 보이는 5일선은 5,750원이에요.'],
    [34.23, 38.89, '매일 마지막에 거래된 가격 다섯 개를 평균한 값이죠.'],
    [39, 42.06, '다음 거래일엔 가장 오래된 종가를 빼고,'],
    [42.11, 45.06, '새 종가를 더해 평균을 다시 구해요.'],
    [45.36, 47.23, '다른 한 주를 볼까요?'],
    [47.49, 52.01, '매일 장중에 100원씩 올라 닷새 모두 양봉이에요.'],
    [52.11, 57.5, '하지만 다음 날 시가는 매번 전날 종가보다 200원 낮았어요.'],
    [57.7, 60.38, '하루하루 오른 폭은 합쳐서 500원,'],
    [60.42, 62.99, '낮게 시작한 폭은 총 800원이에요.'],
    [63.08, 67.7, '첫 가격보다 300원 낮게 끝나니 주봉은 음봉이에요.'],
    [67.81, 71.71, '어느 쪽이 더 크면 주봉도 양봉일까요?'],
  ],
  steps: ['주봉', '몸통', '5일선', '방향'],
  sources: [
    '2026-12-23 Trade101 concepts.json 및 tutorial-5-3.json',
    '2026-12-23 https://help.stockcharts.com/data-and-ticker-symbols/data-availability/data-bar-periods',
    '2026-12-23 https://www.kcie.or.kr/mobile/guide/2/13/web_view?content_idx=1317',
    '2026-12-23 https://regulation.krx.co.kr/contents/RGL/03/03020100/RGL03020100.jsp',
  ],
  scenes: [
    {
      at: 0,
      tag: '차트 읽기',
      lead: '한 주의 거래를',
      focus: '캔들 하나에?',
      step: 0,
      panel: '주봉 차트',
      app: {
        kind: 'CandleChart',
        rows: [week],
        headline: '12월 7일에 시작한 한 주',
        note: '월요일부터 금요일까지',
      },
    },
    {
      at: 4.19,
      tag: '일봉',
      lead: '하루에 하나씩',
      focus: '일봉 다섯 개',
      step: 0,
      panel: '일봉 차트',
      app: {
        kind: 'CandleChart',
        rows: candles,
        headline: '12월 7일~11일',
        note: '월 · 화 · 수 · 목 · 금',
      },
    },
    {
      at: 7.93,
      tag: '주봉',
      lead: '한 주를 묶으면',
      focus: '주봉 한 개',
      step: 0,
      panel: '주봉 차트',
      app: {
        kind: 'CandleChart',
        rows: [week],
        headline: '같은 기간의 주봉',
        note: '첫 거래일은 12월 7일',
      },
    },
    {
      at: 12.2,
      tag: '주봉 시가',
      lead: '월요일 첫 거래',
      focus: '5,500원',
      step: 1,
      panel: '일별 시세',
      app: { kind: 'CANDLE', rows: trades, focus: [0, 1], headline: '이번 주의 시작' },
    },
    {
      at: 16.27,
      tag: '주봉 종가',
      lead: '금요일 마지막 거래',
      focus: '5,800원',
      step: 1,
      panel: '일별 시세',
      app: { kind: 'CANDLE', rows: trades, focus: [4, 2], headline: '이번 주의 마감' },
    },
    {
      at: 20.53,
      tag: '주봉의 몸통',
      lead: '끝 가격이 더 높아',
      focus: '이번 주는 양봉',
      tone: 'buy',
      step: 1,
      panel: '주봉 확대',
      draw: weeklyCandle,
    },
    {
      at: 24.5,
      tag: '주봉의 꼬리',
      lead: '한 주 동안의',
      focus: '고가와 저가',
      step: 1,
      panel: '주봉 확대',
      panelAt: 20.53,
      draw: weeklyCandle,
    },
    {
      at: 29.64,
      tag: '금요일 5일선',
      lead: '5일선의 값은',
      focus: average.toLocaleString('ko-KR') + '원',
      step: 2,
      panel: '금요일 시세',
      app: {
        kind: 'CANDLE',
        rows: [{ ...closes.at(-1), movingAverage: average }],
        focus: [0, 2],
        headline: '종가와 5일 이동평균',
        note: '금요일 종가 5,800원',
      },
    },
    {
      at: 34.14,
      tag: '이동평균',
      lead: '5거래일의 종가를',
      focus: '더하고 5로 나누기',
      step: 2,
      panel: '일별 종가',
      app: { kind: 'CANDLE', rows: closes, note: '종가 다섯 개의 평균 5,750원' },
    },
    {
      at: 38.94,
      tag: '5일선 갱신',
      lead: '가장 오래된 종가',
      focus: '5,600원 제외',
      step: 2,
      panel: '기존 5거래일',
      app: { kind: 'CANDLE', rows: closes, focus: [0, 1], headline: '12월 7일~11일 종가' },
    },
    {
      at: 42.08,
      tag: '다음 거래일',
      lead: '5,850원을 넣으면',
      focus: '새 평균 5,800원',
      step: 2,
      panel: '최근 5거래일',
      app: {
        kind: 'CANDLE',
        rows: nextCloses,
        focus: [4, 1],
        note: '새 5일선 ' + mean(nextCloses).toLocaleString('ko-KR') + '원',
      },
    },
    {
      at: 45.24,
      tag: '다른 한 주의 기록',
      lead: '11월 23일~27일',
      focus: '한 주를 보면?',
      step: 3,
      panel: '일봉 차트',
      app: {
        kind: 'CandleChart',
        rows: secondWeek,
        headline: '다른 한 주의 일봉 5개',
        note: '월요일부터 금요일까지',
      },
    },
    {
      at: 47.37,
      tag: '매일 시가와 종가 비교',
      lead: '하루에 100원씩 ↑',
      focus: '닷새 모두 양봉',
      step: 3,
      tone: 'buy',
      panel: '일봉 차트',
      app: {
        kind: 'CandleChart',
        rows: secondWeek,
        focus: [0, 0],
        headline: '매일 시가보다 높게 마감',
        note: '첫날 6,500원 → 6,600원',
      },
    },
    {
      at: 52.06,
      tag: '날짜가 바뀌면',
      lead: '월요일 종가는',
      focus: '6,600원',
      step: 3,
      panel: '일별 시세',
      app: { kind: 'CANDLE', rows: secondTrades, focus: [0, 2], headline: '전날 마지막 거래' },
    },
    {
      at: 53.95,
      tag: '다음 날의 출발점',
      lead: '화요일은 6,400원',
      focus: '200원 낮게 시작',
      step: 3,
      tone: 'sell',
      panel: '일별 시세',
      app: { kind: 'CANDLE', rows: secondTrades, focus: [1, 1], headline: '화~금 매일 200원씩 ↓' },
    },
    {
      at: 57.6,
      tag: '시가에서 종가까지',
      lead: '100원씩 5번',
      focus: '총 500원 상승',
      step: 3,
      tone: 'buy',
      panel: '한 주의 변화',
      rows: changes,
      highlight: 1,
    },
    {
      at: 60.4,
      tag: '전날 종가에서 시가까지',
      lead: '200원씩 4번',
      focus: '총 800원 하락',
      step: 3,
      tone: 'sell',
      panel: '한 주의 변화',
      rows: changes,
      highlight: 2,
    },
    {
      at: 63.04,
      tag: '주봉 시가와 종가',
      lead: '500원 − 800원',
      focus: '300원 하락',
      step: 3,
      tone: 'sell',
      panel: '주봉 차트',
      app: weeklyChart,
    },
    {
      at: 65.8,
      tag: '한 주의 방향',
      lead: '일봉은 모두 양봉',
      focus: '주봉은 음봉',
      step: 3,
      tone: 'sell',
      panel: '주봉 차트',
      panelAt: 63.04,
      app: weeklyChart,
    },
    {
      at: 67.76,
      tag: '직접 생각해 보기',
      lead: '주봉도 양봉이 되려면',
      focus: '어느 쪽이 더 커야 할까?',
      step: 3,
      panel: '한 주의 비교',
      rows: [
        ['장중에 오른 폭', '5일 합계'],
        ['낮게 시작한 폭', '4번의 합계'],
        ['주봉이 양봉일 때', '어느 쪽이 클까?'],
      ],
      highlight: 2,
    },
  ],
}
