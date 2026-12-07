---
description: "Trade101 #43 실시간 수신 오류 격리 작업 목록"
---

# Tasks: 잘못된 키움 실시간 메시지 이후 수신 지속

**Input**: [spec.md](spec.md) · [plan.md](plan.md)

**Prerequisites**: [research.md](research.md) · [data-model.md](data-model.md) · [수신 계약](contracts/websocket-receive.md) · [quickstart.md](quickstart.md)

**Tests**: 명세의 수락 시나리오와 성공 기준에 따라 가짜 WebSocket 서버로 검증한다.

**Organization**: US1(P1)에서 테스트를 먼저 추가하고, 파서와 수신부를 순서대로 변경한다.

## Format

`- [ ] T001 [P] [US1] 작업과 파일 경로`

`[P]`는 같은 단계에서 서로 다른 파일을 다루는 작업에 표시한다. 경로는 저장소 루트 기준이다.

## Phase 1 · Setup

- [X] T001 `backend/build.gradle.kts`, `backend/gradle/wrapper/gradle-wrapper.properties`, `specs/001-malformed-realtime-message/quickstart.md`를 기준으로 Java 17 toolchain과 Gradle Wrapper를 확인한다.

## Phase 2 · Foundational

- [X] T002 `backend/gradlew`로 기존 WebSocket 패키지 테스트를 실행해 기준 결과를 기록한다. `backend/src/test/java/com/trade101/infra/kiwoom/websocket/WebSocketTestServer.java`와 `backend/src/test/java/com/trade101/infra/kiwoom/websocket/RawWebSocketTestServer.java`에서 인증 응답 제어, 분할 프레임, 연결 종료 관찰에 사용할 기존 테스트 도구를 확인한다.

## Phase 3 · User Story 1 (P1, MVP)

**Goal**: 인증된 연결의 JSON 문법 오류를 메시지 단위로 격리해 다음 정상 이벤트와 구독 응답을 같은 연결에서 처리한다.

**Independent Test**: 가짜 서버가 0B·00·04별로 식별값이 다른 정상 이벤트 두 건과 그 사이의 오류를 같은 연결에 보낸다. 정상 이벤트 두 건의 순서와 중복 여부를 확인하고, 이어지는 정상 구독 응답·시간 초과·민감정보 비노출을 검증한다.

### Tests for User Story 1

- [X] T003 [P] [US1] `backend/src/test/java/com/trade101/infra/kiwoom/websocket/KiwoomRealtimeReceiveTest.java`에 0B·00·04별 정상 → 문법 오류 → 정상 수신 시나리오를 추가한다. 연결 대상에 맞춘 기존 어댑터로 변환하고, 같은 연결의 후속 구독 응답을 처리한 뒤 식별값이 다른 정상 이벤트 두 건의 순서, 오류 메시지의 이벤트 0건, 실패·종료 없음과 기존 항목별 오류 격리를 검증한다. FR-001·FR-002·FR-004, SC-001.
- [X] T004 [P] [US1] `backend/src/test/java/com/trade101/infra/kiwoom/websocket/KiwoomWebSocketClientTest.java`에 REG·REMOVE별로 잘못된 JSON 뒤 일치하는 정상 응답이 요청을 완료하는 경우와 정상 응답 없이 기존 기한이 만료되는 경우를 검증한다. 조기 실패나 기한 연장 없이 결과가 한 번 처리되는지 확인한다. FR-002·FR-004, SC-002.
- [X] T005 [P] [US1] `backend/src/test/java/com/trade101/infra/kiwoom/websocket/KiwoomWebSocketLifecycleTest.java`에서 잘린 JSON, 빈 메시지, 루트 값이 여러 개인 텍스트, 분할·연속 오류 뒤의 정상 수신을 검증한다. 유효한 배열처럼 최상위 형태만 잘못된 입력의 실패와 기존 원격 종료·전송 실패 회귀도 확인한다. FR-001·FR-004.
- [X] T006 [P] [US1] `backend/src/test/java/com/trade101/infra/kiwoom/websocket/KiwoomWebSocketPrivacyTest.java`에서 인증 후 문법 오류에 즉시 연결 종료를 기대하는 기존 테스트를 바꾼다. 테스트용 비밀값이 든 오류 뒤 정상 REAL을 전달하고 정상 REG 응답으로 요청을 완료하며, 오류 원문·비밀값·파서 예외가 이벤트·진단 출력에 나타나지 않는지 확인한다. FR-003, SC-003.
- [X] T007 [P] [US1] `backend/src/test/java/com/trade101/infra/kiwoom/websocket/KiwoomWebSocketAuthenticationTest.java`에서 자동 LOGIN 응답을 끈 가짜 서버로 인증 전에 잘못된 JSON을 보낸다. 연결과 인증 완료를 따로 기다려 기존 인증 실패·연결 정리와 원문·예외 원인·비밀값 비노출을 확인한다. FR-003·FR-004.
- [X] T008 [US1] T003–T007을 반영한 상태에서 `backend/gradlew`로 해당 WebSocket 테스트를 실행해, 인증 후 수신 지속을 기대하는 새 검증이 기존 연결 종료 동작 때문에 실패하는지 확인한다.

### Implementation for User Story 1

- [X] T009 [US1] `backend/src/main/java/com/trade101/infra/kiwoom/websocket/KiwoomWebSocketProtocol.java`에서 JSON 읽기 단계의 문법 오류만 내부 결과로 구분한다. 정상 PING과 기존 메시지 분류, 유효한 JSON의 구조 오류 및 파서 한도 오류는 기존 정책을 적용한다. [data-model.md](data-model.md#수신-메시지와-결과)의 `KiwoomWebSocketProtocol.Message.type`과 `KiwoomWebSocketProtocol.Message.body` 계약을 유지한다. FR-001·FR-003·FR-004.
- [X] T010 [US1] `backend/src/main/java/com/trade101/infra/kiwoom/websocket/KiwoomWebSocketClient.java`에서 인증된 연결의 문법 오류 메시지만 건너뛰고 이후 프레임 수신을 계속한다. 인증 전 문법 오류와 콜백·전송 실패는 기존 경로로 처리한다. [data-model.md](data-model.md#실시간-연결)의 인증 상태 `KiwoomWebSocketClient.ready`, 종료 상태 `KiwoomWebSocketClient.closing`·`KiwoomWebSocketClient.ended`, 구독 대기 `KiwoomWebSocketClient.pending`·`KiwoomWebSocketClient.operation`·`KiwoomWebSocketClient.deadline`, 텍스트 조각 버퍼 `KiwoomWebSocketClient.Receiver.fragments`의 규칙을 적용한다. [data-model.md](data-model.md#수신-메시지와-결과)의 `RealtimeEvent.type`·`RealtimeEvent.audience`·`RealtimeEvent.receivedAt`·`RealtimeEvent.data` 계약은 기존 콜백 경로로 유지한다. FR-001–FR-004.
- [X] T011 [US1] `specs/001-malformed-realtime-message/quickstart.md`의 WebSocket 패키지 명령을 `backend/gradlew`로 실행한다. 수신·구독·민감정보 검증과 기존 PING·항목 오류·연결 종료 회귀 테스트가 모두 통과하는지 확인한다. SC-001–SC-003.

**Checkpoint**: 로컬 WebSocket 테스트만으로 US1과 기존 연결 동작을 확인할 수 있다.

## Phase 4 · Polish & Cross-Cutting Concerns

- [X] T012 [P] `docs/design/2026-12-05-kiwoom-websocket-client-design.md`, `docs/design/2026-12-05-kiwoom-realtime-events-design.md`, `docs/verification/kiwoom-websocket-client.md`에 인증 전후 수신 정책과 검증 범위를 반영한다. 기존 미완료 문구를 검증 결과에 맞춰 갱신한다.
- [X] T013 [P] `backend/gradlew`로 전체 백엔드 테스트를 실행하고 `backend/build/reports/tests/test/index.html`에서 결과를 확인한다. 실패나 환경 제약이 있으면 해당 테스트와 원인을 기록한다.

## Dependencies & Execution Order

- 단계 순서 — T001 → T002 → T003–T007 → T008 → T009 → T010 → T011 → T012·T013.
- US1은 기반 확인 T001–T002 이후 시작하며 다른 사용자 스토리에 의존하지 않는다.
- 수락 조건 추적 — 정상 수신은 T003·T005, 구독 응답과 기한은 T004, 민감정보는 T006·T007, 인증·전송 회귀는 T005·T007·T011에서 확인한다.

## Parallel Example · User Story 1

T002가 끝나면 T003의 REAL 통합 검증, T004의 구독 검증, T005의 수신 경계 검증, T006의 민감정보 검증, T007의 인증 검증을 각각 다른 테스트 파일에서 작성할 수 있다. T008에서 함께 실행한 뒤 파서·수신부를 순서대로 변경한다. T011 이후에는 검증이 끝난 내용을 문서에 반영하면서 전체 백엔드 테스트를 실행할 수 있다.

## Implementation Strategy

US1을 MVP로 완료한다. 테스트로 현재 실패 동작을 먼저 재현한 뒤 파서와 수신부를 좁게 변경한다. 마지막으로 WebSocket 패키지와 전체 백엔드를 검증하고 설계 문서에 결과를 기록한다.
