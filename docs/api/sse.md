# Trade101 SSE HTTP 계약

## 연결

| 요청 | 성공 및 허용 대상 | 스트림 열기 전 실패 |
| --- | --- | --- |
| `GET /api/sse/public` | `200 text/event-stream`, 로그인 없이 가능 | 초기화 실패는 공통 JSON `500` |
| `GET /api/sse/member` | `200 text/event-stream`, Trade101 서버가 인증한 회원 | 유효한 인증 없음 `401`, 같은 회원의 활성 연결이 이미 있음 `409`. 초기화 실패 `500`. 공통 JSON 형식으로 반환 |

- 스트림 성공 응답은 UTF-8 SSE이며 `Cache-Control: no-store`를 사용한다. 요청에 회원 ID를 보내는 계약은 제공하지 않는다. 전달 경로의 버퍼링·캐싱은 스트림을 뭉치지 않도록 배포 환경에서 검증한다.
- 회원용 연결은 서버 세션으로 인증한다. 연결을 연 로그인 세션이 종료되면 해당 스트림을 닫는다.
- 정상 연결에 전체 수명 제한은 없다. 연결 직후 `: connected`를 쓰고 업무 이벤트가 없는 동안 15초마다 `: heartbeat` 주석 프레임을 보낸다. 주석 끝에도 빈 줄을 넣는다. 주석은 업무 이벤트나 갱신 시각을 만들지 않는다.
- 업무 이벤트와 주석 프레임의 서버 측 전송 제한은 큐 진입부터 5초다. 전송 실패·마감 초과·큐 초과 시 연결을 종료한다. 초기화가 응답 시작 전에 실패하면 [공통 JSON 형식](api-spec.md)의 `500 SSE_INITIALIZATION_FAILED`를 반환한다. 스트림이 시작된 뒤 실패하면 응답을 종료하며 JSON 오류를 이어 보내지 않는다.
- 공용 SSE는 연결할 때마다 보관 중인 종목별 마지막 `stock-trade`를 먼저 보낸 뒤 새 이벤트를 전달한다. `observedAt`은 서버가 키움에서 수신한 시각이다. 재접속이나 날짜 변경으로 바꾸지 않는다. SSE `id`나 `Last-Event-ID` 기반 재생은 제공하지 않는다. [WHATWG SSE](https://html.spec.whatwg.org/multipage/server-sent-events.html)

## 홈 시세와 보관 범위

- 운영에서는 인기 순위의 고유 종목을 순서대로 한도까지 구독한다. 구성 변경 시 같은 그룹을 교체한다. 수동 목록 `KIWOOM_REALTIME_PUBLIC_SYMBOLS`는 local·dev·test·verification에서만 적용하며 prod·production이 함께 활성화되면 자동 추종한다.
- 연결 주석 → 보관 중인 종목별 최신 체결 → 장 상태 → 공급 상태 → 구독 지연 목록 → 초기 전송 중 종목별로 합친 최신 체결 → 실시간 이벤트 순이다. 초기값은 공급 복구 중에도 보낸다. 지연 목록은 매번 전체를 교체하며 빈 배열은 지연 해소를 뜻한다.
- 화면은 정상 연결 중 30초마다 순위를 다시 조회한다. 순위 응답으로 더 최근 체결을 덮어쓰지 않는다. 장 상태와 공급 장애를 독립 표시하고 자동 복구 중단 시 재시도 버튼을 제공한다.
- 홈은 초기 순위 조회 후 공용 SSE에 연결한다. `stockCode`로 종목을 찾고 `observedAt`이 기존 `quoteCheckedAt`보다 오래된 이벤트는 무시한다. 단절 중에는 표시값을 유지하며 화면 이탈 시 연결을 닫는다.
- 서버 메모리에 공용과 회원별로 승인된 구독 코드의 최근 체결 시세만 보관한다. 공용은 키움 연결 복구 중에도 유지한다. 종목 해제, 회원 승인 해제, 회원 연결 정리 시 해당 값을 제거한다. 주문·잔고는 보관하지 않으며 프로세스를 재시작하면 시세도 사라진다.

## 이벤트와 필드

`event:`에는 아래 이름, `data:`에는 한 줄 JSON을 넣고 빈 줄로 프레임을 끝낸다.

| 이벤트 | 대상 | JSON 허용 필드 |
| --- | --- | --- |
| `stock-trade` | 서비스 시세는 공용, 회원 시세는 해당 회원 | `stockCode`, `currentPrice`, `changeAmount`, `changeRatePercent`, `observedAt` |
| `order-update` | 해당 회원 | `orderNumber`, `stockCode`, `status`, `cumulativeFilledQuantity`, `remainingQuantity`, `observedAt` |
| `holding-update` | 해당 회원 | `stockCode`, `holdingQuantity`, `availableOrderQuantity`, `observedAt` |
| `realtime-status` | 공용 또는 해당 회원 | `status`는 RECOVERING, READY, UNAVAILABLE 또는 공용 전용 IDLE, CONNECTING |
| `market-status` | 공용 | `session`은 KRX_REGULAR, `status`는 OPEN, CLOSED, UNKNOWN, `asOf`는 판정 시각 |
| `subscription-delay` | 공용 | `stockCodes`는 대상 중 아직 승인되지 않은 코드 배열 |

- `observedAt`은 서버가 원본 이벤트를 수신한 시각을 나타내는 UTC RFC 3339 문자열이다. 변환·전송이 늦어도 이 값을 다시 계산하지 않는다.
- 식별자는 문자열이며 앞자리 0을 보존한다. 상태는 [#43의 주문 상태 열거형](../design/2026-12-05-kiwoom-realtime-events-design.md)을 사용한다. 가격·수량·등락률은 JSON 수치이며, 제공되지 않은 선택 필드는 `null`로 표현해 0과 구별한다. `changeRatePercent: 1.25`는 1.25%다.
- 계좌번호, 내부 회원 ID·전달 대상, 키·토큰, 외부 원본 메시지 및 허용 목록 외 필드를 보내지 않는다.

```text
event: stock-trade
data: {"stockCode":"005930","currentPrice":65000,"changeAmount":-200,"changeRatePercent":-0.31,"observedAt":"2026-12-07T00:05:00Z"}

```

## 서버 내 연결과 전달

공용·회원의 키움 연결 구조, 30초 복구 판단과 완료 기준은 [실시간 시세 및 구독 생명주기 설계](../design/2026-12-09-realtime-subscription-lifecycle-design.md)를 참고한다.

- 공용 연결은 초기 시세를 보낸 다음 `SseEventPublisher.publishLive()`를 통해 새 이벤트를 전달한다. 서비스 시세는 공용 채널에만, 회원 이벤트는 해당 회원의 채널에만 전달한다. 발행 스레드에서는 소켓에 쓰지 않는다.
- 회원은 같은 로그인에서 회원 SSE를 열고 키움 인증과 계좌 구독 준비가 끝나면 `PUT /api/stocks/{stockCode}/subscription`과 `DELETE /api/stocks/{stockCode}/subscription`으로 종목별 시세 구독을 변경할 수 있다. 종목 해제 후에도 주문체결과 잔고 구독은 유지한다. 실제 성공은 키움 승인 후에 반환하며 이미 목표 상태인 요청은 중복 등록하지 않는다.
- 마지막 SSE를 서버에서 제거한 때부터 30초 전에 같은 회원의 유효한 SSE가 복구되면 기존 키움 연결과 구독을 재사용한다. 만료 또는 해당 로그인의 로그아웃 시 해당 연결을 정리한다. 로그아웃은 전송을 즉시 차단한다.
- 연결 관리 계층은 `SseConnectionRegistry.Opened`와 `SseConnectionRegistry.Closed`를 구독할 수 있다. 두 이벤트는 같은 연결 ID로 연결되며 시작·종료는 각각 한 번씩 발행된다. 키움 연결이 끊기면 서버가 다시 연결해 구독을 복원한다. 상태 알림은 아래 [키움 연결 복구 상태](#키움-연결-복구-상태)를 따른다.
- `SseMemberIdentity`는 서버에서 검증된 Trade101 회원 ID를 제공하는 접점이다. 운영 구현이 등록되기 전에는 회원 경로가 `401`을 반환한다.
- 전송 시간은 브라우저가 이벤트를 처리한 시각이 아니라 서버가 프레임 쓰기·flush를 마치는 데까지의 시간이다. 제한 시간 또는 큐 한도 초과 시 해당 응답의 대기 전송을 중단하고 비동기 요청을 종료한다.

| 설정 | 기본값 | 의미 |
| --- | --- | --- |
| `trade101.sse.heartbeat-interval` | `15s` | 마지막 전송 후 업무 이벤트가 없을 때 보내는 heartbeat 간격 |
| `trade101.sse.write-timeout` | `5s` | 프레임이 큐에 들어간 뒤 서버 측 전송 제한 |
| `trade101.sse.max-pending-frames` | `64` | 연결별 대기·전송 중 프레임 수 한도 |
| `trade101.sse.max-frame-bytes` | `16384` | 인코딩 후 프레임 크기 한도 |

## 키움 연결 복구 상태

서버와 키움 사이 실시간 연결이 끊기면 서버는 1초부터 두 배씩 최대 30초까지 늘린 간격(실제 대기는 50~100%)으로 다시 연결하고, 끊기기 전 구독을 다시 등록한다. 공용 연결은 현재 구독 대상을, 회원 연결은 `00`(주문체결) → `04`(잔고) → 원하는 종목 묶음 순서로 등록한다. 끊긴 동안의 이벤트는 재생하지 않는다.

```text
event: realtime-status
data: {"status":"RECOVERING"}

event: realtime-status
data: {"status":"READY"}

```

| 상황 | 공용 SSE | 회원 SSE |
| --- | --- | --- |
| 인기 순위가 비어 구독 대상 없음 | 기존·신규 화면 모두 `IDLE`로 복구 안내를 종료하고 30초 순위 조회 유지. 재편입 시 `CONNECTING` 후 승인되면 `READY` | 해당 없음 |
| 최초 연결 준비 | `CONNECTING` | 보내지 않음 |
| 키움 연결 끊김 | 공용 SSE 전체에 `RECOVERING` | 해당 회원 SSE에만 `RECOVERING` |
| 재등록 완료 | 공용 SSE 전체에 `READY` | `00`·`04`와 종목 묶음 승인 뒤 `READY`(종목이 없으면 `04` 승인 뒤) |
| 복구 중 SSE가 새로 열림 | 그 SSE에 `RECOVERING` 한 번 | 그 SSE에 `RECOVERING` 한 번 |
| 재연결 중단 | SSE 유지, `UNAVAILABLE` | SSE 종료 |

- `status` 외 필드는 없다. 실패 원인, 재시도 횟수, 키움 원문, 회원 ID를 보내지 않는다.
- 같은 상태를 연달아 보내지 않는다. 복구에 성공한 장애 한 번마다 계속 열려 있던 SSE에는 `RECOVERING` → `READY`가 정확히 한 번씩 간다. 복구 중 재시도가 여러 번 실패해도 `RECOVERING`은 한 번이다.
- 회원 SSE는 키움 연결이 복구되는 동안에도 유지한다. 회원 SSE는 중단 대상 인증 실패(키 오류·IP 미등록, 새 토큰도 무효), 회원 첫 연결 실패, 키 교체·삭제, 계좌 구독 재등록 거절, 로그아웃 때만 서버가 닫는다.
- 복구 중 구독 변경과 키움 연결이 끊기는 순간 처리 중·대기 중이던 요청은 `409 REALTIME_SUBSCRIPTION_NOT_READY`다. 이 요청들은 원하는 구독 목록을 바꾸지 않는다. 클라이언트는 `READY`를 받은 뒤 다시 요청한다.
- 회원 연결에서 `READY` 전에 도착한 종목 시세는 전달하지 않는다. 회원 계좌 이벤트는 해당 계좌 구독이 다시 승인된 즉시 전달한다.

| 설정 | 기본값 | 의미 |
| --- | --- | --- |
| `trade101.kiwoom.realtime.max-commands-per-second` | `5` | 앱키별 REG·REMOVE 각각의 초당 전송 상한. 1 이상 |
| `trade101.kiwoom.realtime.max-stocks-per-connection` | `200` | 키움 연결당 승인된 고유 종목 수 상한. 1~200이며 공용 설정 종목 수 이상이어야 한다 |

## 확인 방법

### 기본 서버에서 접근 확인

[로컬 실행 가이드](../setup/local.md)에 따라 백엔드를 실행한 다음 아래 요청을 보낸다.

```bash
curl -iN --max-time 35 -H 'Accept: text/event-stream' http://localhost:8080/api/sse/public
curl -i -H 'Accept: text/event-stream' http://localhost:8080/api/sse/member
```

공용 응답에서는 `: connected`와 heartbeat가 순서대로 관측된다. 35초 제한은 curl에 적용된다. 로그인 세션 없이 보낸 회원 요청은 공통 JSON `401`을 반환한다.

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

## 정규장 일정 운영

서비스 운영 담당자는 매년 시작 전과 변경 공지 때 [KRX 공지](https://www.krx.co.kr/)를 확인한다. 휴장일과 특별 개·폐장 시각까지 대조하고 출처와 확인일을 기록해 `KIWOOM_MARKET_CALENDAR_DIR` 아래 `krx-YYYY.json`을 교체한다. 연도별 최초 조회 때 읽으므로 당해 파일 교체 후 서버를 재시작하고 해당 날짜의 장 상태를 확인한다. 아래는 형식 검사용 가상 일정이다. 2026년 전체 검증본은 확보하지 못해 배포본에 포함하지 않았다.

```json
{
  "source": "KRX test", "verifiedAt": "2026-01-01",
  "from": "2026-01-02", "to": "2026-01-03",
  "days": [
    {"date":"2026-01-02","closed":false,"open":"10:00","close":"15:30"},
    {"date":"2026-01-03","closed":true}
  ]
}
```

서울 시간으로 당일 유효한 장운영 신호를 우선한다. 다음 일정 경계가 지나거나 연결이 끊기면 일정을 참조한다. 유효한 신호와 해당 날짜 일정이 모두 없으면 UNKNOWN이다. 체결 공백으로 장 마감을 추정하지 않는다.

## 배포 및 측정

송출 전에 구형 서버와 새 화면에서 장 상태 미확인과 체결 표시를 확인한다. 확장 서버에서는 이전 화면이 새 이벤트를 무시하고 체결을 계속 표시하는지, 새 화면이 세 상태와 재접속 초기값을 반영하는지 각각 검증한다. 분리 배포는 화면부터 진행한다.

Chrome과 Node 24가 있는 환경에서 다음 명령으로 로컬 모의 WebSocket부터 브라우저 렌더링까지 측정한다. 결과와 캡처는 `backend/build/home-latency/`에 생성된다.

```sh
(cd frontend && npm ci && npm run build)
(cd backend && TRADE101_HOME_LATENCY=1 ./gradlew test --tests '*HomeLatencyTest' --rerun)
```

## 종목 상세 시세와 차트 (#117)

기존 회원용 스트림을 `GET /api/sse/member?stockDetail=true`로 연다. 최초 `stock-detail-stream` 이벤트에서 `streamEpoch`를 받은 뒤 동일 로그인으로 상세 선택을 [등록한다](api-spec.md#종목-상세-선택). 동일 회원의 스트림을 별도로 또 열지 않는다. 기존 시세·계좌 이벤트 형식은 그대로 적용된다. 회원 시세 구독 초기 연결 실패 또는 복구 포기 시 `realtime-status`의 `UNAVAILABLE`을 보낸 뒤 스트림을 종료한다. 단절 시에는 RECOVERING을, 재등록 완료 시에는 READY와 현재 선택의 새 stock-detail-sync를 순서대로 전송한다.

상세 데이터 이벤트는 `streamEpoch`, `selectionVersion`, `syncVersion`, `stockCode`, `interval`, `rangeMonths`를 포함한다. 연결·선택·복구 판이 다른 프레임은 화면에 적용하지 않는다. 달력 범위를 선택한 경우에만 `startDate`와 `endDate`도 포함된다. 과거 종료일의 차트는 선택·복구 시에 조회하며, 페이지는 지정한 시작일과 겹치는 구간에서 끝난다.

| 이벤트 | 추가 내용 |
| --- | --- |
| `stock-detail-stream` | `streamEpoch`로 현재 연결 식별 |
| `stock-detail-sync` | 해당 종목 구독이 확인된 선택의 초기 전달 또는 복구 판 시작 |
| `stock-detail-quote` | `kind`(`SNAPSHOT` 또는 `UPDATE`), `stockName`, `currentPrice`, `changeAmount`, `changeRatePercent`, `observedAt` |
| `stock-detail-chart-part` | `snapshotId`, `chartRevision`, 0부터 시작하는 `partIndex`, `partCount`, `bars` |
| `stock-detail-chart-complete` | `snapshotId`, `chartRevision`, `partCount`, `barCount`, `observedAt`, 날짜 주기의 다음 과거 조회 커서 `nextBefore`(선택) |
| `stock-detail-chart-upsert` | `fromRevision`, `chartRevision`, 변경된 `bar`, `observedAt` |
| `stock-detail-chart-patch` | 장중 이동 창의 `fromRevision`, `chartRevision`, 변경된 `bars`, 유지할 첫 봉 식별자 `firstKey`, `observedAt` |
| `stock-detail-history-part` | 과거 페이지의 `snapshotId`, `partIndex`, `partCount`, `bars` |
| `stock-detail-history-complete` | `snapshotId`, `partCount`, `barCount`, 요청한 `before`, 다음 `nextBefore`(선택) |
| `stock-detail-history-error` | 다시 요청할 `before` |
| `stock-detail-state` | `area`(`QUOTE`, `CHART`, `BOTH`)와 `state`(`NOT_FOUND`, `TEMPORARY_FAILURE`, `ACCESS_LOST`) |

봉에는 `startDate`, `endDate`, 수정 `open/high/low/close`, `volume`, `status`(`IN_PROGRESS`, `FINAL`, `UNKNOWN`)가 들어간다. 날짜는 한국 달력 기준이다. 장중 봉에는 UTC ISO 8601 시각 `time`이 추가된다. 과거 페이지는 병합 완료 전까지 현재 차트에 반영하지 않는다. UTC `observedAt`을 한국시간으로 표시하며, 값이 같아 변경 이벤트를 생략한 경우 화면 확인 시각은 보존한다. 차트는 조각당 최대 32봉과 직렬화 후 12KiB 한도를 함께 지킨다. 같은 스냅샷의 조각이 모두 있고 완료 이벤트를 받았을 때 한 번에 교체한다.

현재가는 초기·복구 시 회원 REST 스냅샷을 받고 KRX 체결 변경을 최대 500ms당 한 번씩 보낸다. 상세 전용 구독은 원시 `stock-trade` 프레임을 별도로 보내지 않는다. 명시적 종목 구독의 기존 `stock-trade` 계약은 계속 적용된다. 활성 차트는 체결이 있으면 15초 이상 간격으로, 장중 체결 신호가 없으면 직전 정상 확인 60초 후 수정주가를 확인한다. 해당 일·주·월의 마지막 실제 거래일 정규장 종료 직후와 60초 후에는 최종 봉을 확인하며, 값이나 표시 상태가 바뀌면 발행한다.

브라우저 연결 단절은 새 연결에서 현재 선택을 등록해 복구한다. 같은 브라우저는 `resume`에 마지막 `streamEpoch`를 보낼 수 있다. 서버는 같은 로그인에 속한 동일 epoch가 아직 활성일 때만 그 스트림을 교체한다. 그 외 활성 스트림은 유지하고 기존 중복 연결 409를 반환한다. 키움 연결만 끊기면 기존 회원 SSE에서 `RECOVERING`·`READY`로 복구를 알리고, 현재가와 차트 스냅샷을 새로 보낸다. 화면은 마지막 값과 확인 시각을 유지하며, 각 영역이 새 스냅샷을 받으면 그 영역의 중단 표시를 해제한다.

실시간·1초 보기의 이력은 정규장 틱 조회에서 동일 초 체결을 합쳐 제공한다. 장중 최신 초봉은 회원 KRX 체결을 최대 500ms마다 묶어 발행하고, REST 응답이 도달한 구간은 공급자 데이터로 맞춘다. 1분·1시간봉에는 정규장 분봉 TR의 1분·60분 응답을 각각 사용한다. 장중 봉은 최근 최대 192개를 유지한다.

일·주·월봉의 최초 조회와 과거 구간은 한 동기화 판에서 동일한 키움 수정주가 기준일을 사용한다. 지정 기간은 선택한 종료일, 프리셋은 해당 판의 최초 한국 날짜가 기준이다. 브라우저의 `before`는 표시 구간의 배타 상한이다. 과거 조회 요청은 완료 이벤트에서 받은 `syncVersion`을 함께 전송해야 한다. 브라우저가 보내온 동기화 판이 다르면 서버는 과거 조회 위치를 유지하고 409를 반환한다. 서버가 같은 기준일의 연속조회 키와 마지막 공급자 페이지의 미소비 봉을 관리한다. 표시 범위 시작일 또는 공급자 이력 끝을 확인한 정상 완료만 `nextBefore`를 생략한다. 공급자 조회나 발행이 실패하면 기존 `stock-detail-history-error`를 보내고, 화면은 기존 봉을 유지하면서 같은 구간을 다시 요청할 수 있다.

재연결 또는 기준일 변경 뒤에는 새 판의 첫 차트 스냅샷을 완성할 때 기존 과거 봉과 최근 봉을 함께 교체한다. 그때까지 마지막 정상 차트를 유지하며 이전 판의 늦은 과거 이벤트를 적용하지 않는다. 해당 동기화 판의 연속조회 상태는 종료 시 폐기한다.

### 확정 봉 저장과 장중 과거 탐색 (#119)

1초봉은 KRX의 최근 5거래일에 속한 확정 초봉을 재사용한다. 1초봉은 최신 최대 192봉으로 시작한다. 데이터 제공 범위는 개장한 최근 거래일 기준으로 이동하며, 화면은 stock-detail-chart-window의 retentionFrom, serverNow, retentionSchedule, validUntil에 따라 만료된 초봉을 숨긴다.

1초봉·1분봉·1시간봉 이력은 기존 이력 POST에서 beforeTime을 사용한다. 1분봉은 최근 20거래일, 1시간봉은 최근 1년의 범위에서 탐색한다. 초기 완료의 nextBeforeTime을 보내면 이전 범위를 최대 192봉씩 받는다. 시간 커서 완료는 nextBeforeTime 또는 endReason을 제공한다. 1시간봉 정책 하한 날짜의 거래 일정이 배포 달력 범위 밖이면 종료 사유로 CALENDAR_UNVERIFIED를 보내 개장 경계의 확인이 필요함을 표시한다. 중간 누락은 stock-detail-chart-availability에서 받은 gapId로 요청한다. 간극 완료의 gapResult는 RESOLVED, SOURCE_GAP, OUTSIDE_RETENTION 중 하나이며 과거 조회의 커서와 종료 상태는 유지한다. 기존 날짜 요청은 before와 nextBefore를 사용한다. 간극이 한 페이지보다 크면 완료 프레임의 gapNextBefore를 같은 gapId와 gapBefore로 보내 이어간다. 해당 요청의 조각·완료·오류는 gapBefore를 포함하며, 마지막 페이지에서만 gapResult를 보낸다. 날짜 페이지가 저장된 일부 봉을 먼저 보낼 때는 같은 before의 완료에 partial=true를 넣고 최종 완료 전까지 과거 커서를 전진시키지 않는다.

시간형은 검증된 연속 구간을 확보한 만큼 완료한다. 확인된 186봉이 있으면 먼저 전달하고 이전 위치에서 부족한 범위를 보충한다. 검증된 무거래 구간은 0봉과 다음 위치를 함께 반환할 수 있다. 활성 선택에서 발행한 최근 256개 시간형 페이지는 최초 범위·내용·다음 위치가 유지되는 동안 다시 받을 수 있다. 재전달은 서버의 과거 진행 위치를 변경하지 않는다. 만료·세대 변경·내용 변경이 접수 전에 확인되면 409를 반환한다. 접수 이후에 확인되면 `stock-detail-history-error`의 `reason=PAGE_INVALIDATED`로 안내한다.

### 지표 계산용 과거 조회 (#131)

과거 조회 POST는 선택 필드 `purpose`(`DISPLAY` 기본, `CONTEXT`)를 받는다. `CONTEXT`는 보조지표가 표시 첫 봉부터 값을 내도록 표시 구간 앞의 봉을 미리 받는 요청이다. 응답 이벤트는 기존 `stock-detail-history-*`를 그대로 쓰며, 브라우저는 자신이 보낸 요청의 목적으로 받은 봉을 구분한다.

- 일·주·월봉 `CONTEXT`는 이동평균 120 계산에 필요한 이전 봉 119개 이상을 한 번에 받도록 일봉 7개월, 주봉 30개월, 월봉 120개월 구간을 조회한다. 한 페이지는 기존처럼 192봉 이하다.
- 프리셋 기간의 `CONTEXT`는 표시 과거 조회와 같은 커서(`before`=직전 `nextBefore`)를 쓰고 서버의 과거 진행 위치를 함께 전진시킨다. 이후 표시 과거 조회는 이 응답의 `nextBefore`부터 이어간다.
- 지정 기간은 시작일에서 표시 과거 조회를 끝내고 `nextBefore`를 생략한다. 이때 서버는 시작일 이전으로 이어갈 계산용 위치를 표시 커서와 따로 보관한다. 브라우저가 보유한 가장 오래된 표시 봉 날짜를 `before`로 보내면 서버는 그 계산용 위치부터 조회하고, 완료의 `before`는 요청 값, `nextBefore`는 다음 계산용 위치다. 계산용 조회는 표시 과거 조회의 종료 상태를 바꾸지 않는다. 계산용 위치가 없거나 요청 `before`가 그 위치보다 앞서면 409를 반환한다.
- 1분·1시간봉 `CONTEXT`(`beforeTime`)는 표시 과거 조회와 같게 처리한다. 1초봉 `CONTEXT`와 `gapId`를 쓴 `CONTEXT`는 400 `INVALID_INPUT`이다.

과거 조회 HTTP 응답의 `X-Chart-Request-Id`는 개별 HTTP 요청을 식별한다. HTTP 202의 `data.resultTraceId`는 해당 회원 SSE 이벤트의 `traceId`와 일치한다. 이미 실행 중인 동일 위치 요청에 합쳐지면 `resultTraceId`와 SSE는 먼저 접수한 실행의 식별자를 공유한다.

날짜형의 최종 완료도 이미 발행한 기간과 다음 위치를 보존하며 재전달이 진행 위치를 되돌리지 않는다. 부분 완료는 발행 페이지 기록에 포함하지 않는다. 원천 소진 뒤에도 저장된 봉이 미확인 구간 너머에 있으면 그 봉을 연속 구간이나 무거래로 표시하지 않는다. 재확보 도중 페이지가 무효화되면 화면은 이전 유효 범위를 유지하며 원래 위치로 한 번 재동기화한다.

같은 동기화 판에서 최근 완료한 간극은 2분 동안 같은 ID로 재요청할 수 있다. 최근 완료한 간극은 최대 64개를 보존하며 열린 간극의 한도는 별도로 192개다.

저장된 확정 이력은 최신 보충보다 먼저 제공한다. SSE 조각과 완료에는 회원 권한·현재 판·5거래일 하한이 적용된다. 만료된 요청에는 같은 요청 위치의 0봉 완료를 보낸다. 현재 범위를 확인하지 못한 오류는 같은 위치에서 재시도할 수 있다. 정정 대기 중에는 이미 표시된 차트와 확인 시각을 안내와 함께 유지하고 새로운 조회에는 영향 범위를 숨긴다.

정정 안내 수신 중 기존 화면은 이전 차트와 확인 시각을 유지한다. 정정 재확인이 실패하면 같은 작업 ID와 구간에 CORRECTION_FAILED를 발행한다. 회원은 같은 선택 정보로 POST /api/stocks/detail-subscription/correction-retry를 요청할 수 있다. 이 요청은 정정 리스를 가진 작업을 끊지 않고 실패 작업의 다음 실행 시각만 앞당긴다.
