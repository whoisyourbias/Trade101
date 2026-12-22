# 튜토리얼 실습과 완료 판정 명세 (#170)

회원은 주문 없이 자료만 읽고 수업을 마칠 수 있다. 주문과 답변이 섞인 수업에서는 앞서 실행한 주문이 다음 문항의 잔고를 결정한다. 답변 자체는 계좌를 바꾸지 않는다.

[학습 리포트 전환 설계](2026-12-21-ai-tutor-redesign.md)는 수업의 목표와 구성을 다룬다. 이 문서는 [#170](https://github.com/whoisyourbias/Trade101/issues/170)의 구현을 기준으로 콘텐츠 파일, 회원 요청, 내부 완료 결과를 구분한다. 담당자별 합의 상태와 변경 논의는 이슈에서 관리한다.

| 작업 | 먼저 볼 부분 | 확인할 질문 |
| --- | --- | --- |
| #166·#173 콘텐츠 작성 | [단계 작성](#단계-작성) · [자료 형식](#자료-형식) | 예시와 회원 계좌 중 무엇을 근거로 답하는가? |
| #168 회원 화면 | [진행과 재시도](#진행과-재시도) · [거절과 오류](#거절과-오류) | 다음 요청에 어떤 기록을 남기며 언제 정답을 보여 주는가? |
| #165 이력 저장·#172 평가 | [회차별 결과](#회차별-결과) | 다섯 번 시도한 세 문항이 몇 건으로 저장되는가? |

## 단계 작성

단계마다 수업 안에서 고유한 `id`, 유형 `type`, 가격 시점 `tick`, 등록된 개념 `concept`, 안내 `instruction`을 둔다. tick은 시나리오 가격 배열의 0부터 시작하는 인덱스이며 단계가 진행될 때 감소할 수 없다. 모든 ACTION과 ANSWER는 필수다.

새 튜토리얼은 [#166 ID·정렬 기준 합의](https://github.com/whoisyourbias/Trade101/issues/166#issuecomment-7932247079)에 따라 `id`를 `tutorial-<영역>-<순번>`, `order`를 영역 번호 × 100 + 순번으로 작성한다. 기존 01~03의 ID와 order는 바꾸지 않는다.

[영역 코드와 따라 하기 합의](https://github.com/whoisyourbias/Trade101/issues/170#issuecomment-7916707409)에 따라 수업과 개념은 같은 `LearningArea`를 사용한다. 수업 영역과 개별 개념의 영역은 다를 수 있다. #172의 영역별 평가는 개념 영역을 쓴다.

- area는 BASIC(기본 용어), ORDER(주문 방식과 체결 규칙), SETTLEMENT(체결 후 현금과 결제), PORTFOLIO(계좌와 포트폴리오 읽기), CHART(차트 읽기) 중 하나다. 레벨은 없다. 01·02·03에는 각각 BASIC·PORTFOLIO·SETTLEMENT가 기록돼 있다. [#166의 보관 전환](2026-12-22-tutorial-content-design.md#기존-수업-보관) 이후 세 수업은 활성 목록과 평가에서 제외한다.
- INFO는 안내 전용이다. ACTION은 기존 allowedActions, expected 배열, solution, feedback을 유지한다. ANSWER는 material, answerSpec, expected, feedback을 가지며 주문 필드는 금지한다. 비공개 expected는 type으로 구분해 읽는다. ANSWER에는 아래 정답 객체 하나만 허용하며 배열과 객체를 서로 변환하지 않는다.
- 새 실습은 guided를 명시한다. 주문 조건이나 고를 답을 모두 알려 주면 true다. 목표만 알려 주면 false다. 기존 01~03의 ACTION에서 누락하면 true로 읽는다. 피드백으로 분류를 바꾸지 않는다.
- 각 실습의 feedback은 correct, incorrect, exhausted 모두 비어 있지 않아야 한다. 단서에는 정답을 쓰지 않는다. 소진 시 정답 값은 판정기가 계산하여 근거 문구와 함께 제공한다.

## 진행과 재시도

회원 세션이 필요하며 POST 요청에는 `X-CSRF-TOKEN`을 보낸다. 응답은 `Cache-Control: no-store`를 사용한다. 아래 경로는 `/api/me/tutor/tutorials/{tutorialId}` 기준이다. HTTP 필드 정의는 [TutorApi](../../backend/src/main/java/com/trade101/domain/tutor/controller/TutorApi.java)와 실행 서버의 `/v3/api-docs`에서 확인한다.

| 요청 | 입력 | 성공 시 data |
| --- | --- | --- |
| GET 상세 | 경로만 | id, title, area, scenario, steps. 단계별 id, type, tick, concept, instruction과 해당하는 guided, allowedActions, material, answerSpec |
| POST /portfolio | stepId, 앞선 실습만 끝낸 actions | stepId, portfolio. 대상이 ANSWER여도 진입 시점 체결을 반영한다 |
| POST /checkpoints | 이번 시도까지 actions | stepId, attempt, result, feedback, canRetry, portfolio, 주문 소진에만 appliedSolution, 답변 소진에만 revealedAnswer |
| POST /completions | 끝까지 마친 actions | 기존 completionId, firstTryCorrectCount, exhaustedCount, completedAt, quiz 유지. 단계별 결과는 내부 전달 전용 |

- actions의 원소는 기존 주문·관망 또는 stepId와 answer다. 두 종류의 필드를 섞지 않는다. answer.type은 SELECT, CHOICE, NUMBER 중 하나다. 선택 ID는 문항 안에서만 유효하다. NUMBER는 JSON 숫자와 단위가 모두 필요하다.
- 상세 조회에는 중첩 항목까지 허용 목록으로 구성한다. expected, solution, feedback, quiz를 제외한다. 첫 오답은 단서만 준다. EXHAUSTED의 revealedAnswer는 해당 단계의 올바른 answer와 같은 형태다. 완료 퀴즈는 제출 전 정답·해설을 숨긴다.
- attempt는 이번 유효 시도 차수다. REJECTED에서는 시도할 예정이던 차수를 표시하고 다음에 유지한다. INCORRECT와 REJECTED만 canRetry가 참이다.

서버는 요청마다 처음부터 순서대로 재생한다. 단계에 들어가면서 해당 시점까지 대기 주문의 체결을 먼저 반영한다. 재시도는 같은 시점의 같은 잔고에서 판정한다. `portfolio` 응답의 현금은 예약액을 포함한다. 화면은 `cash - reservedCash`로 주문 가능액을 구하고, 종목마다 `quantity - reservedQuantity`로 매도 가능 수량을 구한다.

| 이번 결과 | 다음 요청의 actions | 계좌와 화면 |
| --- | --- | --- |
| CORRECT | 이번 기록을 남기고 다음 단계로 이동 | 맞힌 근거를 표시한다. 주문이면 실제 제출한 행동을 적용한다. |
| INCORRECT | 첫 오답을 남기고 같은 단계에 한 번 더 제출 | 단서만 표시한다. 주문도 적용하지 않는다. |
| EXHAUSTED | 두 오답 모두 남기고 다음 단계로 이동 | 답변은 정답과 근거를 표시한다. 주문은 모범 행동을 한 번 적용한다. |
| REJECTED | 거절된 주문을 빼고 같은 차수에서 수정 | 현금 또는 수량 부족을 안내한다. |

같은 첫 오답 기록을 재전송하면 다시 첫 단서가 나온다. 똑같은 오답을 두 번째 원소로 추가하면 소진된다. 총 유효 시도 수는 필수 실습 수의 두 배 이하다. 첫 실습 진입 전에는 빈 배열로 잔고를 확인할 수 있다. 빈 배열로 판정이나 완료를 요청할 수 없다.

## 회차별 결과

모든 필수 단계가 CORRECT 또는 EXHAUSTED로 끝나야 완료된다. 유효한 완료 요청마다 새 회차가 생긴다. 완료 응답에는 회차 ID와 집계, 완료 시각, 퀴즈가 들어간다. 퀴즈 정답과 해설은 본인이 제출한 뒤 공개한다.

#170은 기존 완료 이력을 저장한 직후 같은 트랜잭션에서 [CompletionResult](../../backend/src/main/java/com/trade101/domain/tutor/service/CompletionResult.java)를 만든다. `completionId`는 저장된 회차를 가리키고 `steps`에는 실습 순서대로 한 건씩 담는다. 상세 저장과 실패 시 전체 롤백은 #165의 연동 범위다. #172는 커밋된 회차에서 단계 ID와 첫 시도 정답 여부, 최종 판정을 사용하고 개념과 따라 하기 여부는 콘텐츠에서 찾는다.

아래 예시는 [테스트 수업](../../backend/src/test/resources/practice/tutorials) 기준이다. 운영 수업 ID와는 별개다.

### 2-5 · 세 가지 독립 답변

11,000원에 매도하려다 지정가를 10,100원으로 입력한 사례다. 먼저 접수된 10,500원 매수 호가 100주가 체결가 판단의 근거다. s1은 매도 지정가 칸 sell-price, s2는 선행 매수호가 근거 보기 prior-bid, s3는 전량 체결 후 취소 가능 수량이다. wrong-bid는 존재하는 오답 보기다. 각 시도마다 처음부터 해당 원소까지 전송한다.

```json
{"actions":[
  {"stepId":"s1","answer":{"type":"SELECT","targetId":"sell-price"}},
  {"stepId":"s2","answer":{"type":"CHOICE","choiceId":"wrong-bid"}},
  {"stepId":"s2","answer":{"type":"CHOICE","choiceId":"prior-bid"}},
  {"stepId":"s3","answer":{"type":"NUMBER","value":1,"unit":"주"}},
  {"stepId":"s3","answer":{"type":"NUMBER","value":2,"unit":"주"}}
]}
```

판정 순서는 CORRECT → INCORRECT → CORRECT → INCORRECT → EXHAUSTED다. 마지막에 0주와 근거가 공개된다. 완료 때 #165에 넘길 결과는 다음과 같다. #172는 완료 이력을 통해 소비한다. 다섯 번의 시도에서 단계 결과는 세 건이다. 같은 개념의 s1·s2도 분리한다. 첫 시도 정답 수와 소진 수는 각각 1이다.

```json
[
  {"stepId":"s1","stepType":"ANSWER","conceptId":"order-type","guided":false,"firstTryCorrect":true,"finalResult":"CORRECT"},
  {"stepId":"s2","stepType":"ANSWER","conceptId":"order-type","guided":false,"firstTryCorrect":false,"finalResult":"CORRECT"},
  {"stepId":"s3","stepType":"ANSWER","conceptId":"order-amend-cancel","guided":false,"firstTryCorrect":false,"finalResult":"EXHAUSTED"}
]
```

### 3-1 · 혼합형

초기 현금은 100,000원이고 AAA의 가격은 10,000원으로 유지한다. b와 d는 각각 예약 이유와 예시 취소 전후 차이를 묻는다. b의 자료는 회원 잔고, d는 고정 비교표다.

```json
{"actions":[
  {"stepId":"a","action":"BUY","symbol":"AAA","orderType":"LIMIT","quantity":4,"limitPrice":9500},
  {"stepId":"b","answer":{"type":"CHOICE","choiceId":"cash-reserved"}},
  {"stepId":"c","action":"BUY","symbol":"AAA","orderType":"MARKET","quantity":6},
  {"stepId":"d","answer":{"type":"CHOICE","choiceId":"released-in-example"}}
]}
```

a·c는 따라 하기, b·d는 독립 답변으로 둔다. a와 b 이후 가용 현금은 62,000원, c와 d 이후에는 2,000원이다. 예시에서 예약을 풀면 40,000원이지만 회원의 매수 대기 4주와 보유 6주는 유지된다. 네 단계의 conceptId는 순서대로 deposit-and-orderable-cash, deposit-and-orderable-cash, cash-and-holding-change, deposit-and-orderable-cash다. 전부 첫 정답이면 결과 4건, 첫 정답 4건, 소진 0건이다.

## 거절과 오류

| 상황 | 처리 |
| --- | --- |
| 비회원, 잘못된 CSRF, 수업 없음 | 401 AUTH_REQUIRED, 403 CSRF_INVALID, 404 NOT_FOUND |
| 잘못된 JSON·중복 키·누락된 actions·없는 진입 대상 | 400 INVALID_INPUT |
| 체크포인트의 마지막 답변 값 누락·복수 값·없는 선택 ID·단위 오류 | 400 INVALID_INPUT. 이번 입력을 고치고 앞 기록은 유지 |
| 빈 판정·미완료·순서/단계 유형 위반·주문과 답 혼용·과거 거절 또는 유효하지 않은 과거 답변 포함 | 400 TUTOR_ACTION_LOG_INVALID. 기존 진행 오류 안내 유지 |
| 현금·수량 부족인 마지막 주문 | 체크포인트에서 200 REJECTED. 완료에는 사용할 수 없다 |
| 이미 제출한 완료 퀴즈 | 기존 409 TUTOR_QUIZ_LOCKED 유지 |

기존 주문만 보낸 입력의 오류 분류는 유지한다. JSON을 읽을 수 있고 단계 순서와 유형이 맞으면 답변을 제출 순서대로 검사한다. 체크포인트의 마지막 원소만 이번 입력이다. 잔고 조회와 완료의 모든 원소는 과거 기록이다. 과거 답변 오류는 처음부터 다시 시작하도록 안내하고 완료 이력을 저장하지 않는다. 정상 오답은 유효한 기록으로 유지한다.

이번 답변 오류는 시도를 차감하지 않는다. 기존 실패 응답의 error.code는 INVALID_INPUT으로 유지하고 error.message에 아래 안내를 담는다. 화면은 문구를 그대로 표시한다. 정답이나 제출 원문은 포함하지 않는다.

| 원인 | error.message |
| --- | --- |
| 값 누락 | 답을 입력해 주세요. |
| 복수 값 | 답을 하나만 제출해 주세요. |
| 없는 선택 ID | 현재 문항에 있는 항목을 선택해 주세요. |
| 단위 누락 또는 불일치 | 문항에 표시된 단위로 입력해 주세요. |

비정상 형식과 정상 형식의 오답을 분리한다. 동일한 진행 기록으로 다시 판정해도 별도 시도가 추가되지 않는다. 기록 재생만으로 사용자가 과거 오답을 지웠는지는 확인할 수 없다.

## 자료 형식

material의 kind와 source는 문자열 열거값이다. 기준 시점은 step.tick이다. EXAMPLE은 data.rows에 1개 이상의 아래 행을 넣는다. 필드는 별도 표시가 없으면 필수이며 null과 미정의 필드는 거부한다. 각 행의 id는 단계 안에서 고유한 문자열이다.

문자열은 공백만 허용하지 않는다. 금액은 0 이상 long(원), 수량은 0 이상 int(주), 비율은 십진수(%), 방향은 BUY 또는 SELL이다. 날짜는 YYYY-MM-DD, 시각은 HH:mm 문자열이다. 아래 예시는 가상 자료의 단일 행이다.

| kind | 필드와 허용 범위 | 입력 행 예시 |
| --- | --- | --- |
| QUOTE | price·previousClose 양수 금액, changeRate 부호 있는 비율 | `{"id":"r1","price":10500,"previousClose":10000,"changeRate":5}` |
| ORDER_BOOK | side 방향, price 양수 금액, quantity 양수 수량, priority 양의 int. 같은 방향·가격에서 1부터 작은 순으로 우선하며 중복 금지 | `{"id":"r1","side":"BUY","price":10500,"quantity":100,"priority":1}` |
| ORDER_HISTORY | time 시각, ordered 양수 수량, filled·remaining 수량. 취소 전 자료에서 합계는 ordered | `{"id":"r1","time":"10:01","ordered":10,"filled":4,"remaining":6}` |
| ORDER_CONFIRM | side 방향, orderType MARKET 또는 LIMIT. quantity 양수 수량. limitPrice 양수 금액은 LIMIT에만 필수, MARKET 금지 | `{"id":"r1","side":"SELL","orderType":"LIMIT","quantity":10,"limitPrice":10100}` |
| BALANCE | symbol 문자열, 아래 잔고 표의 여섯 필드와 계산 규칙 적용 | `{"id":"r1","symbol":"AAA","quantity":10,"reservedQuantity":6,"availableQuantity":4,"cash":40000,"reservedCash":38000,"availableCash":2000}` |
| STATEMENT | grossProfit·netProfit 부호 있는 long(원), fee·tax 금액. netProfit은 grossProfit에서 비용 둘을 차감 | `{"id":"r1","grossProfit":1000,"fee":300,"tax":2002,"netProfit":-1302}` |
| CALENDAR | date 날짜, isBusinessDay boolean. 날짜 중복 금지 | `{"id":"r1","date":"2026-12-21","isBusinessDay":true}` |
| WITHDRAWAL | date 날짜, availableCash·withdrawableCash 금액 | `{"id":"r1","date":"2026-12-21","availableCash":100000,"withdrawableCash":0}` |
| ASSET_GRAPH | time 시각, label 문자열, amount 금액, baseAmount 양수 금액, weight 비율 0~100. 분모의 범위를 label에 명시 | `{"id":"r1","time":"10:00","label":"보유 주식 중 가상전자","amount":240000,"baseAmount":300000,"weight":80}` |
| CANDLE | date 날짜, period DAY 또는 WEEK, open·high·low·close 양수 금액, volume 0 이상 long(주). movingAverage만 선택, 양수 십진수(원). 시가·종가는 저가~고가 범위 | `{"id":"r1","date":"2026-12-21","period":"DAY","open":10500,"high":10800,"low":10100,"close":10300,"volume":200}` |

5-1의 등락률 문항은 직전 거래일과 당일의 DAY 행을 날짜 오름차순으로 함께 공개한다. 가상 거래일 기준으로 아래 두 행을 사용한다. 학습자는 첫 행의 close와 둘째 행의 close를 비교한다. 음봉 여부는 둘째 행의 open과 close로 판단한다. 두 행은 재시도에도 유지한다.

```json
{"kind":"CANDLE","source":"EXAMPLE","data":{"rows":[
  {"id":"previous","date":"2026-12-18","period":"DAY","open":9900,"high":10200,"low":9800,"close":10000,"volume":150},
  {"id":"today","date":"2026-12-21","period":"DAY","open":10500,"high":10800,"low":10100,"close":10300,"volume":200}
]}}
```

### 잔고와 단위

PORTFOLIO는 BALANCE 전용이며 data에는 등록된 종목의 symbol만 넣는다. 예를 들어 `{"kind":"BALANCE","source":"PORTFOLIO","data":{"symbol":"AAA"}}`다. 예시 rows와 섞지 않는다. 진입 시점의 잔고를 사용하고 미보유 종목의 수량과 종목별 지표는 0이다. 계좌 지표는 지정 종목의 보유 여부와 관계없이 회차 전체에서 읽는다.

| 허용 field | 타입·단위 | 값 |
| --- | --- | --- |
| quantity | 수량·주 | 보유 수량 |
| reservedQuantity | 수량·주 | 보유 수량 이하인 예약 수량 |
| availableQuantity | 수량·주 | quantity − reservedQuantity |
| cash | 금액·원 | 예약 현금을 포함한 현금 |
| reservedCash | 금액·원 | 현금 이하인 예약 현금 |
| availableCash | 금액·원 | cash − reservedCash |

동적 NUMBER의 정답 필드와 SELECT의 선택 대상 필드는 위 여섯 항목과 [#171 손익 지표 12개](2026-12-22-tutorial-portfolio-pnl-design.md#지표와-단위)를 허용한다. 수익률과 비중은 %, 다른 신규 항목은 원 단위다. 예를 들어 `{"answerSpec":{"type":"NUMBER","unit":"주"},"expected":{"field":"availableQuantity"}}`다. 작성 시 단위 불일치와 미등록 필드는 기동 오류, 제출 시 단위 불일치는 입력 오류다. 고정 NUMBER 단위는 원·주·% 중 하나다.

### 답변 기준

| answerSpec.type | 공개 정보 | 비공개 expected |
| --- | --- | --- |
| SELECT | targets에 id, rowId, field, label. 동적 잔고의 rowId는 symbol | targetId 한 개 |
| CHOICE | choices에 id, text | choiceId 한 개 |
| NUMBER | unit 한 개 | 예시는 value, 동적 잔고는 field 한 개 |

선택 대상은 실제 행과 항목을 가리켜야 하며 현재 단계에서 식별자가 유일해야 한다. 서로 다른 ID로 같은 (rowId, field)를 두 번 지정할 수 없다. 값이 같은 서로 다른 칸은 구분한다. 선택형은 정답이 대상 집합에 한 번 존재해야 한다. 동적 잔고에서 수량에 따라 달라지는 답은 NUMBER와 허용된 금액·수량·백분율 항목으로 계산한다. 동적 선택형은 허용된 어떤 주문 결과에서도 같은 항목이나 근거가 정답인 문항으로 한정한다. 수치는 BigDecimal로 값만 비교하며 단위 환산과 오차를 허용하지 않는다. 0은 값이며 null은 누락이다.

### 동적 선택형 검토

작성자는 PORTFOLIO의 SELECT·CHOICE마다 앞 단계의 허용 주문 범위와 소진 시 모범 행동, 질문 시점의 체결 상태를 확인한다. 모든 경로에서 같은 정답 ID가 유효한 이유와 경계 사례별 실제 값을 검토 기록에 남긴다. 기동 검사는 참조와 모범 경로를 검증한다. 문항의 의미가 모든 경로에서 성립하는지는 작성자가 별도로 검토한다.

예를 들어 초기 보유 0주에서 4주 또는 5주만 매수할 수 있고 전량 체결되면 SELECT의 보유 수량 칸과 CHOICE의 매수 체결 이유는 두 경우 모두 같다. ‘4주 보유’를 고정 정답으로 둔 보기는 검토에서 반려한다. 보유량 자체를 묻는다면 NUMBER로 quantity를 조회한다. 공통 정답을 보장할 수 없는 이유 문항은 허용 경로를 좁히거나 고정 예시로 작성한다.

## 작성 예시 · 설계 2-5 마지막 단계

```json
{
  "id":"s3","type":"ANSWER","tick":0,"concept":"order-amend-cancel","guided":false,
  "instruction":"이 주문에서 지금 취소할 수 있는 수량을 입력하세요.",
  "material":{"kind":"ORDER_HISTORY","source":"EXAMPLE","data":{"rows":[
    {"id":"trade","time":"10:01","ordered":10,"filled":10,"remaining":0}
  ]}},
  "answerSpec":{"type":"NUMBER","unit":"주"},
  "expected":{"value":0},
  "feedback":{"correct":"미체결 수량을 확인했어요.","incorrect":"주문 수량과 체결 수량을 비교해 보세요.","exhausted":"모두 체결되어 취소할 잔량이 없어요."}
}
```

기동 검사에서 알 수 없는 항목, 단계별 금지 필드, 단위 불일치, 잘못된 개념·정답 참조와 모범 경로 실패를 거부한다. 오류에는 파일, 튜토리얼 ID, 해당 단계 ID와 규칙을 담는다. 읽기 실패도 식별 가능한 위치를 제공하며 전체 정답 자료를 출력하지 않는다. 예시 데이터와 단서의 교육적 적절성은 콘텐츠 검토에서 확인한다.

## 연동 검증

| 사례 | 통과 기준 |
| --- | --- |
| 2-5 | 세 답을 맞히면 주문·관망 없이 완료한다. 한 단계라도 빠지거나 첫 오답에서 멈추면 이력과 퀴즈가 생기지 않는다. |
| 3-1 | 첫 정답·재시도 정답·소진 모두 같은 시점의 현금, 예약액, 보유·예약 수량, 대기 주문이 답변 전후에 일치한다. |
| 2-4 | 보유 10주 중 6주가 매도 대기라면 5주 매도를 거절한다. 수정한 4주 매도는 첫 유효 시도이며 즉시 체결 후 보유 6주, 매도 가능 0주다. |
| 5-1 응답 | 조회와 첫 단서에 정답을 노출하지 않는다. 소진 시 시가 10,500원보다 종가 10,300원이 낮지만 전일 종가 10,000원보다 300원 높아 +3%임을 설명한다. |
| #168 화면 | 세 답변 방식별 첫 정답·재시도 정답·소진 9경로와 3-1 주문, 2-4 거절에서 제출부터 결과·안내·재시도 가능 여부가 모두 보일 때까지 각 시도가 3초 이내다. |
| 5-1 학습자 관찰 | 첫 단서로 비교할 두 가격쌍을 찾고 해설 후 음봉과 전일 대비 상승이 함께 가능한 이유를 자신의 말로 설명한다. 응답 검사와 별도로 기록한다. |

회귀 검사는 [튜터 테스트](../../backend/src/test/java/com/trade101/domain/tutor)에서 확인한다. 화면 시간과 학습자 관찰은 회원 화면 연결 후 검증한다.
