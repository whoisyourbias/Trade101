# AI 학습 리포트 발행 설계

작성일: 2026-12-22 · 이슈: [#167](https://github.com/whoisyourbias/Trade101/issues/167) · 상위 설계: [AI 학습 리포트 전환 설계](2026-12-21-ai-tutor-redesign.md#5-ai-리포트)

## 의도

회원이 리포트를 읽고 "지금 무엇을 혼자 할 수 있고, 어디에서 도움이 필요했으며, 비슷한 상황에서는 무엇을 확인하면 될까?"에 답할 수 있게 한다.
수치와 숙달 판정은 [#172 개념별 학습 평가](../verification/concept-learning-evaluation.md)가 결정적으로 계산하고, LLM은 그 결과를 실습·퀴즈 기록과 연결해 설명하는 문장만 쓴다.

## 근거

- [AI 학습 리포트 전환 설계](2026-12-21-ai-tutor-redesign.md): 리포트 구성(5장)과 발행 정책(6장)
- [튜토리얼 실습과 완료 판정 명세](2026-12-22-tutorial-answer-steps-design.md#회차별-결과)와 #165: 회차별 단계 결과 `tutorial_step_results`
- [GMS 구조화 응답 확장 설계](2026-12-22-gms-structured-response-design.md): `instructions`와 `text.format`(JSON 스키마) 호출. GMS 지원을 실연동으로 확인했다

## 발행 정책

| 항목 | 결정 |
|---|---|
| 발행 요건 | 회원의 `tutorial_completions`가 1건 이상. 아니면 오류를 반환한다 |
| 완료 기준 | 기존 정의를 유지한다. 모든 실습 단계가 최종 결과(`CORRECT`·`EXHAUSTED`)에 도달하면 완료다. 퀴즈 제출은 조건이 아니다 |
| 생성 | 회원이 요청하면 동기로 처리한다 |
| 재사용 | 저장한 리포트가 반영한 이력 이후 새 이력이 없으면 GMS를 호출하지 않고 저장한 리포트를 돌려준다 |
| 실패 | GMS 호출 실패(`GmsFailureType` 전부)와 응답 검증 실패는 502로 반환하고 저장하지 않는다. 재시도하지 않는다 |
| 동시 요청 | 같은 회원의 생성은 한 번에 하나만 수락한다. 생성 중에 새로 생성이 필요한 요청이 오면 409로 거절한다([동시 요청](#동시-요청)) |
| 인증 | 비회원 요청은 401 |

### 이력 변경 판정

리포트를 저장할 때 반영한 이 회원의 마지막 `tutorial_completions.id`와 `quiz_attempts.id`를 함께 기록한다.
요청이 오면 회원의 현재 최대 ID 두 개와 비교해 둘 다 같으면 저장한 리포트를 쓰고, 하나라도 다르면 새로 생성한다.

- 두 테이블은 행을 추가만 하고 수정·삭제하지 않으므로 최대 ID가 같으면 이력도 같다.
- 시각 대신 ID를 쓰면 같은 시각에 기록된 행을 구분하는 문제가 없다.
- 퀴즈 제출만 새로 생겨도(완료 직후 리포트를 본 뒤 퀴즈를 제출한 경우) 변경으로 판정한다.

## 동시 요청

같은 회원의 리포트 생성은 한 번에 하나만 수락하고, 중복 요청은 `409 TUTOR_REPORT_GENERATING`으로 거절한다. [주문 정정·취소의 처리 중 판정](2026-12-17-order-amend-cancel-design.md#멱등성과-결과-저장)과 같이 DB 행으로 생성 권한을 먼저 확보한다.

```sql
CREATE TABLE learning_report_generations (
    member_id BIGINT NOT NULL,
    started_at DATETIME(6) NOT NULL,
    PRIMARY KEY (member_id),
    CONSTRAINT fk_learning_report_generations_member FOREIGN KEY (member_id) REFERENCES members (id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_bin;
```

1. 이력 변경을 판정한다. 저장한 리포트를 그대로 쓸 수 있으면 권한 없이 바로 돌려준다.
2. 새로 생성해야 하면 `(member_id, 현재 시각)` 행을 삽입하고 커밋해 생성 권한을 확보한다.
3. 기본 키에 걸리면 기존 행의 `started_at`을 본다.
   - 만료 전이면 다른 요청이 생성 중이므로 409를 반환한다. GMS를 호출하지 않는다.
   - 만료됐으면 `member_id`와 읽은 `started_at`을 조건으로 시각을 갱신한 요청 하나만 권한을 얻는다. 갱신 행이 0이면 409다.
4. 권한을 얻은 요청은 DB 트랜잭션 밖에서 GMS를 호출하고, 별도 트랜잭션에서 리포트를 저장한다.
5. 성공·실패와 관계없이 `member_id`와 자신의 `started_at`을 조건으로 행을 지운다. 만료 뒤 다른 요청이 권한을 가져갔으면 지우지 않는다.

- **만료 시간 2분:** GMS 요청 제한 시간(30초)보다 충분히 길게 두어, 정상 생성 중인 권한을 빼앗지 않는다. 서버가 중단돼 행이 남아도 2분 뒤 다음 요청이 권한을 가져간다.
- **저장한 리포트를 그대로 쓰는 요청은 막지 않는다.** GMS를 호출하지 않는 조회이므로 중복이 문제되지 않는다. 생성 중에 이전 리포트를 그대로 쓸 수 있는 요청은 이전 리포트를 받는다.
- **권한 행을 `learning_reports`와 나눈 이유:** 첫 리포트를 만들 때는 `learning_reports` 행이 없고, 그 행의 JSON 컬럼은 비울 수 없다.
- 409 문구는 "학습 리포트를 만드는 중이에요. 잠시 후 다시 시도해 주세요."로 하고, 화면은 잠시 뒤 다시 요청한다. 409에서는 GMS를 호출하지 않으므로 크레딧을 쓰지 않는다.

## 저장 구조

```sql
CREATE TABLE learning_reports (
    id BIGINT NOT NULL AUTO_INCREMENT,
    member_id BIGINT NOT NULL,
    last_completion_id BIGINT NOT NULL,
    last_quiz_attempt_id BIGINT NULL,
    format_version INT NOT NULL,
    evaluation JSON NOT NULL,
    narrative JSON NOT NULL,
    generated_at DATETIME(6) NOT NULL,
    PRIMARY KEY (id),
    CONSTRAINT uq_learning_reports_member UNIQUE (member_id),
    CONSTRAINT fk_learning_reports_member FOREIGN KEY (member_id) REFERENCES members (id),
    CONSTRAINT fk_learning_reports_last_completion FOREIGN KEY (last_completion_id)
        REFERENCES tutorial_completions (id),
    CONSTRAINT fk_learning_reports_last_quiz_attempt FOREIGN KEY (last_quiz_attempt_id)
        REFERENCES quiz_attempts (id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_bin;
```

| 컬럼 | 의미 |
|---|---|
| `last_completion_id` | 반영한 마지막 완료 회차 |
| `last_quiz_attempt_id` | 반영한 마지막 퀴즈 제출. 제출이 없으면 `NULL` |
| `format_version` | `evaluation`·`narrative` JSON 구조 버전 |
| `evaluation` | #172 계산 결과의 화면 표시용 스냅숏 |
| `narrative` | LLM이 쓴 문장 |
| `generated_at` | 발행 기준 시각 |

- **회원당 1행:** 최신 리포트만 쓰므로 다시 생성하면 덮어쓴다.
- **컬럼과 JSON을 나눈 기준:** 조회·비교에 쓰는 값만 컬럼으로 두고, 화면에 보여 줄 내용은 JSON에 둔다. 리포트는 항상 통째로 읽고 안쪽 필드로 검색·집계하지 않는다. 영역·개념 수만큼 행을 나누면 쓰기만 복잡해진다. JSON 컬럼 선례는 `order_logs.request_content`(V3)다.
- **JSON을 둘로 나눈 이유:** 결정적 계산과 LLM 문장의 책임을 저장 구조에서도 나눈다. "리포트 수치가 #172 결과와 같다"는 `evaluation`만 비교해 검증한다.
- **스냅숏 저장:** 영역·개념 이름까지 저장해 발행 당시 화면을 그대로 재현한다. 01~03의 개념 재배정 같은 콘텐츠 변경이 있어도 저장한 리포트는 바뀌지 않는다.

### `evaluation`

```json
{
  "overallProgressPercent": 75,
  "areas": [
    { "area": "BASIC", "name": "기본 용어", "progressPercent": null },
    { "area": "ORDER", "name": "주문 방식과 체결 규칙", "progressPercent": 100 }
  ],
  "concepts": [
    {
      "conceptId": "...",
      "name": "예수금과 주문 가능액",
      "area": "SETTLEMENT",
      "progress": { "numerator": 2, "denominator": 4, "percent": 50 },
      "finalAccuracy": { "numerator": 1, "denominator": 1, "percent": 100 },
      "status": "IN_PROGRESS",
      "reasons": ["PROGRESS_INCOMPLETE", "NO_CORRECT_QUIZ"]
    }
  ]
}
```

- **영역:** 이름과 진척도만 제공한다. `progressPercent`가 `null`이면 "평가 대상 없음"이다(#172 `AreaEvaluation`).
- **개념:** 진척도, 최종 정답률, 숙달 상태, 판정 이유를 제공한다. 숙달 판정은 개념 단위로만 계산하므로 영역 단위 판정은 두지 않는다. `finalAccuracy`가 `null`이면 "평가 전"이다.
- 판정 이유는 `MasteryReason` 코드로 저장하고 문장 변환은 응답이나 화면에서 한다.
- "평가 문항이 없는 개념 n개" 안내는 `NO_EVALUATION_ITEMS` 개념 수로 계산하므로 따로 저장하지 않는다.
- 문항별 결과와 첫 시도 정답률·재시도 성공률은 화면에 표시하지 않으므로 저장하지 않는다. LLM 입력을 만들 때만 쓴다.

### `narrative`

```json
{
  "summary": "...",
  "strengths": "...",
  "improvements": "...",
  "growth": null,
  "advice": "..."
}
```

섹션마다 문자열 하나로 저장한다. `growth`가 `null`이면 비교할 이력이 없어 성장 판단을 생략했다는 뜻이며 화면은 섹션을 숨긴다.
목록 형태가 필요해지면 `format_version`을 올려 바꾼다.

## 화면 데이터 대응

| 화면 위치 | 데이터 |
|---|---|
| 상단 | `evaluation.overallProgressPercent`, `narrative.summary`, `generated_at` |
| 중간: 영역 | `evaluation.areas[]`의 이름과 진척도. `null`이면 "평가 대상 없음" |
| 중간: 개념 표 | `evaluation.concepts[]`의 진척도, 최종 정답률, 숙달 상태, 판정 이유 |
| 하단 | `narrative.strengths`, `improvements`, `growth`, `advice` |

## LLM 입출력

[GMS 구조화 응답 확장 설계](2026-12-22-gms-structured-response-design.md#공개-계약)의 `generateStructured`로 한 번 호출한다.
`instructions`에는 고정 규칙을, `input`에는 회원 학습 데이터 JSON을, `text.format`에는 `narrative` 스키마를 담는다.

### 입력 데이터

```json
{
  "concepts": [
    {
      "name": "예수금과 주문 가능액",
      "summary": "<Concept.summary>",
      "area": "체결 후 현금과 결제",
      "status": "IN_PROGRESS",
      "reasons": ["PROGRESS_INCOMPLETE", "NO_CORRECT_QUIZ"],
      "firstTryAccuracy": "1/2",
      "retrySuccessRate": "1/1",
      "items": [
        {
          "kind": "PRACTICE",
          "tutorial": "지정가 미체결과 예약 현금",
          "text": "<Step.instruction 원문>",
          "history": ["RETRY_CORRECT", "FIRST_TRY_CORRECT"]
        },
        {
          "kind": "QUIZ",
          "tutorial": "지정가 미체결과 예약 현금",
          "text": "<Question.question 원문>",
          "history": [
            { "result": "NOT_SUBMITTED" },
            { "result": "INCORRECT", "chosen": "예수금 전체" }
          ]
        }
      ]
    }
  ],
  "notStartedConcepts": ["캔들"],
  "hasComparableHistory": true
}
```

| 필드 | 원천 | 이유 |
|---|---|---|
| `status`, `reasons`, 정답률 | #172 `ConceptEvaluation` | 판정을 다시 계산하지 않고 설명만 하게 한다 |
| `summary` | `Concept.summary` | 개념 설명을 지어내지 않게 하는 근거 |
| `text` | `Step.instruction`, `Question.question` 원문 | 어떤 문제였는지 구체적으로 짚게 한다 |
| `history` | 완료 회차 순서대로 쌓은 결과. 마지막이 최신 | 성장 기록의 근거. #172는 최신 결과만 고르므로 이전 회차는 리포트가 모은다 |
| `NOT_SUBMITTED` | 완료했지만 `quiz_attempts`가 없는 회차의 퀴즈 문항 | 미제출을 오답과 구분한다 |
| `chosen` | `quiz_attempt_answers.choice_id`의 보기 문구 | 실제로 고른 보기가 기록된 경우에만 넣는다. 실습에는 고른 답 기록이 없다 |
| `hasComparableHistory` | `history`가 2개 이상인 문항이 있는지 | `false`이면 서버가 `growth`를 `null`로 저장한다 |

넣지 않는 것:

- 따라 하기 문항. 정답률에 들어가지 않는다.
- 정답 보기 ID와 실습 모범 답안(`solution`)
- 자료(`material`) 원본
- 개념·문항 ID. LLM이 ID를 문장에 섞어 쓰지 않게 한다.
- 회원 ID·이름과 시각
- 퀴즈 해설(`explanation`). 넣을지는 [검증](#검증)에서 품질을 비교해 정한다.

#165 이전에 저장된 회차는 단계별 결과가 없으므로 그 회차의 실습 기록은 넣지 않는다(#165 결정).

### 규칙 (`instructions`)

1. 입력에 있는 기록만 근거로 쓴다. 오답 원인이나 회원 성향을 추측하지 않는다.
2. `chosen`이 있을 때만 고른 보기를 언급한다. `NOT_SUBMITTED`는 "풀지 않음"으로 쓰고 오답으로 말하지 않는다.
3. 숙달 상태와 판정 이유는 입력 그대로 설명하고 바꾸거나 새로 판정하지 않는다.
4. 수치, 백분율, 개수를 쓰지 않는다. 수치는 화면이 `evaluation`으로 표시한다.
5. 다음 튜토리얼 추천과 순위, 실제 계좌 정보, 실제 종목명, 매매 권유, 수익 전망을 쓰지 않는다. 문항 원문에 나오는 가상 시나리오 종목명은 쓸 수 있다.
6. 비교할 이력이 없으면 성장 판단을 생략하고, 모두 숙달했다면 실제 성취로 마무리한다.
7. 섹션 역할
   - `summary`: 지금 혼자 할 수 있는 일과 더 확인할 부분을 요약한 한 문장
   - `strengths`: 첫 시도에 해결했거나 퀴즈에서도 적용한 부분
   - `improvements`: 재시도로 맞힌 문제, 정답이 적용된 문제, 퀴즈에서 다시 틀린 문제를 구분한 설명
   - `growth`: `history`에서 결과가 바뀐 부분
   - `advice`: 이미 푼 문제 하나에서 다시 볼 근거와 스스로 이해했는지 확인할 방법
8. 회원에게 말하는 존댓말(~해요)로 쓴다.

### 출력 스키마

```json
{
  "type": "object",
  "additionalProperties": false,
  "required": ["summary", "strengths", "improvements", "growth", "advice"],
  "properties": {
    "summary":      { "type": "string" },
    "strengths":    { "type": "string" },
    "improvements": { "type": "string" },
    "growth":       { "type": ["string", "null"] },
    "advice":       { "type": "string" }
  }
}
```

### 응답 검증

GMS 클라이언트가 JSON을 역직렬화한 뒤 리포트 서비스가 확인한다. 하나라도 어기면 502로 반환하고 저장하지 않는다.

- `growth`를 뺀 필드가 빈 문자열이 아닌지
- 필드별 길이 상한. 시작값은 `summary` 100자, `advice` 200자, 나머지 400자로 두고 품질 검증 뒤 조정한다
- `hasComparableHistory`가 `false`이면 응답과 관계없이 `growth`를 `null`로 저장한다

문장에 숫자가 있는지 서버에서 검사하지는 않는다. 문항 원문을 인용하면 "3주" 같은 숫자가 정당하게 들어갈 수 있다. 실제 리포트 결과를 보고 검사를 추가할지 정한다.

### 입력 상한

리포트 호출은 기본 상한 4,000자 대신 리포트 전용 상한을 쓴다. 이력이 가장 많을 때의 입력 길이를 측정한 값에 여유를 두어 시작값으로 정하고, 설정으로 바꿀 수 있게 한다. 값은 답변 품질과 응답 시간을 보고 조정한다.

## 검증

- `./gradlew test`
  - 단위: 이력 변경 판정, 입력 조립(따라 하기·미제출·이전 회차 처리), 응답 검증과 `growth` 보정, 최대 이력에서의 입력 길이
  - 통합: 가짜 GMS로 성공, `GmsFailureType`별 실패와 검증 실패의 502, 이력이 그대로일 때 GMS를 호출하지 않는지, 비회원 401, 완료 이력 없음 오류
  - 동시성: 같은 회원의 두 생성 요청 중 하나만 GMS를 호출하고 다른 하나는 409인지, 만료된 권한 행을 한 요청만 가져가는지, 실패 뒤에도 권한 행이 지워지는지(Testcontainers)
- 실제 GMS 리포트 생성 결과를 `docs/verification/`에 기록한다.
  - 대상: 첫 시도에 숙달한 회원, 최종 정답률은 같지만 재시도로 숙달한 회원, 튜토리얼 1개만 완료한 회원
  - 대상마다 해설을 넣은 입력과 뺀 입력으로 1건씩, 총 6건을 생성해 비교한다. 규칙 위반(추측, 수치, 미제출을 오답으로 취급), 학습 조언의 정확성, 응답 시간을 기록한다.
- `/v3/api-docs`에서 리포트 API의 경로·요청·응답·인증 명세를 확인한다.

## 미결

| 항목 | 정하는 곳 |
|---|---|
| 리포트 API 경로·응답 형식과 502 `ErrorCode` | #167 API 명세 |
| 퀴즈 해설을 입력에 넣을지 | 실제 리포트 6건 비교 후 #167 |
| 리포트 입력 상한 값과 필드별 길이 상한 | 품질 검증 후 #167 |
| 화면의 "다시 만들기" 버튼을 둘지 | #168 담당자와 논의. 서버 동작은 버튼과 관계없이 같다 |
