import { box, circle, ease, layer, line, mix, type } from '../draw.js'
import { border, ink, muted, purple, tint } from '../theme.js'

const volumes = [160, 220, 780, 240, 330]
const prices = [3800, 3900, 3700, 3950, 4150]
// 월요일부터 5일선을 그릴 수 있게 직전 4거래일의 종가도 계산에 넣는다.
const history = [3650, 3850, 3900, 3900, ...prices]
const trades = prices.map((close, i) => ({
  date: '12-' + String(7 + i).padStart(2, '0'),
  close,
  volume: volumes[i],
}))
const averages = trades.map(({ date, close }, i) => ({
  date,
  close,
  movingAverage: history.slice(i, i + 5).reduce((sum, value) => sum + value, 0) / 5,
}))

const x = (i) => 63 + i * 81
const y = (value) => 251 - (value - 3700) * 0.21

function priceLine(values, color, t, start) {
  values.forEach((price, i) => {
    const p = ease(t, start + 0.22 * i, 0.25)
    if (i && p)
      line(
        x(i - 1),
        y(values[i - 1]),
        mix(x(i - 1), x(i), p),
        mix(y(values[i - 1]), y(price), p),
        color,
        4,
      )
    if (p) circle(x(i), y(price), 6 * p, color)
  })
}

function trends(t) {
  const average = t >= 20.65
  const highlight = ease(t, 4.44, 0.5)
  type('종가', 35, 121, 24, ink, 800, 'left')
  line(92, 121, 123, 121, ink, 4)
  if (average) {
    type('5일선', 298, 121, 24, purple, 800, 'left')
    line(368, 121, 410, 121, purple, 4)
  }
  line(30, 200, 420, 200, border, 1)
  priceLine(prices, ink, t, -0.15)
  if (average)
    priceLine(
      averages.map((row) => row.movingAverage),
      purple,
      t,
      21.4,
    )
  line(30, 274, 420, 274, border, 2)
  if (!average) layer(0, 0, 1, 0, () => box(26, 282, 398, 137, 15, tint), highlight)
  type('거래량', 35, 305, 23, purple, 800, 'left')
  for (let i = 0; i < 5; i++) {
    const h = volumes[i] * 0.135 * ease(t, 0.6 + 0.14 * i, 0.6)
    if (h) box(x(i) - 21, 405 - h, 42, h, 4, purple)
    type('월화수목금'[i], x(i), 438, 23, muted, 650)
  }
}

export default {
  title: '5-2   차트에서 가격 외에 무엇을 볼 수 있을까?',
  notice: '가상 시세   ·   12월 7일~11일',
  subject: '별콩',
  seconds: 44,
  posterTime: 23.8,
  captions: [
    [0.2, 4.23, '거래가 가장 활발한 날, 주가도 가장 높았을까요?'],
    [4.43, 8.43, '밑에 있는 막대는 하루 동안 거래된 주식 수를 보여 줘요.'],
    [8.56, 11.34, '이걸 거래량이라고 해요.'],
    [11.48, 15.97, '별콩은 수요일에 780주나 거래됐어요.'],
    [16.1, 20.53, '그런데 그날의 마지막 가격인 종가는 가장 낮았죠.'],
    [20.75, 24.47, '가격의 흐름을 보려면 이동평균선도 살펴보세요.'],
    [24.65, 29.43, '5일선은 최근 5거래일의 종가를 평균해 이은 선이에요.'],
    [29.6, 34.3, '금요일 종가는 4,150원, 평균은 3,900원이에요.'],
    [34.49, 38.38, '종가가 5일선보다 위에 있다는 건 확인할 수 있죠.'],
    [38.57, 43.4, '그럼 다음 거래일의 가격도 이 자료만으로 알 수 있을까요?'],
  ],
  steps: ['거래량', '종가', '5일선', '판단'],
  sources: [
    '2026-12-23 Trade101 concepts.json 및 tutorial-5-2.json',
    '2026-12-23 https://www.kcie.or.kr/mobile/guide/2/13/web_view?content_idx=1317',
    '2026-12-23 https://regulation.krx.co.kr/contents/RGL/03/03020100/RGL03020100.jsp',
  ],
  scenes: [
    {
      at: 0,
      tag: '차트 읽기',
      lead: '거래가 가장 많은 날',
      focus: '주가도 가장 높을까?',
      step: 0,
      panel: '한 주의 시세',
      draw: trends,
    },
    {
      at: 4.34,
      tag: '아래쪽 막대',
      lead: '하루에 거래된',
      focus: '주식은 몇 주?',
      step: 0,
      panel: '한 주의 시세',
      panelAt: 0,
      draw: trends,
    },
    {
      at: 8.5,
      tag: '거래량',
      lead: '거래된 주식 수가',
      focus: '거래량',
      step: 0,
      panel: '한 주의 시세',
      panelAt: 0,
      draw: trends,
    },
    {
      at: 11.41,
      tag: '거래량 비교',
      lead: '수요일에만',
      focus: '780주 거래',
      step: 0,
      panel: '일별 시세',
      app: { kind: 'CANDLE', rows: trades, focus: [2, 2], headline: '12월 9일 수요일' },
    },
    {
      at: 16.04,
      tag: '종가 비교',
      lead: '수요일 종가는',
      focus: '가장 낮은 3,700원',
      step: 1,
      panel: '일별 시세',
      app: { kind: 'CANDLE', rows: trades, focus: [2, 1], headline: '같은 날의 종가는?' },
    },
    {
      at: 20.65,
      tag: '이동평균선',
      lead: '종가의 흐름을',
      focus: '평균으로 보면?',
      step: 2,
      panel: '한 주의 시세',
      draw: trends,
    },
    {
      at: 24.56,
      tag: '5일선',
      lead: '최근 5거래일의',
      focus: '종가 평균을 연결',
      step: 2,
      panel: '일별 시세',
      app: { kind: 'CANDLE', rows: averages, headline: '날마다 평균을 다시 계산' },
    },
    {
      at: 29.52,
      tag: '금요일 종가',
      lead: '12월 11일 종가',
      focus: '4,150원',
      step: 2,
      panel: '일별 시세',
      app: { kind: 'CANDLE', rows: averages, focus: [4, 1], headline: '금요일의 마지막 거래' },
    },
    {
      at: 31.97,
      tag: '금요일 5일선',
      lead: '월~금 종가 평균',
      focus: '3,900원',
      step: 2,
      panel: '일별 시세',
      app: { kind: 'CANDLE', rows: averages, focus: [4, 2], headline: '금요일의 이동평균' },
    },
    {
      at: 34.39,
      tag: '두 가격의 위치',
      lead: '금요일 종가는',
      focus: '5일선 위에',
      step: 3,
      panel: '한 주의 시세',
      draw: trends,
    },
    {
      at: 38.47,
      tag: '직접 생각해 보기',
      lead: '이 자료로',
      focus: '다음 가격도 알까?',
      step: 3,
      panel: '일별 시세',
      app: { kind: 'CANDLE', rows: averages, headline: '금요일까지의 기록' },
    },
  ],
}
