# 튜토리얼 완료·퀴즈 검증 (#157)

2026-12-20에 Phase 7을 #157 범위로 확인했다. 구현 기준은 [AI 튜터 설계](../design/2026-12-19-ai-tutor-design.md), HTTP 필드의 최종 기준은 실행 중인 서버의 Swagger다.

## 환경과 실행

- 작업트리: `/private/tmp/Trade101-157-tutorial-completion-api`
- 브랜치: `feat/157-tutorial-compeletion-and-quiz-attempt-api`
- 선행 기준: #156의 `a591c86`. PR #160 병합 후 `origin/main` 위로 rebase하고 변경 범위를 다시 검증한다.
- Java 17, Spring Boot 4.2.0, Testcontainers MySQL 8.4, Flyway V9, `ddl-auto=validate`.
- 수동 확인 서버는 기존 `TestTrade101Application`과 `TestcontainersConfiguration`을 사용하는 `bootTestRun`으로 실행했다. 주소는 `127.0.0.1:18157`이고 임시 DB에 검증용 회원을 만들었다.
- 키움은 가짜 키와 로컬의 연결되지 않는 주소, GMS는 빈 키로 설정했다. 완료·퀴즈 흐름은 외부 연동 없이 동작했다. 확인 후 SIGTERM으로 서버를 종료했다(`bootTestRun`의 종료 코드 143).

```bash
cd backend
./gradlew test
./gradlew bootTestRun --args='--server.address=127.0.0.1 --server.port=18157 --trade101.kiwoom.app-key=test-app-key --trade101.kiwoom.secret-key=test-secret-key --trade101.gms.api-key= --trade101.kiwoom.base-url=https://127.0.0.1:1 --trade101.kiwoom.websocket-url=wss://127.0.0.1:1'
```

`bootTestRun`은 Docker가 필요하며 테스트 설정의 격리 DB를 만든다. 실제 키나 운영 DB를 사용하지 않는다. 아래 결과는 세션 쿠키와 CSRF 토큰을 받아 독립 실행 서버에 직접 HTTP 요청을 보낸 결과다. 응답에는 모두 `Cache-Control: no-store`가 있었다.

## HTTP 흐름 (T060)

| 시나리오 | 결과 |
| --- | --- |
| 비회원 완료 요청 | `401 AUTH_REQUIRED` |
| 로그인 후 튜토리얼 상세 조회 | `200`, `quiz`·`expected`·`solution`·`feedback` 비노출 |
| 로그인 상태에서 CSRF 없는 완료 요청 | `403 CSRF_INVALID` |
| 첫 실습 단계만 끝낸 기록으로 완료 요청 | `400 TUTOR_ACTION_LOG_INVALID` |
| 모든 실습 단계의 모범 행동으로 완료 요청 두 번 | 각각 `200`, 서로 다른 완료 ID, 첫 시도 정답 수 일치·소진 수 0 |
| 완료 응답의 퀴즈 | `answerId`·`explanation`·`finalFeedback` 없음 |
| 한 문항만 맞히고 답안 순서를 뒤집어 제출 | `200`, 점수 1·`passed=false`, 결과는 콘텐츠 문항 순서 |
| 실패 피드백 | `source=TEMPLATE`, 문항 순서대로 중복 제거한 `reviewConcepts` (`limit-order`) |
| 같은 완료에 다시 제출 | `409 TUTOR_QUIZ_LOCKED` |
| 다른 미응시 완료에 답안 누락·중복·없는 문항·없는 보기 제출 | 각각 `400 INVALID_INPUT` |
| 없는 완료에 제출 | `404 NOT_FOUND` |

상세 조회를 포함한 튜터 HTTP 요청 13건이 기대 상태·오류 코드를 만족했다. 다른 회원의 완료 소유 검사와 동시 제출은 아래 자동 테스트로 별도 확인했다.

## Swagger와 자동 검증 (T058·T059)

`/swagger-ui/index.html`의 HTTP 200과 `/v3/api-docs`에서 다음 두 경로를 확인했다.

- `POST /api/me/tutor/tutorials/{tutorialId}/completions`: `TutorActionsRequest` → `CompletionResponse`
- `POST /api/me/tutor/tutorial-completions/{completionId}/quiz-attempt`: `QuizAttemptRequest` → `QuizAttemptResponse`

두 경로의 필수 본문·경로 변수·CSRF 헤더·`memberSession` 인증과 200/400/401/403/404 응답을 확인했다. 퀴즈 제출에는 409도 명시돼 있었다. 완료 문항 스키마에는 정답·해설이 없고, 채점 결과에는 정답·해설이 있다.

| 검증 | 결과 |
| --- | --- |
| `./gradlew test` | 1,396건 중 실패 0·오류 0·건너뜀 3. 이번 문서 보완 후 재확인은 모든 태스크 `UP-TO-DATE`로 성공 |
| `TutorialProgressServiceTest` | 완료 통계 재계산·고정 Clock·미완료 미저장 |
| `TutorQuizServiceTest` | 통과 점수 경계·문항 순서·개념 중복 제거·답안 오류·고정 Clock |
| `TutorControllerTest` | 정답 비노출·인증·CSRF·캐시 헤더·400/404/409 |
| `TutorIntegrationTest` | 매번 새 완료·시도와 개념 포함 답안 저장·소유 검사·재제출 잠김 |
| 동시 제출 | 사전 검사 결과를 두 요청 모두 미응시로 고정하고 동시에 저장: DB 고유 제약으로 한 건만 저장, 다른 요청은 `TUTOR_QUIZ_LOCKED`, 답안도 한 세트만 저장 |
| `TutorApiDocumentationTest` | 실제 HTTP 로그인·완료·채점·재제출, 생성된 Swagger 계약 |
| V9·엔티티·ERD | 컨텍스트 스키마 검증 통과. MySQL `SHOW INDEX`로 PK·고유 제약·일반 인덱스와 별도 자동 생성 FK 인덱스가 없음을 대조 |

`a591c86..HEAD` diff에서 프로덕션 코드의 명시적 타입, 행위별 public 메서드, 주입 필드 이름, Swagger 인터페이스 분리·단순 이름 어노테이션을 점검했다. 추가 코드 수정은 필요하지 않았다. #157의 구현 커밋은 각각 7개 이하 파일이다.

## 설계 반영과 후속 범위 (T057·T061)

설계 6.1·6.2·7·9절에 #157의 답안 검증 순서·오류 분류·고유 제약 기반 동시 제출 처리·복습 개념 순서·Clock·트랜잭션을 반영했다. 설계 문서는 #151 브랜치의 최신 문서를 기준으로 현재 작업트리에 추가했다.

홈·추천(#159), 콘텐츠 기동 검증과 튜토리얼 02·03(#158), #156의 샌드박스 결정은 이번 확인 범위 밖이다. Phase 7의 공통 항목은 각 이슈 범위로 완료 여부를 구분한다. PR #160 병합 후 rebase와 PR 생성은 남아 있으며, #157 PR 본문에는 `Closes #157`과 위 구현 결정·검증을 적는다.
