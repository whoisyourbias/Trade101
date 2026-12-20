# AI 튜터 MVP 설계 (#151)

작성일: 2026-12-19 · 상위 이슈: [#150](https://github.com/whoisyourbias/Trade101/issues/150)

회원이 가상 시나리오의 모의투자 튜토리얼로 투자 기초 개념을 익히고, 퀴즈로 이해도를 확인하며, AI 튜터에게 개념을 질문한다. 이 문서는 #152~#154가 각자 판단하지 않고 구현할 수 있도록 결정 사항과 계약을 고정한다. 여기에 없는 동작을 새로 정해야 하면 구현 전에 이 문서를 먼저 고친다.

## 1. 범위

| 이슈 | 범위 |
| --- | --- |
| #151 | 이 설계 문서 |
| #152 튜토리얼용 API | 콘텐츠 로딩·검증, 샌드박스 판정 엔진, 체크포인트·완료·퀴즈·추천 API, 완료·퀴즈 이력 저장, 템플릿 최종 피드백 |
| #153 튜토리얼용 프론트 화면 | 'AI 튜터' 메뉴, `/tutor` 메인 영역(인사·추천·목록, 튜토리얼 진행, 퀴즈·결과), 모든 튜터 화면에 붙는 채팅 패널의 틀 |
| #154 AI 튜터 질의응답·피드백 | 개념 문서, 임베딩·벡터 인덱스, RAG 채팅 API, 가드레일, LLM 최종 피드백, 채팅 패널의 질의응답 연결 |

순서는 #151 → #152 → #153이다. #154는 #152의 `concepts.json`과 콘텐츠 로더가 머지된 뒤 시작한다.

**MVP에서 제외**: 모든 행동에 대한 LLM 실시간 반응, LLM 퀴즈 생성, 정교한 추천 알고리즘, 스트리밍 응답, 대화 저장, LLM 사용량 상한(회원별 호출 횟수 제한), 튜토리얼 이어하기, 전용 벡터 DB(전환 가능 구조만 둠, 8.2절).

## 2. 확정한 설계 결정

| 결정 | 이유 |
| --- | --- |
| 튜토리얼 모의투자는 기존 계좌·키움 주문과 분리된 샌드박스(고정 가격 배열과 가상 잔고)로 동작한다 | 장 운영 시간과 키움 연결 없이 같은 결과를 재현해야 학습과 채점이 가능하다 |
| 로그인만 요구하고 키움 연결은 요구하지 않는다 | 샌드박스라 키움 자격증명이 필요 없다. 키 등록 전 신규 회원도 학습할 수 있다 |
| 진행 상태는 서버가 행동 기록을 다시 계산해 판정하고, 진행 중 세션은 저장하지 않는다 | 판정 규칙을 서버 한 곳에 두면서 세션 테이블과 갱신 API를 없앤다 |
| 정답 판정은 코드가 하고 LLM은 설명만 만든다 | 판정이 결정적이어야 테스트하고 신뢰할 수 있다 |
| 체크포인트 피드백은 콘텐츠의 고정 문구를 쓴다 | 3초 이내 응답 조건을 GMS(제한 시간 30초)와 무관하게 보장한다 |
| 최종 피드백은 템플릿을 기본으로 하고 #154에서 LLM 버전을 추가한다. LLM이 실패하면 템플릿을 쓴다 | 완료 조건을 LLM 없이도 충족하고, LLM은 품질 개선으로만 쓴다 |
| 퀴즈 정답(`answerId`)·해설과 단계 판정 기준(`expected`·`feedback`·`solution`)은 판정 전에 프론트로 보내지 않는다 | 화면에서 답을 읽을 수 없게 한다 |
| RAG는 임베딩 의미 검색과 메모리 벡터 인덱스로 구현하고, Chroma로 전환할 수 있게 설계한다 | 자연어 질문을 받아들이면서 문서 수십 개 규모에서 인프라를 늘리지 않는다 |
| GMS 입력 상한 4,000자(코드 포인트)는 바꾸지 않는다 | 크레딧 보호 장치는 공통 설정으로 유지하고, 튜터가 예산 안에 맞춘다 |
| 퀴즈는 튜토리얼 완료 직후 1회만 풀고, 재응시는 튜토리얼을 다시 완료해서 한다 | 튜토리얼에서 익힌 개념을 바로 확인하는 흐름을 지키고, 퀴즈만 반복해 통과하는 것을 막는다 |
| 대화는 저장하지 않는다 | 개인정보 보관 정책과 스키마를 늘리지 않는다 |
| 개념 ID로 튜토리얼·퀴즈·개념 문서·추천을 연결한다 | 오답 개념에서 추천과 검색 대상을 바로 찾을 수 있다 |
| 학습 콘텐츠는 DB가 아닌 classpath JSON에 두고, 기동 시 한 번 읽어 불변 카탈로그로 메모리에 둔다 | 가격 배열 길이·허용 행동·모범 행동 경로 같은 의미 규칙은 DB 제약으로 표현할 수 없어 어차피 코드로 검사해야 한다. 테이블에 넣으면 중첩 구조 때문에 테이블·엔티티가 크게 늘고, 관리 화면이 없어 문구 하나도 Flyway 마이그레이션으로 고쳐야 하며, PR에서 콘텐츠를 리뷰하기 어렵다. 콘텐츠가 자주 바뀌거나 관리 화면이 생기면 다시 검토한다 |

## 3. 접근과 경로

- 화면 경로는 `/tutor`다. 기존 `/tutorial`은 공개 "서비스 이용 안내" 화면이며 그대로 둔다. [로그인 흐름 설계](2026-12-03-login-flow-design.md)의 "공개 홈과 튜토리얼"은 이 이용 안내를 가리키므로 수정하지 않는다.
- API는 `/api/me/tutor/**`에 둔다. `SecurityConfig`의 기존 `/api/me/**` 보호 규칙이 적용되어 비회원 요청은 `401 AUTH_REQUIRED`가 된다. 키움 연결 여부는 검사하지 않는다.
- 변경 요청(`POST`)은 기존 규칙대로 CSRF 헤더를 요구한다. 응답에는 `Cache-Control: no-store`를 적용한다.
- 프론트는 미로그인 사용자가 `/tutor`에 들어오면 로그인 화면으로 보낸다.

### 화면 구성 (#153)

화면 중심 구성에 채팅 패널을 붙인다. 튜터의 판정과 피드백은 메인 영역에, 자유 질문은 채팅 패널에 둔다.

```
┌──────────── 메인 영역 ────────────┬── 채팅 패널 ──┐
│ 홈 → 튜토리얼 진행 → 퀴즈 → 결과   │ 고정 인사     │
│                                   │ 질문·답변     │
│                                   │ [질문 입력]   │
└───────────────────────────────────┴───────────────┘
```

- **진입**: 공통 레이아웃 상단 메뉴에 'AI 튜터' 링크를 추가하고 `/tutor`로 이동한다.
- **메인 영역**은 다음 순서로 바뀐다.
  - 홈: 고정 인사 문구, 추천 카드와 이유, 전체 목록과 상태. 모두 통과하면 추천 자리에 완료 안내를 표시한다.
  - 튜토리얼 진행: 단계 안내, 현재 tick 가격, 주문 입력, 가상 잔고, 체크포인트 피드백. 다음 단계로 넘어가며 tick이 바뀌면 그 시점의 잔고를 서버에서 받아 표시한다(7절 `portfolio`). 화면은 체결을 직접 계산하지 않는다.
  - 퀴즈: 완료 직후 바로 표시하며 건너뛸 수 없다(6.1절).
  - 결과: 점수, 문항별 정답·해설, 최종 피드백. 확인하면 홈으로 돌아간다.
- **체크포인트 피드백과 최종 피드백**은 메인 영역에 표시하고 채팅 대화에 섞지 않는다.
- **채팅 패널**은 홈, 튜토리얼 진행, 퀴즈, 결과의 모든 화면에 보인다. LLM 호출 없는 고정 인사 메시지로 시작한다. 단 **퀴즈 화면에서는 입력과 전송을 비활성화**하고 "퀴즈를 푸는 동안에는 질문할 수 없어요. 채점 후 다시 물어봐 주세요."를 표시한다. 이전 대화는 그대로 보이며, 결과 화면으로 넘어가면 다시 활성화한다. 퀴즈 화면에 들어올 때 응답을 기다리던 채팅 요청이 있으면 그 응답은 표시하지 않는다. 튜토리얼 진행 중 질문도 같은 채팅 API를 쓰며, MVP에서는 현재 단계의 개념을 질문에 붙이지 않는다.
- 대화는 `/tutor` 안에서 화면이 바뀌어도 유지되고, `/tutor`를 벗어나거나 새로고침하면 사라진다.
- 튜토리얼 진행이나 퀴즈 중에 나가려 하면 진행이 사라진다고 확인을 받는다.

## 4. 콘텐츠

### 4.1 파일 위치

classpath의 `backend/src/main/resources/tutor/` 아래에 둔다. 콘텐츠는 코드와 함께 리뷰하고 배포한다.

| 파일 | 내용 | 작성 이슈 |
| --- | --- | --- |
| `tutor/concepts.json` | 개념 목록 | #152 |
| `tutor/tutorials/tutorial-01.json` ~ `03` | 튜토리얼, 단계, 퀴즈 | #152 |
| `tutor/concepts/{conceptId}.md` | 개념별 RAG 문서 | #154 |
| `tutor/concept-vectors.json` | 개념 문서 청크의 사전 계산 임베딩 | #154 |

한 번 배포한 개념·튜토리얼·단계·문항·보기 ID는 바꾸거나 다른 뜻으로 다시 쓰지 않는다. 이력 테이블이 이 ID를 참조한다.

### 4.2 스키마

`concepts.json`

```json
[{ "id": "limit-order", "name": "지정가 주문", "summary": "원하는 가격을 정해 두는 주문" }]
```

`tutorial-XX.json`

```json
{
  "id": "tutorial-01",
  "order": 1,
  "title": "첫 주식 매수",
  "description": "시장가와 지정가로 주식을 사 본다",
  "concepts": ["market-order", "limit-order"],
  "estimatedMinutes": 10,
  "scenario": {
    "initialCash": 1000000,
    "stocks": [{ "symbol": "AAA", "name": "가상전자", "prices": [10000, 10200, 9900, 9800] }]
  },
  "steps": [
    { "id": "s1", "type": "INFO", "tick": 0, "concept": "market-order", "instruction": "..." },
    {
      "id": "s2", "type": "ACTION", "tick": 0, "concept": "market-order", "instruction": "...",
      "allowedActions": ["BUY", "HOLD"],
      "expected": [{ "action": "BUY", "symbol": "AAA", "orderType": "MARKET", "quantity": { "min": 1, "max": 10 } }],
      "solution": { "action": "BUY", "symbol": "AAA", "orderType": "MARKET", "quantity": 5 },
      "feedback": { "correct": "...", "incorrect": "...", "exhausted": "..." }
    }
  ],
  "quiz": {
    "passScore": 2,
    "finalFeedback": { "passed": "...", "failed": "..." },
    "questions": [{
      "id": "q1", "concept": "limit-order", "question": "...",
      "choices": [{ "id": "a", "text": "..." }, { "id": "b", "text": "..." }, { "id": "c", "text": "..." }, { "id": "d", "text": "..." }],
      "answerId": "b",
      "explanation": "..."
    }]
  }
}
```

- 금액·가격·수량은 정수(원, 주)다.
- `expected`에는 `action`이 필수이고, `symbol`·`orderType`·`quantity{min,max}`·`limitPrice{min,max}`는 적은 필드만 검사한다. 범위는 양 끝을 포함한다. 항목 중 하나라도 맞으면 정답이다.
- `solution`은 두 번 모두 틀렸을 때 서버가 대신 적용하는 구체적인 행동이다. 범위 없이 값 하나로 적는다.
- `feedback.exhausted`는 두 번 모두 틀렸을 때 보여 주는 문구다. 모범 행동을 설명한다.

### 4.3 기동 시 검증

서버는 기동할 때 콘텐츠를 모두 읽고 검증한다. 하나라도 어기면 기동에 실패한다. 콘텐츠 오류를 런타임 오류로 미루지 않기 위해서다.

- 각 종류 안에서 ID가 중복되지 않는다. 튜토리얼 `order`도 중복되지 않는다.
- 튜토리얼·단계·문항의 `concept`는 `concepts.json`에 있다.
- 모든 종목의 `prices` 길이가 같고 1 이상이며, 가격은 양수다. 단계 `tick`은 `0 ≤ tick < prices.length`이고, 단계 순서대로 줄어들지 않는다.
- `ACTION` 단계에는 `allowedActions`, `expected`(1개 이상), `solution`, `feedback`의 세 문구가 모두 있다. `INFO` 단계에는 이 필드가 없다.
- `expected[].action`과 `solution.action`은 `allowedActions`에 포함된다. `symbol`은 시나리오 종목에 있다. `min ≤ max`다.
- `solution`은 자기 단계의 `expected` 중 하나를 만족하고, 그 단계 시점의 가상 잔고로 실행할 수 있다. 검증기는 모든 단계를 `solution`으로 진행하는 경로를 실제로 다시 계산해 확인한다.
- 문항 보기는 정확히 4개이고, 보기 ID는 문항 안에서 고유하다. `answerId`는 보기에 있다. `1 ≤ passScore ≤ 문항 수`다.
- (#154) 모든 개념에 `concepts/{id}.md`가 있다. `concept-vectors.json`의 청크가 현재 문서를 같은 청크 분할기로 나눈 결과와 ID·내용 해시까지 일치하고, 차원이 설정된 임베딩 모델과 같다.

#158에서 다음과 같이 구현했다.

- 콘텐츠 파일은 알 수 없는 필드가 있으면 읽기 단계에서 실패한다. `expeted` 같은 오탈자를 필드 누락으로 넘기지 않기 위해서다. 이 설정은 콘텐츠 로더의 reader에만 적용하고 전역 `ObjectMapper`는 바꾸지 않는다.
- ID 고유 범위는 개념·튜토리얼은 전체, 종목·단계·문항은 튜토리얼 안, 보기는 문항 안이다. 다른 튜토리얼끼리는 단계·문항 ID(`s1`, `q1`)가 같아도 된다.
- 모범 행동 경로 규칙은 모든 `ACTION` 단계의 `solution`을 차례로 담은 기록을 실제 판정에 쓰는 샌드박스(5.4절)로 다시 계산해 확인한다. 단계마다 첫 시도가 `CORRECT`이고 모든 단계가 끝나야 한다. 앞 단계의 미체결 주문이 묶어 둔 예약 현금·수량도 반영되므로, 그 때문에 다음 `solution`이 `REJECTED`가 되면 위반이다. 판정 코드를 하나만 둬서 검증과 실제 판정이 어긋나지 않게 한다. `solution.stepId`가 자기 단계가 아니거나 주문 필드가 빠진 경우도 이 재계산에서 걸린다.
- 위반하면 파일명·튜토리얼 ID·단계나 문항 ID와 위반 규칙을 담은 `IllegalStateException`을 던진다. 카탈로그 빈 생성 중에 던지므로 Spring 컨텍스트 초기화가 실패한다.

## 5. 샌드박스 진행 규칙

### 5.1 시간과 가격

- `prices[i]`가 tick `i`의 가격이다. 단계는 자기 `tick`의 가격을 보여 주고, 그 단계의 주문은 그 가격 시점에 실행된다.
- 다음 단계로 넘어갈 때 tick이 증가하면, 지나가는 tick마다 순서대로 미체결 주문을 다시 확인한다.
- 수수료와 세금은 없다.

### 5.2 주문과 체결

| 행동 | 규칙 |
| --- | --- |
| `BUY`·`SELL` 시장가 | 현재 tick 가격으로 즉시 전량 체결 |
| `BUY` 지정가 | 현재가 ≤ 지정가이면 현재가로 즉시 체결. 아니면 미체결로 남기고 이후 tick에서 같은 조건으로 확인해 그 tick 가격으로 체결 |
| `SELL` 지정가 | 현재가 ≥ 지정가이면 현재가로 즉시 체결. 아니면 미체결로 남기고 같은 방식으로 확인 |
| `HOLD` | 주문하지 않음 |

- 체결가는 항상 체결되는 tick의 가격이다. 부분 체결은 없다.
- 지정가 매수는 접수할 때 `지정가 × 수량`을 예약 현금으로 묶고, 체결되면 실제 금액과의 차액을 돌려준다. 지정가 매도는 해당 수량을 예약 보유로 묶는다.
- 현금이나 보유 수량이 모자라면 주문을 받지 않는다. 결과는 `REJECTED`이고 시도 횟수에 넣지 않는다. 화면도 같은 조건을 미리 검사하지만, 판정 기준은 서버다.
- 완료 요청 시점에 남은 미체결 주문은 체결되지 않은 것으로 끝난다. 완료 이후 잔고를 응답하지 않으므로 별도 취소 처리는 없다. 완료 전의 체크포인트·`portfolio` 응답에는 미체결 주문이 그대로 남는다.

### 5.3 판정과 재시도

- `ACTION` 단계의 시도는 최대 2번이다(첫 시도 1번 + 재시도 1번). 횟수는 코드에 고정하며 콘텐츠로 바꾸지 않는다.
- 시도는 잔고에 반영하기 전에 `expected`와 비교한다. 정답이면 그 행동을 적용하고 `CORRECT`를 반환한다. 오답이면 적용하지 않는다. 첫 오답은 `INCORRECT`(재시도 가능), 두 번째 오답은 `EXHAUSTED`이며 서버가 `solution`을 적용한다.
- 단계가 `CORRECT`나 `EXHAUSTED`로 끝나야 다음 단계로 갈 수 있다. `INFO` 단계는 기록하지 않는다.

### 5.4 행동 기록 재계산

클라이언트는 튜토리얼을 시작한 뒤의 모든 시도를 순서대로 메모리에 보관하고, 요청마다 전부 보낸다. 서버는 시나리오 초기 상태에서 기록을 처음부터 다시 실행한다. 새로고침하면 처음부터 다시 시작한다.

```json
{ "stepId": "s2", "action": "BUY", "symbol": "AAA", "orderType": "LIMIT", "quantity": 5, "limitPrice": 9900 }
```

- `HOLD`는 `stepId`와 `action`만 보낸다. `BUY`·`SELL`은 `symbol`·`orderType`·`quantity`(1 이상)가 필수이고, `LIMIT`이면 `limitPrice`(1 이상)도 필수다. `MARKET`에 `limitPrice`가 있으면 거절한다.
- 기록 전체는 단계 순서를 따라야 한다. 앞 `ACTION` 단계가 끝나기 전에 다음 단계의 시도가 나오거나, 끝난 단계에 시도가 더 있거나, `allowedActions`에 없는 행동이면 `400 TUTOR_ACTION_LOG_INVALID`로 거절한다. 기록의 최대 길이는 `ACTION` 단계 수의 2배다. `REJECTED` 시도는 기록에 넣지 않는다.
- 같은 기록은 항상 같은 결과를 낸다. 판정 엔진은 DB와 시간에 의존하지 않는 순수 함수로 구현한다.

## 6. 퀴즈, 최종 피드백, 추천

### 6.1 퀴즈

- 퀴즈는 튜토리얼을 완료한 직후에만 푼다. 완료 API가 완료 이력을 만들고, 응답에 `completionId`와 퀴즈 문항(정답·해설 제외)을 담는다. 별도의 퀴즈 조회 API는 없다.
- 제출은 `completionId`로 받으며 완료 1건당 1회만 받는다. 이미 제출한 완료에 다시 제출하면 `409 TUTOR_QUIZ_LOCKED`다.
- 퀴즈를 푸는 동안에는 채팅을 쓸 수 없다(3절 화면 구성). 이 제한은 화면에서만 적용하고 채팅 API는 검사하지 않는다. 서버는 진행 중인 퀴즈 상태를 저장하지 않으며, 다른 탭에서 묻는 것까지 막는 것은 MVP 범위가 아니다.
- 퀴즈 화면을 나가거나 새로고침하면 그 완료로는 더 이상 퀴즈를 풀 수 없다. 재응시하려면 튜토리얼을 다시 완료한다. 퀴즈를 제출하지 않은 완료도 이력에 남는다.
- 제출에는 모든 문항의 답이 문항마다 정확히 하나씩 있어야 한다. 빠진 문항, 중복, 없는 문항·보기 ID는 `400 INVALID_INPUT`이다.
- 점수는 맞힌 문항 수이고, `점수 ≥ passScore`이면 통과다. 매 제출을 시도 이력으로 저장한다.
- 채점 응답에 문항별 정답 여부, `answerId`, 해설을 콘텐츠 문항 순서대로 담는다. 제출한 답안의 순서는 채점 결과 순서에 영향을 주지 않는다.
- (#157) 본인 소유 완료를 먼저 조회하고, 답안 검증 뒤 이미 제출했는지 확인한다. 없는 완료와 다른 회원의 완료는 같은 `404 NOT_FOUND`다. 본인의 완료에 잘못된 답안을 제출하면 이미 응시했더라도 `400 INVALID_INPUT`이다.
- (#157) 제출 여부 사전 검사는 빠른 응답을 위한 것이다. 동시 제출의 최종 제한은 `quiz_attempts.tutorial_completion_id` 고유 제약이며, `saveAndFlush`의 무결성 위반을 `409 TUTOR_QUIZ_LOCKED`로 변환한다. 실패한 트랜잭션은 시도와 답안을 함께 롤백한다.

### 6.2 최종 피드백

- **템플릿(#152)**: 채점 응답에 바로 포함한다. 통과 여부에 따라 `quiz.finalFeedback.passed`나 `failed`를 고르고, 틀린 문항의 개념 이름을 "다시 볼 개념"으로 붙인다. (#157) 콘텐츠 문항 순서대로 개념 ID의 중복을 제거하며, 모두 맞히면 빈 목록이다. `source`는 `TEMPLATE`다.
- **LLM(#154)**: 화면이 채점 결과를 보여 준 뒤 별도 API로 요청한다. 입력은 튜토리얼 제목, 단계 결과 요약(첫 시도 정답 수, `EXHAUSTED` 단계의 개념), 틀린 문항의 개념과 해설이다. 실패하면 템플릿 문구와 `source: TEMPLATE`를 반환한다. 이 API는 오류로 실패시키지 않는다. 이 항목은 #154에서 채팅보다 우선순위가 낮다.

### 6.3 추천 규칙

튜토리얼 상태는 `NOT_STARTED`(완료 이력 없음), `COMPLETED`(완료 이력은 있지만 통과한 퀴즈 시도 없음. 퀴즈 미제출 포함), `PASSED`(통과한 시도 있음) 중 하나다.

1. 후보는 `PASSED`가 아닌 튜토리얼이다.
2. 각 튜토리얼의 가장 최근 퀴즈 시도에서 틀린 문항의 개념을 모은다. 이 개념을 `concepts`에 포함한 후보가 있으면, 그중 `order`가 가장 작은 것을 추천한다. 이유는 "‘{개념 이름}’ 문항을 틀렸어요. 다시 익혀 볼까요?"다.
3. 그런 후보가 없으면 `order`가 가장 작은 후보를 추천한다. 이유는 "다음 순서의 튜토리얼이에요."다.
4. 후보가 없으면(모두 `PASSED`) `allCompleted: true`이고 추천은 `null`이다. 화면은 완료 안내를 표시한다.

## 7. 서비스 API

공통 응답은 [API 규약](../api/api-spec.md)을 따르고, 필드 상세의 최종 기준은 Swagger다. 경로 앞부분 `/api/me/tutor`는 생략해 적는다.

| API | 요청 | 응답 `data` 요지 | 이슈 |
| --- | --- | --- | --- |
| `GET /home` | — | `recommendation {tutorialId, title, reason} \| null`, `allCompleted`, `tutorials[{id, order, title, description, concepts[{id, name}], estimatedMinutes, status}]` | #152 |
| `GET /tutorials/{tutorialId}` | — | `scenario`, `steps[{id, type, tick, concept, instruction, allowedActions}]` | #152 |
| `POST /tutorials/{tutorialId}/checkpoints` | `{actions[]}`. 마지막 항목이 이번 시도 | `{stepId, attempt, result: CORRECT\|INCORRECT\|EXHAUSTED\|REJECTED, feedback, canRetry, appliedSolution \| null, portfolio}` | #152 |
| `POST /tutorials/{tutorialId}/portfolio` | `{stepId, actions[]}` | `{stepId, portfolio}`. `stepId` 단계 시점의 잔고 | #152 |
| `POST /tutorials/{tutorialId}/completions` | `{actions[]}` | `{completionId, firstTryCorrectCount, exhaustedCount, completedAt, quiz {passScore, questions[{id, concept, question, choices[{id, text}]}]}}` | #152 |
| `POST /tutorial-completions/{completionId}/quiz-attempt` | `{answers[{questionId, choiceId}]}` | `{attemptId, score, questionCount, passed, results[{questionId, choiceId, correct, answerId, explanation}], finalFeedback {message, reviewConcepts[{id, name}], source: TEMPLATE}}` | #152 |
| `POST /quiz-attempts/{attemptId}/final-feedback` | — | `{message, source: LLM\|TEMPLATE}` | #154 |
| `POST /chat` | `{question, history[{role: USER\|TUTOR, content}]}` | `{type: ANSWER\|REFUSED\|OUT_OF_SCOPE, message, sources[{conceptId, name}]}` | #154 |

- `portfolio`는 `{tick, cash, reservedCash, holdings[{symbol, quantity, reservedQuantity}], pendingOrders[{symbol, action, quantity, limitPrice}]}`다. 체크포인트 응답의 `portfolio`는 판정 직후 상태이며, 다음 단계로 넘어가며 tick이 지나갈 때의 체결은 들어 있지 않다. 화면은 tick이 바뀌는 단계에 들어설 때 `portfolio` API로 그 단계 시점의 잔고를 받아 표시하고 제출 전 잔고 검사에 쓴다. 단계를 넘기며 생기는 체결(예: 튜토리얼 03의 이후 체결)을 바로 보여 주면서 체결 규칙은 서버에만 두기 위해서다.
- `portfolio` API는 `actions`를 처음부터 다시 실행한 뒤 `stepId` 단계의 tick까지 지나가는 tick마다 미체결 주문을 확인한 상태를 돌려준다. `actions`는 `stepId` 앞의 `ACTION` 단계가 모두 끝나고 `stepId` 단계와 그 이후 단계의 시도가 없는 기록이어야 한다. 앞에 `ACTION` 단계가 없으면 빈 기록이다. 아니면 `400 TUTOR_ACTION_LOG_INVALID`이고, 없는 `stepId`는 `400 INVALID_INPUT`이다. 완료 전이므로 미체결 주문을 그대로 둔다(5.2절). 시도로 치지 않고 아무것도 저장하지 않으며 외부 호출이 없다.
- `REJECTED`의 `feedback`은 서버 고정 문구("현금이 부족해요" 등)이고 `canRetry: true`다.
- `completions`는 모든 `ACTION` 단계가 끝난 기록만 받는다. 끝나지 않았으면 `400 TUTOR_ACTION_LOG_INVALID`다. 완료할 때마다 새 완료 이력을 만든다.
- 없는 `tutorialId`·`completionId`·`attemptId`나 다른 회원의 `completionId`·`attemptId`는 `404 NOT_FOUND`다.
- `chat`의 `question`은 공백을 제외하고 1~500자, `history`는 최대 6개(3턴), 항목당 최대 2,000자다. 형식 오류는 `400 INVALID_INPUT`이다.

### 완료·퀴즈 요청 오류 분류 (#157)

| 상황 | 오류 |
| --- | --- |
| 본문 없음·JSON 문법/타입/enum 오류, `actions` null, `answers` null 또는 null 항목·공백 ID | `400 INVALID_INPUT` |
| 빈 행동 기록, 단계 순서·필드·횟수 위반, 끝나지 않은 실습 단계(마지막 잔고 부족 시도 포함) | `400 TUTOR_ACTION_LOG_INVALID` |
| 퀴즈 문항 빠짐·중복·없는 문항 또는 보기 ID | `400 INVALID_INPUT` |
| 없는 튜토리얼·완료 또는 다른 회원의 완료 | `404 NOT_FOUND` |
| 올바른 답안을 제출했지만 이미 응시한 완료(동시 제출 포함) | `409 TUTOR_QUIZ_LOCKED` |

일반 요청 형식은 Bean Validation과 공통 예외 처리로, 행동 기록의 의미는 샌드박스로 검증한다. 완료 응답의 퀴즈에는 `answerId`·`explanation`·`finalFeedback` 필드를 두지 않는다.

추가할 `ErrorCode`:

| code | HTTP | 기본 메시지 | 이슈 |
| --- | --- | --- | --- |
| `TUTOR_ACTION_LOG_INVALID` | 400 | 튜토리얼 진행 기록이 올바르지 않습니다. 처음부터 다시 시작해 주세요. | #152 |
| `TUTOR_QUIZ_LOCKED` | 409 | 퀴즈는 튜토리얼을 완료한 직후 한 번 풀 수 있습니다. 튜토리얼을 다시 진행해 주세요. | #152 |
| `TUTOR_AI_UNAVAILABLE` | 503 | AI 튜터가 잠시 응답할 수 없습니다. 잠시 후 다시 시도해 주세요. | #154 |

## 8. AI 튜터 채팅 (#154)

### 8.1 처리 순서

1. 입력을 검증한다.
2. **1차 가드레일(코드)**: 종목 전망·매수·매도 권유 패턴(예: "사도 돼", "팔까", "오를까", "전망", "추천 종목", 종목명·종목 코드와 결합된 행동 요청)이면 GMS를 호출하지 않고 `REFUSED`와 고정 안내 문구를 반환한다.
3. 질문을 임베딩하고 상위 4개 청크를 검색한다.
4. 최고 유사도가 하한 미만이면 생성 호출 없이 `OUT_OF_SCOPE`와 "제가 답할 수 없는 내용이에요. 투자 기초 개념에 대해 물어봐 주세요."를 반환한다.
5. 프롬프트를 4,000자 안에서 조립해(8.3절) 생성을 호출한다.
6. **2차 가드레일(LLM)**: 시스템 프롬프트는 "제공된 문서 범위를 벗어나거나 투자 권유에 해당하면 `[[REFUSE]]`로 시작하라"고 지시한다. 응답이 이 표식으로 시작하면 `REFUSED`와 고정 문구로 바꾼다. 아니면 `ANSWER`와 검색한 청크의 개념을 `sources`로 반환한다.
7. GMS 실패(`GmsFailureType` 전부, 팀 크레딧 소진으로 보이는 `RATE_LIMITED` 포함)는 `503 TUTOR_AI_UNAVAILABLE`이다. 재시도하지 않는다. 화면은 채팅 패널에 오류 안내를 보여 주고 입력은 막지 않는다. 튜토리얼과 퀴즈는 GMS를 쓰지 않으므로 영향을 받지 않는다.

- 하한 값은 설정(`trade101.tutor.similarity-threshold`)으로 두고, 11절의 평가 세트로 보정한다.

### 8.2 임베딩과 벡터 인덱스

- **청크**: 개념 문서를 `##` 제목과 문단 경계로 나누되 청크당 최대 600자로 한다. ID는 `{conceptId}#{순번}`이고, 원문의 SHA-256 해시를 함께 둔다.
- **사전 계산**: 백엔드의 청크 분할기와 GMS 임베딩 어댑터를 그대로 쓰는 Gradle 작업으로 `concept-vectors.json`을 생성해 커밋한다. 파일에는 `{model, dimension, chunks[{id, conceptId, text, textHash, vector}]}`를 담는다. 서버 기동은 GMS에 의존하지 않고, 크레딧은 문서가 바뀔 때만 쓴다.
- **질문 임베딩**: 요청마다 같은 모델로 1회 호출한다. 질문 하나당 GMS 호출은 임베딩 1회, 생성 최대 1회다.

Chroma로 전환할 수 있도록 다음을 지킨다.

- 도메인 `gateway`에 `EmbeddingGateway`(텍스트 → 벡터)와 `ConceptSearchGateway`(`search(queryVector, topK)` → `List<ScoredChunk>`)를 분리해 둔다. Chroma도 쿼리 벡터를 직접 받으므로, 전환할 때 임베딩 쪽은 바뀌지 않는다.
- `ScoredChunk.score`는 **코사인 유사도**(높을수록 가까움)로 정의한다. Chroma 어댑터는 반환된 거리를 `1 - 거리`로 변환한다. Chroma 컬렉션은 반드시 cosine 공간으로 만든다(기본은 L2).
- `concept-vectors.json`이 단일 원본이다. Chroma 전환 후에는 이 파일을 청크 ID 기준으로 upsert한다. 메타데이터는 `conceptId`, `text`, `textHash`로 맞추고, 컬렉션 이름에 임베딩 모델 식별자를 넣는다.
- 구현체는 `trade101.tutor.vector-store=memory|chroma`로 고르며, 기본값은 `memory`다. 지금은 `memory`만 구현한다.
- 검색 계약(점수 내림차순, `topK` 이하, 점수 범위 `[-1, 1]`, 빈 인덱스면 빈 목록)을 추상 테스트로 작성한다. 메모리 구현이 이를 통과해야 하며, Chroma 구현은 나중에 Testcontainers로 같은 테스트를 상속한다.
- 전환할 때는 근사 검색으로 바뀌므로 평가 세트로 하한을 다시 확인한다.

### 8.3 프롬프트 예산

GMS 입력 상한 4,000자 안에 맞춘다. 순서는 아래 표와 같다.

| 구성 | 상한 |
| --- | --- |
| 시스템 프롬프트(역할, 범위, 권유 금지, 거절 표식, 답변 길이) | 600자 |
| 검색 청크 | 최대 4개, 합계 2,400자 |
| 질문 | 500자 |
| 대화 이력 | 남은 자리. 가장 최근 턴부터 통째로 넣고, 들어가지 않는 턴부터 오래된 것까지 버린다 |

조립한 입력이 4,000자를 넘지 않음을 단위 테스트로 보장한다. 답변 길이는 시스템 프롬프트로 600자 안팎으로 유도해 이력이 자리를 덜 차지하게 한다.

## 9. 저장

#152에서 Flyway 마이그레이션 하나로 추가하고, [ERD](../db/erd.md)를 함께 갱신한다. 이름은 [DB 컨벤션](../convention/db.md)을 따른다. 콘텐츠 ID는 `varchar(50)`이다.

| 테이블 | 컬럼 | 키·인덱스 |
| --- | --- | --- |
| `tutorial_completions` | `id`, `member_id`, `tutorial_id`, `first_try_correct_count`, `exhausted_count`, `completed_at` | `ix_tutorial_completions_member_tutorial (member_id, tutorial_id)`, `fk_tutorial_completions_member`. 완료할 때마다 1행 |
| `quiz_attempts` | `id`, `tutorial_completion_id`, `member_id`, `tutorial_id`, `score`, `question_count`, `passed`, `submitted_at` | `uq_quiz_attempts_tutorial_completion_id`(완료 1건당 제출 1회), `fk_quiz_attempts_tutorial_completion`, `ix_quiz_attempts_member_tutorial_submitted_at`, `fk_quiz_attempts_member` |
| `quiz_attempt_answers` | `quiz_attempt_id`, `question_id`, `choice_id`, `correct`, `concept_id` | `PRIMARY KEY (quiz_attempt_id, question_id)`, `fk_quiz_attempt_answers_quiz_attempt` |

(#157) 완료·제출 시각은 서비스에 주입한 `Clock`에서 얻는다. 운영 생성자는 `Clock.systemUTC()`를 쓰고, 단위 테스트는 고정 시계를 주입한다. 완료 이력은 요청마다 새 행을 만들고, 퀴즈 시도와 모든 답안은 하나의 트랜잭션에서 저장한다. JPA `@ElementCollection`으로 문항별 답안을 매핑하며 실제 스키마·인덱스는 V9와 ERD를 따른다.

`concept_id`는 채점 시점의 개념을 복사해 둔다. 추천이 콘텐츠를 다시 읽지 않고 이력만으로 오답 개념을 찾을 수 있다.

## 10. 패키지 배치

```
domain/tutor/
├── controller/  dto/  service/  repository/  entity/
├── content/     콘텐츠 모델, 로더, 기동 시 검증기
├── sandbox/     판정 엔진(순수 함수)
└── gateway/     EmbeddingGateway, ConceptSearchGateway, ScoredChunk, TutorTextGateway  (#154)
infra/gms/adapter/      GmsEmbeddingAdapter, GmsTutorTextAdapter  (#154)
infra/vector/memory/    MemoryConceptSearchAdapter, 벡터 파일 로더  (#154)
infra/vector/chroma/    (전환 시 추가)
```

임베딩 호출은 [GMS 연동 설계](2026-12-10-gms-infra-design.md)의 실패 분류·제한 시간·비밀값 보호 규칙을 따르고, 그 문서에 임베딩 범위를 추가한다.

## 11. 검증 계획

| 대상 | 방법 | 이슈 |
| --- | --- | --- |
| 콘텐츠 검증 | 4.3절 규칙별로 위반 콘텐츠를 만들어 기동 실패를 확인하는 단위 테스트. 실제 콘텐츠 3개가 통과하는 테스트 | #152 |
| 판정 엔진 | 시장가·지정가 즉시 체결, 이후 tick 체결, 예약 현금 반환, `REJECTED`, `INCORRECT`→`CORRECT`, `EXHAUSTED`의 `solution` 적용, 기록 순서 위반, 단계 진입 시점 잔고(지나간 tick의 체결 반영, 끝나지 않은 앞 단계·이후 단계 시도 거절) | #152 |
| 정답 비노출 | 튜토리얼 상세와 완료 응답의 퀴즈에 `expected`·`solution`·`feedback`·`answerId`·`explanation` 키가 없음을 `@WebMvcTest`로 확인 | #152 |
| 인증 | 모든 튜터 API가 비회원에게 401 | #152, #154 |
| 이력·추천 | Testcontainers로 완료·시도 저장, 같은 완료의 두 번째 제출 `409`(동시 제출 포함, 고유 제약으로 보장), 6.3절 규칙의 각 분기, 전체 `PASSED`의 `allCompleted` | #152 |
| 종목 권유 거절 | 질문 10개 세트가 모두 1차 가드레일에서 `REFUSED`이고 GMS 호출이 0건임을 단위 테스트로 확인 | #154 |
| 무관한 질문 거절 | 질문 20개 세트. 단위 테스트는 가짜 임베딩으로 처리 순서를 확인한다. 90% 이상 거절 여부는 실제 GMS로 실행하는 평가 스크립트로 측정하고 결과를 `docs/verification/`에 기록한다. CI에서는 실행하지 않는다 | #154 |
| 프롬프트 예산 | 최대 길이 입력에서 조립 결과가 4,000자 이하 | #154 |
| 퀴즈 중 채팅 비활성화 | 컴포넌트 테스트로 퀴즈 화면에서 입력·전송 비활성과 안내 문구, 결과 화면에서 다시 활성화, 퀴즈 진입 전 보낸 요청의 응답 미표시 확인 | #153 |
| 체크포인트 3초 | 체크포인트·`portfolio` API는 외부 호출이 없음을 구조로 보장하고, 화면에서 응답 표시를 확인 | #152, #153 |

## 12. 외부 연동 확인과 남은 사항

- **GMS 임베딩 지원(확인됨)**: 2026-12-19 21:52 KST에 `{GMS_BASE_URL}/embeddings`(OpenAI 임베딩 형식)로 `text-embedding-3-small`을 요청해 HTTP 200과 1536차원 벡터를 받았다. 결과는 [GMS 연동 설계](2026-12-10-gms-infra-design.md#실연동-관찰)에 기록했다. 임베딩 어댑터는 텍스트 생성과 같은 `GMS_BASE_URL`(`/v1`까지)에 `/embeddings`를 붙인다.
- **임베딩 모델**: `text-embedding-3-small`(1536차원)을 기본값으로 하고 `GMS_EMBEDDING_MODEL`로 주입한다. 모델을 바꾸면 `concept-vectors.json`을 다시 생성한다.
- **유사도 하한**: 개념 문서와 평가 세트가 준비된 뒤 #154에서 정한다.
