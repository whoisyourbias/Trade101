# 계좌·주문 API 명세

작성일: 2026-12-13 · 대상: [이슈 #28](https://github.com/whoisyourbias/Trade101/issues/28)

상태: 구현 전 초안. [계좌·주문 요구사항 결정](../design/2026-12-08-account-order-requirements-design.md)의 확정 정책을 HTTP 계약으로 구체화한다. 상세 경로·필드명과 신규 거절 오류는 이 문서에서 제안한다. 잔고의 클라이언트 페이지 조회와 키움 연속조회 키의 원문 전달은 확정 정책이다. 실제 페이지 분할·후속 요약 등 검증 사항은 마지막 절에 남긴다. 이 브랜치에서는 잔고·예수금 조회를 구현했다. 미체결·체결·주문 API는 구현 전 초안이며, 실제 모의투자 검증 결과를 뜻하지 않는다. Swagger와 이 문서를 함께 유지한다. 자동 검증 결과와 실제 모의투자 미검증 항목은 [조회 검증 기록](../verification/kiwoom-account-query.md)에 남긴다.

공통 응답·기존 오류 코드는 [API 규약](api-spec.md)을 따른다. 키움 매핑은 [탐색 가이드](kiwoom/README.md)와 [색인](kiwoom/INDEX.md)을 통해 [원본 명세](kiwoom/kiwoom-rest-api-spec.json)의 `kt00018`, `kt00001`, `ka10075`, `ka10076`, `kt10000`~`kt10003`을 확인했다. 서비스 정책과 키움의 명세를 구분한다.

## 1. 공통 계약

- 모든 경로는 `/api/me` 아래에 있고 세션 로그인이 필요하다. 서버는 `@AuthenticationPrincipal MemberSessionService.Identity`의 `memberId()`로 회원과 키움 자격증명을 선택한다. 회원 ID·계좌번호·키움 토큰을 요청으로 받지 않는다.
- `local` 프로파일에서는 키 등록 없이 서비스 키로 개인 조회를 시험할 수 있다. 로그인·회원별 연결 버전 검사는 유지하며, `test`를 포함한 비로컬 환경은 등록된 회원 키를 사용한다. 상세 실행 방법은 [로컬 가이드](../setup/local.md)를 따른다.
- 변경 요청은 `Content-Type: application/json`, 필수 `Idempotency-Key: <UUID>`, 세션 쿠키 및 CSRF 헤더를 보낸다. `/api/auth/csrf`에서 받은 헤더 이름과 토큰을 사용하고 로그인 성공 후 다시 조회한다. 조회에는 멱등성 키가 필요 없다.
- KRX 국내주식 모의투자만 지원한다. 거래소 선택 파라미터는 제공하지 않는다. NXT·SOR, 신용·예약 주문과 지정가·시장가 이외의 신규 주문은 지원하지 않는다.
- 성공은 모두 HTTP `200`과 `{"success":true,"data":{...},"error":null}`이다. 아래 응답 필드 표는 `data` 내부를 설명한다. 주문 성공은 접수 확인이며 체결 완료가 아니다.
- 오류는 `{"success":false,"data":null,"error":{"code":"...","message":"..."}}`이다. 키움 원문 오류 메시지·응답 전체, 계좌번호·키·토큰·내부 회원 ID는 노출하지 않는다.

### 자료형과 누락

| 표기 | JSON 표현과 의미 |
|---|---|
| `string` | 문자열. 주문번호·종목코드는 앞자리 0을 보존 |
| `integer` | 소수 없는 JSON 수치. 수량 단위는 주 |
| `number` | JSON 수치. 금액·가격 단위는 원, 수익률은 퍼센트 |
| `boolean` | `true` 또는 `false` |
| `datetime` | UTC RFC 3339 문자열. 예: `2026-12-13T00:00:00Z` |
| `T?` | 해당 키는 응답에 포함하되 값이 없으면 `null` |

- 요청 `stockCode`는 접두어·거래소 접미어 없는 6자리 숫자 문자열이다. 예: `005930`. 주문번호는 숫자 문자열을 그대로 전달하며, 정정·취소 대상 번호는 원본 요청 길이에 맞춰 1~7자리로 제한한다. 임의로 0을 채우거나 제거하지 않는다.
- 수량·가격 요청은 문자열이 아닌 정수 수치로 받는다. 수량과 지정가 가격의 상한은 키움 요청 필드 길이 12에 맞춰 `999999999999`로 제안한다. 실제 주문 가능 수량·호가 단위·가격 범위 충족을 이 형식 검증만으로 보장하지 않는다.
- 응답의 숫자 문자열은 어댑터에서 변환한다. 0-padding을 제거하고 손익·수익률의 부호를 보존한다. 시세 가격의 등락 방향 접두 부호는 가격의 절댓값으로 변환한다. `profitRatePercent: 1.25`는 1.25%다.
- 잔고의 `A005930`은 `005930`으로 변환한다. 숫자·종목코드 표현을 해석할 수 없으면 응답 변환 오류로 처리하며 값을 추정하지 않는다.
- 키움의 누락·빈 문자열은 `null`로 표현하고 임의로 0으로 채우지 않는다. 정상 응답의 누락·빈 목록은 `[]`로 반환한다. 배열 대신 다른 자료형이 오면 변환 오류다.
- 잔고 평가금액·손익·수익률은 키움 반환값을 사용한다. 자체 계산으로 대체하거나 반올림해 재계산하지 않는다.
- `queriedAt`은 서버의 조회 완료 시각이다. 키움 데이터 생성 시각이나 실시간성을 보장하지 않는다.

### 공통 커서 정책 (잔고·미체결·체결)

- 서버는 키움 응답의 `next-key` 원문을 `nextCursor`로 반환한다. 별도 커서 발급·인코딩·저장·서명·자체 만료 정책은 두지 않는다.
- 첫 요청은 `cursor`를 생략하고 연속조회 헤더를 설정하지 않는다. 다음 요청은 직전 응답의 `nextCursor`를 URL 인코딩하여 `cursor`로 전달한다. 서버는 URL 디코딩된 값을 그대로 키움 `next-key` 헤더에 넣고 `cont-yn=Y`를 설정한다.
- `cont-yn=Y`이면 `hasMore=true`와 비어 있지 않은 `nextCursor`를 반환한다. `Y`인데 `next-key`가 없거나 공백이면 `502 KIWOOM_UPSTREAM_ERROR`다. 그 외에는 `hasMore=false`, `nextCursor=null`이다.
- 빈 값·공백만 있는 커서, 원본 요청 필드 길이 50을 초과하거나 HTTP 헤더에 사용할 수 없는 제어문자가 포함된 커서는 `400 INVALID_INPUT`이다. 클라이언트는 커서를 해석·수정하거나 직접 만들지 않고, 같은 회원·조회 종류·조회 조건의 다음 요청에 사용한다. 회원·키움 연결·조회 종류·필터를 바꾸면 커서를 버리고 첫 페이지부터 조회한다. `side` 생략과 명시적 `side=ALL`은 동일 조건이다.
- 서버는 커서와 회원·조회 조건의 결합 여부나 변조·키움 측 만료를 사전 판별하지 않는다. 커서는 인증 수단이 아니며, 항상 현재 로그인한 회원의 키움 자격증명으로 조회한다.
- 키움이 연속조회를 거절하면 기존 오류 매핑에 따른 서비스 오류를 반환하며 첫 페이지로 자동 대체하지 않는다. 키움 커서 유효기간과 다른 회원·조회 조건의 키를 전달했을 때의 동작은 **명세에 없음**. 특정 오류로 거절된다고 보장하지 않는다.

## 2. 엔드포인트

| 기능 | 메서드·경로 | 키움 API | 성공 데이터 |
|---|---|---|---|
| 잔고 | `GET /api/me/account/balance` | `kt00018` | 계좌 요약·해당 페이지 보유 종목·다음 페이지·조회 시각 |
| 예수금 | `GET /api/me/account/deposit` | `kt00001` | 예수금·주문가능금액·조회 시각 |
| 미체결 | `GET /api/me/orders/unfilled` | `ka10075` | 미체결 목록·다음 페이지 |
| 체결 | `GET /api/me/orders/executions` | `ka10076` | 체결 목록·다음 페이지 |
| 매수 | `POST /api/me/orders/buy` | `kt10000` | 접수 결과 |
| 매도 | `POST /api/me/orders/sell` | `kt10001` | 접수 결과 |
| 가격 정정 | `POST /api/me/orders/{originalOrderNumber}/corrections` | `kt10002` | 정정 접수 결과 |
| 취소 | `POST /api/me/orders/{originalOrderNumber}/cancellations` | `kt10003` | 취소 접수 결과 |

정정·취소도 별도의 주문 요청과 새 주문번호를 생성하므로 `POST` 명령으로 제안한다. 별도 주문 로그 목록·단건 조회 API는 이번 명세에 추가하지 않는다.

## 3. 잔고 조회

`GET /api/me/account/balance` — 요청 본문 없음.

| 쿼리 | 타입 | 필수 | 규칙 |
|---|---|---|---|
| `cursor` | string | 아니요 | 첫 페이지는 생략. 다음 페이지는 직전 응답의 `nextCursor`를 URL 인코딩하여 전달 |

`cursor`는 1절의 공통 커서 정책을 따른다. `page`, `size`는 제공하지 않는다.

키움 요청은 `qry_tp="1"`, `dmst_stex_tp="KRX"`다. 합산을 거래소 통합으로 해석하지 않는다.

| 응답 필드 | 타입 | 의미·키움 필드 |
|---|---|---|
| `summary` | object | 계좌 요약 |
| `summary.totalPurchaseAmount` | number? | 총매입금액 · `tot_pur_amt` |
| `summary.totalEvaluationAmount` | number? | 총평가금액 · `tot_evlt_amt` |
| `summary.totalEvaluationProfitLoss` | number? | 총평가손익 · `tot_evlt_pl` |
| `summary.totalProfitRatePercent` | number? | 총수익률(%) · `tot_prft_rt` |
| `holdings` | array | 보유 종목 · `acnt_evlt_remn_indv_tot` |
| `holdings[].stockCode` | string? | 종목코드 · `stk_cd` |
| `holdings[].stockName` | string? | 종목명 · `stk_nm` |
| `holdings[].holdingQuantity` | integer? | 보유수량 · `rmnd_qty` |
| `holdings[].availableOrderQuantity` | integer? | 매매가능수량 · `trde_able_qty` |
| `holdings[].purchasePrice` | number? | 매입가 · `pur_pric` |
| `holdings[].currentPrice` | number? | 현재가 · `cur_prc` |
| `holdings[].purchaseAmount` | number? | 매입금액 · `pur_amt` |
| `holdings[].evaluationAmount` | number? | 평가금액 · `evlt_amt` |
| `holdings[].evaluationProfitLoss` | number? | 평가손익 · `evltv_prft` |
| `holdings[].profitRatePercent` | number? | 수익률(%) · `prft_rt` |
| `hasMore` | boolean | 후속 페이지 존재 여부 |
| `nextCursor` | string? | 키움 `next-key` 원문. 마지막 페이지는 `null` |
| `queriedAt` | datetime | 서버의 해당 페이지 조회 완료 시각 |

총평가금액은 현금 포함 총자산이 아니다. 매매가능수량은 조회 시점의 참고값이며 매도 접수를 보장하지 않는다.

- 서비스 요청마다 해당 키움 페이지를 한 번 조회한다. 자동 전체 수집·재분할·정렬·중복 제거를 하지 않고 키움의 목록 순서를 유지한다. `holdings`는 해당 페이지의 보유 종목이며, 한 응답이 전체 보유 종목을 포함한다고 보장하지 않는다.
- 다음 페이지에도 `qry_tp="1"`, `dmst_stex_tp="KRX"`를 유지하고, 1절의 공통 커서 정책을 적용한다.
- `summary`는 해당 키움 응답에서 받은 계좌 요약이다. 페이지 간 합산하거나 이전 페이지 값으로 대체하지 않으며, 후속 페이지에서 누락된 값도 `null`로 반환한다.
- 페이지 최대 건수, 후속 페이지의 요약 반환 방식과 페이지 사이 일관성·스냅샷 보장은 **명세에 없음**. `totalCount`와 페이지 크기는 제공하지 않는다. 실제 페이지 분할·후속 요약 반환은 모의투자 검증 대상으로 남긴다.
- 각 페이지 호출에 [국내 모의투자 호출 정책](../design/2026-12-03-kiwoom-infra-design.md#국내-모의투자-호출-정책)을 적용한다.

## 4. 예수금 조회

`GET /api/me/account/deposit` — 요청 본문·조회 파라미터 없음.

키움 요청은 일반조회 `qry_tp="2"`다.

| 응답 필드 | 타입 | 의미·키움 필드 |
|---|---|---|
| `depositAmount` | number? | 예수금 · `entr` |
| `availableOrderAmount` | number? | 주문가능금액 · `ord_alow_amt` |
| `estimatedDepositD1` | number? | D+1 추정예수금 · `d1_entra` |
| `estimatedDepositD2` | number? | D+2 추정예수금 · `d2_entra` |
| `queriedAt` | datetime | 서버 조회 완료 시각 |

```json
{
  "success": true,
  "data": {
    "depositAmount": 1000000,
    "availableOrderAmount": 850000,
    "estimatedDepositD1": null,
    "estimatedDepositD2": 900000,
    "queriedAt": "2026-12-13T00:00:00Z"
  },
  "error": null
}
```

예수금과 주문가능금액을 동일시하지 않는다. 종목별 확정 매수가능수량을 이 값으로 보장하지 않는다. 선정 필드가 일반조회에서 실제로 반환되는 방식은 모의투자 검증 대상으로 남긴다.

## 5. 미체결·체결 조회

두 API는 같은 쿼리 파라미터와 페이지 구조를 사용한다.

| 쿼리 | 타입 | 필수 | 규칙 |
|---|---|---|---|
| `stockCode` | string | 아니요 | 생략 시 전체 종목. 지정 시 6자리 종목코드 |
| `side` | string | 아니요 | `ALL`, `BUY`, `SELL`. 생략 시 `ALL` |
| `cursor` | string | 아니요 | 첫 페이지는 생략. 다음 페이지는 직전 응답의 `nextCursor`를 URL 인코딩하여 전달 |

빈 필터·빈 커서, 허용하지 않는 `side`는 `400 INVALID_INPUT`이다. `page`, `size`, 날짜 범위, 특정 주문번호 필터는 제공하지 않는다.

### 필터와 페이지 매핑

| 조건 | 미체결 `ka10075` | 체결 `ka10076` |
|---|---|---|
| 전체 종목 | `all_stk_tp="0"` | `qry_tp="0"` |
| 종목 지정 | `all_stk_tp="1"`, `stk_cd` | `qry_tp="1"`, `stk_cd` |
| 전체 / 매도 / 매수 | `trde_tp="0" / "1" / "2"` | `sell_tp="0" / "1" / "2"` |
| 거래소 | `stex_tp="1"` | `stex_tp="1"` |

- 서비스 요청마다 해당 키움 페이지를 한 번 조회한다. 자동 전체 수집·재분할·정렬·중복 제거를 하지 않고 키움의 목록 순서를 유지한다.
- 연속조회 헤더·`hasMore`·`nextCursor`와 커서 전달·검증·오류 처리는 1절의 공통 커서 정책을 따른다. 다음 페이지에도 같은 종목·매수/매도·KRX 조건을 전달한다.
- 페이지 최대 건수, 페이지 사이 일관성·스냅샷 보장, 키움 커서 유효기간은 **명세에 없음**. `totalCount`와 페이지 크기를 제공하지 않는다.
- 각 페이지 호출에 [국내 모의투자 호출 정책](../design/2026-12-03-kiwoom-infra-design.md#국내-모의투자-호출-정책)을 적용한다.

### 공통 응답 구조

| 응답 필드 | 타입 | 의미 |
|---|---|---|
| `items` | array | 해당 페이지 내역. 정상 빈 결과는 `[]` |
| `hasMore` | boolean | 후속 페이지 존재 여부 |
| `nextCursor` | string? | 키움 `next-key` 원문. 마지막 페이지는 `null` |

### 미체결 항목

`GET /api/me/orders/unfilled?stockCode=005930&side=BUY`

키움 `oso` 배열의 항목을 다음과 같이 제공한다.

| `items[]` 필드 | 타입 | 의미·키움 필드 |
|---|---|---|
| `orderNumber` | string? | 주문번호 · `ord_no` |
| `originalOrderNumber` | string? | 원주문번호 · `orig_ord_no`. 원주문이 없다는 `0000000`은 `null`로 변환 |
| `stockCode` | string? | 종목코드 · `stk_cd` |
| `stockName` | string? | 종목명 · `stk_nm` |
| `side` | string? | `io_tp_nm`에서 매수 `BUY`, 매도 `SELL`로 변환. 알 수 없는 비어 있지 않은 값은 `UNKNOWN` |
| `orderCategory` | string? | 주문구분 · `io_tp_nm`의 색상용 선행 `+`/`-` 제거. 예: `매수정정` |
| `orderTypeLabel` | string? | 매매구분 · `trde_tp`. 예: `보통`, `시장가` |
| `orderStatusLabel` | string? | 주문상태 · `ord_stt`. 예: `접수` |
| `orderQuantity` | integer? | 주문수량 · `ord_qty` |
| `orderPrice` | number? | 주문가격 · `ord_pric` |
| `remainingQuantity` | integer? | 미체결수량 · `oso_qty` |
| `cumulativeFilledAmount` | number? | 체결누계금액 · `cntr_tot_amt` |
| `orderedTime` | string? | 주문시간 `HHmmss` · `tm` |

### 체결 항목

`GET /api/me/orders/executions?side=SELL`

키움 `cntr` 배열의 항목을 제공한다. 위 표의 `orderNumber`, `originalOrderNumber`, `stockCode`, `stockName`, `side`, `orderCategory`, `orderTypeLabel`, `orderStatusLabel`, `orderQuantity`, `orderPrice`, `remainingQuantity`를 동일한 키움 필드에서 변환하고 아래 필드를 추가한다. `cumulativeFilledAmount`는 체결 항목에 포함하지 않는다.

| 추가 `items[]` 필드 | 타입 | 의미·키움 필드 |
|---|---|---|
| `filledPrice` | number? | 체결가 · `cntr_pric` |
| `filledQuantity` | integer? | 체결량 · `cntr_qty` |
| `orderedTime` | string? | 주문시간 `HHmmss` · `ord_tm` |

`filledQuantity`를 개별 체결 이벤트 수량이나 누적 체결량이라고 추가로 단정하지 않는다. 정확한 집계 의미는 **명세에 없음**. 체결 내역에 별도 체결 ID·체결 일시를 만들어내지 않으며 `orderedTime`을 체결시각으로 표시하지 않는다. 날짜·시간대 보충 규칙도 **명세에 없음**.

두 조회의 상태·구분 라벨은 키움의 해당 본문 필드 값이며 허용값 전체를 닫힌 열거형으로 보장하지 않는다. 주문 로그 상태 및 SSE `order-update.status`와 구분한다. 신규 제출의 지원 유형이 지정가·시장가라는 이유로 조회 결과의 다른 유형을 누락시키지 않는다.

마지막 페이지 예시:

```json
{
  "success": true,
  "data": {
    "items": [],
    "hasMore": false,
    "nextCursor": null
  },
  "error": null
}
```

## 6. 매수·매도

`POST /api/me/orders/buy`와 `POST /api/me/orders/sell`의 본문은 같다. 매수·매도는 경로로 구분하고 본문에 `side`를 받지 않는다.

| 본문 필드 | 타입 | 필수 | 규칙·키움 매핑 |
|---|---|---|---|
| `stockCode` | string | 예 | 6자리 종목코드 → `stk_cd` |
| `orderType` | string | 예 | `LIMIT` → `trde_tp="0"`, `MARKET` → `trde_tp="3"` |
| `quantity` | integer | 예 | 1 이상 → `ord_qty` 숫자 문자열 |
| `price` | integer | 조건부 | `LIMIT`이면 1 이상 필수 → `ord_uv`. `MARKET`이면 필드 생략 |

시장가에 `price` 키가 있으면 `null`·0도 `400 INVALID_INPUT`으로 거절하는 계약을 제안한다. 키움에는 시장가 `ord_uv=""`를 전달한다. 거래소는 `dmst_stex_tp="KRX"`로 고정하고 조건단가는 전달하지 않는다. 현재가로 시장가 체결을 보장하지 않는다.

지정가 매수 본문:

```json
{"stockCode":"005930","orderType":"LIMIT","quantity":10,"price":65000}
```

시장가 매도 본문:

```json
{"stockCode":"005930","orderType":"MARKET","quantity":3}
```

## 7. 정정·취소

경로의 `originalOrderNumber`는 처리 대상 원주문번호이며 키움 `orig_ord_no`로 전달한다. 본문에 같은 번호를 중복해서 받지 않는다. 지정가 주문의 가격 정정만 지원하고 주문 유형 변경은 받지 않는다.

| 본문 필드 | 정정 | 취소 | 규칙 |
|---|---|---|---|
| `stockCode` | 필수 string | 필수 string | 6자리 종목코드 → `stk_cd` |
| `quantity` | 필수 integer | 필수 integer | 0 이상. 정정 `mdfy_qty`, 취소 `cncl_qty` |
| `price` | 필수 integer | 없음 | 1 이상. 정정 `mdfy_uv` |

- `quantity=0`은 미체결 잔량 전부다. 조회한 잔량으로 치환하지 않고 키움에 `"0"`을 전달한다. 양수는 해당 수량을 대상으로 한다.
- 음수·소수·누락·`null` 수량은 `400 INVALID_INPUT`이다. 신규 매수·매도에는 0을 허용하지 않는다.
- 정정·취소도 `dmst_stex_tp="KRX"`를 전달한다. 취소는 가격·주문 유형을 받지 않는다.
- 정정 지원 유형 확인 방식은 구현에서 구체화한다. 다른 회원·계좌 주문번호에 대한 전용 소유 대조·사전 미체결 조회·전용 오류 코드는 요구사항에 따라 유보한다. 회원 자격증명 선택과 일반 오류 처리는 적용한다.

`POST /api/me/orders/0000139/corrections` 본문:

```json
{"stockCode":"005930","quantity":0,"price":66000}
```

`POST /api/me/orders/0000139/cancellations` 본문:

```json
{"stockCode":"005930","quantity":0}
```

## 8. 주문 접수 응답

매수·매도·정정·취소에 같은 성공 구조를 사용한다.

| 응답 필드 | 타입 | 의미 |
|---|---|---|
| `orderNumber` | string | 키움 성공 응답의 `ord_no`. 정정·취소는 새 주문번호 |
| `status` | string | `ACCEPTED` 고정. 해당 요청의 접수 확인 |

```json
{
  "success": true,
  "data": {"orderNumber":"0000140","status":"ACCEPTED"},
  "error": null
}
```

키움 `return_code=0`과 유효한 주문번호로 접수를 확인한다. 성공 코드라도 주문번호가 없거나 판독할 수 없으면 `ACCEPTED`로 단정하지 않고 `502 ORDER_RESULT_UNKNOWN`으로 처리한다. 응답 주문번호의 고정 자릿수는 원본 필드 설명과 일부 예제가 다르므로 임의 보정하지 않는다.

정정·취소의 대상 원주문번호는 요청 내용에, 새 주문번호는 주문 로그 결과에 저장한다. 응답에 요청 수량을 실제 정정·취소 완료 수량으로 되돌려주지 않는다. 후속 미체결·체결 조회로 처리 내역을 확인한다.

## 9. 멱등성 및 결과 미확인

`Idempotency-Key`는 클라이언트가 생성한 UUID다. 최초 제출과 같은 요청의 재제출은 같은 키, 의도적인 새 주문은 새 키를 사용한다. 서버 HTTP 요청 ID와 다르며 키움에 멱등성 헤더로 전달하지 않는다.

요청 내용 비교 대상은 명령 종류(`BUY`, `SELL`, `CORRECT`, `CANCEL`), 종목, 수량, 적용 가격·주문 유형, 정정·취소 경로의 대상 원주문번호다. JSON 필드 순서·공백과 CSRF 토큰·HTTP 요청 ID는 비교 대상이 아니다. 같은 회원의 네 명령 전체에서 하나의 키 공간을 사용하므로 매수 키를 취소에 재사용해도 충돌이다.

| 같은 회원·키의 상태 | HTTP·응답 | 키움 전송 |
|---|---|---|
| 키 누락·UUID 형식 오류 | `400 INVALID_INPUT` | 없음 |
| 요청 내용 불일치 | `409 IDEMPOTENCY_KEY_CONFLICT` | 없음 |
| 최초 유효 요청 | 처리 결과 반환 | 최초 처리 권한을 얻은 요청만 전송 |
| `PROCESSING` | `409 ORDER_PROCESSING` | 중복 전송 없음 |
| `ACCEPTED` | 저장 결과로 `200` 접수 응답 재구성 | 없음 |
| `REJECTED` | 저장된 서비스 오류 코드로 거절 응답 재구성 | 없음 |
| `UNKNOWN` | `502 ORDER_RESULT_UNKNOWN` | 없음 |
| `NOT_SENT` | 하나의 요청만 재시도 권한을 얻어 결과 반환 | 재시도 허용 |

- 입력 오류는 주문 로그 생성 전에 거절한다. 유효 요청은 `(member_id, idempotency_key)` 고유 제약으로 로그를 저장·커밋한 뒤 외부 호출한다.
- 같은 내용이라도 새 키면 별개 주문이다. 명확한 거절 후 새 주문을 의도하면 새 키를 사용한다. 결과 미확인 시 새 키로 바로 재제출하지 말고 주문 내역을 확인한다.
- 토큰 발급 실패·대기 중 중단·연결 해제 등은 주문 미전송이 확실할 때만 `NOT_SENT`다. 전송 여부가 불명확하면 `UNKNOWN`이다. HTTP 오류 코드만으로 재시도 가능 여부를 판단하지 않고 같은 키를 유지한다.
- `PROCESSING`은 `processingStartedAt`부터 1분이 지나면 `UNKNOWN`으로 전환한다. 최초 처리와 `NOT_SENT`의 실제 재시도 때만 처리 시작 시각을 설정·갱신한다. 중복 요청은 시간을 연장하지 않는다.
- 1분 경과는 원래 호출 중단·실패 확정·재전송 허용 기준이 아니다. 원래 호출의 확정 응답이 늦게 도착하면 `UNKNOWN`을 `ACCEPTED` 또는 `REJECTED`로 갱신할 수 있어 이후 같은 키의 응답이 바뀔 수 있다.
- 키는 무기한 보관한다. 재시도에도 기존 로그 행·최초 HTTP 요청 ID·생성 시각을 보존한다. 응답은 저장 결과로 재구성하므로 최초 JSON의 바이트 단위 복제는 보장하지 않는다.
- 주문 결과가 불명확한 타임아웃·통신 오류에서 자동으로 주문을 재전송하지 않는다. 조회의 재시도와 주문 전송 재시도를 구분한다.

결과 미확인 응답:

```json
{
  "success": false,
  "data": null,
  "error": {
    "code": "ORDER_RESULT_UNKNOWN",
    "message": "주문 결과를 확인하지 못했습니다. 주문이 접수되었을 수 있으니 주문 내역을 확인해 주세요."
  }
}
```

## 10. 오류 계약

아래 신규 코드는 구현 시 `ErrorCode`와 [공통 오류 표](api-spec.md)에 함께 추가한다. 이 문서 작성 단계에서는 런타임 코드를 변경하지 않는다.

| HTTP | code | 적용·기본 메시지 |
|---|---|---|
| 400 | `INVALID_INPUT` | 입력·커서·UUID 오류. 잘못된 요청입니다. |
| 401 | `AUTH_REQUIRED` | 로그인이 필요합니다. |
| 403 | `CSRF_INVALID` | 보안 확인을 갱신한 뒤 다시 제출해 주세요. |
| 403 | `KIWOOM_CONNECTION_REQUIRED` | 키움 모의투자 계좌를 연결해 주세요. |
| 400 | `KIWOOM_CREDENTIAL_INVALID` | 키움 자격증명을 다시 등록해 주세요. |
| 403 | `KIWOOM_IP_UNREGISTERED` | 키움에 서버 IP를 등록해 주세요. |
| 429 | `KIWOOM_RATE_LIMIT` | 잠시 후 다시 시도해 주세요. |
| 502 | `KIWOOM_UPSTREAM_ERROR` | 조회 실패·응답 숫자 형식 오류·연속조회 응답 오류 등. 키움 요청을 처리할 수 없습니다. |
| 409 | `IDEMPOTENCY_KEY_CONFLICT` (신규) | 같은 요청 키에 다른 주문 내용이 사용되었습니다. |
| 409 | `ORDER_PROCESSING` (신규) | 주문을 처리 중입니다. 잠시 후 같은 요청 키로 확인해 주세요. |
| 502 | `ORDER_RESULT_UNKNOWN` (신규) | 위 결과 미확인 응답의 안내 문구 |
| 422 | `ORDER_REJECTED` (신규 제안) | 유효한 키움 응답으로 확인된 주문 거절 중 기존 오류로 분류하지 못한 경우. 주문이 거절되었습니다. 주문 내용을 확인해 주세요. |
| 500 | `INTERNAL_ERROR` | 저장 실패 등 예상하지 못한 서버 오류. 서버 오류가 발생했습니다. |

`ORDER_REJECTED`와 HTTP 422는 요구사항에서 확정한 키움 코드가 아니라 서비스 계약 제안이다. 구체적인 키움 응답의 거절 판정·기존 오류 매핑은 원본과 모의 응답으로 검증한다. 인증·한도·종목 오류가 명확한 경우 기존 서비스 오류 코드를 사용할 수 있다. 비정상 HTTP 응답·읽기 실패 등으로 주문 결과를 확정할 수 없는 경우에는 일반 거절이나 조회용 `KIWOOM_UPSTREAM_ERROR`로 단정하지 않고 `ORDER_RESULT_UNKNOWN`을 적용한다.

## 11. 구현 전 확정·검증 사항

- 잔고의 실제 페이지 분할·후속 요약 반환을 모의투자로 확인하고, 각 응답의 요약을 합산·대체하지 않는지 검증한다.
- 신규 경로·필드·HTTP 422 거절 계약과 요청 상한, 시장가 `price` 존재 검증을 리뷰하고 DTO·Swagger에 반영한다.
- 잔고·미체결·체결의 `next-key` 원문이 URL 인코딩·디코딩 후에도 동일하게 전달되는지 검증한다. 빈 커서·잘못된 연속조회 응답·키움 거절을 계약대로 처리하고 첫 페이지로 자동 대체하지 않는지 검증한다.
- 선정 숫자·종목코드·누락·부호 변환, 일반조회 예수금 필드 반환 및 미체결·체결 라벨·시간 형식을 모의 응답으로 검증한다.
- 첫·중간·마지막 페이지, 필터 유지, 자동 전체 수집 없음, 다음 페이지별 호출 제한을 검증한다.
- 지정가·시장가·정정·취소 매핑과 수량 0의 문자열 전달, 입력 오류, 성공·명확한 거절·전송 전 실패·결과 미확인을 검증한다.
- 동시 중복·동시 `NOT_SENT` 재시도, 내용 충돌, 최초 요청 정보 보존, 1분 전후·이전 처리의 시간 초과 판정·늦은 확정 응답을 검증한다. 상태 전환 실행 방식은 구현 시 정한다.
- 인증·CSRF 및 서로 다른 `Identity`의 회원 자격증명 격리를 검증한다.

주문 로그의 저장 항목·상태 전환은 [요구사항 12절](../design/2026-12-08-account-order-requirements-design.md#12-주문-로그-저장)을 따른다. 키 보관 정책 변경, 클라이언트 화면 이탈 시 키 수명 관리, 타 계좌 주문 소유 검증은 이번 명세에서 확장하지 않는다. 실제 계좌 조회·주문 검증은 모의투자에서 별도로 수행하고 결과를 기록한다.
