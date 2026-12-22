# ERD

ERD와 테이블 설명은 [DB 및 ERD 컨벤션](../convention/db.md)을 따릅니다. 아래 스키마는 [회원 인증·키움 연결 Flyway 마이그레이션](../../backend/src/main/resources/db/migration/V2__member_auth_and_kiwoom_connection.sql)과 `V3__order_logs.sql`, 종목 상세 확정 이력 V4~V8, 튜터 학습 이력 V9~V10, 학습 리포트 V11을 반영합니다.

```mermaid
erDiagram
    members ||..o{ member_auth_links : "인증 링크를 발급받는다"
    members ||--o| member_kiwoom_connections : "활성 연결을 갖는다"
    members ||..o{ order_logs : "주문을 요청한다"

    members ||..o{ tutorial_completions : "튜토리얼을 완료한다"
    members ||..o{ quiz_attempts : "퀴즈를 제출한다"
    tutorial_completions ||--o{ tutorial_step_results : "실습 결과를 남긴다"
    tutorial_completions ||..o| quiz_attempts : "한 번 제출한다"
    quiz_attempts ||--o{ quiz_attempt_answers : "답안을 갖는다"

    members ||..o| learning_reports : "최신 리포트를 갖는다"
    members ||--o| learning_report_generations : "리포트 생성 권한을 갖는다"
    tutorial_completions ||..o{ learning_reports : "마지막 완료로 반영된다"
    quiz_attempts |o..o{ learning_reports : "마지막 제출로 반영된다"

    learning_reports {
        bigint id PK "NOT NULL"
        bigint member_id FK, UK "NOT NULL"
        bigint last_completion_id FK "NOT NULL"
        bigint last_quiz_attempt_id FK "NULL"
        int format_version "NOT NULL"
        json evaluation "NOT NULL"
        json narrative "NOT NULL"
        datetime(6) generated_at "NOT NULL"
    }

    learning_report_generations {
        bigint member_id PK, FK "NOT NULL"
        datetime(6) started_at "NOT NULL"
    }

    tutorial_completions {
        bigint id PK "NOT NULL"
        bigint member_id FK "NOT NULL"
        varchar(50) tutorial_id "NOT NULL"
        int first_try_correct_count "NOT NULL"
        int exhausted_count "NOT NULL"
        datetime(6) completed_at "NOT NULL"
    }

    tutorial_step_results {
        bigint tutorial_completion_id PK, FK "NOT NULL"
        int step_order PK "NOT NULL"
        varchar(50) step_id "NOT NULL"
        varchar(16) step_type "NOT NULL"
        varchar(50) concept_id "NOT NULL"
        boolean guided "NOT NULL"
        boolean first_try_correct "NOT NULL"
        varchar(16) final_result "NOT NULL"
    }

    quiz_attempts {
        bigint id PK "NOT NULL"
        bigint tutorial_completion_id FK, UK "NOT NULL"
        bigint member_id FK "NOT NULL"
        varchar(50) tutorial_id "NOT NULL"
        int score "NOT NULL"
        int question_count "NOT NULL"
        boolean passed "NOT NULL"
        datetime(6) submitted_at "NOT NULL"
    }

    quiz_attempt_answers {
        bigint quiz_attempt_id PK, FK "NOT NULL"
        varchar(50) question_id PK "NOT NULL"
        varchar(50) choice_id "NOT NULL"
        boolean correct "NOT NULL"
        varchar(50) concept_id "NOT NULL"
    }

    order_logs {
        bigint id PK "NOT NULL"
        bigint member_id FK "NOT NULL"
        char(36) request_id "NOT NULL"
        char(36) idempotency_key "NOT NULL"
        json request_content "NOT NULL"
        varchar(64) kiwoom_order_no "NULL"
        varchar(16) status "NOT NULL"
        varchar(64) error_code "NULL"
        datetime(6) created_at "NOT NULL"
        datetime(6) processing_started_at "NOT NULL"
    }

    members {
        bigint id PK "NOT NULL"
        varchar(254) email_delivery "NOT NULL"
        varchar(254) email_lookup UK "NOT NULL"
        varchar(255) password_hash "NULL"
        datetime(6) email_verified_at "NULL"
        datetime(6) first_login_at "NULL"
        bigint auth_version "NOT NULL"
        bigint connection_version "NOT NULL"
    }

    member_auth_links {
        bigint id PK "NOT NULL"
        bigint member_id FK "NOT NULL"
        varchar(24) purpose "NOT NULL"
        binary(32) token_digest UK "NOT NULL"
        datetime(6) issued_at "NOT NULL"
        datetime(6) expires_at "NOT NULL"
        datetime(6) consumed_at "NULL"
        datetime(6) superseded_at "NULL"
    }

    member_kiwoom_connections {
        bigint member_id PK, FK "NOT NULL"
        binary(32) app_key_fingerprint UK "NOT NULL"
        varbinary(32788) credential_ciphertext "NOT NULL"
        binary(12) nonce "NOT NULL"
        varchar(64) encryption_key_id "NOT NULL"
        datetime(6) validated_at "NOT NULL"
    }
```

## `members`

가입 확인 전부터 회원의 이메일과 인증 상태를 저장합니다. 인증 버전은 이전 세션을 무효화하는 데 쓰고, 연결 버전은 현재 연결과 이전 연결의 요청을 구분하는 데 씁니다.

| 컬럼 | SQL 타입 | NULL 허용 | 기본값 | 의미 |
| --- | --- | --- | --- | --- |
| `id` | `BIGINT` | 아니요 | — | `AUTO_INCREMENT` 회원 식별자 |
| `email_delivery` | `VARCHAR(254)` | 아니요 | — | 메일 발송에 사용하는 주소 |
| `email_lookup` | `VARCHAR(254)` | 아니요 | — | 가입·로그인·재설정에서 사용하는 정규화 주소. 문자 집합은 `ascii`, 콜레이션은 `ascii_bin` |
| `password_hash` | `VARCHAR(255)` | 예 | — | Argon2id 비밀번호 해시. 가입 확인 전에는 비어 있음 |
| `email_verified_at` | `DATETIME(6)` | 예 | — | 가입 이메일 확인 시각 |
| `first_login_at` | `DATETIME(6)` | 예 | — | 첫 로그인 성공 시각 |
| `auth_version` | `BIGINT` | 아니요 | `0` | 비밀번호 재설정으로 증가하는 인증 버전 |
| `connection_version` | `BIGINT` | 아니요 | `0` | 키 연결 등록·교체·삭제 시 증가하는 연결 버전 |

| 제약 | 구성 컬럼 | 지원 인덱스 |
| --- | --- | --- |
| `PRIMARY KEY` | `id` | `PRIMARY` (고유) |
| `uq_members_email_lookup` (UNIQUE) | `email_lookup` | `uq_members_email_lookup` (고유) |

## `member_auth_links`

가입 확인과 비밀번호 재설정용 일회성 링크의 검증 정보를 저장합니다. 링크마다 회원이 한 명 필요하고, 회원은 링크를 여러 건 발급받을 수 있습니다.

| 컬럼 | SQL 타입 | NULL 허용 | 기본값 | 의미 |
| --- | --- | --- | --- | --- |
| `id` | `BIGINT` | 아니요 | — | `AUTO_INCREMENT` 링크 식별자 |
| `member_id` | `BIGINT` | 아니요 | — | 링크를 발급받은 회원 |
| `purpose` | `VARCHAR(24)` | 아니요 | — | 발급 용도. 애플리케이션 값은 `SIGNUP`, `PASSWORD_RESET` |
| `token_digest` | `BINARY(32)` | 아니요 | — | 링크 원문 토큰의 SHA-256 해시 |
| `issued_at` | `DATETIME(6)` | 아니요 | — | 발급 시각 |
| `expires_at` | `DATETIME(6)` | 아니요 | — | 만료 시각. 가입 확인은 발급 후 24시간, 재설정은 30분 |
| `consumed_at` | `DATETIME(6)` | 예 | — | 링크를 사용한 시각 |
| `superseded_at` | `DATETIME(6)` | 예 | — | 같은 용도의 새 링크로 대체된 시각 |

| 제약 | 구성 컬럼 | 참조 대상 및 동작 |
| --- | --- | --- |
| `PRIMARY KEY` | `id` | — |
| `fk_member_auth_links_member` (FK) | `member_id` | `members (id)`. `ON DELETE`, `ON UPDATE` 절 생략. 적용 결과는 둘 다 `NO ACTION` |
| `uq_member_auth_links_digest` (UNIQUE) | `token_digest` | 토큰 해시의 중복을 막음 |

| 인덱스 | 고유 여부 | 컬럼 순서 |
| --- | --- | --- |
| `PRIMARY` | 예 | `id` |
| `uq_member_auth_links_digest` | 예 | `token_digest` |
| `ix_member_auth_links_lookup` | 아니요 | `member_id, purpose, consumed_at, superseded_at` |

`ix_member_auth_links_lookup`은 기존 링크의 사용·대체 여부를 조회하며, 첫 컬럼인 `member_id`로 외래키도 지원합니다. MySQL이 외래키 지원 인덱스를 별도로 생성하지 않습니다. V2의 고유 제약명은 `token_digest` 컬럼에 `digest` 접미어를 사용합니다.

## `member_kiwoom_connections`

키움 모의 서버에서 등록·교체 검증을 통과한 회원의 현재 키를 저장합니다. `member_id`가 기본키이자 외래키이므로, 회원당 최대 한 건의 활성 연결을 가집니다.

| 컬럼 | SQL 타입 | NULL 허용 | 기본값 | 의미 |
| --- | --- | --- | --- | --- |
| `member_id` | `BIGINT` | 아니요 | — | 연결을 소유한 회원 |
| `app_key_fingerprint` | `BINARY(32)` | 아니요 | — | 회원 간 중복 등록을 검출하는 앱키 HMAC-SHA-256 지문 |
| `credential_ciphertext` | `VARBINARY(32788)` | 아니요 | — | AES-GCM으로 암호화한 앱키·시크릿키 |
| `nonce` | `BINARY(12)` | 아니요 | — | 암호화에 사용한 AES-GCM 논스 |
| `encryption_key_id` | `VARCHAR(64)` | 아니요 | — | 암호화 키 버전을 식별하는 값 |
| `validated_at` | `DATETIME(6)` | 아니요 | — | 등록·교체 시 모의 서버에서 검증한 시각 |

| 제약 | 구성 컬럼 | 참조 대상 및 동작 |
| --- | --- | --- |
| `PRIMARY KEY` | `member_id` | — |
| `fk_member_kiwoom_connections_member` (FK) | `member_id` | `members (id)`. `ON DELETE`, `ON UPDATE` 절 생략. 적용 결과는 둘 다 `NO ACTION` |
| `uq_member_kiwoom_connections_app_key` (UNIQUE) | `app_key_fingerprint` | 두 회원이 같은 앱키를 활성 연결로 등록하는 것을 막음 |

| 인덱스 | 고유 여부 | 컬럼 순서 |
| --- | --- | --- |
| `PRIMARY` | 예 | `member_id` |
| `uq_member_kiwoom_connections_app_key` | 예 | `app_key_fingerprint` |

`PRIMARY`가 외래키도 지원합니다. MySQL이 외래키 지원 인덱스를 별도로 생성하지 않습니다. V2의 고유 제약명은 `app_key_fingerprint` 컬럼에 `app_key` 접미어를 사용합니다.


## `order_logs`

`V3__order_logs.sql`에서 추가한다. 회원의 주문 요청과 키움 접수 결과를 연결하며 체결 원장은 저장하지 않는다.
JDBC 저장소의 조건부 UPDATE로 실행 권한과 결과 전환을 관리한다. JSON은 주문 파라미터만 담고 인증 정보는 저장하지 않는다.

| 컬럼 | SQL 타입 | NULL 허용 | 기본값 | 의미 |
| --- | --- | --- | --- | --- |
| `id` | `BIGINT` | 아니요 | — | AUTO_INCREMENT 로그 식별자 |
| `member_id` | `BIGINT` | 아니요 | — | 주문을 시도한 회원 |
| `request_id` | `CHAR(36)` | 아니요 | — | 최초 HTTP 요청 UUID. ascii/ascii_bin |
| `idempotency_key` | `CHAR(36)` | 아니요 | — | 소문자 표준형 UUID. ascii/ascii_bin, 무기한 보관 |
| `request_content` | `JSON` | 아니요 | — | 명령 종류·종목·유형·수량·가격. 정정·취소 확장 시 원주문번호 포함 |
| `kiwoom_order_no` | `VARCHAR(64)` | 예 | — | 키움 주문번호 원문 문자열. ascii/ascii_bin, 앞자리 0 보존 |
| `status` | `VARCHAR(16)` | 아니요 | — | PROCESSING, NOT_SENT, ACCEPTED, REJECTED, UNKNOWN |
| `error_code` | `VARCHAR(64)` | 예 | — | 서비스 오류 코드. 키움 원문 메시지 제외 |
| `created_at` | `DATETIME(6)` | 아니요 | — | 최초 생성 시각. 재시도에도 유지 |
| `processing_started_at` | `DATETIME(6)` | 아니요 | — | 현재 실행 권한을 얻은 시각. 결과 저장의 처리 식별 조건 |

| 제약·인덱스 | 고유 여부 | 구성 컬럼·참조 |
| --- | --- | --- |
| `PRIMARY` | 예 | `id` |
| `uq_order_logs_member_key` | 예 | `member_id`, `idempotency_key` |
| `ix_order_logs_status_started_at` | 아니요 | `status`, `processing_started_at` |
| `fk_order_logs_member` | — | `member_id` → `members(id)`. ON DELETE/UPDATE 생략, 적용 결과 NO ACTION |

FK는 `uq_order_logs_member_key`를 지원 인덱스로 사용한다. 격리 MySQL의 SHOW INDEX에서 위 세 인덱스를 검증한다.

## 종목 상세 확정 이력 (#119)

[이력 저장 V4](../../backend/src/main/resources/db/migration/V4__stock_chart_history.sql), [관리 작업 V5](../../backend/src/main/resources/db/migration/V5__stock_chart_maintenance_jobs.sql), [정정 판 재개 V6](../../backend/src/main/resources/db/migration/V6__resumable_stock_chart_correction.sql), [거래일별 마감 확인 V7](../../backend/src/main/resources/db/migration/V7__stock_chart_close_evidence.sql), [장중 수집 V8](../../backend/src/main/resources/db/migration/V8__intraday_chart_collection.sql)을 적용한다.

~~~mermaid
erDiagram
    stock_chart_series ||--o{ stock_chart_generations : "데이터 판을 갖는다"
    stock_chart_generations ||--o{ stock_chart_bars : "확정 봉을 갖는다"
    stock_chart_generations ||--o{ stock_chart_coverage : "확인 범위를 갖는다"
    stock_chart_series ||--o{ stock_chart_close_evidence : "거래일별 마감 확인을 갖는다"
    stock_chart_series ||--o{ stock_chart_maintenance_jobs : "점검을 예약한다"
    stock_chart_series ||--o{ stock_chart_collection_progress : "장중 수집 위치를 기록한다"
    stock_chart_series ||--o{ stock_chart_collection_gaps : "미확인 구간을 기록한다"
~~~

| 테이블 | 키와 인덱스 |
| --- | --- |
| stock_chart_series | PK id. UNIQUE uq_stock_chart_series_identity (source_environment, market, stock_code, interval_code, adjustment_mode, basis_date_key). 초봉과 공유 분봉·시간봉의 기준일 키는 0이다. 날짜별 분봉·시간봉 계열은 검증과 전환에 사용한다. |
| stock_chart_generations | PK (series_id, generation). FK fk_stock_chart_generations_series (series_id). V6의 복사 커서와 기존 공개 판의 쓰기 버전으로 후보 판 준비를 재개한다. 교체된 판은 ix_stock_chart_generation_state (state, series_id, generation)로 찾는다. 정정 대기 범위는 시작 포함·끝 제외다. V8의 intraday_basis_date는 INT NULL이며 공유 장중 계열의 확인된 공급 기준일이다. |
| stock_chart_bars | PK (series_id, generation, starts_at_utc). FK fk_stock_chart_bars_generation (series_id, generation). 시가·고가·저가·종가는 DECIMAL(20,6), 거래량은 BIGINT, UTC 시작과 원천 확인 시각은 DATETIME(6)이다. V8의 confirmation_source는 VARCHAR(8) NOT NULL, 기본 REST이며 LIVE 또는 REST를 기록한다. |
| stock_chart_coverage | PK (series_id, generation, from_utc). FK fk_stock_chart_coverage_generation (series_id, generation). 시작 포함·끝 제외의 확인 범위를 기록한다. |
| stock_chart_close_evidence | PK (series_id, generation, session_close_at). FK fk_stock_chart_close_series (series_id). 해당 거래일 마감까지 이어지는 원천 확인 범위의 시작과 완료 여부를 기록한다. |
| stock_chart_maintenance_jobs | PK (series_id, job_kind). FK fk_stock_chart_maintenance_series (series_id). ix_stock_chart_maintenance_due (next_attempt_at, lease_until)로 대기 작업을 읽는다. |

복합 FK는 각 테이블의 기본 키 앞부분을 사용한다. 공개 판 포인터는 서비스가 변경 트랜잭션에서 관리한다. 초봉은 정리 전에도 조회 시작 하한을 적용한다. 교체된 판의 봉과 확인 범위는 판마다 최대 2,000행씩 정리하고 두 테이블이 비면 판을 삭제한다.


### 장중 수집 진행과 보충

| 테이블 | 키와 인덱스 | 필드 |
| --- | --- | --- |
| stock_chart_collection_progress | PK (series_id, trading_day). FK fk_stock_chart_collection_progress_series (series_id). | series_id BIGINT, trading_day DATE, approval_epoch CHAR(36), joined_at_utc·observed_through_utc DATETIME(6), active BOOLEAN은 NOT NULL이다. confirmed_through_utc DATETIME(6)와 cumulative_volume BIGINT는 NULL 가능하다. |
| stock_chart_collection_gaps | PK id. FK fk_stock_chart_collection_gaps_series (series_id). ix_stock_chart_collection_gaps_series (series_id, trading_day, from_utc), ix_stock_chart_collection_gaps_due (next_attempt_at, lease_until, id). | id·series_id BIGINT, trading_day DATE, from_utc·through_utc·next_attempt_at DATETIME(6)은 NOT NULL이다. lease_token CHAR(36)과 lease_until DATETIME(6)은 NULL 가능하다. id는 AUTO_INCREMENT이며 구간 끝은 미포함이다. |

## `tutorial_completions`

`V9__tutor_learning_history.sql`에서 추가했습니다. 2026-12-20 Testcontainers MySQL 8.4에 V9를 적용하고 세 학습 이력 테이블의 `SHOW INDEX` 결과를 아래 정의와 대조했습니다. 완료 요청마다 새 행을 저장하며 수정·삭제하지 않습니다. 콘텐츠 ID는 JSON 콘텐츠를 참조하는 논리 관계입니다.

| 컬럼 | SQL 타입 | NULL 허용 | 기본값 | 의미 |
| --- | --- | --- | --- | --- |
| `id` | `BIGINT` | 아니요 | — | AUTO_INCREMENT 완료 식별자 |
| `member_id` | `BIGINT` | 아니요 | — | 완료한 회원 |
| `tutorial_id` | `VARCHAR(50)` | 아니요 | — | 콘텐츠 튜토리얼 ID |
| `first_try_correct_count` | `INT` | 아니요 | — | 첫 시도 정답 단계 수 |
| `exhausted_count` | `INT` | 아니요 | — | 시도 소진 단계 수 |
| `completed_at` | `DATETIME(6)` | 아니요 | — | 완료 시각 |

| 제약 | 구성 컬럼 | 참조 대상 및 동작 |
| --- | --- | --- |
| `PRIMARY KEY` | `id` | — |
| `fk_tutorial_completions_member` | `member_id` | members (id), 기본 RESTRICT (DELETE·UPDATE) |

| 인덱스 | 고유 여부 | 컬럼 순서 |
| --- | --- | --- |
| `PRIMARY` | 예 | `id` |
| `ix_tutorial_completions_member_tutorial` | 아니요 | `member_id, tutorial_id` |

선언한 PK·UNIQUE·일반 인덱스로 FK를 지원하므로 별도 자동 생성 FK 인덱스는 없습니다.

## `tutorial_step_results`

[V10](../../backend/src/main/resources/db/migration/V10__tutorial_step_results.sql)부터 튜토리얼 완료와 같은 트랜잭션에서 실습마다 최종 결과를 한 건씩 저장합니다. 재학습은 새 회차로 구분합니다. 기존 회차의 합계로 단계별 결과를 추정하지 않으므로 상세가 없는 완료도 있습니다. 홈에서는 `tutorial_completions`만으로 회원별 완료 여부를 확인합니다.

| 컬럼 | SQL 타입 | NULL 허용 | 기본값 | 의미 |
| --- | --- | --- | --- | --- |
| `tutorial_completion_id` | BIGINT | 아니요 | — | 회원·수업·완료 시각과 집계를 가진 회차 |
| `step_order` | INT | 아니요 | — | 설명을 제외하고 1부터 매긴 실습 순번 |
| `step_id` | VARCHAR(50) | 아니요 | — | 수업 내 단계 ID |
| `step_type` | VARCHAR(16) | 아니요 | — | ACTION 또는 ANSWER |
| `concept_id` | VARCHAR(50) | 아니요 | — | 판정 당시 개념 ID |
| `guided` | BOOLEAN | 아니요 | — | 따라 하기 여부 |
| `first_try_correct` | BOOLEAN | 아니요 | — | 첫 유효 시도에 맞혔는지 여부 |
| `final_result` | VARCHAR(16) | 아니요 | — | 직접 해결한 CORRECT 또는 시도를 소진한 EXHAUSTED |

단계와 개념은 JSON 콘텐츠의 논리 참조입니다. 문자열은 `utf8mb4_0900_bin`으로 비교합니다. CHECK 제약으로 양의 순번, 유형과 판정의 허용값, 불리언 0·1을 검사합니다. 소진이면 첫 정답은 항상 거짓입니다.

| 제약 | 컬럼 순서 | 대상 및 동작 |
| --- | --- | --- |
| PRIMARY KEY | tutorial_completion_id, step_order | 회차별 순번 |
| `uq_tutorial_step_results_completion_step` | tutorial_completion_id, step_id | 회차별 단계 중복 방지 |
| `fk_tutorial_step_results_completion` | tutorial_completion_id | tutorial_completions (id), ON DELETE RESTRICT, ON UPDATE RESTRICT |

| 인덱스 | 고유 여부 | 컬럼 순서 |
| --- | --- | --- |
| `PRIMARY` | 예 | tutorial_completion_id, step_order |
| `uq_tutorial_step_results_completion_step` | 예 | tutorial_completion_id, step_id |

MySQL 8.4에서 `SHOW INDEX`로 확인했습니다. 기본키가 외래키를 지원해 별도 자동 생성 인덱스는 없습니다.

## `quiz_attempts`

`V9__tutor_learning_history.sql`에서 추가했습니다. 완료 한 건당 최대 한 번 제출합니다. 회원·튜토리얼 ID는 추천 조회용으로 복사합니다.

| 컬럼 | SQL 타입 | NULL 허용 | 기본값 | 의미 |
| --- | --- | --- | --- | --- |
| `id` | `BIGINT` | 아니요 | — | AUTO_INCREMENT 시도 식별자 |
| `tutorial_completion_id` | `BIGINT` | 아니요 | — | 퀴즈를 연 완료 |
| `member_id` | `BIGINT` | 아니요 | — | 추천 조회용 회원 ID |
| `tutorial_id` | `VARCHAR(50)` | 아니요 | — | 추천 조회용 튜토리얼 ID |
| `score` | `INT` | 아니요 | — | 정답 수 |
| `question_count` | `INT` | 아니요 | — | 전체 문항 수 |
| `passed` | `BOOLEAN` | 아니요 | — | 통과 여부 |
| `submitted_at` | `DATETIME(6)` | 아니요 | — | 제출 시각 |

| 제약 | 구성 컬럼 | 참조 대상 및 동작 |
| --- | --- | --- |
| `PRIMARY KEY` | `id` | — |
| `uq_quiz_attempts_tutorial_completion_id (UNIQUE)` | `tutorial_completion_id` | 완료당 최대 한 번 |
| `fk_quiz_attempts_tutorial_completion` | `tutorial_completion_id` | tutorial_completions (id), 기본 RESTRICT (DELETE·UPDATE) |
| `fk_quiz_attempts_member` | `member_id` | members (id), 기본 RESTRICT (DELETE·UPDATE) |

| 인덱스 | 고유 여부 | 컬럼 순서 |
| --- | --- | --- |
| `PRIMARY` | 예 | `id` |
| `uq_quiz_attempts_tutorial_completion_id` | 예 | `tutorial_completion_id` |
| `ix_quiz_attempts_member_tutorial_submitted_at` | 아니요 | `member_id, tutorial_id, submitted_at` |

선언한 PK·UNIQUE·일반 인덱스로 FK를 지원하므로 별도 자동 생성 FK 인덱스는 없습니다.

## `quiz_attempt_answers`

`V9__tutor_learning_history.sql`에서 추가했습니다. 시도와 같은 트랜잭션에서 저장하는 문항별 답안입니다. 개념 ID는 채점 시점 콘텐츠에서 복사하며, 콘텐츠 ID에는 SQL FK를 두지 않습니다.

| 컬럼 | SQL 타입 | NULL 허용 | 기본값 | 의미 |
| --- | --- | --- | --- | --- |
| `quiz_attempt_id` | `BIGINT` | 아니요 | — | 퀴즈 시도 |
| `question_id` | `VARCHAR(50)` | 아니요 | — | 문항 ID |
| `choice_id` | `VARCHAR(50)` | 아니요 | — | 선택한 보기 ID |
| `correct` | `BOOLEAN` | 아니요 | — | 정답 여부 |
| `concept_id` | `VARCHAR(50)` | 아니요 | — | 채점 시점 문항 개념 ID |

| 제약 | 구성 컬럼 | 참조 대상 및 동작 |
| --- | --- | --- |
| `PRIMARY KEY` | `quiz_attempt_id, question_id` | 복합 PK |
| `fk_quiz_attempt_answers_quiz_attempt` | `quiz_attempt_id` | quiz_attempts (id), 기본 RESTRICT (DELETE·UPDATE) |

| 인덱스 | 고유 여부 | 컬럼 순서 |
| --- | --- | --- |
| `PRIMARY` | 예 | `quiz_attempt_id, question_id` |

선언한 PK·UNIQUE·일반 인덱스로 FK를 지원하므로 별도 자동 생성 FK 인덱스는 없습니다.


## `learning_reports`

[V11__learning_reports.sql](../../backend/src/main/resources/db/migration/V11__learning_reports.sql)에서 추가합니다. 회원당 최신 리포트 한 행을 저장하며 재발행 시 같은 행을 갱신합니다. `evaluation`은 평가 결과의 스냅숏, `narrative`는 LLM 문장입니다. 엔진은 InnoDB, 문자셋은 utf8mb4, 콜레이션은 utf8mb4_0900_bin입니다.

| 컬럼 | SQL 타입 | NULL 허용 | 기본값 | 의미 |
| --- | --- | --- | --- | --- |
| `id` | BIGINT | 아니요 | — (AUTO_INCREMENT) | 리포트 식별자 |
| `member_id` | BIGINT | 아니요 | — | 리포트 소유 회원 |
| `last_completion_id` | BIGINT | 아니요 | — | 반영한 최대 완료 회차 ID |
| `last_quiz_attempt_id` | BIGINT | 예 | — | 반영한 최대 퀴즈 제출 ID. 미제출이면 NULL |
| `format_version` | INT | 아니요 | — | 평가·문장 JSON 구조 버전 |
| `evaluation` | JSON | 아니요 | — | 발행 당시 평가 스냅숏 |
| `narrative` | JSON | 아니요 | — | LLM이 작성한 문장 |
| `generated_at` | DATETIME(6) | 아니요 | — | 생성 완료 시각 |

| 제약 | 컬럼 순서 | 참조 대상 및 동작 |
| --- | --- | --- |
| PRIMARY KEY | id | AUTO_INCREMENT |
| `uq_learning_reports_member` (UNIQUE) | member_id | 회원당 최대 한 행 |
| `fk_learning_reports_member` | member_id | members (id), 기본 NO ACTION (DELETE·UPDATE, InnoDB에서 RESTRICT와 동일) |
| `fk_learning_reports_last_completion` | last_completion_id | tutorial_completions (id), 기본 NO ACTION (DELETE·UPDATE, InnoDB에서 RESTRICT와 동일) |
| `fk_learning_reports_last_quiz_attempt` | last_quiz_attempt_id | quiz_attempts (id), 기본 NO ACTION (DELETE·UPDATE, InnoDB에서 RESTRICT와 동일) |

| 인덱스 | 고유 여부 | 컬럼 순서 |
| --- | --- | --- |
| `PRIMARY` | 예 | id |
| `uq_learning_reports_member` | 예 | member_id |
| `fk_learning_reports_last_completion` | 아니요 | last_completion_id |
| `fk_learning_reports_last_quiz_attempt` | 아니요 | last_quiz_attempt_id |

마지막 두 인덱스는 MySQL이 FK 지원용으로 자동 생성합니다. `member_id`의 FK는 기존 UNIQUE 인덱스를 사용합니다. V11을 적용한 Testcontainers MySQL 8.4의 `SHOW INDEX`로 검증합니다.

## `learning_report_generations`

같은 [V11](../../backend/src/main/resources/db/migration/V11__learning_reports.sql)에서 추가합니다. 회원별 리포트 생성 권한이며 생성 성공·실패 뒤 삭제합니다. 만료 권한의 갱신과 삭제는 `member_id`와 읽은 `started_at`을 함께 조건으로 삼습니다. 엔진·문자셋·콜레이션은 `learning_reports`와 같습니다.

| 컬럼 | SQL 타입 | NULL 허용 | 기본값 | 의미 |
| --- | --- | --- | --- | --- |
| `member_id` | BIGINT | 아니요 | — | 생성 권한을 확보한 회원 |
| `started_at` | DATETIME(6) | 아니요 | — | 생성 권한 확보 시각 |

| 제약 | 컬럼 순서 | 참조 대상 및 동작 |
| --- | --- | --- |
| PRIMARY KEY | member_id | 회원당 최대 한 행 |
| `fk_learning_report_generations_member` | member_id | members (id), 기본 NO ACTION (DELETE·UPDATE, InnoDB에서 RESTRICT와 동일) |

| 인덱스 | 고유 여부 | 컬럼 순서 |
| --- | --- | --- |
| `PRIMARY` | 예 | member_id |

FK는 PRIMARY 인덱스를 사용하며 별도 인덱스는 생성하지 않습니다. V11을 적용한 Testcontainers MySQL 8.4의 `SHOW INDEX`로 검증합니다.
