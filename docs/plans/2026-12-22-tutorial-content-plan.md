# 튜토리얼 콘텐츠 전환과 검증 계획

[#166](https://github.com/whoisyourbias/Trade101/issues/166) · [수업 구성과 판정 기준](../design/2026-12-22-tutorial-content-design.md) · [실습 API](../design/2026-12-22-tutorial-answer-steps-design.md) · [검증 기록](../verification/tutor-content.md)

## 구현 순서

| 순서 | 작업 | 다음 단계로 넘어갈 기준 |
|---|---|---|
| 1. 전환 기준 고정 | #172에서 개념을 재배정한 기존 01~03의 파일과 이력을 보존한다. 테스트에서 사용할 연습 수업과 운영 수업을 분리한다. | [연습 수업](../../backend/src/test/resources/practice/) 변경으로 운영 목록이 늘어나지 않는다. 기존 소유권·동시 제출 검사도 유지한다. |
| 2. 출제 기준 고정 | [기대 수업과 개념](../../backend/src/test/java/com/trade101/domain/tutor/content/CurriculumExpectations.java)을 먼저 정하고 [개념별 문항 검사](../../backend/src/test/java/com/trade101/domain/tutor/content/ConceptCoverage.java)를 #173과 공유한다. | 문항이 0개거나 2개뿐인 개념, 퀴즈가 없는 개념을 검출한다. #166의 수업별 퀴즈 조합 25쌍은 별도로 검사한다. |
| 3. 자료 작성과 재생 | 기본 용어, 주문, 결제, 차트 순으로 실습과 퀴즈를 작성한다. [자료 검증](../../backend/src/test/java/com/trade101/domain/tutor/content/)과 [주문·답변 재생](../../backend/src/test/java/com/trade101/domain/tutor/sandbox/)을 짝지어 확인한다. | 14개 수업의 모범 진행에서 실습 54개가 모두 첫 시도 정답이다. 자료 해석형 10개는 주문·관망 0건이다. 답변 전후의 잔고가 같다. |
| 4. 활성 수업 전환 | 새 수업 14개와 #173의 4개를 함께 로드한다. 기존 3개는 보관 경로로 옮기고 Swagger 상세 응답 예시를 1-1로 교체한다. | [운영 카탈로그 검사](../../backend/src/test/java/com/trade101/domain/tutor/content/PackagedCurriculumTest.java)에서 5개 영역 18개 수업을 확인한다. 원본 3개가 바이트 단위로 같고 과거 ID로 신규 결과를 쓸 수 없다. |
| 5. 회원 흐름 확인 | #165 홈·이력, #170 실습·완료, #172 개념 평가, #168 화면 순으로 연결한다. | 퀴즈 경계 점수·재응시, 보관 이력 유무에 따른 평가, 화면에 표시한 자료와 공개 응답의 일치를 확인한다. |

## 공개 자료와 문구 리뷰

처음 검토할 때는 **아래 재현 예시와 정답이 적힌 검증 기록을 열기 전에** 회원 화면이나 공개 응답을 사용한다. 공개 자료로 풀어 보는 검토와 자동 재생은 확인하는 내용이 다르다. 자동 재생은 작성한 답을 서버가 받아들이는지 확인한다.

1. 14개 수업을 통틀어 주문 8건은 안내대로 진행하고, 독립 실습 46개와 퀴즈 27개는 제출 전 답과 근거를 기록한다. 어디에 표시된 어떤 값으로 판단했는지 짚는다.
2. [작성자 검토표](../verification/tutor-content.md#수업별-작성자-검토)와 대조한다. 서로 다른 답이 성립하거나 화면에 필요한 값이 없는 경우, 첫 단서에 정답이 있는 경우, 다른 문항이 답을 알려 주는 경우를 표시한다.
3. 지문·보기·단서·해설의 단위와 수치가 일치하는지 확인한다. 실제 종목명, 매매 권유, 수익 전망, 가정이나 출처가 빠진 비용 사례도 확인한다. 수업별 검토 결과와 필요한 수정을 PR에 남긴다.

| 기록할 위치 | 검토자가 남길 내용 |
|---|---|
| 수업과 단계 또는 퀴즈 문항 ID | 공개 자료에서 고른 답, 근거가 된 행·열·시점, 모호하거나 누락된 조건 |
| 같은 PR의 답글 또는 검증 기록 | 채점 기준과 대조한 결과, 문구 검토 의견, 수정한 커밋과 재확인 결과 또는 유지한 이유 |

자료와 정답이 모순되거나 풀 수 없는 문항은 #166에서 바로잡는다. [시연 후속 설계안](../design/2026-12-22-tutorial-step-guidance-design.md)에 따라 지문 가독성은 [#181](https://github.com/whoisyourbias/Trade101/issues/181), 문제 선별과 개념 소개 방식은 [#182](https://github.com/whoisyourbias/Trade101/issues/182)에서 이어간다.

## 회원 API 재현

[테스트 서버 실행 방법](../verification/tutor-completion-quiz.md#환경과-실행)에 따라 회원 세션을 준비한다. POST 요청에는 로그인 후 다시 받은 `X-CSRF-TOKEN`을 보낸다. 아래 `T`는 `/api/me/tutor/tutorials/{tutorialId}`다. 요청·응답 필드는 [TutorApi](../../backend/src/main/java/com/trade101/domain/tutor/controller/TutorApi.java)를 따른다.

| 순서 | 요청 | 확인할 결과 |
|---|---|---|
| 1 | `GET /api/me/tutor/home` → `GET T` | 수업 영역과 완료 여부를 확인한다. 상세의 단계와 중첩 자료에 판정 조건·모범 주문·피드백·퀴즈가 없다. |
| 2 | `POST T/portfolio` | `stepId`와 이전 시도까지의 `actions`를 보낸다. 첫 실습은 빈 목록이다. 현재 시점까지 체결된 잔고가 보인다. |
| 3 | `POST T/checkpoints` | 이번 시도를 더해 전송한다. 첫 오답은 기록에 남기고 거절과 형식 오류는 뺀다. 소진 때 주문에는 `appliedSolution`, 답변에는 `revealedAnswer`가 온다. |
| 4 | `POST T/completions` | 필수 실습을 모두 마친 이력으로 완료한다. `completionId`와 퀴즈가 오며 정답·해설·최종 피드백은 노출되지 않는다. |
| 5 | `POST /api/me/tutor/tutorial-completions/{completionId}/quiz-attempt` | 각 문항의 `questionId`와 `choiceId`를 한 번씩 보낸다. 문항별 결과와 해설, 점수, 통과 여부, 최종 피드백을 확인하고 홈에서 완료 상태를 다시 본다. |

### 경계 사례

| 수업 또는 조건 | 재현과 기대 결과 |
|---|---|
| 2-5 세 가지 답변 | 칸 선택·보기 선택·숫자 입력마다 첫 정답, 재시도 정답, 두 번 오답의 세 경로를 확인한다. 수량 0주는 유효하다. 세 답변 중 하나라도 빠진 완료 요청은 거절된다. |
| 2-4 매도 가능 수량 | 10주 중 6주가 매도 대기인 상태에서 5주 매도는 `REJECTED`다. 두 번의 유효 시도가 남는다. 4주 매도 후 보유 6주와 추가 매도 가능 0주를 구분한다. |
| 3-1 잔고 비교 | 9,500원에 4주를 대기하고 시장가로 6주를 매수한다. 실습 계좌 주문 가능 금액은 2,000원이다. 취소 예시의 40,000원이 실습 계좌에 반영되지 않는다. |
| 5-1 가격 비교 | 당일 시가와 종가로 봉의 방향을, 전일 종가와 당일 종가로 등락률을 설명할 수 있다. 재시도 동안 같은 차트를 본다. |
| 완료와 퀴즈 | 수업별로 별도 회차를 만들어 미제출, 통과 점수보다 1점 낮은 경우, 같은 점수인 경우를 대조한다. 모두 완료 상태이며 마지막 경우에 통과한다. 유효한 재제출은 `409 TUTOR_QUIZ_LOCKED`다. |
| 인증과 오류 | 비회원은 401, 로그인 후 CSRF 누락은 403이다. 마지막 답변 형식 오류는 `400 INVALID_INPUT`, 과거 기록 순서 위반과 미완료는 `400 TUTOR_ACTION_LOG_INVALID`다. |
| 01~03 이력 보존 | 유효한 세션과 요청으로 옛 수업의 상세·잔고·판정·완료 및 과거 회차 퀴즈가 모두 404인지 본다. 단계별 결과가 있는 이력과 합계만 있는 이력을 모두 대조한다. |

## 검사 실행

Java 17과 저장소 Gradle 래퍼를 사용한다. 전체 검사는 Docker에서 MySQL 8.4 Testcontainers를 실행한다. 저장소 루트에서 시작한다.

```bash
cd backend
./gradlew test --tests 'com.trade101.domain.tutor.content.*' --tests 'com.trade101.domain.tutor.sandbox.*'
./gradlew test --tests '*TutorialQuizBoundaryTest' --tests '*PackagedArchiveIntegrationTest' --tests '*ActiveCurriculumEvaluationTest' --tests '*TutorApiDocumentationTest'
./gradlew test
```

[검증 기록](../verification/tutor-content.md#백엔드-검증)에는 실행 환경과 자동화 결과를, [남은 확인](../verification/tutor-content.md#남은-확인)에는 별도 검토자가 확인할 항목을 구분해 둔다.
