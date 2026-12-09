# 공용·회원 실시간 시세 및 구독 생명주기

[#46 서비스·회원 WebSocket 연결 및 구독 생명주기](https://github.com/whoisyourbias/Trade101/issues/46)

비로그인 방문자는 공개 시세를 받는다. 인증된 회원은 본인이 구독한 종목의 시세와 주문체결·잔고 이벤트를 받는다. Trade101 백엔드가 키움 연결과 구독을 관리하고, 브라우저는 Trade101의 HTTP API와 SSE를 사용한다.

## 전체 아키텍처

```mermaid
flowchart LR
    subgraph Client["클라이언트"]
        Guest["비로그인 방문자"]
        User["인증된 회원"]
    end
    subgraph App["Trade101 백엔드"]
        direction TB
        Registry["SSE 레지스트리"]
        API["회원 종목 구독 API"]
        Public["공용 연결 관리자<br/>서버당 1개"]
        Member["회원 연결 관리자<br/>회원당 1개"]
        Normalize["REAL 이벤트 변환"]
        Publish["SSE 발행기"]
        Transport["SSE 전송 큐"]
        Registry -->|"회원 연결 시작 · 단절"| Member
        API --> Member
        Public --> Normalize
        Member --> Normalize
        Normalize --> Publish
        Publish -->|"공용 프레임"| Transport
        Publish -->|"회원 UUID 확인과 큐 등록"| Registry
        Registry -->|"유효한 회원 프레임"| Transport
    end
    subgraph Broker["키움 서버"]
        WS["WebSocket API"]
    end
    Guest -->|"GET /api/sse/public"| Registry
    User -->|"GET /api/sse/member"| Registry
    User -->|"PUT 또는 DELETE 구독"| API
    Public <-->|"서비스 키 · 0B"| WS
    Member <-->|"회원 키 · 0B · 00 · 04"| WS
    Transport -->|"공용 시세 SSE"| Guest
    Transport -->|"본인 시세 · 주문체결 · 잔고 SSE"| User
```

## 기능별 계약

| 기능 | 동작 |
| --- | --- |
| 공용 시세 | 서버 기동 시 설정 종목이 있으면 서비스 키로 키움 WebSocket을 하나 열고, 인증 성공 후 설정 종목의 주식체결 이벤트(`0B`)를 등록한다. 수신한 설정 종목 시세는 현재 공용 SSE 이용자 모두에게 보낸다. 공용과 회원 모두 키움 응답의 `item`으로 승인된 구독을 확인한다. `9081`이 미정의여도 `item`이 일치하면 전달하며, SSE는 기존 기본 종목코드를 사용한다. |
| 회원 SSE | 서버에서 검증한 회원 ID와 로그인 소유자에 연결 UUID를 부여한다. 첫 SSE 프레임 전송 후 해당 회원 키로 키움 WebSocket을 연다. 로그인 성공 후 주문체결(`00`)과 잔고(`04`)를 순차 등록한다. 본인 SSE가 유효하면 각 이벤트는 해당 등록의 승인 직후부터 전달한다. |
| 종목 시세 | `PUT /api/stocks/{stockCode}/subscription`으로 등록하고 `DELETE`로 해제한다. 두 계좌 등록이 모두 승인된 후 종목 요청을 받는다. 같은 회원의 키움 명령은 순차 처리하며 성공 응답을 받은 뒤 상태를 갱신한다. HTTP 요청이 대기 중 만료되면 미전송 명령을 폐기한다. 마지막 종목을 해제해도 회원 연결과 `00`·`04`를 유지한다. |
| 수신자 격리 | 키움 연결을 열 때 정한 소유자로 수신자를 식별한다. 회원 이벤트는 전송 큐에 넣을 때 수신 당시의 SSE UUID가 현재 UUID와 일치하고 해당 접속이 철회되지 않았는지 함께 확인한다. 응답과 로그에 앱키·토큰·계좌번호·키움 원문이 노출되지 않도록 한다. |

회원 키가 없거나 공용 앱키와 같으면 회원 키움 연결을 열지 않는다. 키움 회원 인증이나 계좌 구독이 실패하면 해당 회원 SSE를 종료한다. 공용과 다른 회원은 계속 수신할 수 있다. 이미 승인된 구독 상태를 다시 요청하면 키움 명령을 중복 전송하지 않는다. 회원 명령이 처리 중인 건을 포함해 32개에 도달하면 새 요청에 `429 REALTIME_SUBSCRIPTION_BUSY`를 반환하고 기존 명령 순서를 유지한다. [SSE 계약](../api/sse.md) · [공통 오류 응답](../api/api-spec.md)

### 계좌 등록과 이벤트 전달 순서

```mermaid
sequenceDiagram
    participant C as 클라이언트
    participant B as Trade101 백엔드
    participant K as 키움 서버
    C->>B: 회원 SSE 연결
    B-->>C: 첫 SSE 프레임
    B->>K: 회원 키로 WebSocket 연결 및 LOGIN
    K-->>B: LOGIN 승인
    B->>K: REG 00
    K-->>B: 00 승인
    B->>K: REG 04
    opt 04 승인 전에 주문체결 수신
        K-->>B: REAL 00
        B-->>C: 주문체결 SSE
    end
    K-->>B: 04 승인
    Note over C,B: 종목 구독·해제 요청 준비 완료
    K-->>B: REAL 04
    B-->>C: 잔고 SSE
```

### 대기 중 HTTP 요청 만료

```mermaid
sequenceDiagram
    participant C as 클라이언트
    participant B as Trade101 백엔드
    participant K as 키움 서버
    C->>B: 앞선 종목 요청
    B->>K: 앞선 REG 또는 REMOVE
    C->>B: 같은 회원의 후속 종목 요청
    B->>B: 후속 명령을 큐에 등록
    alt 후속 요청이 대기 중 만료
        B-->>C: 후속 HTTP 요청에 503
        K-->>B: 앞선 명령 승인
        B-->>C: 앞선 HTTP 요청이 유효하면 200
        B->>B: 만료된 후속 명령 폐기
    else 후속 요청이 전송 차례에도 유효
        K-->>B: 앞선 명령 승인
        B-->>C: 앞선 HTTP 요청에 200
        B->>K: 후속 REG 또는 REMOVE
        K-->>B: 후속 명령 승인
        B-->>C: 후속 HTTP 요청에 200
    end
```

위 흐름은 키움이 명령을 승인하고 종목 상태 변경이 필요한 경우다. HTTP 요청이 키움 전송 뒤 만료되면 서버는 키움의 승인·연결 종료 규칙에 따라 실제 구독 상태를 처리한다. 키움 응답 제한은 키움 명령 전송 후 적용되며, 대기 중 HTTP 만료와 별개다.

## 끊김과 종료

30초는 서버가 마지막 회원 SSE의 제거를 확정한 시점부터 센다. 브라우저 재접속과 키움 WebSocket의 상태는 별도로 판단한다.

| 상황 | 서버 동작 |
| --- | --- |
| 30초 전 재접속, 기존 키움 소켓이 유효함 | 정리 예약을 취소하고 기존 키움 연결과 승인된 구독을 새 SSE에 이어준다. |
| 정확히 30초에 도달하거나 그 이후 재접속 | 기존 연결·구독·예약을 정리한다. 유효한 새 SSE가 있으면 기존 전송의 종료를 확인한 뒤 새 키움 연결을 연다. |
| 30초 전 재접속, 기존 소켓이 원격 Close 처리 중 | 새 SSE는 유지한다. 이전 소켓의 Close 처리와 전송 종료를 확인한 뒤 새 키움 연결을 연다. 이전 소켓의 늦은 종료 통지는 새 SSE를 닫을 수 없다. |
| 로그아웃 | 해당 SSE를 철회해 새 프레임의 큐 등록을 즉시 차단하고, 대기 중인 미전송 프레임을 폐기한다. 이후 연결과 구독을 정리한다. 로그아웃 전에 인증을 시작했더라도 뒤늦게 도착한 같은 로그인 등록은 거절한다. |

정상 복구는 같은 소켓에서 새로 도착하는 이벤트부터 전달한다. 끊긴 동안의 이벤트 재생은 제공하지 않는다. 키움 장애 자체에 대한 자동 재연결·구독 복원은 #47, 초기화면 갱신은 #55 범위다. #76에서 로그인 세션과 회원별 키 저장이 도입됐다. 그 세션과 로그아웃을 회원 SSE에 연결하는 작업은 별도로 남아 있어, 현재 회원 SSE 경로는 서버가 테스트 회원을 주입해 검증한다.

## 완료 기준과 검증 근거

| 기준 | 확인할 결과 | 근거 |
| --- | --- | --- |
| SC-001 공용 시세 | 실제 모의 키움에서 설정 종목 시세를 공용 SSE 두 곳에서 각각 1건 이상 받는다. 상위 연결은 하나이며 미설정 종목과 계좌 이벤트는 공용에 전달되지 않는다. | `PublicRealtimeMockVerificationTest`, `PublicRealtimeHttpTest` |
| SC-002 회원 전달 | 회원 A의 시세·주문체결·잔고는 A에게만 전달된다. `00` 승인 직후부터 주문체결을 받고, 미정의 `9081` 시세도 `item`이 승인된 구독과 일치하면 받는다. | `MemberRealtimeHttpTest` |
| SC-003 종목 해제 | 해제 종목 시세는 멈추고 다른 시세와 계좌 이벤트는 계속 수신된다. 마지막 종목 해제 후에도 회원 연결과 계좌 구독 두 종류가 유지된다. 전송 전에 HTTP가 만료된 종목 명령은 구독 상태를 바꾸지 않는다. | `MemberRealtimeHttpTest`, `RealtimeSubscriptionControllerTest`, `RealtimeSubscriptionTimeoutHttpTest` |
| SC-004 접속 수명 | 29초에 복구하면 기존 연결을 유지한다. 30초 만료와 로그아웃 시 이전 연결·구독·예약을 정리한다. | `MemberRealtimeLifecycleHttpTest` |
| SC-005 경합 | 생성이나 SSE 프레임 발행 중 로그아웃, 연속 복구, 원격 Close 응답 지연을 재현한다. 이전 전송 종료 전에 교체 연결이 열리지 않고 새 SSE도 유지된다. | `MemberRealtimeLifecycleHttpTest`, `KiwoomWebSocketLifecycleTest`, `SseEventPublisherTest` |
| SC-006 자격증명 분리 | 서비스·회원 키와 전달 대상이 분리되고, 회원 키 누락·거절 시 대체 키를 사용하지 않는다. 응답과 로그의 민감정보 노출은 0건이다. | `MemberRealtimeHttpTest` |

백엔드 전체 검증은 `backend/`에서 `./gradlew test --offline`으로 실행한다. #76 병합을 반영한 뒤 전체 실행에서 443개가 통과했고, 실제 모의투자 선택 검증 1개는 기본 실행에서 제외했다.

2026-12-08 17:54 KST의 별도 모의 서버 실행에서는 `005930` 시세가 공용 SSE 두 곳에 전달됐고 서비스 키움 연결은 1개였다. 그 실행은 서비스 계정의 공용 시세 경로를 대상으로 했으므로 실제 서버의 `00`·`04` 수신은 미확인이다. 두 계좌 이벤트의 전달과 격리는 가짜 키움 WebSocket을 사용해 확인했다. [실측 기록](https://github.com/whoisyourbias/Trade101/issues/46#검증-결과)

## 관련 문서

- [키움 인프라 구조](2026-12-03-kiwoom-infra-design.md)
- [REAL 메시지와 내부 이벤트 변환](2026-12-05-kiwoom-realtime-events-design.md)
- [SSE HTTP 계약](../api/sse.md)
- [로컬 환경과 키움 설정](../setup/local.md)
