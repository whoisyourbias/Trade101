# Implementation Plan: 잘못된 키움 실시간 메시지 이후 수신 지속

**Branch**: `fix/43-malformed-realtime-message` | **Date**: 2026-12-07 | **Spec**: [spec.md](spec.md)

**Input**: [Trade101 #43](https://github.com/whoisyourbias/Trade101/issues/43)의 남은 수신 지속 조건

## Summary

키움 WebSocket에서 완성된 텍스트를 읽는 단계의 JSON 문법 오류를 구분한다. 인증된 연결에서는 해당 메시지만 버리고 기존 수신을 계속한다. 인증 전 오류와 실제 연결 실패는 기존 실패 경로로 처리한다. 수신 동작과 이벤트 변환, 구독 요청의 완료·시간 초과, 민감정보 비노출을 로컬 WebSocket 테스트로 함께 확인한다.

## Technical Context

| 항목 | 프로젝트 기준 |
| --- | --- |
| 언어·빌드 | Java 17 toolchain, Gradle Wrapper |
| 주요 의존성 | JDK `HttpClient`·`WebSocket`, Jackson 3 `JsonMapper` |
| 저장소 | 기존 연결과 요청의 메모리 상태 사용 |
| 검증 | JUnit Jupiter, MockWebServer, 기존 로컬 WebSocket 테스트 서버 |
| 대상 | Spring Boot 백엔드의 `infra/kiwoom/websocket` |
| 처리 제약 | 현재 메시지 조립·길이 제한·수신 순서·요청 기한을 유지한다. 새 대기·재시도·네트워크 요청을 도입하지 않는다. |
| 범위 | 단일 연결의 수신 처리. 기존 PING 처리, REAL 항목 변환, REG·REMOVE 응답, 서비스·회원 이벤트 대상 계약을 유지한다. 운영 SSE 통합은 상위 #29 범위다. |

## Constitution Check

로컬 헌장 파일은 초기 템플릿 상태다. 적용 기준은 [AGENTS.md](../../AGENTS.md), [Git 협업 규칙](../../docs/convention/git.md), [백엔드 컨벤션](../../docs/convention/backend.md), [키움 연동 구조 설계](../../docs/design/2026-12-03-kiwoom-infra-design.md)다.

| 점검 항목 | 설계 전 | 설계 후 |
| --- | --- | --- |
| #43 전용 브랜치와 별도 작업트리 | 통과 | 통과 |
| 키움 프로토콜·연결 정책은 인프라 계층 소유 | 통과 | 통과 |
| 키움 원본 명세와 기존 이벤트 계약 보존 | 통과 | 통과 |
| 원문·예외·민감정보 비노출 | 통과 | 통과 |
| 기존 테스트 작성 규칙 및 회귀 검증 계획 | 통과 | 통과 |

## Project Structure

### Documentation (this feature)

```text
specs/001-malformed-realtime-message/
├── spec.md
├── plan.md
├── research.md
├── data-model.md
├── contracts/
│   └── websocket-receive.md
└── quickstart.md
```

### Source Code (repository root)

```text
backend/src/main/java/com/trade101/infra/kiwoom/websocket/
├── KiwoomWebSocketProtocol.java
└── KiwoomWebSocketClient.java
backend/src/test/java/com/trade101/infra/kiwoom/websocket/
├── KiwoomRealtimeReceiveTest.java
├── KiwoomWebSocketAuthenticationTest.java
├── KiwoomWebSocketClientTest.java
└── KiwoomWebSocketPrivacyTest.java
```

코드 실행 경로는 기존 수신부와 프로토콜 파서를 사용한다. 검증에는 기존 `WebSocketTestServer`와 `RawWebSocketTestServer`를 재사용한다. 변경된 수신 정책 및 검증 근거는 구현 시 [클라이언트 설계](../../docs/design/2026-12-05-kiwoom-websocket-client-design.md), [실시간 이벤트 설계](../../docs/design/2026-12-05-kiwoom-realtime-events-design.md), [로컬 검증 문서](../../docs/verification/kiwoom-websocket-client.md)에 반영한다.

## Phase 0 · Research

[research.md](research.md)에 예외 처리 경계, 수신과 요청 상태 보존, 기존 테스트 수정 이유를 기록한다.

## Phase 1 · Design and validation

1. 텍스트 조립을 마친 수신 경로에서 파싱 오류만 분리한다. 정상 PING, 파싱 이후의 검증·분류, 콜백 처리 오류는 기존 경로를 사용한다.
2. 인증된 연결의 문법 오류는 콜백이나 진단에 원문 또는 파서 예외를 전달하지 않고 끝낸다. 그 안에서 대기 요청이나 타이머를 갱신하지 않는다.
3. 실제 도메인 변환 결과, 같은 연결의 구독 응답, 민감정보 비노출을 [검증 가이드](quickstart.md) 순서로 확인한다. [데이터와 연결 상태](data-model.md), [수신 계약](contracts/websocket-receive.md)을 기준으로 테스트한다.
