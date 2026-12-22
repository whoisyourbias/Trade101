# AI 튜터 학습·리포트 화면 설계 (#168)

작성일 2026-12-22

상태: 홈·튜토리얼·퀴즈는 실제 API로 구현했다. 리포트는 #167의 API가 없어 임시 계약과 모의 응답으로 구현했다. [검증 기록](../verification/ai-tutor-screens.md)

[#168 작업 범위](https://github.com/whoisyourbias/Trade101/issues/168) · [화면 흐름 결정](2026-12-21-ai-tutor-redesign.md#7-화면-흐름) · [단계와 판정 계약](2026-12-22-tutorial-answer-steps-design.md) · [잔고 지표](2026-12-22-tutorial-portfolio-pnl-design.md)

## 목적과 범위

로그인한 회원이 상단 메뉴의 `AI 튜터`에서 수업을 골라 단계별로 주문하거나 자료를 읽고 답한다. 수업을 마치면 바로 퀴즈를 풀고 결과를 확인한다. 원할 때 학습 리포트를 만들 수 있다.

프론트엔드만 다룬다. 채팅 패널, 추천 카드, 레벨은 만들지 않는다. 기존 이용 안내 화면(`/tutorial`)은 그대로 둔다. 데스크톱 화면을 기준으로 한다.

## 결정 사항

| 결정 | 이유 |
|---|---|
| 진행·퀴즈·결과를 한 라우트에서 화면 상태로 바꾼다. | 퀴즈는 완료 응답에만 있고 다시 조회할 수 없다. 라우트를 나누면 새로고침이나 뒤로 가기에서 퀴즈를 잃는 지점이 늘고 이탈 확인도 여러 곳에 필요하다. |
| 현재 단계를 중심에 두고, 끝난 단계는 펼쳐서 다시 본다. | 지난 피드백을 확인할 수 있어야 하지만 다시 제출할 수는 없다. |
| 주문 입력은 실제 매수·매도 화면과 같은 순서(입력 → 주문 확인 → 최종 제출)를 쓴다. | 수업에서 익힌 조작이 실제 화면에서도 통해야 한다. |
| 홈은 왼쪽 목록에서 고르고 오른쪽 상세에서 시작한다. 색은 서비스 홈과 같게 한다. | [PR #177](https://github.com/whoisyourbias/Trade101/pull/177)의 디자인 리뷰에서 정했다. |
| 자료 10종을 모두 행과 항목으로 된 표나 목록으로 보여 준다. | 자료 칸을 직접 고르는 답변(`SELECT`)이 모든 자료에서 같은 방식으로 동작한다. 캔들 차트와 자산 그래프에는 그림을 함께 둔다. |
| 리포트는 회원이 버튼을 누를 때만 만든다. | 화면에 들어올 때마다 LLM을 호출하지 않는다. |
| 퀴즈의 최종 피드백에는 "점수에 따라 정해진 안내 문구입니다."를 붙인다. | 정해진 문구가 AI가 쓴 글로 보이지 않게 한다. |

## 화면과 라우트

| 경로 | 이름 | 화면 |
|---|---|---|
| `/tutor` | `tutor-home` | 홈. 필터는 `?status=COMPLETED` 또는 `INCOMPLETE`로 유지한다. |
| `/tutor/tutorials/:tutorialId` | `tutor-tutorial` | 단계 진행, 퀴즈, 결과 |
| `/tutor/report` | `tutor-report` | 학습 리포트 |

세 화면 모두 로그인이 필요하다. 가상 계좌로 진행하므로 키움 계좌 연결은 요구하지 않는다. 비회원은 로그인 화면으로 보내고, 로그인하면 원래 화면으로 돌려보낸다. 수업 화면은 `tutorialId`도 함께 넘긴다.

### 홈

학습 영역 다섯 개를 서버가 준 순서대로 보여 준다. 필터는 받은 목록에서 `status`만 보고 거르며 다시 요청하지 않는다. 고른 수업이 없으면 목록의 첫 수업을 상세에 보여 준다. 추천이 아니라 빈 화면을 피하기 위한 기본값이다.

### 튜토리얼 진행

진행 막대와 단계 위치(n / m), 현재 가격, 안내문, 자료, 내 가상 계좌, 입력란과 피드백을 한 화면에 둔다. 예시 자료(`EXAMPLE`)와 내 가상 계좌(`PORTFOLIO`)는 표시를 달리해 구분한다. 계좌 자료는 단계에 들어올 때 받은 잔고를 쓰므로 재시도 중에도 값이 바뀌지 않는다.

| 판정 | 화면 |
|---|---|
| `CORRECT` | 피드백과 다음 단계 버튼 |
| `INCORRECT` | 단서만 보여 주고 같은 단계에서 한 번 더 제출 |
| `EXHAUSTED` | 답변은 공개된 정답, 주문은 적용된 모범 행동을 보여 주고 다음 단계 버튼 |
| `REJECTED` | 거절 이유를 보여 주고 주문을 고쳐 다시 제출. 시도 횟수는 줄지 않음 |

### 퀴즈와 결과

모든 문항에 답해야 제출할 수 있다. 결과에는 점수와 통과 여부, 최종 피드백, 다시 확인할 개념, 문항별 내 답·정답·해설을 보여 준다.

### 리포트

상태는 `IDLE` → `GENERATING` → `SUCCESS`, `NOT_ELIGIBLE`, `FAILED` 중 하나다. 생성 중에는 버튼을 막는다. 실패하면 이전 리포트도 지워 성공한 것처럼 보이지 않게 한다. 화면을 떠나면 요청을 취소한다.

수치와 숙달 상태는 [#172 평가 결과](../verification/concept-learning-evaluation.md#리포트-연동)를 그대로 보여 준다. 진척도가 `null`이면 "평가 대상 없음", 정답률이 `null`이면 "평가 전"으로 적어 0%와 구분한다. 평가 문항이 없는 개념 수도 함께 알린다. 다음 수업 추천은 하지 않는다.

## 진행 상태와 실습 기록

```mermaid
stateDiagram-v2
    [*] --> LOADING
    LOADING --> PRACTICE: 상세와 첫 잔고 수신
    LOADING --> ERROR: 조회 실패
    PRACTICE --> PRACTICE: 제출·다음 단계·다시 시도
    PRACTICE --> QUIZ: 완료 성공
    PRACTICE --> ERROR: 이어 갈 수 없는 오류
    QUIZ --> RESULT: 퀴즈 제출 성공
    QUIZ --> ERROR: 세션 만료
    ERROR --> LOADING: 다시 시작·다시 시도
    RESULT --> [*]
```

서버는 판정할 때마다 기록을 처음부터 재생한다([진행과 재시도](2026-12-22-tutorial-answer-steps-design.md#진행과-재시도)). 화면은 유효한 기록을 순서대로 들고 있다가 요청마다 보낸다.

| 시점 | 보내는 `actions` |
|---|---|
| 단계 진입 (`/portfolio`) | 앞 단계까지의 유효 기록 |
| 제출 (`/checkpoints`) | 유효 기록 + 이번 시도 |
| 완료 (`/completions`) | 유효 기록 전체 |

정답·첫 오답·소진은 유효 기록에 넣는다. 거절된 주문과 입력 오류(`INVALID_INPUT`)는 넣지 않는다. 다음 단계의 잔고를 받은 뒤에 화면을 넘기므로 조회가 실패하면 이전 단계에 머문다.

화면이 직접 계산하는 값은 주문 가능액(`cash - reservedCash`)과 매도 가능 수량(`quantity - reservedQuantity`)뿐이다. 체결, 손익, 비중, 정답 여부는 서버가 준 값을 보여 준다.

### 이탈 확인

유효 기록이 하나라도 있거나 퀴즈를 푸는 중이면 떠나기 전에 확인한다. 화면 이동은 대화상자로, 새로고침과 창 닫기는 브라우저 기본 확인창으로 막는다. 시작 전, 결과 화면, 세션 만료로 로그인 화면에 갈 때는 묻지 않는다. 진행 기록은 저장하지 않으므로 다시 들어오면 처음부터 시작한다.

## 오류 안내

오류 코드를 안내와 다음 동작으로 바꾸는 일은 `tutorErrors.ts` 한 곳에서 한다. 목록에 없는 오류는 서버 문구를 보여 주고 다시 시도하게 한다.

| 조건 | 화면 동작 |
|---|---|
| 401 | 로그인 화면으로 이동. 수업을 연 뒤였다면 이어 갈 수 없다고 로그인 화면에 알린다. |
| 400 `TUTOR_ACTION_LOG_INVALID` | `처음부터 다시 시작` |
| 400 `INVALID_INPUT` (판정) | 서버 문구를 그대로 보여 주고 입력만 고치게 한다. |
| 404 (수업) | 튜터 홈으로 안내 |
| 409 `TUTOR_QUIZ_LOCKED` | 이미 제출한 퀴즈라고 알리고 튜터 홈으로 안내 |
| 진행 중 네트워크 오류·시간 초과·500 | 진행을 유지하고 실패한 요청만 `다시 시도` |
| 리포트 발행 조건 미충족 | 튜토리얼을 1개 이상 완료해야 한다고 알리고 홈으로 안내 |
| 리포트 생성 실패 (500) | 실패를 알리고 다시 만들 수 있게 한다. |

## API 연결

요청과 응답 필드는 실행 중인 서버의 Swagger와 [공통 API 규약](../api/api-spec.md)을 따른다. 화면 쪽 함수는 `frontend/src/api/tutor.ts`, 타입은 `frontend/src/types/tutor.ts`에 있다.

| 함수 | 요청 | 담당 |
|---|---|---|
| `getTutorHome` | `GET /api/me/tutor/home` | #165 |
| `getTutorial` | `GET /api/me/tutor/tutorials/{id}` | #156·#170 |
| `getStepPortfolio` | `POST /api/me/tutor/tutorials/{id}/portfolio` | #156·#171 |
| `submitCheckpoint` | `POST /api/me/tutor/tutorials/{id}/checkpoints` | #156·#170·#171 |
| `completeTutorial` | `POST /api/me/tutor/tutorials/{id}/completions` | #157·#170 |
| `submitQuiz` | `POST /api/me/tutor/tutorial-completions/{completionId}/quiz-attempt` | #157 |
| `generateReport` | `POST /api/me/tutor/reports` | **임시**, #167 |
| `getLatestReport` | `GET /api/me/tutor/reports/latest` | **임시**, #167 |

### 리포트 임시 계약

[#167](https://github.com/whoisyourbias/Trade101/issues/167)이 형식을 확정하면 이 절과 코드를 함께 바꾼다.

- 생성 요청에는 본문이 없다. LLM 응답을 기다리도록 이 요청만 제한 시간을 60초로 둔다. 다른 요청은 5초다.
- 응답은 `generatedAt`, `evaluation`(#172의 `LearningEvaluation`), `conceptNames`(개념 ID별 이름), `sections`(`key`, `title`, `body`)다. 문장은 받은 순서대로 보여 준다.
- 발행 조건 미충족은 `TUTOR_REPORT_NOT_ELIGIBLE`, 생성 실패는 500으로 가정했다.
- 마지막 리포트가 없으면 404로 가정하고 빈 상태를 보여 준다. #167이 리포트를 저장하지 않기로 하면 `getLatestReport`를 지운다.

개발 서버에서는 `VITE_TUTOR_MOCKS=report npm run dev`로 리포트 모의 응답을 켤 수 있다. 주소에 `?mockReport=not-eligible` 또는 `?mockReport=fail`을 붙이면 오류 화면이 나온다. 모의 응답은 빌드 결과에 들어가지 않는다.

## 코드 구조

`frontend/src/views/tutor/`에 화면과 전용 컴포넌트를 둔다.

| 파일 | 책임 |
|---|---|
| `TutorHomeView.vue`, `TutorTutorialView.vue`, `TutorReportView.vue` | 라우트별 화면 |
| `useTutorialSession.ts` | 한 회차의 상태와 API 호출 순서, 실패한 요청 다시 시도 |
| `tutorActions.ts` | 실습 기록 규칙. 화면과 분리한 순수 함수 |
| `tutorErrors.ts`, `tutorFormat.ts` | 오류 안내, 금액·수량·비율과 주문 문장 표시 |
| `useLeaveGuard.ts`, `TutorLeaveDialog.vue` | 이탈 확인 |
| `TutorStepPanel.vue`, `TutorStepHistory.vue` | 현재 단계, 끝난 단계 |
| `TutorOrderForm.vue`, `TutorAnswerInput.vue` | 주문 입력, 답변 세 방식 |
| `TutorPortfolio.vue` | 내 가상 계좌 |
| `materials/` | 자료 표시. 종류별 열 이름·형식·정렬은 `materialColumns.ts`에 모은다. |
| `TutorQuiz.vue`, `TutorQuizResult.vue`, `TutorReportEvaluation.vue` | 퀴즈, 결과, 평가 현황 |

## 남은 작업

### 큰 금액의 자릿수 보존

[#171 설계](2026-12-22-tutorial-portfolio-pnl-design.md#큰-금액의-표시와-답변)는 #168이 응답을 텍스트로 읽어 숫자 원문을 보존하도록 정했다. **아직 구현하지 않았다.** 지금은 JSON 숫자를 JavaScript `number`로 읽으므로 9,007,199,254,740,991을 넘는 정수는 정확하지 않을 수 있다. 구현할지, 수업 금액의 상한을 두고 기준을 바꿀지 #171 담당자와 정해야 한다.

### 리포트 연결

#167이 머지되면 임시 계약을 확정 형식으로 바꾼다. 그 전에는 홈에서 리포트 화면에 들어가 생성을 눌러도 실패 안내만 나온다.

### 시연 후속: 단계 안내

시연에서 질문과 누를 곳을 찾기 어렵다는 의견이 나왔다. 질문 배치, 선택 영역 크기, `?` 도움말의 기준은 [단계 안내 설계안](2026-12-22-tutorial-step-guidance-design.md)을 따르며 **아직 구현하지 않았다.** 화면에서 질문을 찾는 규칙은 다음과 같다.

- 안내문을 문장으로 나눠 `?`나 `세요.`로 끝나는 문장을 질문으로 본다. 첫 질문의 앞 문장은 상황, 뒤에 남은 문장은 보충 설명이다.
- 2026-12-22 기준 활성 수업 18개의 실습 77개에는 모두 이 규칙에 맞는 문장이 있다. `보세요.`만 찾으면 "칸을 짚으세요."처럼 끝나는 26개를 놓친다.
- 질문을 찾지 못하면 안내문 전체를 질문 자리에 보여 준다. 화면에서 문구를 바꾸지 않는다.

핵심 개념 소개 절차는 이번 범위가 아니다. [#182](https://github.com/whoisyourbias/Trade101/issues/182)에서 도입 여부와 제작 방식을 정한다.
