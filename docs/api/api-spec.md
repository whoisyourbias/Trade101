# API 규약

우리 API의 공통 규약만 다룬다. **엔드포인트 상세(경로, 요청/응답 필드)는 Swagger가 기준**이다.
앱 실행 후 `http://localhost:8080/swagger-ui/index.html`에서 확인한다.

계좌·주문의 설계 배경과 HTTP 계약 초안은 [요구사항 설계 문서의 부록](../design/2026-12-08-account-order-requirements-design.md#부록-http-계약-설계-참고)에 참고 자료로 보관한다. 실제 API 상세 명세는 Swagger를 기준으로 확인한다.

## JSON 요청 본문

수신 HTTP 요청의 JSON 본문은 각 객체 안에서 키가 중복되면 `400 INVALID_INPUT`으로 거절한다.
같은 값의 반복도 거절하며 중첩 객체와 배열 속 객체에도 적용한다. 서로 다른 객체에서 같은 키를 사용하는 것은 허용한다.
인증·CSRF 검사에서 먼저 거절된 요청은 기존 인증 오류를 따른다. 이 정책은 JSON 본문에 적용하며 쿼리 파라미터와 폼 필드의 이름 중복에는 적용하지 않는다.

## 공통 응답 형식

일반 응답은 아래의 JSON 형식을 사용한다. [SSE](sse.md) 연결 성공은 `text/event-stream`을 사용하고, 스트림 시작 전 오류에는 이 문서의 JSON 형식을 적용한다.

성공:

```json
{
  "success": true,
  "data": { "status": "UP" },
  "error": null
}
```

실패:

```json
{
  "success": false,
  "data": null,
  "error": {
    "code": "INVALID_INPUT",
    "message": "name: must not be blank"
  }
}
```

- 성공이면 `data`에 결과가, `error`는 `null`이다.
- 실패이면 `data`는 `null`이고 `error`에 `code`와 `message`가 들어간다.
- HTTP 상태 코드도 에러 코드에 맞게 함께 내려간다.

## ErrorCode

| code | HTTP 상태 | 기본 메시지 | 사용처 |
|------|-----------|-------------|--------|
| `INVALID_INPUT` | 400 | 잘못된 요청입니다. | 튜토리얼의 이번 답변 값·선택·단위 오류(사유별 안내, 시도 유지), 검증 실패, 잘못된 JSON, 누락/잘못된 타입의 파라미터, 키움 종목 오류(종목 코드를 확인한다) |
| `AUTH_LINK_INVALID` | 400 | 사용할 수 없는 링크입니다. 메일을 다시 요청해 주세요. | 인증 링크가 만료·소비·대체된 경우 |
| `AUTH_REQUIRED` | 401 | 로그인이 필요합니다. | 개인 기능에 유효한 세션이 없는 경우 |
| `AUTH_INVALID_CREDENTIALS` | 401 | 이메일과 비밀번호를 확인해 주세요. | 로그인 실패 |
| `CSRF_INVALID` | 403 | 보안 확인을 갱신한 뒤 다시 제출해 주세요. | 변경 요청의 CSRF 검증 실패 |
| `REAUTHENTICATION_FAILED` | 403 | 현재 비밀번호를 확인해 주세요. | 연결 변경의 비밀번호 검증 실패 |
| `KIWOOM_CONNECTION_REQUIRED` | 403 | 키움 모의투자 계좌를 연결해 주세요. | 현재 회원 연결이 필요한 경우 |
| `KIWOOM_CONNECTION_CONFLICT` | 409 | 현재 연결 상태와 등록할 키를 확인해 주세요. | 앱키 중복 또는 연결 변경 충돌 |
| `AUTH_RATE_LIMIT` | 429 | 잠시 후 다시 시도해 주세요. | 로그인·재인증·메일 요청 제한 |
| `KIWOOM_CREDENTIAL_INVALID` | 400 | 키움 자격증명을 다시 등록해 주세요. | 등록된 앱키·시크릿키를 확인하고 다시 등록한다. |
| `KIWOOM_IP_UNREGISTERED` | 403 | 키움에 서버 IP를 등록해 주세요. | 회원 연결 시 설정에 표시된 서버의 외부 IP를 키움에 등록하고 다시 시도한다. |
| `KIWOOM_RATE_LIMIT` | 429 | 잠시 후 다시 시도해 주세요. | 호출 간격을 늘리고 잠시 기다린 뒤 다시 시도한다. |
| `KIWOOM_UPSTREAM_ERROR` | 502 | 키움 요청을 처리할 수 없습니다. | 조회는 잠시 후 다시 시도한다. 오류가 반복되면 운영자에게 문의한다. |
| `KIWOOM_REVOCATION_UNCONFIRMED` | 504 | 접근 토큰 폐기 결과를 확인할 수 없습니다. | 운영자가 폐기 결과를 확인한다. 이전 토큰을 다시 사용하지 않는다. |
| `POPULAR_RANKING_UNAVAILABLE` | 503 | 인기 종목 순위를 불러오지 못했습니다. | 첫 수집 실패 또는 마지막 정상 수집 후 60초 이상 경과 |
| `POPULAR_RANKING_NOT_READY` | 503 | 인기 종목을 준비하고 있습니다. | 첫 스냅샷 수집 중 |
| `STOCK_SEARCH_NOT_READY` | 503 | 종목 목록을 준비하고 있습니다. | 서버 시작 후 종목 검색 목록을 한 번도 적재하지 못함. 잠시 후 다시 검색한다 |
| `SSE_AUTHENTICATION_REQUIRED` | 401 | 회원 로그인이 필요합니다. | 회원 전용 SSE 요청에서 유효한 회원 인증이 없음 |
| `REALTIME_SUBSCRIPTION_NOT_READY` | 409 | 실시간 구독을 시작할 수 없습니다. | 현재 로그인 소유의 SSE가 없거나, 키움 구독을 준비 또는 정리 중이거나, 키움 연결 복구 중. 키움 연결이 끊기는 순간 처리 중·대기 중이던 요청도 포함 |
| `REALTIME_SUBSCRIPTION_BUSY` | 429 | 실시간 구독 요청이 많습니다. 잠시 후 다시 시도해 주세요. | 회원 연결의 종목 명령 처리 대기열이 가득 찬 경우 |
| `REALTIME_SUBSCRIPTION_LIMIT_EXCEEDED` | 429 | 실시간 구독 종목 수가 한도에 도달했습니다. 다른 종목을 해제한 뒤 다시 시도해 주세요. | 회원 키움 연결의 승인된 종목 수가 한도에 도달한 상태에서 새 종목을 구독한 경우. `BUSY`와 달리 기다려도 풀리지 않으며 다른 종목을 해제해야 한다 |
| `STOCK_DETAIL_STREAM_STALE` | 409 | 종목 상세 연결을 다시 열어 주세요. | 이미 교체되거나 종료된 상세 스트림으로 선택을 요청함 |
| `STOCK_DETAIL_SELECTION_CONFLICT` | 409 | 종목 상세 선택이 변경됐습니다. | 낮은 선택 번호 또는 같은 번호에 다른 입력이 들어옴 |
| `SSE_CONNECTION_EXISTS` | 409 | 이미 회원 전용 스트림이 열려 있습니다. | 같은 회원의 활성 SSE 연결이 있음 |
| `NOT_FOUND` | 404 | 요청한 리소스를 찾을 수 없습니다. | 없는 경로, 없는 리소스 |
| `METHOD_NOT_ALLOWED` | 405 | 지원하지 않는 HTTP 메서드입니다. | 허용되지 않은 HTTP 메서드 |
| `SSE_INITIALIZATION_FAILED` | 500 | 이벤트 스트림을 시작할 수 없습니다. | 응답이 시작되기 전에 SSE 초기화에 실패함 |
| `ORDER_MARKET_CLOSED` | 422 | 장 운영 시간이 아니어서 주문할 수 없습니다. 장 운영 시간에 다시 주문해 주세요. | 장종료·영업일 아님으로 매수·매도가 거절됨. 장 운영 시간에 새 주문으로 다시 요청한다 |
| `ORDER_NOTHING_TO_CHANGE` | 422 | 정정·취소할 수량이 없습니다. 주문 내역을 확인해 주세요. | 전량 체결·전량 취소된 주문의 정정·취소 거절. 미체결 내역을 다시 조회한다 |
| `ORDER_CHANGE_QUANTITY_EXCEEDED` | 422 | 정정·취소 가능 수량을 초과했습니다. 남은 수량을 확인해 주세요. | 잔량보다 큰 수량의 정정·취소 거절. 남은 수량으로 다시 요청한다 |
| `TUTOR_ACTION_LOG_INVALID` | 400 | 튜토리얼 진행 기록이 올바르지 않습니다. 처음부터 다시 시작해 주세요. | 튜토리얼 주문·답변 기록의 순서·유형·횟수 위반, 과거 입력 오류 또는 미완료 상태에서 완료 요청 |
| `TUTOR_QUIZ_LOCKED` | 409 | 퀴즈는 튜토리얼을 완료한 직후 한 번 풀 수 있습니다. 튜토리얼을 다시 진행해 주세요. | 같은 튜토리얼 완료에 대한 퀴즈 중복 제출 |
| `TUTOR_REPORT_NOT_FOUND` | 404 | 아직 만든 학습 리포트가 없어요. | 저장된 학습 리포트 없음 |
| `TUTOR_REPORT_NOT_ELIGIBLE` | 422 | 학습 리포트는 튜토리얼을 한 번 이상 완료하면 볼 수 있어요. | 완료 이력 없이 리포트 생성 요청 |
| `TUTOR_REPORT_GENERATING` | 409 | 학습 리포트를 만드는 중이에요. 잠시 후 다시 시도해 주세요. | 같은 회원의 리포트 생성 진행 중 |
| `TUTOR_REPORT_GENERATION_FAILED` | 502 | 학습 리포트를 만들지 못했어요. 잠시 후 다시 시도해 주세요. | GMS 실패·응답 검증 실패·입력 상한 초과 |
| `INTERNAL_ERROR` | 500 | 서버 오류가 발생했습니다. | 예상하지 못한 오류(상세 내용은 노출하지 않음) |

그 외 Spring MVC가 던지는 4xx(예: 415 지원하지 않는 Content-Type, 406)는 실제 HTTP 상태 코드를 유지하고 `INVALID_INPUT` 코드로 내려간다.

새 코드는 백엔드 `ErrorCode`에 추가하고 이 표도 함께 갱신한다.

## 확인용 API

`GET /api/health` → `{"success":true,"data":{"status":"UP"},"error":null}`

## CORS

`/api/**`는 `http://localhost:5173`(프론트 개발 서버)에서의 요청을 허용한다.

## 회원 인증 및 연결

`GET /api/auth/csrf`에서 토큰과 헤더 이름을 받은 뒤 가입·로그인·로그아웃·재설정·키움 연결의 변경 요청에 사용한다. 로그인과 로그아웃 뒤 다시 조회한다. `CSRF_INVALID`가 발생한 변경은 사용자가 다시 제출한다. 운영 웹과 백엔드는 동일한 HTTPS 출처를 사용한다. 엔드포인트와 요청·응답 필드는 Swagger에서 확인한다.

## 종목 검색 (#137)

`GET /api/stocks/search?q=검색어`는 로그인·CSRF·키움 연결 없이 호출한다. 검색어 앞뒤 공백을 제거한 뒤 종목명 부분 일치 또는 종목코드 완전 일치로 찾는다. 영문 대소문자는 구분하지 않는다. 결과는 `data.items[]`이며 항목은 `stockCode`(선행 0을 보존한 6자리, 영문 대문자 포함 가능), `stockName`, `market`(`KOSPI`·`KOSDAQ`)이다. 종목코드 오름차순으로 최대 20건이며 일치하는 종목이 없으면 빈 목록이다.

판정 순서는 검색어 검증(누락·빈 값·공백뿐이면 400 `INVALID_INPUT`), 준비 상태(최초 적재 전 503 `STOCK_SEARCH_NOT_READY`), 검색이다. 검색은 서버 메모리의 목록만 읽는다. 목록은 서버 시작 직후와 매일 07:30(한국 시간)에 `ka10099` 코스피·코스닥 목록을 받아 교체한다. 갱신이 실패하면 마지막 정상 목록을 유지하고 5분 뒤 다시 시도한다.

## 종목 상세 선택

`PUT /api/stocks/detail-subscription`은 회원 세션과 CSRF 검증을 거쳐 스트림의 상세 선택을 접수한다. 본문은 `streamEpoch`, 양의 정수 `selectionVersion`, 선행 0을 보존한 여섯 자리 `stockCode`, `interval`, `rangeMonths`다. 주기는 `SECOND`, `MINUTE`, `HOUR`, `DAY`, `WEEK`, `MONTH`다. 폐지된 `LIVE`와 지원하지 않는 주기는 400 `INVALID_INPUT`으로 거절하며 기존 선택을 유지한다. `rangeMonths`는 1~120 사이 정수를 허용한다. 일·주·월의 달력 조회는 `startDate`와 `endDate`(`YYYY-MM-DD`, 양 끝 포함)를 함께 보낸다. 종료일은 한국시간 기준 오늘까지이며 기간은 최대 120개월이다. 주·월봉은 해당 기간과 겹치는 공급자 봉 단위로 표시한다. 장중 주기는 입력 기간 대신 최근 최대 192구간을 제공한다. 성공 응답은 HTTP 202와 공통 응답의 `data.selectionVersion`이다. 시세와 차트 데이터는 [회원 SSE](sse.md#종목-상세-시세와-차트-117)로 제공한다.

`POST /api/stocks/detail-subscription/history`는 동일 회원 세션과 CSRF로 과거 페이지를 요청한다. 현재 `streamEpoch`, `selectionVersion`, `syncVersion`과 발행된 위치 한 개를 보낸다. 실시간·초·분·시간봉은 `beforeTime`에 UTC 배타 상한을, 일·주·월봉은 `before`에 한국 거래일을 보낸다. 초 단위 간극 보충은 `gapId`와 선택적 `gapBefore`를 쓴다. HTTP 202는 접수이며 봉은 회원 SSE로 받는다. 응답의 `data.resultTraceId`가 SSE `traceId`와 일치한다. 동일 요청이 이미 실행 중이면 새 HTTP 요청 ID와 기존 실행의 `resultTraceId`를 돌려준다. 잘못된 선택판이나 발행되지 않은 위치는 409로 거절한다. 유효한 날짜형·시간형 재요청은 발행 페이지의 범위와 다음 위치를 유지한다. 이미 무효화된 발행 페이지는 409로 거절한다. 접수 후 무효화되면 회원 SSE에서 `PAGE_INVALIDATED`를 보낸다.


`DELETE /api/stocks/detail-subscription`의 본문은 `streamEpoch`, `selectionVersion`이며, 본인 세션의 현재 선택만 취소한다. 이미 취소되었거나 교체된 선택의 삭제 요청은 멱등하게 성공한다. 409는 공통 응답의 오류 코드로 구분한다. 최초 키움 준비 중에는 최신 선택만 최대 10초 동안 재시도하고, 이미 다른 연결에 속하는 요청은 새 스트림에서 최신 선택을 등록한다.


## 주문 요청 정책 (#102)

주문 실행 상세 계약은 Swagger의 `POST /api/me/orders/buy`, `/sell`,
`/{targetOrderNumber}/corrections`, `/{targetOrderNumber}/cancellations`을 따른다.
세션·CSRF와 클라이언트 생성 `Idempotency-Key` UUID를 사용한다. HTTP 요청마다 서버가 생성하는
`X-Request-Id`와 구분한다. 같은 키·같은 주문은 기존 처리 상태를 확인하며, 같은 내용이라도 새 키는 새 주문이다.
키는 무기한 보관하고, JSON 순서·공백·HTTP 요청 ID는 주문 내용 비교에서 제외한다.

| code | HTTP | 안내·처리 |
| --- | --- | --- |
| `IDEMPOTENCY_KEY_CONFLICT` | 409 | 같은 요청 키에 다른 주문 내용이 사용되었습니다. |
| `ORDER_PROCESSING` | 409 | 주문을 처리 중입니다. 잠시 후 같은 요청 키로 확인해 주세요. |
| `ORDER_RESULT_UNKNOWN` | 502 | 주문 결과를 확인하지 못했습니다. 주문이 접수되었을 수 있으니 주문 내역을 확인해 주세요. |
| `ORDER_REJECTED` | 422 | 주문이 거절되었습니다. 주문 내용을 확인해 주세요. |
| `ORDER_MARKET_CLOSED` | 422 | 장 운영 시간이 아니어서 주문할 수 없습니다. 장 운영 시간에 다시 주문해 주세요. 매수·매도에서만 사용한다. |
| `ORDER_NOTHING_TO_CHANGE` | 422 | 정정·취소할 수량이 없습니다. 주문 내역을 확인해 주세요. 정정·취소에서만 사용한다. |
| `ORDER_CHANGE_QUANTITY_EXCEEDED` | 422 | 정정·취소 가능 수량을 초과했습니다. 남은 수량을 확인해 주세요. 정정·취소에서만 사용한다. |

- 성공 응답의 `ACCEPTED`는 접수 확인이다. 체결 완료·체결 가격을 보장하지 않는다.
- 가격 정정·취소는 미체결 조회의 주문번호를 대상으로 하며, `quantity=0`은 잔량 전부를 요청한다.
  응답의 `orderNumber`는 새로 접수된 주문번호다. 실제 처리 수량·가격은 후속 미체결·체결 조회로 확인한다.
  정정된 주문에 다시 요청하려면 미체결 조회에서 확인한 새 번호와 새 키를 사용한다.
  [정정·취소 설계](../design/2026-12-17-order-amend-cancel-design.md)
- 최초 유니크 제약과 `NOT_SENT → PROCESSING` 조건부 UPDATE로 중복 실행을 막는다.
  미전송이 확실한 `NOT_SENT`만 같은 키로 다시 실행한다. 클라이언트가 HTTP 오류 코드만 보고 새 키를 만들지 않는다.
- `REJECTED`는 저장된 서비스 오류, `ACCEPTED`는 저장된 주문번호로 응답을 재구성한다.
- 타임아웃·통신 오류 등은 즉시 `UNKNOWN`이다. 서버 중단·저장 지연으로 남은 `PROCESSING`만
  처리 시작부터 1분 뒤 정리한다. 5초 주기와 재요청 시 검사하며, 이 기준은 HTTP 대기 시간이 아니다.
- `UNKNOWN`은 자동 재전송하지 않는다. 새 키로 바로 제출하지 말고 주문 내역을 확인한다.
  같은 처리의 늦은 확정 결과가 저장되면 이후 재요청 응답은 바뀔 수 있다.
- 유효한 8005만 토큰 갱신 후 동일 처리 안에서 한 번 재호출한다. 갱신 후 실패도 최초 전송 이력을 지우지 않는다.
- 매수·매도의 명시적 거절은 계좌·주문 요구사항 12절의 일곱 관찰 조합을 적용한다. 장종료(`RC4058`)와 영업일 아님(`RC4010`)은
  `ORDER_MARKET_CLOSED`, 가격·매도가능수량·증거금 거절은 `ORDER_REJECTED`다.
  정정·취소는 #103 설계에서 확인한 조합을 적용한다. 미존재 원주문은 `ORDER_REJECTED`, 전량 체결·취소 후 요청은
  `ORDER_NOTHING_TO_CHANGE`, 가능 수량 초과는 `ORDER_CHANGE_QUANTITY_EXCEEDED`다. 키움 코드나 메시지 원문은 노출하지 않는다.
- 주문 접수·정정·취소 본문과 미체결·체결 조회 필터의 `stockCode`는 숫자·영문 대문자 6자리(`^[0-9A-Z]{6}$`)다.
  주문 전 토큰 준비 실패는 기존 키움 오류 매핑을 사용하지만, 전송 후 미등록 응답은 `ORDER_RESULT_UNKNOWN`이다.
- 키움 응답을 받았더라도 결과 저장 또는 커밋에 실패하면 `502 ORDER_RESULT_UNKNOWN`을 반환한다.
  이 코드는 서비스가 최종 주문 결과를 확정해 제공하지 못했다는 의미이며 저장 실패도 포함한다.
  실패한 트랜잭션이 끝난 뒤 별도 트랜잭션으로 `UNKNOWN`과 오류 코드를 한 번 기록한다.
  이미 커밋된 접수·거절 결과나 다른 처리의 결과를 덮어쓰지 않는다. 이후 같은 키로 요청하면 실제 저장 상태에 따른 결과를 받는다.
- 추가 저장까지 실패하면 최초 로그를 보존하고 같은 502를 반환한다. DB 복구 후 남은 `PROCESSING`은
  기존 1분 기준으로 정리한다. 정리 전 같은 키로 재요청하면 `ORDER_PROCESSING`을 받을 수 있다.
  이 과정에서 키움 주문을 다시 보내지 않는다. 최초 로그 생성과 미전송 결과 저장 실패는 기존 내부 오류 처리를 유지한다.
- 요청·결과에 자격증명·토큰을 담지 않고 응답에 `Cache-Control: no-store`를 설정한다.

## 튜토리얼 가상 잔고와 손익

회원 세션과 CSRF 토큰을 사용한다. 두 POST 요청은 기존 행동 기록을 재생하고 `data.portfolio`를 반환한다.

| 경로 | 평가 기준 |
|---|---|
| `/api/me/tutor/tutorials/{tutorialId}/portfolio` | 대상 단계 진입까지 발생한 대기 체결과 해당 시점 가격 |
| `/api/me/tutor/tutorials/{tutorialId}/checkpoints` | 이번 시도에서 적용한 주문까지 포함한 잔고와 해당 시점 가격 |

- 각 보유 종목에는 `purchaseAmount`, `averagePrice`, `marketValue`, `unrealizedPnl`, `returnRate`, `weight`를 제공한다.
- 계좌에는 `totalPurchaseAmount`, `totalMarketValue`, `totalUnrealizedPnl`, `totalReturnRate`, `realizedPnl`, `totalAssets`를 제공한다.
- 금액은 원 단위 정수, 수익률과 비중은 백분율 숫자다. 음수 손익을 허용한다. 반올림은 금액 0자리, 비율 2자리로 하며 절반은 0에서 먼 쪽으로 처리한다. 큰 정수는 숫자 원문을 보존해 읽는다.
- 비중은 현금을 제외한 주식 평가액 기준이고 총자산은 예약액을 포함한 현금과 총평가금액의 합이다. 미보유 시 보유 목록은 비고 주식 합계와 수익률은 0이다. 이번 회차의 누적 실현손익은 유지한다.
- 잘못된 입력은 400 INVALID_INPUT, 진행 순서 위반은 400 TUTOR_ACTION_LOG_INVALID다. [계산 예시와 검증 기준](../design/2026-12-22-tutorial-portfolio-pnl-design.md)을 따른다.
