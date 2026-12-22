# AI 학습 리포트 검증

관련 이슈: #167. 기준은 [발행 설계](../design/2026-12-22-ai-learning-report-design.md)와 [GMS 구조화 응답 설계](../design/2026-12-22-gms-structured-response-design.md)다.

## 구현 범위 (2026-12-22)

생성·조회, 발행 요건과 실패 처리, 이력 변경에 따른 저장본 재사용을 구현했다. 동시 생성 권한 제어와 실제 GMS 문장 품질 검증은 후속 작업이다.

- `GET /api/me/tutor/reports/latest`: 저장본 조회. 없으면 404 `TUTOR_REPORT_NOT_FOUND`. GMS를 호출하지 않는다.
- `POST /api/me/tutor/reports`: 요청 본문 없이 회원 세션과 CSRF 토큰을 사용한다. 완료 이력이 없으면 외부 호출 없이 422 `TUTOR_REPORT_NOT_ELIGIBLE`을 반환한다.
- 두 API는 `ApiResponse<LearningReportResponse>`와 `Cache-Control: no-store`를 반환한다. 평가 스냅숏, 발행 당시 개념 이름, 순서가 고정된 설명 섹션을 제공한다.
- GMS 호출은 트랜잭션 밖에서 실행하고, 검증을 통과한 결과만 별도 트랜잭션으로 저장한다. 실패 유형만 로그에 남기며, 작성 실패·문장 검증 실패·입력 상한 초과는 502 `TUTOR_REPORT_GENERATION_FAILED`로 변환한다.
- 읽은 학습 이력의 최대 완료 ID와 최대 퀴즈 제출 ID가 저장본의 기준과 모두 같으면 같은 발행 시각과 본문을 재사용한다. 퀴즈 제출이 없는 두 값은 동일하게 취급한다.
- 재생성은 기존 행을 갱신한다. 작성 중 새로 추가된 이력은 다음 요청에서 반영한다. 발행 시각은 DB `DATETIME(6)`에 맞춰 마이크로초로 절삭해 최초 응답과 저장본 조회가 일치하게 한다.

## 자동 검증

```sh
cd backend
./gradlew test --tests '*TutorReportControllerTest' --tests '*LearningReportIntegrationTest'
./gradlew test
```

`TutorReportControllerTest`는 `@WebMvcTest`, `LearningReportIntegrationTest`는 실제 Spring 컨텍스트·MySQL 8.4 Testcontainers·가짜 `LearningReportWriter`를 사용한다. 자동 테스트에서 실제 GMS를 호출하지 않는다.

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
| Swagger | 실제 서버 `/v3/api-docs`의 두 경로, 세션 보안, 200 응답 필드, 오류 상태, 요청 본문·매개변수 없음 |

## 실행 결과 (2026-12-22)

- 출력 경로를 분리한 전체 `test`: 160개 테스트 스위트, 총 1,874건, 실패 0건, 오류 0건, 스킵 3건. `BUILD SUCCESSFUL`(7분 29초).
- 새 리포트 테스트: 컨트롤러 6건과 통합 33건, 총 39건 모두 통과. 마이크로초 발행 시각 경계와 실제 서버 Swagger 확인을 포함한다.
- 프로덕션 diff에서 명시적 지역 변수 타입, 행위별 public 메서드, 주입 필드 이름, Swagger 인터페이스 분리와 어노테이션 단순 이름을 점검했다. `git diff --check`도 통과했다.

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

## 남은 검증

- 같은 회원의 동시 생성 409, 만료된 생성 권한 이어받기와 해제, 연결 종료 후 저장·권한 해제는 다음 구현 범위다. Swagger의 409는 이 후속 계약을 포함한다.
- 실제 GMS 리포트 6건의 응답 시간·규칙 준수·학습 조언 품질 비교와 #168 화면 표시는 이번에 검증하지 않았다. 퀴즈 해설 포함 여부와 상한 조정도 그 검증 뒤에 결정한다.
