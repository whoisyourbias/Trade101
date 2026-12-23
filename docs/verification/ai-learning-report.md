# AI 학습 리포트 검증

관련 이슈: #167. 기준은 [발행 설계](../design/2026-12-22-ai-learning-report-design.md)와 [GMS 구조화 응답 설계](../design/2026-12-22-gms-structured-response-design.md)다.

## 구현 범위 (2026-12-22)

생성·조회, 발행 요건과 실패 처리, 저장본 재사용, 동시 생성 권한 제어를 구현했다. 이후 사용자 요청으로 Phase 7은 T041의 설정·입력·지시문·자동 테스트까지만 진행하며, 실제 GMS 품질 평가(T042·T043)는 별도 평가 도구로 보류했다.

- `GET /api/me/tutor/reports/latest`: 저장본 조회. 없으면 404 `TUTOR_REPORT_NOT_FOUND`. GMS를 호출하지 않는다.
- `POST /api/me/tutor/reports`: 요청 본문 없이 회원 세션과 CSRF 토큰을 사용한다. 완료 이력이 없으면 외부 호출 없이 422 `TUTOR_REPORT_NOT_ELIGIBLE`을 반환한다.
- 두 API는 `ApiResponse<LearningReportResponse>`와 `Cache-Control: no-store`를 반환한다. 평가 스냅숏, 발행 당시 개념 이름, 순서가 고정된 설명 섹션을 제공한다.
- GMS 호출은 트랜잭션 밖에서 실행하고, 검증을 통과한 결과만 별도 트랜잭션으로 저장한다. 실패 유형만 로그에 남기며, 작성 실패·문장 검증 실패·입력 상한 초과는 502 `TUTOR_REPORT_GENERATION_FAILED`로 변환한다.
- 읽은 학습 이력의 최대 완료 ID와 최대 퀴즈 제출 ID가 저장본의 기준과 모두 같으면 같은 발행 시각과 본문을 재사용한다. 퀴즈 제출이 없는 두 값은 동일하게 취급한다.
- 재생성은 기존 행을 갱신한다. 작성 중 새로 추가된 이력은 다음 요청에서 반영한다. 발행 시각은 DB `DATETIME(6)`에 맞춰 마이크로초로 절삭해 최초 응답과 저장본 조회가 일치하게 한다.
- 같은 회원의 중복 생성은 DB 권한 행으로 막고 409를 반환한다. 만료 권한은 2분 뒤 조건부로 이어받으며, 성공·실패 및 클라이언트 연결 종료 뒤에도 해제한다.
- `trade101.tutor.report.include-explanation`은 기본 false다. true일 때만 퀴즈 `ItemData.explanation`에 콘텐츠 해설을 넣고, 실습 해설과 null 필드는 JSON에서 제외한다. 설정을 바꿔도 이미 저장된 리포트의 재사용 판정은 그대로다.
- 지시문은 서로 다른 완료 회차의 최종 결과 비교와 회차 안 재시도를 구분하고, 학습 개수의 한글 수사·영문 판정 코드 노출 및 기록을 넘는 능력 단정을 피하도록 보강했다. 실제 문장 품질 개선 여부는 미검증이다.

## 자동 검증

```sh
cd backend
./gradlew test --tests '*TutorReportControllerTest' --tests '*LearningReportIntegrationTest' --tests '*LearningReportConcurrencyTest'
./gradlew test
```

`TutorReportControllerTest`는 `@WebMvcTest`, `LearningReportIntegrationTest`와 `LearningReportConcurrencyTest`는 실제 Spring 컨텍스트·MySQL 8.4 Testcontainers·가짜 `LearningReportWriter`를 사용한다. 자동 테스트에서 실제 GMS를 호출하지 않는다.

| 검증 대상 | 확인 내용 |
| --- | --- |
| 생성·조회 | POST 뒤 GET의 동일 본문, 회원 한정 조회, 저장본 없음 404, 발행 기준 ID·형식 버전 저장 |
| 평가와 문장 | 같은 이력의 기존 학습 평가와 모든 수치·판정 일치, 평가 대상 없는 영역의 null 진척도, 비교 이력 없으면 성장 섹션 생략, 퀴즈 미제출 입력 `NOT_SUBMITTED` |
| 트랜잭션 | 작성기 호출 시 활성 DB 트랜잭션 없음 |
| 인증·캐시 | 회원 ID는 인증 세션에서 취득, 비회원·만료 세션 401, CSRF 누락 403, 성공·실패의 no-store |
| 발행 실패 | 완료 이력 없음, 작성 실패 유형 전체, 필수 문장 누락·공백·길이 초과, 성장 문장 길이 초과, 입력 상한 초과와 정확히 같은 경계 |
| 저장본 보존 | 작성 실패와 검증 실패 뒤 기존 행 ID·발행 기준·평가·문장·발행 시각 불변 |
| 재사용 | 변경 없음이면 작성기 1회, 완료 추가 뒤 2회, 퀴즈 단독 제출 뒤 2회와 후속 요청 재사용, 다른 회원 이력은 영향 없음 |
| 발행 기준 | 작성 중 추가된 완료는 다음 요청에서 반영, 나노초 Clock 입력에도 저장본과 최초 응답의 발행 시각 일치 |
| 동시성·연결 종료 | 동시 요청 중 작성기 1회와 409, 만료 권한 경쟁의 단일 승자, 실패 후 재시도, 권한 중에도 저장본 재사용·조회, 실제 HTTP 연결 종료 후 저장과 권한 해제 |
| 해설 설정 | 기본 false·외부 설정 true 바인딩, 원본 퀴즈 해설과 일치, 실습 제외, 설정을 끈 뒤 기존 JSON 복원 |
| Swagger | 실제 서버 `/v3/api-docs`의 두 경로, 세션 보안, 200 응답 필드, 오류 상태, 요청 본문·매개변수 없음 |

## Phase 3~5 실행 결과 (2026-12-22)

- 출력 경로를 분리한 전체 `test`: 160개 테스트 스위트, 총 1,874건, 실패 0건, 오류 0건, 스킵 3건. `BUILD SUCCESSFUL`(7분 29초).
- 새 리포트 테스트: 컨트롤러 6건과 통합 33건, 총 39건 모두 통과. 마이크로초 발행 시각 경계와 실제 서버 Swagger 확인을 포함한다.
- 프로덕션 diff에서 명시적 지역 변수 타입, 행위별 public 메서드, 주입 필드 이름, Swagger 인터페이스 분리와 어노테이션 단순 이름을 점검했다. `git diff --check`도 통과했다.

## T041·허용된 Phase 8 실행 결과 (2026-12-22)

- `./gradlew --init-script /tmp/trade101-167-validation.gradle test`: 161개 스위트, 총 1,882건, 실패·오류 0건, 스킵 3건. `BUILD SUCCESSFUL`(7분 49초). 아래와 같이 출력 경로만 분리했고 기본 `test`의 실행 대상은 바꾸지 않았다.
- 설정 바인딩 4건, 입력 조립 6건, 컨트롤러 6건, 생성·조회 통합 33건, 동시성·연결 종료 6건이 모두 통과했다.
- T046: Phase 6과 T041의 프로덕션 diff에서 `var` 없음, 행위별 public 메서드, 주입 필드 이름 및 Swagger 인터페이스 분리·어노테이션 단순 이름을 확인했다. `git diff --check`도 통과했다.
- T047: 전체 테스트의 실제 서버 Swagger 검증이 통과했다. 생성·조회 경로와 응답, 요청 본문 없음, 오류 상태 및 회원 세션 명세를 확인했다.
- 보존한 실연동 테스트 파일은 `gms-live` 태그로 제외되었고, SHA-256 `6fc785f451bc982d3e7c0c658ccb018f1730192ca6f838a73aa343b4e31362f3`가 범위 조정 전후 동일하다. 파일을 커밋·수정·삭제하지 않았다.
- T042·T043은 보류하며 이번 범위 조정 후 실제 GMS를 호출하지 않았다. T044는 해설·상한 최종 결정을 제외한 계약·저장·이력·오류·연결 종료 문서만 반영했다.

## 전체 테스트 실행 환경

최초 `./gradlew test` 실행은 결과 집계 단계에서 `test-results/test/binary/in-progress-results-generic.bin`이 없어 `NoSuchFileException`으로 끝났다. 테스트 단언 실패는 보고되지 않았지만 전체 통과로 집계하지 않았다. 파일이 사라진 원인은 확정하지 않았다.

동일한 테스트를 다음 임시 init 스크립트로 출력 경로만 분리해 다시 실행했다. 저장소의 빌드 설정과 테스트 제외 태그는 바꾸지 않았다.

```sh
cat > /tmp/trade101-167-validation.gradle <<'GRADLE'
allprojects {
    layout.buildDirectory.set(file('/private/tmp/trade101-167-phase5-validation/' + project.name))
}
GRADLE
cd backend
./gradlew --init-script /tmp/trade101-167-validation.gradle test
```

## 현재 검증 범위와 보류

- T046은 변경한 프로덕션 코드의 컨벤션과 전체 자동 회귀를 확인한다. T047은 `LearningReportIntegrationTest.getApiDocs_describesReports_runningServer`가 실제 랜덤 포트 서버의 `/v3/api-docs`를 요청해 두 경로·요청 본문 없음·응답·회원 세션 보안을 확인한다.
- T044의 API 계약·저장 스냅숏·이력 압축과 재사용·오류 코드·연결 종료 정책을 설계 문서에 반영했다. 입력 상한은 #184 반영 후 최대 이력 입력(해설 포함 50,227자)을 기준으로 60,000자로 정했고, 필드별 길이 상한은 시작값을 유지한다. 해설 최종 포함 여부는 보류한다.
- T042·T043의 리포트 6건 비교는 페르소나 5명 × 해설 유무 10건의 LLM 평가로 바꿔 진행했다.
- API·DB를 거치는 실연동 생성 테스트는 두지 않는다. 실제 GMS 리포트 생성은 평가용 생성 테스트 `ReportEvalLiveGenerationTest`(`gms-live` 태그)가 맡으며, 기본 `test`는 이 태그를 제외한다.
- 실제 GMS 품질 판정 결과는 [문장 품질 검증](ai-learning-report-quality.md)에 기록한다. #168 화면 확인은 후속 작업이다.
