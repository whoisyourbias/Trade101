# Trade101 SSE HTTP 계약

## 연결

| 요청 | 성공 및 허용 대상 | 스트림 열기 전 실패 |
| --- | --- | --- |
| `GET /api/sse/public` | `200 text/event-stream`, 로그인 없이 가능 | 초기화 실패는 공통 JSON `500` |
| `GET /api/sse/member` | `200 text/event-stream`, Trade101 서버가 인증한 회원 | 유효한 인증 없음 `401`, 같은 회원의 활성 연결이 이미 있음 `409`. 초기화 실패 `500`. 공통 JSON 형식으로 반환 |

- 스트림 성공 응답은 UTF-8 SSE이며 `Cache-Control: no-store`를 사용한다. 요청에 회원 ID를 보내는 계약은 제공하지 않는다. 전달 경로의 버퍼링·캐싱은 스트림을 뭉치지 않도록 배포 환경에서 검증한다.
- 운영 로그인 연동 전 기본 실행의 회원 전용 연결은 거절한다. 운영 로그인은 후속 작업이다.
- 정상 연결에 전체 수명 제한은 없다. 연결 직후 `: connected`를 쓰고 업무 이벤트가 없는 동안 15초마다 `: heartbeat` 주석 프레임을 보낸다. 주석 끝에도 빈 줄을 넣는다. 주석은 업무 이벤트나 갱신 시각을 만들지 않는다.
- 업무 이벤트와 주석 프레임의 서버 측 전송 제한은 큐 진입부터 5초다. 전송 실패·마감 초과·큐 초과 시 연결을 종료한다. 초기화가 응답 시작 전에 실패하면 [공통 JSON 형식](api-spec.md)의 `500 SSE_INITIALIZATION_FAILED`를 반환한다. 스트림이 시작된 뒤 실패하면 응답을 종료하며 JSON 오류를 이어 보내지 않는다.
- 연결 이후 발생한 이벤트부터 전달한다. SSE `id`나 `Last-Event-ID` 기반 재생을 제공하지 않는다. 초기 및 복구 시 최신 상태를 채우는 화면 흐름은 #55 범위다. [WHATWG SSE](https://html.spec.whatwg.org/multipage/server-sent-events.html)

## 이벤트와 필드

`event:`에는 아래 이름, `data:`에는 한 줄 JSON을 넣고 빈 줄로 프레임을 끝낸다.

| 이벤트 | 대상 | JSON 허용 필드 |
| --- | --- | --- |
| `stock-trade` | 서비스 시세는 공용, 회원 시세는 해당 회원 | `stockCode`, `currentPrice`, `changeAmount`, `changeRatePercent`, `observedAt` |
| `order-update` | 해당 회원 | `orderNumber`, `stockCode`, `status`, `cumulativeFilledQuantity`, `remainingQuantity`, `observedAt` |
| `holding-update` | 해당 회원 | `stockCode`, `holdingQuantity`, `availableOrderQuantity`, `observedAt` |

- `observedAt`은 서버가 원본 이벤트를 수신한 시각을 나타내는 UTC RFC 3339 문자열이다. 변환·전송이 늦어도 이 값을 다시 계산하지 않는다.
- 식별자는 문자열이며 앞자리 0을 보존한다. 상태는 [#43의 주문 상태 열거형](../design/2026-12-05-kiwoom-realtime-events-design.md)을 사용한다. 가격·수량·등락률은 JSON 수치이며, 제공되지 않은 선택 필드는 `null`로 표현해 0과 구별한다. `changeRatePercent: 1.25`는 1.25%다.
- 계좌번호, 내부 회원 ID·전달 대상, 키·토큰, 외부 원본 메시지 및 허용 목록 외 필드를 보내지 않는다.

```text
event: stock-trade
data: {"stockCode":"005930","currentPrice":65000,"changeAmount":-200,"changeRatePercent":-0.31,"observedAt":"2026-12-07T00:05:00Z"}

```

## 서버 내 연결과 전달

공용·회원의 키움 연결 구조, 30초 복구 판단과 완료 기준은 [실시간 시세 및 구독 생명주기 설계](../design/2026-12-09-realtime-subscription-lifecycle-design.md)를 참고한다.

- 생산자는 기존 `RealtimeEvent`를 `SseEventPublisher.publish()`로 넘긴다. 서비스 시세는 공용 채널에만, 회원 이벤트는 해당 회원의 채널에만 전달한다. 발행 스레드에서는 소켓에 쓰지 않는다.
- 회원은 같은 로그인에서 회원 SSE를 열고 키움 인증과 계좌 구독 준비가 끝나면 `PUT /api/stocks/{stockCode}/subscription`과 `DELETE /api/stocks/{stockCode}/subscription`으로 종목별 시세 구독을 변경할 수 있다. 종목 해제 후에도 주문체결과 잔고 구독은 유지한다. 실제 성공은 키움 승인 후에 반환하며 이미 목표 상태인 요청은 중복 등록하지 않는다.
- 마지막 SSE를 서버에서 제거한 때부터 30초 전에 같은 회원의 유효한 SSE가 복구되면 기존 키움 연결과 구독을 재사용한다. 만료 또는 해당 로그인의 로그아웃 시 해당 연결을 정리한다. 로그아웃은 전송을 즉시 차단한다.
- 연결 관리 계층은 `SseConnectionRegistry.Opened`와 `SseConnectionRegistry.Closed`를 구독할 수 있다. 두 이벤트는 같은 연결 ID로 연결되며 시작·종료는 각각 한 번씩 발행된다. 키움 자체 연결 장애 후 자동 복구와 구독 복원은 #47에서 다룬다.
- `SseMemberIdentity`는 서버에서 검증된 Trade101 회원 ID를 제공하는 접점이다. 운영 구현이 등록되기 전에는 회원 경로가 `401`을 반환한다.
- 전송 시간은 브라우저가 이벤트를 처리한 시각이 아니라 서버가 프레임 쓰기·flush를 마치는 데까지의 시간이다. 제한 시간 또는 큐 한도 초과 시 해당 응답의 대기 전송을 중단하고 비동기 요청을 종료한다.

| 설정 | 기본값 | 의미 |
| --- | --- | --- |
| `trade101.sse.heartbeat-interval` | `15s` | 마지막 전송 후 업무 이벤트가 없을 때 보내는 heartbeat 간격 |
| `trade101.sse.write-timeout` | `5s` | 프레임이 큐에 들어간 뒤 서버 측 전송 제한 |
| `trade101.sse.max-pending-frames` | `64` | 연결별 대기·전송 중 프레임 수 한도 |
| `trade101.sse.max-frame-bytes` | `16384` | 인코딩 후 프레임 크기 한도 |

## 확인 방법

### 기본 서버에서 접근 확인

[로컬 실행 가이드](../setup/local.md)에 따라 백엔드를 실행한 다음 아래 요청을 보낸다.

```bash
curl -iN --max-time 35 -H 'Accept: text/event-stream' http://localhost:8080/api/sse/public
curl -i -H 'Accept: text/event-stream' http://localhost:8080/api/sse/member
```

공용 응답에서는 `: connected`와 heartbeat가 순서대로 관측된다. 35초 제한은 curl에 적용된다. 운영 로그인 연동 전 회원 요청은 공통 JSON `401`을 반환한다.

### 테스트 인증으로 양쪽 스트림 검증

JDK 17이 있는 환경에서 저장소 루트 기준으로 실행한다. 테스트가 임베디드 Tomcat을 시작하고 서버에 회원 A·B 인증과 시세·주문·잔고 시험 이벤트를 주입한다. 별도 백엔드 실행, Docker, 운영 로그인 및 키움 자격증명은 필요 없다.

```bash
cd backend
SPRING_PROFILES_ACTIVE=test ./gradlew test \
  --tests 'com.trade101.global.sse.PublicSseHttpTest' \
  --tests 'com.trade101.global.sse.MemberSseHttpTest' \
  --tests 'com.trade101.global.sse.SseLifecycleHttpTest'
```

| 확인 대상 | 기대 결과 |
| --- | --- |
| 공용 스트림 | 비로그인 요청이 `200 text/event-stream`으로 연결된다. 공개 `stock-trade`의 `stockCode`는 `005930`, `currentPrice`는 `65000`, `observedAt`은 `2026-12-07T00:05:00Z`다. 회원 이벤트는 전달되지 않는다. |
| 회원 전용 스트림 | 테스트 인증 A·B 모두 `200`으로 연결된다. A는 `order-update`와 본인 시세, B는 `holding-update`와 본인 시세를 받는다. 주문번호의 앞자리 0, 잔고 수량 `0`과 주문 가능 수량 `null`, UTC `observedAt`은 위 계약대로 유지된다. 테스트 인증이 없으면 `401`, 이미 연결된 회원의 두 번째 요청은 `409`다. |
| 종료 | 공용 클라이언트를 닫으면 등록이 정리된다. 두 회원 클라이언트를 닫으면 각각 종료 통지가 오고 회원별 활성 연결이 0개가 된다. 스트림이 열린 뒤 쓰기 실패가 발생해도 JSON이 추가되지 않는다. |

테스트 결과는 `backend/build/reports/tests/test/index.html`에서 확인할 수 있다.
