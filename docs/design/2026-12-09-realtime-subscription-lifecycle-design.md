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
        Registry -->|"회원 연결 시작 · 단절"| Member
        API --> Member
        Public --> Normalize
        Member --> Normalize
        Normalize --> Publish
        Registry -.->|"현재 수신자 조회"| Publish
    end
    subgraph Broker["키움 서버"]
        WS["WebSocket API"]
    end
    Guest -->|"GET /api/sse/public"| Registry
    User -->|"GET /api/sse/member"| Registry
    User -->|"PUT 또는 DELETE 구독"| API
    Public <-->|"서비스 키 · 0B"| WS
    Member <-->|"회원 키 · 0B · 00 · 04"| WS
    Publish -->|"공용 시세 SSE"| Guest
    Publish -->|"본인 시세 · 주문체결 · 잔고 SSE"| User
```

## 기능별 계약

| 기능 | 동작 |
| --- | --- |
| 공용 시세 | 서버 기동 시 설정 종목이 있으면 서비스 키로 키움 WebSocket을 하나 열고, 인증 성공 후 설정 종목의 주식체결 이벤트(`0B`)를 등록한다. 수신한 설정 종목 시세는 현재 공용 SSE 이용자 모두에게 보낸다. |
| 회원 SSE | 서버에서 검증한 회원 ID와 로그인 소유자에 연결 UUID를 부여한다. 첫 SSE 프레임 전송 후 해당 회원 키로 키움 WebSocket을 연다. 로그인 성공 후 주문체결(`00`)과 잔고(`04`)를 순차 등록한다. |
| 종목 시세 | `PUT /api/stocks/{stockCode}/subscription`으로 등록하고 `DELETE`로 해제한다. 같은 회원의 키움 명령은 순차 처리하며 성공 응답을 받은 뒤 상태를 갱신한다. 마지막 종목을 해제해도 회원 연결과 `00`·`04`를 유지한다. |
| 수신자 격리 | 키움 연결을 열 때 정한 소유자로 수신자를 식별한다. 회원 이벤트는 수신 당시의 SSE UUID와 발행 시점의 현재 UUID가 같을 때만 전달한다. 응답과 로그에 앱키·토큰·계좌번호·키움 원문이 노출되지 않도록 한다. |

회원 키가 없거나 공용 앱키와 같으면 회원 키움 연결을 열지 않는다. 키움 회원 인증이나 계좌 구독이 실패하면 해당 회원 SSE를 종료한다. 공용과 다른 회원은 계속 수신할 수 있다. 이미 승인된 구독 상태를 다시 요청하면 키움 명령을 중복 전송하지 않는다. 회원 명령이 처리 중인 건을 포함해 32개에 도달하면 새 요청에 `429 REALTIME_SUBSCRIPTION_BUSY`를 반환하고 기존 명령 순서를 유지한다. [SSE 계약](../api/sse.md) · [공통 오류 응답](../api/api-spec.md)

## 끊김과 종료

30초는 서버가 마지막 회원 SSE의 제거를 확정한 시점부터 센다. 브라우저 재접속과 키움 WebSocket의 상태는 별도로 판단한다.

| 상황 | 서버 동작 |
| --- | --- |
| 30초 전 재접속, 기존 키움 소켓이 유효함 | 정리 예약을 취소하고 기존 키움 연결과 승인된 구독을 새 SSE에 이어준다. |
| 정확히 30초에 도달하거나 그 이후 재접속 | 기존 연결·구독·예약을 정리한다. 유효한 새 SSE가 있으면 기존 전송의 종료를 확인한 뒤 새 키움 연결을 연다. |
| 30초 전 재접속, 기존 소켓이 원격 Close 처리 중 | 새 SSE는 유지한다. 이전 소켓의 Close 처리와 전송 종료를 확인한 뒤 새 키움 연결을 연다. 이전 소켓의 늦은 종료 통지는 새 SSE를 닫을 수 없다. |
| 로그아웃 | 해당 로그인으로의 전달을 즉시 차단하고 연결과 구독을 정리한다. 로그아웃 전에 인증을 시작했더라도 뒤늦게 도착한 같은 로그인 등록은 거절한다. |

정상 복구는 같은 소켓에서 새로 도착하는 이벤트부터 전달한다. 끊긴 동안의 이벤트 재생은 제공하지 않는다. 키움 장애 자체에 대한 자동 재연결·구독 복원은 #47, 초기화면 갱신은 #55, 운영 회원 인증과 키 등록 연동은 #76 범위다. 운영 인증이 연동되기 전 회원 경로는 서버가 고정 회원을 주입하는 테스트에서 검증한다.

## 완료 기준과 검증 근거

| 기준 | 확인할 결과 | 근거 |
| --- | --- | --- |
| SC-001 공용 시세 | 실제 모의 키움에서 설정 종목 시세를 공용 SSE 두 곳에서 각각 1건 이상 받는다. 상위 연결은 하나이며 미설정 종목과 계좌 이벤트는 공용에 전달되지 않는다. | `PublicRealtimeMockVerificationTest`, `PublicRealtimeHttpTest` |
| SC-002 회원 전달 | 회원 A의 키움 수신 경계에 넣은 시세·주문체결·잔고가 A에게 전달된다. 다른 회원과 공용의 교차 수신은 0건이다. | `MemberRealtimeHttpTest` |
| SC-003 종목 해제 | 해제 종목 시세는 멈추고 다른 시세와 계좌 이벤트는 계속 수신된다. 마지막 종목 해제 후에도 회원 연결 1개와 계좌 구독 두 종류가 유지된다. | `MemberRealtimeHttpTest`, `RealtimeSubscriptionControllerTest` |
| SC-004 접속 수명 | 29초에 복구하면 기존 연결을 유지한다. 30초 만료와 로그아웃 시 이전 연결·구독·예약을 정리한다. | `MemberRealtimeLifecycleHttpTest` |
| SC-005 경합 | 생성 중 로그아웃, 연속 복구, 원격 Close 응답 지연을 재현한다. 이전 전송 종료 전에 교체 연결이 열리지 않고 새 SSE도 유지된다. | `MemberRealtimeLifecycleHttpTest`, `KiwoomWebSocketLifecycleTest` |
| SC-006 자격증명 분리 | 서비스·회원 키와 전달 대상이 분리되고, 회원 키 누락·거절 시 대체 키를 사용하지 않는다. 응답과 로그의 민감정보 노출은 0건이다. | `MemberRealtimeHttpTest` |

백엔드 전체 검증은 `backend/`에서 `./gradlew test --offline`으로 실행한다. #46 최종 로컬 검증에서 380개가 통과했고, 실제 모의투자 선택 검증 1개는 기본 실행에서 제외했다.

2026-12-08 17:54 KST의 별도 모의 서버 실행에서는 `005930` 시세가 공용 SSE 두 곳에 전달됐고 서비스 키움 연결은 1개였다. 그 실행은 서비스 계정의 공용 시세 경로를 대상으로 했으므로 실제 서버의 `00`·`04` 수신은 미확인이다. 두 계좌 이벤트의 전달과 격리는 가짜 키움 WebSocket을 사용해 확인했다. [실측 기록](https://github.com/whoisyourbias/Trade101/issues/46#검증-결과)

## 관련 문서

- [키움 인프라 구조](2026-12-03-kiwoom-infra-design.md)
- [REAL 메시지와 내부 이벤트 변환](2026-12-05-kiwoom-realtime-events-design.md)
- [SSE HTTP 계약](../api/sse.md)
- [로컬 환경과 키움 설정](../setup/local.md)
