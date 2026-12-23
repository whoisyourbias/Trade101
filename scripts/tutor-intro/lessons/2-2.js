import { box, layer, pop, type } from '../draw.js'
import { ink, muted, purple, tint } from '../theme.js'

function history(filled, column, headline, note) {
  return {
    kind: 'ORDER_HISTORY',
    rows: [{ ordered: 6, filled, remaining: 6 - filled }],
    focus: column === undefined ? undefined : [0, column],
    headline,
    note,
  }
}

function splitOrder(t, dt) {
  type('주문 수량', 225, 151, 25, muted, 650)
  type('6주', 225, 209, 48, ink, 850)
  for (let i = 0; i < 6; i++) {
    const filled = i < 2
    layer(65 + 64 * i, 307, pop(dt, 0.33 + i * 0.13), 0, () => {
      box(-27, -33, 54, 66, 11, filled ? purple : tint)
      type('1주', 0, 0, 23, filled ? 'white' : purple, 800)
    })
  }
  type('체결 2주', 97, 386, 27, purple, 800)
  type('대기 4주', 289, 386, 27, muted, 750)
}

export default {
  seconds: 38,
  captions: [
    [0.19, 4.22, '주문이 접수됐다는데, 왜 보유 주식은 그대로일까요?'],
    [4.39, 8.47, '두 시에 별콩 여섯 주를 사겠다고 주문했어요.'],
    [8.59, 12.82, '접수는 증권사가 내 주문을 받았다는 뜻이에요.'],
    [12.94, 17.02, '잠시 뒤, 두 주가 실제로 거래됐어요.'],
    [17.14, 21.77, '주문한 수량 중 일부만 거래된 걸 부분 체결이라고 해요.'],
    [21.89, 26.27, '계좌에는 두 주가 들어오고, 네 주는 아직 기다려요.'],
    [26.39, 30.07, '이렇게 거래를 기다리는 수량이 미체결 수량이에요.'],
    [30.19, 33.27, '그 뒤에 한 주가 더 체결됐다면,'],
    [33.34, 37.22, '어떤 숫자가 늘고, 어떤 숫자가 줄어들까요?'],
  ],

  title: '2-2   주문했는데 주식이 안 보여요',
  notice: '가상 거래   ·   시작 보유량 0주',
  subject: '별콩',
  steps: ['접수', '체결', '미체결', '비교'],
  scenes: [
    {
      at: 0,
      tag: '주문 직후',
      lead: '주문을 넣었는데',
      focus: '보유량은 왜 0주일까?',
      step: 0,
      panel: '내 계좌',
      app: {
        kind: 'BALANCE',
        rows: [{ symbol: '별콩', quantity: 0 }],
        headline: '매수 주문 접수',
        note: '아직 거래 전',
        focus: [0, 1],
      },
    },
    {
      at: 4.33,
      tag: '오후 2시',
      lead: '사겠다고 주문한',
      focus: '수량은 여섯 주',
      step: 0,
      panel: '주문 내역',
      app: history(0, 0, '매수 주문 접수', '접수 시각 오후 2시'),
    },
    {
      at: 8.55,
      tag: '접수',
      lead: '증권사가 주문을',
      focus: '받았어요',
      step: 0,
      panel: '주문 내역',
      app: history(0, 1, '체결 수량은 0주', '6주 모두 대기 중'),
    },
    {
      at: 12.89,
      tag: '체결',
      lead: '실제로 거래된',
      focus: '수량은 두 주',
      step: 1,
      panel: '주문 내역',
      app: history(2, 1, '잠시 뒤 같은 주문', '6주 중 2주 체결'),
    },
    {
      at: 17.07,
      tag: '부분 체결',
      lead: '주문한 수량 중',
      focus: '일부만 거래됐어요',
      step: 1,
      panel: '매수 6주',
      draw: splitOrder,
    },
    {
      at: 21.87,
      tag: '잔고 확인',
      lead: '계좌에 들어온 건',
      focus: '체결된 두 주',
      step: 1,
      panel: '내 계좌',
      app: {
        kind: 'BALANCE',
        rows: [{ symbol: '별콩', quantity: 2 }],
        headline: '처음 0주에서 2주로',
        note: '나머지 4주는 대기',
        focus: [0, 1],
      },
    },
    {
      at: 26.35,
      tag: '미체결',
      lead: '아직 거래를',
      focus: '기다리는 네 주',
      step: 2,
      panel: '주문 내역',
      app: history(2, 2, '주문 6주 중 체결 2주', '나머지 4주가 미체결'),
    },
    {
      at: 30.15,
      tag: '추가 체결',
      lead: '여기서 한 주가',
      focus: '더 체결된다면?',
      step: 3,
      panel: '추가 체결 전',
      app: history(2, undefined, '바뀌기 전 주문 내역', '체결 수량에 주목해요'),
    },
    {
      at: 33.3,
      tag: '직접 생각해 보기',
      lead: '어떤 수량이 늘고',
      focus: '어떤 수량이 줄까요?',
      step: 3,
      panel: '추가 체결 후',
      rows: [
        ['주문 수량', '6주'],
        ['체결 수량', '?'],
        ['미체결 수량', '?'],
      ],
    },
  ],
  sources: [
    '2026-12-23 Trade101 concepts.json 및 tutorial-2-2.json',
    '한국거래소 매매거래 절차 2026-12-22 · docs/verification/tutor-curation/runs/2026-12-22-v2/sources.json R1',
    '한국거래소 접속매매 시 매매체결방법 2026-12-23 · https://regulation.krx.co.kr/contents/RGL/03/03010203/RGL03010203.jsp',
  ],
}
