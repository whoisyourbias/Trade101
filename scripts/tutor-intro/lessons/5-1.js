import { box, ease, layer, line, type } from '../draw.js'
import { border, ink, muted, rose } from '../theme.js'

const yesterday = { date: '2026-12-07', open: 6450, high: 6500, low: 6250, close: 6300 }
const today = { date: '2026-12-08', open: 6200, high: 6500, low: 6100, close: 6400 }
const candles = [yesterday, today]
const comparison = candles.map(({ date, open, close }) => ({ date: date.slice(5), open, close }))

// 다음 두 거래일은 봉의 색과 전일 대비 방향이 엇갈린다.
const later = [
  today,
  { date: '2026-12-09', open: 6700, high: 6800, low: 6400, close: 6500 },
  { date: '2026-12-10', open: 6000, high: 6250, low: 5900, close: 6200 },
]
const daily = later.map(({ date, open, close }) => ({ date: date.slice(5), open, close }))

function chart(headline, note, index) {
  return { kind: 'CandleChart', rows: candles, headline, note, focus: [index, 0] }
}

// 실습 앱의 두 번째 캔들을 확대해 같은 가격 축에 몸통과 꼬리를 순서대로 그린다.
function explainCandle(t) {
  const y = (price) => 150 + (today.high - price) * 0.65
  const body = ease(t, 17.38, 1.2)
  const wick = ease(t, 20.95, 1)
  line(122, y(today.close), 122, y(today.close) - (y(today.close) - y(today.high)) * wick, rose, 5)
  line(122, y(today.open), 122, y(today.open) + (y(today.low) - y(today.open)) * wick, rose, 5)
  for (const [value, label, strength] of [
    [today.high, '고가', wick],
    [today.close, '종가', 1],
    [today.open, '시가', 1],
    [today.low, '저가', wick],
  ]) {
    layer(
      0,
      y(value),
      1,
      0,
      () => {
        line(135, 0, 210, 0, border, 3)
        type(label, 228, 0, 23, muted, 650, 'left')
        type(value.toLocaleString('ko-KR') + '원', 413, 0, 29, ink, 850, 'right')
      },
      strength,
    )
  }
  const height = y(today.open) - y(today.close)
  box(79, y(today.open) - height * body, 86, 4 + height * body, 2, rose)
  line(80, y(today.close), 164, y(today.close), rose, 4)
}

export default {
  title: '5-1   음봉인데 주가가 올랐다고?',
  topic: '일봉과 전일 대비 등락률',
  notice: '가상 시세   ·   일봉',
  subject: '별콩',
  seconds: 71,
  posterTime: 23,
  captions: [
    [0.2, 3.99, '작은 막대 하나에 가격이 네 개나 들어 있어요.'],
    [4.1, 7.65, '하루의 거래를 담은 캔들, 일봉이에요.'],
    [7.79, 12.54, '별콩의 첫 거래 가격은 6,200원. 이게 시가예요.'],
    [12.68, 16.99, '마지막 거래 가격인 종가는 6,400원이에요.'],
    [17.13, 20.68, '두 가격 사이를 채우면 몸통이 돼요.'],
    [20.84, 25.69, '위아래 꼬리의 끝은 그날의 최고가와 최저가예요.'],
    [25.84, 29.97, '종가가 시가보다 높으면 양봉, 낮으면 음봉이죠.'],
    [30.11, 34.84, '그런데 전날보다 얼마나 올랐는지도 궁금하네요.'],
    [34.97, 38.88, '전날의 마지막 거래 가격은 6,300원이에요.'],
    [39.06, 43.65, '오늘 종가와 전일 종가를 비교하면 100원 올랐어요.'],
    [43.76, 49.06, '다음 날은 6,700원에 시작해 6,500원에 마쳤어요.'],
    [49.25, 53.4, '시가보다 200원 내려 파란색 음봉이에요.'],
    [53.59, 58.29, '그래도 전날 종가보다 100원 높아, 전일 대비로는 상승이죠.'],
    [58.4, 63.14, '그다음 날은 6,000원에서 6,200원으로 올랐어요.'],
    [63.3, 67.48, '붉은 양봉이지만 전날보다 300원 내렸죠.'],
    [67.8, 70.74, '두 비교의 기준은 어떻게 달랐나요?'],
  ],
  steps: ['일봉', '몸통', '꼬리', '등락률'],
  sources: [
    '2026-12-23 Trade101 concepts.json 및 tutorial-5-1.json',
    '2026-12-23 https://www.kcie.or.kr/mobile/guide/2/13/web_view?content_idx=1317',
    '2026-12-23 https://www.schwab.com/learn/story/how-to-read-stock-charts-and-trading-patterns',
    '2026-12-23 https://regulation.krx.co.kr/contents/RGL/03/03020100/RGL03020100.jsp',
  ],
  scenes: [
    {
      at: 0,
      tag: '캔들 읽기',
      lead: '작은 막대 안에',
      focus: '가격이 네 개?',
      step: 0,
      panel: '일봉 차트',
      app: chart('오른쪽 봉을 보세요', '12월 8일의 거래', 1),
    },
    {
      at: 4.05,
      tag: '일봉',
      lead: '하루의 거래를',
      focus: '캔들 하나에',
      step: 0,
      panel: '12월 8일',
      app: {
        kind: 'CANDLE',
        rows: [{ open: today.open, high: today.high, low: today.low, close: today.close }],
        headline: '하루의 네 가격',
        note: '시가 · 고가 · 저가 · 종가',
      },
    },
    {
      at: 7.72,
      tag: '시가',
      lead: '오늘 첫 거래',
      focus: '6,200원',
      step: 1,
      panel: '일별 시세',
      app: {
        kind: 'CANDLE',
        rows: comparison,
        focus: [1, 1],
        headline: '12월 8일의 시작',
        note: '시가 = 첫 거래 가격',
      },
    },
    {
      at: 12.61,
      tag: '종가',
      lead: '오늘 마지막 거래',
      focus: '6,400원',
      step: 1,
      panel: '일별 시세',
      app: {
        kind: 'CANDLE',
        rows: comparison,
        focus: [1, 2],
        headline: '12월 8일의 마감',
        note: '종가 = 마지막 거래 가격',
      },
    },
    {
      at: 17.06,
      tag: '몸통',
      lead: '처음과 끝',
      focus: '두 가격 사이',
      step: 1,
      panel: '12월 8일 확대',
      draw: explainCandle,
    },
    {
      at: 20.76,
      tag: '꼬리',
      lead: '가장 높은 가격과',
      focus: '가장 낮은 가격',
      step: 2,
      panel: '12월 8일 확대',
      panelAt: 17.06,
      draw: explainCandle,
    },
    {
      at: 25.76,
      tag: '양봉',
      lead: '시가보다 종가가',
      focus: '높은 날',
      step: 2,
      tone: 'buy',
      panel: '일봉 차트',
      app: chart('12월 8일 양봉', '6,200원 → 6,400원', 1),
    },
    {
      at: 28,
      tag: '음봉',
      lead: '시가보다 종가가',
      focus: '낮은 날',
      step: 2,
      tone: 'sell',
      panel: '일봉 차트',
      app: chart('12월 7일 음봉', '6,450원 → 6,300원', 0),
    },
    {
      at: 30.04,
      tag: '비교 기준',
      lead: '전날보다',
      focus: '얼마나 올랐을까?',
      step: 3,
      panel: '일별 시세',
      app: {
        kind: 'CANDLE',
        rows: comparison,
        headline: '두 거래일의 시세',
        note: '전날은 12월 7일',
      },
    },
    {
      at: 34.9,
      tag: '전일 종가',
      lead: '직전 거래일의',
      focus: '마지막 가격',
      step: 3,
      panel: '일별 시세',
      app: { kind: 'CANDLE', rows: comparison, focus: [0, 2], headline: '전일 종가 6,300원' },
    },
    {
      at: 38.97,
      tag: '전일 대비 등락률',
      lead: '6,300원 → 6,400원',
      focus: '100원 상승',
      step: 3,
      tone: 'buy',
      panel: '일별 시세',
      app: {
        kind: 'CANDLE',
        rows: comparison,
        focus: [1, 2],
        headline: '전날과 오늘의 종가 비교',
        note: '100원 ÷ 6,300원 ≈ +1.59%',
      },
    },
    {
      at: 43.7,
      tag: '12월 9일',
      lead: '6,700원에 시작해',
      focus: '6,500원에 마감',
      step: 3,
      panel: '일별 시세',
      app: {
        kind: 'CANDLE',
        rows: daily.slice(0, 2),
        focus: [1, 1],
        headline: '12월 9일의 시가와 종가',
        note: '봉 색은 시가와 비교해요',
      },
    },
    {
      at: 49.17,
      tag: '12월 9일 일봉',
      lead: '시가보다 200원 ↓',
      focus: '파란색 음봉',
      step: 3,
      tone: 'sell',
      panel: '일봉 차트',
      app: {
        kind: 'CandleChart',
        rows: later.slice(0, 2),
        focus: [1, 0],
        headline: '12월 9일의 거래',
        note: '시가 6,700원 → 종가 6,500원',
      },
    },
    {
      at: 53.51,
      tag: '12월 9일 전일 대비',
      lead: '음봉인데도',
      focus: '전날보다 100원 ↑',
      step: 3,
      tone: 'buy',
      panel: '일별 시세',
      app: {
        kind: 'CANDLE',
        rows: daily.slice(0, 2),
        focus: [1, 2],
        headline: '전일 종가 6,400원',
        note: '시가보다 ↓ · 전일 종가보다 ↑',
      },
    },
    {
      at: 58.35,
      tag: '12월 10일 일봉',
      lead: '시가보다 200원 ↑',
      focus: '붉은 양봉',
      step: 3,
      tone: 'buy',
      panel: '일봉 차트',
      app: {
        kind: 'CandleChart',
        rows: later,
        focus: [2, 0],
        headline: '12월 10일의 거래',
        note: '시가 6,000원 → 종가 6,200원',
      },
    },
    {
      at: 63.22,
      tag: '12월 10일 전일 대비',
      lead: '양봉인데도',
      focus: '전날보다 300원 ↓',
      step: 3,
      tone: 'sell',
      panel: '일별 시세',
      app: {
        kind: 'CANDLE',
        rows: daily,
        focus: [2, 2],
        headline: '전일 종가 6,500원',
        note: '시가보다 ↑ · 전일 종가보다 ↓',
      },
    },
    {
      at: 67.64,
      tag: '직접 생각해 보기',
      lead: '봉 색과 전일 등락',
      focus: '각각의 기준은?',
      step: 3,
      panel: '일별 시세',
      app: {
        kind: 'CANDLE',
        rows: daily,
        headline: '같은 종가, 다른 기준',
        note: '12월 9일과 10일을 보세요',
      },
    },
  ],
}
