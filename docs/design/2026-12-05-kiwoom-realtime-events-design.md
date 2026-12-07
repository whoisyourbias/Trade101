# 키움 실시간 응답과 내부 이벤트 변환

작성일: 2026-12-05 · 관련 이슈: #43 · 기준 구현: #42

## 책임과 사용 방법

`KiwoomRealResponseParser`는 JSON으로 해석된 REAL 봉투를 검사하고 `data` 항목별로
`KiwoomRealResponse(type, name, item, values)`를 만든다. FID의 의미 해석과 숫자 변환은
`KiwoomRealtimeAdapter`가 담당한다. 도메인과 공통 이벤트 계약은 키움 DTO·FID·JsonNode를 참조하지 않는다.

```text
KiwoomWebSocketClient.Events.real(JsonNode)
  → KiwoomRealResponseParser: 항목 구조 검증 및 외부 응답 모델 생성
  → KiwoomRealtimeAdapter: FID 매핑·값 변환·연결 소유 정보 결합
  → Result(events, problems)
```

연결을 관리하는 호출자가 다음처럼 변환기를 사용할 수 있다. 이번 이슈는 이 계약과 변환까지만
구현하며 운영 연결에 콜백을 설치하거나 이벤트를 발행하지 않는다.

```java
var adapter = new KiwoomRealtimeAdapter(clock);
var connectionOwner = EventAudience.member(memberId); // 서비스 연결은 EventAudience.service()

// 연결 생성 시 소유 정보를 고정하고, REAL 콜백 진입 후 바로 호출한다.
var result = adapter.convert(message, connectionOwner);
```

작업을 큐에 넣는 등 수신과 변환 사이에 지연이 있다면 수신 시점에 Clock으로 기록한 Instant를
`convert(message, connectionOwner, receivedAt)`에 전달한다. 기본 오버로드는 변환 진입 시각을
한 번 기록한다. 같은 메시지의 모든 이벤트는 같은 시각을 갖는다. 서버 시간대에 의존하지 않는다.

## 외부 응답 모델과 민감정보

- 모든 FID를 불변 `Map<String, String>`으로 보존한다. 알 수 없는 FID도 포함하며 부호·공백·앞자리 0을 변경하지 않는다.
- 키의 부재와 빈 문자열을 구분한다. JSON null·숫자·객체·배열 값은 문자열 응답 계약에 맞지 않아 해당 항목의 구조 오류로 처리한다. 숫자를 문자열로 강제 변환하지 않는다.
- 원문은 변환 과정의 메모리에서만 유지한다. DB 저장·원문 로그 기록은 구현하지 않는다.
- 응답 모델의 `toString()`은 고정된 REDACTED 문자열이며 JSON 직렬화에서도 모든 원문 필드를 숨긴다.
- 내부 이벤트는 명시적인 필드만 갖는다. 계좌번호 9201, 관리자·터미널 정보, 토큰·자격증명, 임의 FID와 외부 name은 전달하지 않는다.

## 내부 이벤트 계약과 FID 매핑

공통 봉투는 `RealtimeEvent(type, audience, receivedAt, data)`다.
`audience`는 `SERVICE(memberId=null)` 또는 `MEMBER(memberId)`이며 회원 ID는 양수다.
소유 정보는 호출자가 연결의 문맥에서 전달하며 수신 계좌번호로 회원을 찾지 않는다.
봉투 생성 시 타입과 데이터의 일치, 계좌 이벤트의 회원 대상 여부를 검증한다.

| 키움 type | 내부 type | 데이터 모델 | 전달 대상 |
|---|---|---|---|
| 0B | STOCK_TRADE | domain/stock/gateway/StockTradeReceived | 서비스 또는 해당 회원 |
| 00 | ORDER_UPDATE | domain/order/gateway/OrderUpdateReceived | 해당 회원 |
| 04 | HOLDING_UPDATE | domain/account/gateway/HoldingUpdateReceived | 해당 회원 |

매수·매도 타입은 각 도메인이 소유한다. 시장 체결 방향은 `domain/stock/gateway/TradeSide`,
주문 방향은 `domain/order/gateway/OrderSide`로 구분하며 각각 BUY / SELL / UNKNOWN을 갖는다.
공통 이벤트 패키지에 매매 타입을 두거나 시세·주문 도메인이 서로의 방향 타입을 참조하지 않는다.
이 구분은 자바 타입에만 적용되며 이벤트 필드 이름과 JSON enum 값은 유지한다.

### STOCK_TRADE

| 내부 필드 | 원본 | 변환 |
|---|---|---|
| stockCode | item | 종목코드, 알려진 거래소 접미어 분리 |
| exchange | 9081 및 item 접미어 | KRX / NXT / SOR / UNKNOWN |
| tradeTime | 20 | HHmmss → LocalTime |
| currentPrice | 10 | BigDecimal 절댓값 |
| priceMovement | 25 | 1 LIMIT_UP, 2 UP, 3 FLAT, 4 LIMIT_DOWN, 5 DOWN, 그 외 UNKNOWN |
| changeAmount | 11 | 부호 보존 BigDecimal, 원 |
| changeRatePercent | 12 | 부호 보존 BigDecimal, 백분율 그대로(-0.24는 -0.24%) |
| tradeQuantity | 15 | Long 절댓값 |
| tradeSide | 15 부호 | + BUY, - SELL, 부호 없음 UNKNOWN |
| cumulativeVolume | 13 | 0 이상 Long |

필수값은 종목코드와 현재가다. 가격 등락은 25로 판단하고 가격 문자열의 부호로 보완하지 않는다.
이는 명세의 required=N과 별개로 합의한 Trade101 이벤트 생성 정책이다.

### ORDER_UPDATE

| 내부 필드 | 원본 | 변환 |
|---|---|---|
| orderNumber | 9203 | 숫자로 구성된 문자열, 앞자리 0 유지 |
| originalOrderNumber | 904 | 문자열, 원주문 없음 값 0000000만 null |
| stockCode | 9001 및 item | 종목 식별자 검증 후 기본 코드 |
| status | 913 | 접수 RECEIVED, 확인 CONFIRMED, 체결 EXECUTED, 취소 CANCELLED, 거부 REJECTED, 그 외 UNKNOWN |
| side | 907 | 1 SELL, 2 BUY, 그 외 UNKNOWN |
| action | 905 | 표시용 +/- 한 글자를 제거한 뒤 매수·매도 NEW, 매수정정·매도정정 MODIFY, 매수취소·매도취소 CANCEL, 그 외 UNKNOWN |
| orderQuantity | 900 | 0 이상 Long |
| orderPrice | 901 | 0 이상 BigDecimal, 원 |
| remainingQuantity | 902 | 0 이상 Long |
| cumulativeFilledQuantity | 911 | 0 이상 Long, 누적체결량 |
| averageFilledPrice | 910 | 0 이상 BigDecimal, 평균체결가 |
| executionNumber | 909 | 숫자로 구성된 문자열, 앞자리 0 유지 |
| executionPrice | 914 | 0 이상 BigDecimal, 단위체결가 |
| executionQuantity | 915 | 0 이상 Long, 단위체결량 |
| orderEventTime | 908 | HHmmss → LocalTime |

필수값은 주문번호·종목코드·주문상태다. 체결 통지 하나만으로 주문 전체가 완료되었다고
판단하지 않는다. 접수 통지의 빈 체결 필드는 null이며 시장가 주문가격 0은 그대로 유지한다.
매수·매도 방향은 907로 정하며 905의 표시 부호로 추측하지 않는다.

### HOLDING_UPDATE

| 내부 필드 | 원본 | 변환 |
|---|---|---|
| stockCode | 9001 및 item | 종목 식별자 검증 후 기본 코드 |
| currentPrice | 10 | BigDecimal 절댓값 |
| holdingQuantity | 930 | 0 이상 Long |
| availableOrderQuantity | 933 | 0 이상 Long |
| purchaseUnitPrice | 931 | 0 이상 BigDecimal, 원 |
| totalPurchaseAmount | 932 | 0 이상 BigDecimal, 명세상 총매입가(당일누적) |

필수값은 종목코드·보유수량이다. 수량 0은 정상 이벤트다. 계좌 전체 스냅샷이나 증감분으로
해석하지 않으며, 932를 다른 계산값으로 재해석하지 않는다. 발생 시각 필드는 추가하지 않는다.

## 검증 및 실패 정책

다음은 원본의 추가 보장이 아닌 Trade101의 변환 정책이다.

- 어댑터에서만 문자열 양끝 공백을 제거한다. 선택값의 빈 문자열·공백·누락은 null이다. enum은 UNKNOWN이다. 실제 0과 구분한다.
- 숫자는 선택적 +/-와 십진 숫자로만 받으며 금액·비율에만 소수부를 허용한다. 지수·쉼표·NaN, 정수가 아닌 수량, Long 범위 초과는 실패다. 가격·금액은 BigDecimal로 정밀도를 보존한다.
- 시세 현재가와 0B 체결량만 절댓값으로 바꾼다. 등락 금액·비율은 부호를 보존하고, 주문 가격·체결 가격·매입 금액·누적 수량의 음수는 실패다.
- 시간은 정확한 여섯 자리와 유효한 시·분·초를 검증한다. 명세에 없는 거래일을 붙이지 않는다.
- 국내 종목코드는 여섯 자리 영문 대문자·숫자와 선택적 _NX/_AL만 지원한다. 알려진 접미어만 분리하며 00/04의 A 접두어 규칙은 **명세에 없음**이므로 임의로 제거하지 않는다.
- item과 9001이 함께 있으면 기본 종목코드가 같아야 한다. 양쪽에 알려진 접미어가 있으면 접미어도 같아야 한다. 한쪽만 있으면 해당 값을 사용한다.
- 0B의 9081이 KRX/NXT이면 이를 사용한다. 접미어와 알려진 값이 충돌하면 실패다. 접미어 없는 코드를 특정 거래소의 명시값으로 보아 충돌시키지는 않는다. 9081이 없으면 코드 표기의 KRX/NXT/SOR를 사용하고, 알 수 없는 값이면 UNKNOWN이다.
- 서비스 연결의 00/04는 OWNER_MISMATCH로 반환하며 서비스용 계좌 이벤트를 만들지 않는다.

`Result`는 불변 성공 이벤트 목록과 `KiwoomRealtimeProblem(index, reason)` 목록을 반환한다.
index는 원본 data 배열의 위치이며 봉투 오류는 -1이다. 사유는 INVALID_STRUCTURE,
UNSUPPORTED_TYPE, MISSING_REQUIRED_FIELD, INVALID_VALUE, CONFLICTING_VALUES, OWNER_MISMATCH다.
오류 목록은 원본 인덱스 순서다. 값·원문·원인 예외를 반환하거나 기록하지 않는다.

지원하지 않는 type은 UNSUPPORTED_TYPE으로 반환한다. 같은 메시지의 다른 항목 및 이후 메시지
변환은 계속한다. 변환기는 이벤트 발행·SSE·주문/잔고 상태 갱신·REST 재조회·중복 제거를 하지 않는다.

## 검증 결과와 미완료 사항

- 테스트 픽스처는 원본 0B/00/04 responseExample의 실시간 부분에서 생성했다. 작은따옴표를 JSON 큰따옴표로 바꾸고 0B의 // NXT 주석을 제거했으며 필드 값은 유지했다. 원본 JSON 파일은 수정하지 않았다.
- 파서 테스트: 세 예제 전체 문자열 보존, 미지 FID, 불변성, 구조 오류, 원문 직렬화·출력 비노출.
- 어댑터 테스트: 합의한 FID 매핑, 부호·0·빈 값·누락·숫자 범위·시간·종목코드·상태, 소유 대상, 민감정보 비노출.
- 수신 통합 테스트: 로컬 가짜 WebSocket 서버에서 항목 실패 뒤 정상 항목과 다음 메시지의 변환 및 이후 등록 요청 성공.
- 2026-12-05 `cd backend && ./gradlew test --offline` 실행: 신규 84개를 포함한 전체 182개 통과, 실패·오류·건너뜀 0개. 기존 #42 통신 테스트와 MySQL Testcontainers 기반 컨텍스트 테스트를 포함한다.
- 2026-12-06 새 브랜치에서 origin/main의 05189a5 위로 #43 커밋 두 개를 rebase했다. 현재 #42의 인증 계약에 맞춰 수신 통합 테스트에 가짜 토큰 공급자와 authentication() 완료 대기를 추가했으며, 이벤트 변환 코드는 변경하지 않았다. 같은 전체 테스트 명령으로 214개 통과, 실패·오류·건너뜀 0개를 확인했다.
- 2026-12-07 #43의 JSON 문법 오류 격리를 구현했다. 인증된 연결에서 문법 오류가 난 텍스트를 건너뛰고 다음 정상 메시지를 받는다. 인증 전 문법 오류에는 기존 인증 실패·연결 종료 정책을 적용한다.
- 로컬 WebSocket 테스트 110개에서 0B·00·04별 정상 이벤트의 순서와 수신 횟수, 문법 오류 뒤 REG·REMOVE 응답 및 기존 기한 만료, 진단의 민감정보 비노출을 확인했다.
- 같은 작업트리에서 `cd backend && ./gradlew test --offline`으로 MySQL Testcontainers를 포함한 백엔드 테스트 278개가 통과했다. 실패·오류·건너뜀은 0개였다.

실제 키움 서버 접속·인증·0B/00/04 수신은 여전히 미검증이다. 이벤트의 정확한 전송 지연,
행위별 발행 조건·순서·재전송·재접속 후 초기 스냅샷 보장은 **명세에 없음**이다.
로컬 가짜 서버 결과를 실제 키움 프로토콜 검증으로 해석하지 않는다.

근거: [원본 명세 탐색 가이드](../api/kiwoom/README.md), 원본의 0B/00/04 객체,
[키움 인프라 설계](2026-12-03-kiwoom-infra-design.md), [#42 클라이언트 설계](2026-12-05-kiwoom-websocket-client-design.md).
