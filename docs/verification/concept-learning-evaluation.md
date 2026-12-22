# 개념별 학습 평가 검증 (#172)

평가 정책은 [학습 리포트 전환 설계 3절](../design/2026-12-21-ai-tutor-redesign.md#3-학습-평가), 단계 판정의 원천은 [#170 회차별 결과](../design/2026-12-22-tutorial-answer-steps-design.md#회차별-결과)를 따른다. DB나 HTTP API를 추가하지 않는다.

## 리포트 연동

```java
LearningEvaluation evaluation = new LearningEvaluator().evaluate(new EvaluationInput(
        catalog.evaluationConcepts(),
        new EvaluationTargetFactory().create(catalog),
        practiceRecords,
        quizRecords));
```

호출자는 완료된 회차의 단계별 결과를 `PracticeRecord`, 제출된 퀴즈 답안을 `QuizRecord`로 변환한다. 각 기록에는 `ItemKey(tutorialId, kind, itemId)`, 판정 시각과 동률을 가르는 이력 ID를 담는다. 실습에는 첫 시도 정오와 최종 `CORRECT`·`EXHAUSTED`, 퀴즈에는 정오가 필요하다. 개념과 따라 하기는 기록이 아니라 현재 콘텐츠에서 찾는다. 중도 이탈 기록은 전달하지 않는다.

팩토리는 `INFO`를 제외한 `ACTION`·`ANSWER`와 모든 퀴즈를 반환한다. #170 병합 후 콘텐츠의 실제 `guided`를 읽는다. 기존 01~03의 생략값은 콘텐츠 모델이 true로 채우므로 별도 표시 작업이 필요 없다.

| 설계 5절의 학습 현황 | 제공 정보 |
|---|---|
| 기준 시각 | 호출자(#167)가 정한다. 계산기는 현재 시각을 읽지 않는다. |
| 전체·영역별 진척도 | `overallProgressPercent`, `areas[].progressPercent` |
| 개념별 수행량 | `concepts[].progress`의 분자·분모 |
| 최종 정답률 | `concepts[].finalAccuracy` |
| 숙달 상태와 판정 이유 | `concepts[].status`, `concepts[].reasons` |
| 표시할 개념 이름 | `TutorContentCatalog.findConcept` |

첫 시도 정답률·재시도 성공률은 개념별 값과 전체 값을 제공한다. 문항의 현재 결과는 `items[].outcome`을 사용한다. 과거 결과 비교는 호출자가 이력에서 만든다. 출력 record와 코드값은 [#172 공유 계약](https://github.com/whoisyourbias/Trade101/issues/172)의 형식을 따른다.

비율은 분자·분모와 반올림한 정수 퍼센트를 함께 제공한다. 분모가 0이면 null이다. 진척도의 null은 평가 대상 없음, 정답률의 null은 평가 전이다. 문항 없는 개념은 평균에서 제외하지만 영역의 개념 목록에는 남긴다. 영역은 다섯 개 모두 선언 순서로, 개념은 영역·개념 ID 순서로, 문항은 튜토리얼 ID·실습/퀴즈·문항 ID 순서로 반환한다.

## 실제 콘텐츠의 기대 결과

아래 표는 #172 시점의 01~03 기준이다. #166 이후에는 보관본을 따로 읽는 회귀 검사에만 사용한다. 활성 14개 수업의 문항 수와 기존 이력 제외 결과는 [튜토리얼 콘텐츠 검증](tutor-content.md)에서 확인한다.

기존 개념 일곱 개는 영역 없이 보존하고, 설계의 평가 개념 스무 개를 영역과 함께 추가한다. 01~03의 단계·퀴즈 ID와 판정 기준·문구는 유지하고 개념만 재배정한다.

#170 테스트 수업이 임시로 정의했던 여섯 개념은 이제 운영 목록에 있으므로 `practice/concepts.json`의 중복 정의를 제거했다. `PracticeCatalog`는 운영 개념과 테스트 수업을 함께 읽으며 콘텐츠의 중복 ID 검증은 그대로 유지한다.

모든 실습을 첫 시도에 완료하고 모든 퀴즈를 맞힌 경우 다음 결과를 확인한다.

| 개념 | 따라 하기 실습 | 독립 퀴즈 | 진척도·최종 정답률 | 상태 |
|---|---:|---:|---|---|
| `order-type` | 2 | 3 | 100%·100% | 숙달 |
| `unrealized-realized-pnl` | 2 | 2 | 100%·100% | 학습 중 |
| `deposit-and-orderable-cash` | 2 | 2 | 100%·100% | 학습 중 |
| `buy-and-sell` | 1 | 1 | 100%·100% | 학습 중 |
| `order-execution` | 1 | 1 | 100%·100% | 학습 중 |

학습 중인 네 개념의 사유는 `INSUFFICIENT_INDEPENDENT_ITEMS`다. 실습 여덟 개는 모두 `GUIDED_DONE`이며 독립 실습 보조 지표는 null이다. 다른 열다섯 개념은 `NO_EVALUATION_ITEMS`다. 전체 진척도와 차트 이외 네 영역의 진척도는 100%, 차트 영역은 null이다. 전체 100%가 스무 개념 모두의 숙달을 뜻하지 않으므로 리포트에서 평가 대상 없는 개념을 구분한다.

## 검증 방법

```bash
cd backend
./gradlew test
```

- `LearningEvaluatorTest`: 숙달 네 조건, 최신 결과 재판정, 따라 하기·미제출 제외, 정확한 분수 평균, 반올림 전 숙달 판정, 입력 순서를 섞은 결정성, 보조 지표와 일곱 문항 분류.
- `EvaluationTargetFactoryTest`: 안내 제외, 주문·답변·퀴즈 변환, 콘텐츠의 개념과 따라 하기, 기존 01~03 기본값.
- `TutorContentLoaderTest`: 기존 개념 보존, 스무 평가 개념과 영역, 01~03 재배정.
- `RealContentEvaluationTest`: 위 실제 콘텐츠 기대 결과.
- 입력 모델과 콘텐츠 검증 테스트: 중복·종류 불일치·불가능한 실습 결과 거절, 불변 복사, 잘못된 영역의 기동 실패.

실제 키움·LLM 호출은 이 평가 계산의 검증 대상이 아니다. 이력 저장·조회 및 리포트 생성 연동은 #165·#167의 범위다.

## 실행 결과 (2026-12-22)

| 검증 | 결과 |
|---|---|
| 백엔드 전체 회귀 | 1,603건 중 1,600건 통과, 실패·오류 0건, 기존 3건 건너뜀 |
| 실제 콘텐츠 로딩·평가 | 스무 개념과 영역, 재배정, 위 문항 수·상태·진척도 기대값 통과 |
| 프론트엔드 공통 게이트 | `npm run lint`, `npm run build` 통과. Node 24에서 `npm run test:unit -- --run` 525건 통과 |
| 계약·컨벤션 | 입력·출력 record, 상태·사유·문항 분류 코드, null 의미, 출력 순서 일치. 프로덕션 명시적 타입과 테스트 작성 규칙 점검 |

각 콘텐츠 변경 커밋 전 전체 회귀를 실행했다. 전체 회귀의 컨텍스트 종료 대기는 실행 환경 변수 `SPRING_LIFECYCLE_TIMEOUT_PER_SHUTDOWN_PHASE=1s`로 줄였으며, 테스트 항목·검증문·프로젝트 설정 파일은 바꾸지 않았다. 콘텐츠 변환 커밋에서는 `JDK_JAVA_OPTIONS=-Dspring.test.context.cache.pause=never`로 전체 회귀를 통과했다.

건너뛴 기존 검증은 `PublicRealtimeMockVerificationTest`의 실연동 두 사례와 `HomeLatencyTest`의 실제 브라우저 지연 한 사례다. 이번 작업에서 이를 실행한 것으로 보고하지 않는다. 새 평가 테스트는 모두 실행했다.

## 공유 기록

2026-12-21~22에 #172 본문에 계약 초안과 중도 이탈 제외 결정을 기록했다. 개념 구조와 재배정은 [#166](https://github.com/whoisyourbias/Trade101/issues/166#issuecomment-7915541261)·[#173](https://github.com/whoisyourbias/Trade101/issues/173#issuecomment-7915541971)에 공유했고, 영역 코드와 기존 실습의 따라 하기 기본값은 [#170 합의](https://github.com/whoisyourbias/Trade101/issues/170#issuecomment-7916707409)를 따랐다. #167·#168 담당자의 사전 확인을 구현의 선행 조건으로 두지 않으며 이후 연동에서 차이를 조정한다.
