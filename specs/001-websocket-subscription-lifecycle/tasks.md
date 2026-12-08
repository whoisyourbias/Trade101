---
description: "Trade101 #46 서비스·회원 실시간 연결 및 구독 생명주기 구현 작업"
---

# Tasks · 서비스·회원 실시간 연결 및 구독 생명주기

**입력** — [기능 명세](spec.md) · [구현 계획](plan.md) · [설계 조사](research.md) · [상태 모델](data-model.md) · [HTTP·SSE 계약](contracts/realtime-subscriptions.md) · [검증 가이드](quickstart.md)

**테스트** — 명세의 독립 검증과 SC-001~006을 작업에 포함한다. 검증 코드는 기존 가짜 키움 소켓과 #44 HTTP SSE 시험 지원을 재사용한다.

## 체크리스트와 경로

- `[P]`는 선행 작업이 충족된 뒤 파일 충돌 없이 병행할 수 있는 작업이다. `[US1]`~`[US3]`은 명세의 사용자 스토리다.
- 파일은 저장소 루트 기준이다. 구현 파일명은 작업 위치를 지정하며, #44 머지 결과에 따라 기존 클래스가 같은 역할을 맡고 있으면 재사용한다.
- 엔드포인트와 상태 전이는 연결한 계약과 모델을 기준으로 한다. 테스트는 [백엔드 컨벤션](../../docs/convention/backend.md)의 한글 `@DisplayName`과 given/when/then을 따른다.

## Phase 1 · 선행 작업 확인

- [X] T001 #44의 머지 커밋이 최신 `origin/main`에 포함됐는지 확인하고 #46 작업 브랜치에 반영한다. `docs/api/sse.md`와 `backend/src/main/java/com/trade101/global/sse/SseConnectionRegistry.java`에서 경로·이벤트 필드·회원 인증 접점·수명 통지를 확인하고 차이가 있으면 `specs/001-websocket-subscription-lifecycle/plan.md`에 근거를 기록한다. #44 미머지 시 머지 이후 이 작업을 재개한다.
- [X] T002 `backend/gradlew`로 머지된 #44 HTTP 테스트와 기존 키움 클라이언트·REAL 변환 테스트를 실행해 변경 전 동작을 기록한다. 가짜 키움 서버와 SSE 수신 도구의 재사용 지점을 `backend/src/test/java/com/trade101/global/sse/SseHttpTestSupport.java`와 `backend/src/test/java/com/trade101/infra/kiwoom/websocket/WebSocketTestServer.java`에서 확인한다. T001 이후 실행한다.

## Phase 2 · 공통 기반

- [X] T003 [P] `backend/src/test/java/com/trade101/infra/kiwoom/websocket/KiwoomWebSocketLifecycleTest.java`에 정상 종료, 전송 실패·타임아웃, 소켓 할당 전 종료와 늦은 `onOpen` 검증을 추가한다. 모든 경로의 종료 확인은 한 번 완료되고, 그 전에 교체 소켓이 활성화되지 않음을 관찰할 수 있게 한다.
- [X] T004 [P] `backend/src/main/java/com/trade101/domain/stock/gateway/RealtimeStockCode.java`와 `backend/src/main/java/com/trade101/infra/kiwoom/adapter/KiwoomRealtimeAdapter.java`에서 공개 설정·회원 요청·수신 시세가 공유할 국내 종목 식별 규칙을 정리한다. 기존 유효 코드와 SSE 기본 코드 표현을 보존한다. [데이터 모델의 공용 연결.설정 종목과 등록 결과](data-model.md) · [구독.`(종류, 종목)`](data-model.md)
- [X] T005 [P] `backend/src/test/java/com/trade101/global/sse/RealtimeSseTestSupport.java`에 임베디드 HTTP SSE, 가짜 키움 소켓, 서버가 부여한 A·B 인증 소유자 및 서로 다른 서비스·회원 자격증명을 연결한다. 기존 가짜 서버와 수신 도구를 재사용하고 테스트에서만 접근할 수 있게 한다.
- [X] T006 `backend/src/main/java/com/trade101/infra/kiwoom/websocket/KiwoomWebSocketClient.java`에 모든 전송 종료 경로에서 사용할 종료 확인을 제공한다. 요청 거절과 종료를 구분하고, 콜백이 호출자의 락이나 네트워크 처리를 기다리지 않게 한다. T003의 검증을 통과시킨다. [데이터 모델의 회원 연결.키움 세대](data-model.md#순서와-격리-규칙)
- [X] T007 `backend/src/main/java/com/trade101/infra/kiwoom/websocket/KiwoomRealtimeClientFactory.java`에서 기존 자격증명·토큰 공급자와 T006의 클라이언트를 조합한다. 열린 연결에 소유자와 세대를 고정하고 콜백과 수신 시각을 조정기로 넘길 접점을 둔다. [데이터 모델의 전달 후보.수신 시각](data-model.md) · [전달 후보.고정된 키움 소유자·세대](data-model.md)

## Phase 3 · US1 로그인 없이 공개 시세 수신 (P1, MVP)

**목표** — 서버의 공용 키움 연결 하나로 설정 종목의 공개 시세를 전달한다.

**독립 검증** — 두 비로그인 HTTP SSE에서 설정 종목을 각각 받는다. 가짜 키움이 관찰한 LOGIN은 한 번이며 미설정 종목·계좌 이벤트의 공용 전달은 0건이다.

### 검증 코드

- [X] T008 [P] [US1] `backend/src/test/java/com/trade101/global/sse/PublicRealtimeHttpTest.java`에 실제 HTTP 공용 SSE 두 개를 열고 가짜 키움에서 설정 종목·미설정 종목·계좌 REAL을 입력하는 SC-001 검증을 작성한다.
- [X] T009 [P] [US1] `backend/src/test/java/com/trade101/infra/kiwoom/websocket/PublicRealtimeConnectionTest.java`에 빈 설정에서 미기동, LOGIN 승인 후 설정된 종목만 REG, 구독 승인 실패 및 서버 종료 정리를 검증한다.

### 구현

- [X] T010 [US1] `backend/src/main/java/com/trade101/infra/kiwoom/config/KiwoomProperties.java`와 `backend/src/main/resources/application.yml`에 `KIWOOM_REALTIME_PUBLIC_SYMBOLS`를 연결하고 T004 검증을 적용한다. [데이터 모델의 공용 연결.설정 종목과 등록 결과](data-model.md)
- [X] T011 [US1] `backend/src/main/java/com/trade101/infra/kiwoom/websocket/PublicRealtimeConnection.java`에 서버 기동·종료와 공용 키움 연결을 연결한다. 승인된 종목의 `0B`만 기존 REAL 변환기와 공용 `SseEventPublisher`로 보낸다. T007·T010을 사용하고 T008·T009를 통과시킨다. [데이터 모델의 공용 연결.서비스 고정 슬롯](data-model.md) · [공용 연결.현재 키움 세대](data-model.md) · [전달 후보.변환된 이벤트](data-model.md)

## Phase 4 · US2 본인 종목 시세와 계좌 알림 수신 (P1)

**목표** — 본인 키움 연결에 계좌 이벤트와 요청 종목을 등록하고 본인 SSE로만 전달한다.

**독립 검증** — 회원 A·B와 공용 SSE를 열고 A의 키움 수신 경계에 REAL을 입력한다. A만 세 유형을 받는다. X와 마지막 종목을 해제해도 계좌 구독은 유지된다. 공용 SSE는 격리 확인용이며 US1의 공용 키움 연결은 이 검증에 필요하지 않다.

### 검증 코드

- [X] T012 [P] [US2] `backend/src/test/java/com/trade101/domain/stock/controller/RealtimeSubscriptionControllerTest.java`에 PUT·DELETE 성공 응답, 400/401/409/502, 현재 로그인만 쓰는 계약을 MockMvc로 검증한다.
- [X] T013 [P] [US2] `backend/src/test/java/com/trade101/global/sse/MemberRealtimeHttpTest.java`에 SC-002·003·006을 검증한다. 가짜 키움 연결별 소유자, `00`·`04` 초기 승인, 테스트 REAL의 A/B/공용 격리, 부분·마지막 해제, 중복, 잘못된 종목, 키 거절·충돌, REG·REMOVE 거절과 타임아웃을 재현한다.

### 구현

- [X] T014 [US2] `backend/src/main/java/com/trade101/global/sse/SseConnectionRegistry.java`, `backend/src/main/java/com/trade101/global/sse/SseEventPublisher.java`, `backend/src/main/java/com/trade101/global/sse/SseMemberIdentity.java`의 기존 계약을 확장한다. 인증 소유자와 현재 SSE UUID를 조회하고 기대 UUID의 연결에만 기존 투영 결과를 큐잉한다. 종료 대상도 소유자와 UUID로 지정한다. [데이터 모델의 활성 회원 SSE.#44 UUID](data-model.md) · [활성 회원 SSE.인증 소유자](data-model.md) · [전달 후보.수신 시점 SSE UUID](data-model.md)
- [X] T015 [US2] `backend/src/main/java/com/trade101/infra/kiwoom/websocket/MemberRealtimeConnections.java`에 인증 회원별 슬롯을 만들고, 공용 키와 다른 회원 자격증명을 확인한 뒤 T007로 연결한다. 로그인 뒤 빈 종목의 `00`과 `04`를 순차 등록한다. 준비된 연결 세대, 현재 SSE와 승인 구독을 대조해 REAL을 T014로 보낸다. 초기화 실패는 소유 SSE를 닫는다. [데이터 모델의 회원 연결.인증된 회원 ID로 찾는 슬롯](data-model.md) · [회원 연결.키움 세대](data-model.md) · [회원 연결.현재 SSE UUID와 신뢰된 인증 소유자](data-model.md) · [회원 연결.준비 상태](data-model.md) · [구독.연결 세대](data-model.md) · [구독.`(종류, 종목)`](data-model.md)
- [X] T016 [US2] `backend/src/main/java/com/trade101/infra/kiwoom/websocket/MemberRealtimeConnections.java`와 `backend/src/main/java/com/trade101/domain/stock/gateway/RealtimeSubscriptionGateway.java`에 회원별 종목 명령을 연결한다. 같은 상태의 중복 명령은 외부 호출 없이 성공하고, 한 번에 하나씩 승인된 변경만 반영한다. 개별 종목의 `0B`만 해제한다. 명시적 거절은 승인 상태를 유지하고 타임아웃은 종료 경로로 넘긴다. [데이터 모델의 구독.승인된 구독 집합](data-model.md) · [구독.`(종류, 종목)`](data-model.md)
- [X] T017 [US2] `backend/src/main/java/com/trade101/domain/stock/controller/RealtimeSubscriptionController.java`, `backend/src/main/java/com/trade101/domain/stock/dto/StockSubscriptionResponse.java`, `backend/src/main/java/com/trade101/global/error/ErrorCode.java`에서 계약의 PUT·DELETE, 공통 응답·오류, Swagger를 구현한다. T016을 사용하고 T012·T013을 통과시킨다.
- [X] T018 [US2] `backend/src/test/java/com/trade101/global/sse/MemberRealtimeHttpTest.java`의 결과와 애플리케이션 로그를 검사해 계좌번호·키·토큰·회원 ID 및 키움 원문이 응답에 노출되지 않는지, 민감 원문이 로그에 남지 않는지 확인한다. `backend/gradlew`에서 T012·T013과 #44 기존 접근 제어 테스트를 함께 실행한다.

## Phase 5 · US3 일시 단절 복구와 접속 종료 정리 (P1)

**목표** — 단절 감지 후 30초 내 복구에 기존 연결을 재사용하고 만료·로그아웃 때 정리한다.

**독립 검증** — 가짜 키움, 회원 SSE, 테스트 시계와 래치로 29초 복구, 정확히 30초 만료, 생성 중 로그아웃, 이전 UUID의 늦은 콜백을 재현한다. 교체 때 실제 활성 소켓은 최대 1개이며 종료 후 잔여 자원은 0개다.

### 검증 코드

- [X] T019 [US3] `backend/src/test/java/com/trade101/global/sse/MemberRealtimeLifecycleHttpTest.java`에 29초 복구, 정확히 30초·이후 만료, 마감 전 서버 등록 뒤 통지 지연, 종료 확인 전 재연결 금지를 테스트 시계로 재현한다.
- [X] T020 [US3] `backend/src/test/java/com/trade101/global/sse/MemberRealtimeLifecycleHttpTest.java`에 유예 중 로그아웃, 연결 생성 중 로그아웃, 이전 SSE의 늦은 종료·REAL, 동시 시작·종료를 재현한다. 기존 대기 프레임·구독·예약이 정리되고 다른 회원·공용 연결은 유지되는지 확인한다.

### 구현

- [X] T021 [US3] `backend/src/main/java/com/trade101/global/sse/SseConnectionRegistry.java`에서 회원별 등록·제거 확정 순서와 단조 시각을 조정기에 전달하고 현재 등록을 대조하는 경계를 제공한다. 지연된 통지가 새 스트림을 종료하지 않게 한다. [데이터 모델의 활성 회원 SSE.등록·단절 감지 시각](data-model.md#순서와-격리-규칙)
- [X] T022 [US3] `backend/src/main/java/com/trade101/infra/kiwoom/websocket/MemberRealtimeConnections.java`에서 단절, 30초 유예, 복구·만료를 구현한다. 타이머 실행 순서와 무관하게 T021의 확정 시각을 사용한다. [데이터 모델의 종료 예약.회원 ID](data-model.md) · [종료 예약.키움 세대](data-model.md) · [종료 예약.단절된 SSE UUID](data-model.md) · [종료 예약.단조 시간 마감과 취소 핸들](data-model.md)
- [X] T023 [US3] `backend/src/main/java/com/trade101/infra/kiwoom/websocket/MemberRealtimeConnections.java`에 종료 중 슬롯 유지와 세대 확인을 적용한다. 실제 종료 신호 이후에만 새 연결을 열고, 종료된 연결의 승인·이벤트·예약을 무효화한다. T006을 재사용한다. [데이터 모델의 회원 연결.키움 세대](data-model.md#회원-연결-상태) · [전달 후보.고정된 키움 소유자·세대](data-model.md)
- [X] T024 [US3] `backend/src/main/java/com/trade101/global/sse/RealtimeMemberLogout.java`와 `backend/src/main/java/com/trade101/infra/kiwoom/websocket/MemberRealtimeConnections.java`에 서버 내부 로그아웃 통지를 연결한다. 해당 인증 소유자의 스트림과 미전송 큐를 즉시 닫고, 유예와 구독 상태를 폐기한다. T019·T020을 통과시킨다. [데이터 모델의 회원 연결.현재 SSE UUID와 신뢰된 인증 소유자](data-model.md#순서와-격리-규칙)

## Phase 6 · 통합 검증과 문서

- [X] T025 [P] `docs/api/api-spec.md`, `docs/api/sse.md`, `docs/setup/local.md`에 최종 오류 코드, 회원 구독 경계 및 공용 종목 설정을 반영한다. #44 기존 응답 필드와 #55 화면 범위는 각 계약을 참조한다.
- [X] T026 [P] `backend/gradlew`로 전체 백엔드 테스트를 실행하고 `backend/build/reports/tests/test/index.html`에서 SC-001 로컬 경로와 SC-002~006을 확인한다. 테스트에서 운영 인증 우회나 비밀 원문 출력이 없는지 검토한다.
- [X] T027 `specs/001-websocket-subscription-lifecycle/quickstart.md`의 승인된 모의 키움 절차로 SC-001 실제 시세를 공용 SSE 두 곳에서 확인하고 결과를 #46에 기록한다. 실제 `00`·`04`는 유형별 수신 또는 미검증 사유를 별도 기록한다. 주문은 발행하지 않는다. T025·T026 이후 실행한다.

## 의존성과 실행 순서

```mermaid
flowchart LR
    A["#44 머지 결과와 기존 테스트 확인"] --> B["공통 연결·테스트 기반"]
    B --> C["US1 공용 시세"]
    B --> D["US2 회원 구독과 전달"]
    D --> E["US3 복구·만료·로그아웃"]
    C --> F["통합 검증"]
    E --> F
    F --> G["실제 모의투자 공개 시세 확인"]
```

- **공통 기반** — T001 → T002 → T003·T004·T005. T006은 T003 이후, T007은 T006 이후다. 각 스토리는 공통 기반 완료 후 시작한다.
- **US1** — T008과 T009를 병행한다. T010 → T011로 설정과 연결을 이어 붙인다.
- **US2** — T012와 T013을 병행한다. T014 → T015 → T016 → T017 → T018 순서로 회원 SSE 접점, 서버 작업 및 HTTP 계약을 검증한다. 구현은 US1과 독립적으로 진행할 수 있다.
- **US3** — T019와 T020은 같은 HTTP 검증 클래스에 순서대로 추가했다. 구현은 US2의 SSE 접점·회원 슬롯을 사용하는 T021 → T022 → T023 → T024 순서다.
- **통합** — 세 스토리 완료 후 T025와 T026을 병행할 수 있다. T027은 전체 테스트를 통과한 서버에서 실행한다.

### 병행 예시

| 스토리 | 동시에 진행할 작업 |
| --- | --- |
| US1 | T008 공용 HTTP SSE 종단과 T009 키움 연결 수명 |
| US2 | T012 회원 API 계약과 T013 수신 경계부터 본인 SSE까지의 검증 |
| US3 | T019·T020은 같은 HTTP 테스트를 사용한다. 순서대로 검증한다 |

### 완료 조건 대조

| 명세 | 구현·검증 작업 |
| --- | --- |
| FR-001 · SC-001 | T008~T011 · T027 |
| FR-002 · FR-005 · SC-002 · SC-006 | T012~T015 · T017~T018 |
| FR-003 · FR-004 · SC-003 | T012~T013 · T016~T018 |
| FR-006 · FR-007 · SC-004 | T019~T024 |
| FR-008 · SC-005 | T003 · T006 · T019~T024 |

## 구현 전략

1. MVP는 US1 공용 시세 종단이다. 로컬 가짜 키움 입력으로 경로를 확인하고, 승인된 키와 장중 신호가 준비되면 실제 키움에서 추가로 확인한다.
2. US2는 고정 회원으로 구독과 계좌 이벤트를 검증한다. US3는 기존 회원 슬롯에 유예·만료·로그아웃을 연결해 자원 정리까지 검증한다.
3. 기능과 검증 단위로 커밋한다. 공개·회원·수명 검증이 모두 끝나면 #46 후속 구현의 완료 조건을 판정한다.


## 검증 기록

- #44 PR #74의 머지 커밋 `4fa00c6`과 후속 키움 수신 격리가 포함된 `bd8b86d`를 기준으로 작업했다. 공용·회원 SSE 경로와 필드 계약을 확인하고, 내부 통지에 회원 접속 UUID와 단조 시각을 연결했다.
- 백엔드 전체 검증은 369개 통과, 선택 실행 모의투자 시험 1개 제외였다. 이후 추가된 지연 핸드셰이크 종료 시험 1개를 따로 실행해 통과했다.
- 2026-12-08 17:54 KST에 실제 키움 모의투자 `005930` 시세를 공개 HTTP SSE 두 곳에서 각각 1건 이상 수신했다. 서비스 키움 연결 1개를 확인했다.
- 회원 `00`·`04`는 가짜 키움 WebSocket에서 시험 이벤트 전달을 검증했다. 실제 모의 서버의 두 계좌 이벤트는 이번 서비스 키 검증에서 미확인이다. 실제 모의투자 결과는 [이슈 #46](https://github.com/whoisyourbias/Trade101/issues/46)에 기록했다.

## Phase 7: Convergence

- [X] T028 로그아웃 확정과 SSE 등록의 경합을 차단한다. `backend/src/main/java/com/trade101/global/sse/SseConnectionRegistry.java` 및 `backend/src/main/java/com/trade101/infra/kiwoom/websocket/MemberRealtimeConnections.java`에서 로그아웃 전에 인증됐지만 등록이 늦어진 같은 로그인 요청이 새 SSE나 키움 연결을 만들지 못하게 한다. 새 로그인과 다른 회원은 유지하고, 인증 직후 등록을 지연시킨 HTTP 경합으로 검증한다. 근거 FR-007, FR-008, US3/AC3, T024 (contradicts)
- [X] T029 SSE 등록·제거의 확정 순서를 보존한다. `backend/src/main/java/com/trade101/global/sse/SseConnectionRegistry.java`와 `backend/src/main/java/com/trade101/infra/kiwoom/websocket/MemberRealtimeConnections.java`에서 현재 등록만 조회할 때 누락되는 중간 복구와 재단절을 반영한다. 지연된 복구 통지, 연속 재접속, 재접속 없는 30초 만료를 테스트 시계로 검증한다. 근거 FR-006, SC-004, SC-005, T019, T021, T022 (partial)
- [X] T030 원격 Close 이후 이전 전송의 닫힘을 확인하고 종료 신호를 완료한다. `backend/src/main/java/com/trade101/infra/kiwoom/websocket/KiwoomWebSocketClient.java`에서 입력 Close 콜백만으로 종료를 확정하는 경로를 보완한다. 원격 종료 응답과 새 핸드셰이크가 겹치는 시험에서 이전 전송 종료 전에는 새 연결을 열지 않는지 확인한다. 근거 FR-008, SC-005, T003, T006, T023 (partial)
- [X] T031 회원 HTTP 검증의 실패·종료 시나리오를 보완한다. `backend/src/test/java/com/trade101/global/sse/MemberRealtimeHttpTest.java`에서 키움 자격증명 누락·LOGIN 거절, REMOVE 거절과 응답 타임아웃의 상태·격리를 대조한다. `backend/src/test/java/com/trade101/global/sse/MemberRealtimeLifecycleHttpTest.java`에서 유예 중 로그아웃의 잔여 자원 0건과 다른 채널 유지를 확인하고, `backend/src/test/java/com/trade101/domain/stock/controller/RealtimeSubscriptionControllerTest.java`에서 DELETE 성공 응답을 확인한다. 근거 US2/AC4, SC-003, SC-004, SC-006, T012, T013, T020 (partial)
- [X] T032 준비된 회원 연결의 명령 큐 포화 응답을 검토한다. `backend/src/main/java/com/trade101/infra/kiwoom/websocket/MemberRealtimeConnections.java`에서 추가된 32개 제한의 필요성을 확인하고, 제거하거나 근거와 준비 상태와 구별되는 응답을 계약에 반영한다. 포화 시 기존 구독과 승인 순서가 유지되는지 검증한다. 근거 FR-003, T016, T017 (unrequested)

## Phase 8: Convergence

- [X] T033 키움 WebSocket이 원격 Close를 수신한 뒤 전송 종료가 완료되기 전에는 회원 SSE를 기존 연결에 복구하지 않는다. `backend/src/main/java/com/trade101/infra/kiwoom/websocket/KiwoomWebSocketClient.java`에서 재사용 가능 여부와 전송 종료 확인을 구분하고, `backend/src/main/java/com/trade101/infra/kiwoom/websocket/MemberRealtimeConnections.java`에서 유효한 새 SSE를 교체 대기로 보존한다. 브라우저 SSE 단절 중 원격 Close 응답을 지연하고 30초 전에 복구하는 경합을 회귀 테스트로 재현한다. 이전 소켓 종료 전에는 새 핸드셰이크가 시작되지 않고, 종료 뒤 새 키움 연결이 시작되며 이전 종료 통지로 새 SSE가 닫히지 않는지 확인한다. 근거 FR-006, FR-008, SC-005, US3/AC1, US3/AC4, T029, T030 (partial)
