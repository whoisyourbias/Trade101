# 키움 연동(infra/kiwoom) 구조 설계

작성일: 2026-12-03

## 의도

계좌·잔고·주문·체결 원장은 우리가 관리하지 않고 키움 모의투자 계좌에 맡긴다.
그러면 백엔드가 하는 일은 대부분 키움 API 호출과 응답 변환이다. `infra/kiwoom`에는 아직 구현 기준이 없으므로
[키움 REST API 명세](../api/kiwoom/README.md)를 근거로 패키지 구조와 책임을 정한다.

## 근거 원칙

키움 API·WebSocket의 요청·응답 명세, 오류 코드, 개별 TR 한도는 **저장소의 명세 원본
(`docs/api/kiwoom/kiwoom-rest-api-spec.json`)만 근거로 쓴다.** Notion 조사 자료 등 다른 자료와 다르면 명세 원본을 따른다.
명세에 없는 내용은 "명세에 없음"으로 표시한다.
Trade101의 환경별 운영 상한은 [국내 모의투자 호출 정책](#국내-모의투자-호출-정책)에 별도로
기록하며, 공식 참고 출처, 확인일, 적용 환경, 대상 API 범위를 함께 남긴다.

## 목표

- 주문·잔고·시세 기능 이슈가 같은 구조 위에서 키움 API를 추가할 수 있게 한다.
- 토큰, 헤더, 연속조회, 호출 제한, 오류 변환은 한 곳에서만 처리한다.
- 키움 응답 형식(문자열 숫자, 부호 접두, FID 키)이 `domain`으로 새지 않게 한다.

## 비목표

- 이 문서에서 구현까지 하지 않는다. 구현은 기능 이슈에서 이 구조를 따라 한다.
- 미국주식(`/api/us/*`), 금현물, ELW, 신용·예약 주문은 다루지 않는다.
- 다중 서버 배포. 이 구조는 백엔드 1대를 전제로 한다. (아래 "제약"의 8010 참고)

## 핵심 전제: 계좌는 앱키에 묶인다

키움 주문(`kt10000`~`kt10003`)과 잔고(`kt00018`) 요청에는 **계좌번호 필드가 없다**.
어느 계좌를 다룰지는 `au10001`로 발급한 접근 토큰, 곧 appkey/secretkey가 정한다.

따라서 회원마다 자기 모의계좌를 쓰려면 **회원별 키움 앱키를 받아야 한다** (방식 A, 확정).

개발 편의를 위한 예외로 `local` 프로파일에서는 모든 로그인 회원에게 서비스 키 쌍을 공급한다. `test`를 포함한 비로컬 환경은 회원별 키 격리를 유지한다. 이 예외는 Trade101의 로컬 개발 정책이며 키움 API 명세의 동작을 뜻하지 않는다.

| 자격증명 | 주인 | 쓰는 곳 |
|---|---|---|
| 서비스 자격증명 | 서버 1개 (`KIWOOM_APP_KEY`, `KIWOOM_SECRET_KEY`) | 초기화면 콘텐츠(정해진 종목의 시세 스냅샷·실시간 구독), 종목 마스터 갱신 배치 |
| 회원 자격증명 | 회원별 (회원이 등록) | 로그인 후 모든 조회·주문: 시세·호가·차트, 잔고·예수금, 주문·미체결·체결, 회원 WebSocket |

- 서비스 키는 초기화면처럼 **우리가 정한 소수 종목**에만 쓴다. 그래서 실시간 등록 한도(200종목)에 닿지 않는다.
- 회원 자격증명은 DB에 암호화해 저장하고 응답·로그에 노출하지 않는다. 저장 테이블과 암호화 방식은 회원 기능 이슈에서 정한다.
- 명세 오류 코드 `8050`("IP가 등록되지 않았습니다. 키움 REST API 홈페이지 > API 사용신청 화면에서 IP를 등록해주세요.")에 따라,
  회원은 키움에서 앱키를 신청할 때 **우리 백엔드 서버의 외부 IP를 등록해야 한다.** 키 등록 화면에서 서버 IP와 함께 안내한다.

## 패키지 구조

```
infra/kiwoom/
├── config/      KiwoomProperties, RestClient 빈
├── auth/        KiwoomCredential, KiwoomCredentialProvider, KiwoomTokenProvider
├── client/      KiwoomRestClient, KiwoomRateLimiter, KiwoomPage
├── api/         키움 URL 그룹별 호출 클래스와 DTO
│   ├── account/ /api/dostk/acnt
│   ├── order/   /api/dostk/ordr
│   ├── stock/   /api/dostk/stkinfo
│   ├── market/  /api/dostk/mrkcond
│   └── chart/   /api/dostk/chart
├── websocket/   KiwoomWebSocketClient, 구독 관리, 실시간 메시지 파서
├── error/       KiwoomException, KiwoomErrorCode
└── adapter/     domain 게이트웨이 구현체 (키움 DTO → 도메인 모델)
```

의존 방향은 `domain → (게이트웨이 인터페이스) ← infra/kiwoom/adapter → api → client → auth` 한 방향이다.
`domain`은 `infra.kiwoom`의 클래스를 import하지 않는다.

### config

- `KiwoomProperties`: `trade101.kiwoom.*`를 바인딩한다. REST base-url, WebSocket url, 서비스 appkey/secretkey.
- 명세의 `domain`(실전)과 `mockDomain`(모의)이 다르므로 URL은 설정으로만 바꾼다. 기본값은 모의투자다.
  - REST: `https://mockapi.kiwoom.com`
  - WebSocket: `wss://mockapi.kiwoom.com:10000/api/websocket`

### auth

- `KiwoomCredential(appKey, secretKey)`: 서비스용과 회원용이 같은 타입이다. `toString()`에 secret을 넣지 않는다.
- `KiwoomCredentialProvider`: 서비스용 조회와 회원 ID 기반 조회를 구분한다. 어댑터에서 사용하며 도메인은 참조하지 않는다.
  - `LocalKiwoomCredentialProvider`는 `@Profile("local")`에서 등록하며 키 등록 없이 모든 실제 회원에게 서비스 키 쌍을 제공한다. 회원별 `MemberScope`와 연결 버전·수명 검사는 유지한다.
  - `MemberKiwoomCredentialProvider`는 `@Profile("!local")`에서 등록하며 회원 연결 DB의 암호화된 키를 읽는다.
  - `MemberKiwoomCredentialPolicy`는 도메인 게이트웨이이며 등록 서비스·자격증명 공급자·회원 WebSocket이 함께 사용한다. 로컬 구현은 서비스 키 중복을 허용하고 기본 구현은 지문을 비교해 거부한다. 암호화·복호화·지문 생성은 `MemberCredentialProtection`에 남긴다.
  - 기존 `EnvironmentKiwoomCredentialProvider`는 고정 회원 ID 기반 테스트 도구로 유지하며 애플리케이션 빈으로 등록하지 않는다.
  - 서비스 키 미설정·공백은 시작 시 실패한다. 비밀값은 문자열 출력·JSON·검증 오류에 포함하지 않는다.
- `KiwoomTokenProvider`
  - `au10001`(접근토큰 발급)로 토큰을 받고 `appKey` 기준으로 캐시한다. 요청 시 유효시간이 60초 이하이면 갱신한다.
  - 같은 appKey에 대한 동시 발급은 한 번으로 합치고 결과를 공유한다. 발급이 실패하면 다음 요청이 다시 발급할 수 있다.
  - `au10002` 폐기 성공, 폐기 응답 `8005`, 응답 시간 초과 시 대상 세대만 캐시에서 제거한다. 시간 초과는 폐기 결과 미확인 오류로 전달한다.
  - 업무 요청에 `8005`가 오면 사용한 세대만 조건부로 무효화한다. 유효한 새 세대를 재사용하거나 발급받아 **한 번만** 다시 호출한다. OAuth 발급·폐기는 이 재호출 경로를 거치지 않는다.

### client

`KiwoomRestClient`가 업무 REST 호출의 공통 경로다. `api/` 클래스는 이 클라이언트만 쓴다.

```java
KiwoomPage post(KiwoomCredential credential, String path, String apiId,
                Object body, Optional<String> nextKey);
```

- **헤더와 본문 분리**: 명세의 `requestIo`에는 헤더 항목(`api-id`, `authorization`, `cont-yn`, `next-key`)이 섞여 있다. 이 네 개는 클라이언트가 헤더로 넣고, 나머지만 본문 DTO에 둔다.
  - `authorization`은 `Bearer <token>` 형식이다.
- **연속조회**: 응답 헤더의 `cont-yn`이 `Y`면 `next-key`를 `KiwoomPage`에 담아 돌려준다. 이때 키가 비어 있으면 응답 형식 오류로 처리한다. 호출자가 다음 키를 넘긴 경우에만 후속 요청 헤더를 설정한다. 최초·후속·재호출은 각각 호출 한도 슬롯을 소비한다.
- **결과 확인**: 응답 본문의 `return_code`가 0이 아니면 `KiwoomException`을 던진다.
- **호출 제한**: `KiwoomRateLimiter`가 명세 `rateLimit` 값을 지킨다. 예: `kt00018` 초당 1회, `kt10000` 초당 5회. 값은 [INDEX.md](../api/kiwoom/INDEX.md)의 "호출 제한"을 옮긴다.
  - 명세는 한도가 앱키·토큰·IP 중 무엇 기준인지, 모의투자 한도가 따로 있는지 밝히지 않는다(명세에 없음). 우선 `(appKey, apiId)` 기준으로 적용한다.
  - 같은 앱키·TR은 HTTP 응답 상태를 받거나 전송이 실패할 때까지 다음 요청의 전송을 대기시킨다. 호출 한도는 그 시점부터 보수적으로 계산하며, 응답 본문 수신은 다른 전송의 대기를 늘리지 않는다. 전송 순서를 기다리는 시간과 슬롯 대기 시간은 하나의 1초 기한에 포함한다.
  - 등록 후보 키의 발급 성공·실패도 같은 앱키·TR 한도를 공유한다. 호출을 처리하거나 기다리는 요청이 없는 버킷은 마지막 전송 시도가 끝난 뒤 한도 창이 지나면 주기적으로 제거한다.
  - 명세의 `1700`(API별), `1701`(전체), `1702`(그룹) 한도 초과 응답이 오면 로그로 남기고 기준을 조정한다.
- **URL만으로 API를 고르지 않는다**: 같은 URL을 여러 API ID가 공유하므로 항상 `apiId`를 함께 넘긴다.

#### 국내 모의투자 호출 정책

국내 모의투자 환경 공통 상한은 원본 명세에 없다. Trade101은 국내 모의투자 REST **업무 TR**에
앱키·TR별 초당 1회의 운영 상한을 두고, 원본의 개별 TR 한도와 비교해 더 낮은 값을 적용한다.
Trade101은 계좌를 대표하는 로컬 키로 앱키를 사용한다. `ka10001`의 원본 한도는 초당 5회이며
실효 한도는 초당 1회다. 테스트에서는 전송 호스트를 로컬 스텁으로 바꿔도 같은 정책을 적용한다.
OAuth 발급·폐기는 원본의 초당 5회를 적용한다.

운영 상한의 참고 근거는 2026-12-04에 확인해 [#39](https://github.com/whoisyourbias/Trade101/issues/39)에
기록한 [키움 공식 포털의 호출 한도](https://openapi.kiwoom.com/intro)다.

### api

경로의 `dostk`는 **국내주식(domestic stock)**이다. 미국주식은 `/api/us/*`로 같은 하위 구성을 가진다.
이 설계는 국내주식만 다루므로 `api/` 하위 패키지는 `/api/dostk/` 아래 분류에 맞춘다.
명세에 약어 설명이 없어 이름은 경로 구성으로 추정한 것이다 ([탐색 가이드](../api/kiwoom/README.md#경로-약어) 참고).

키움 URL 그룹 하나 = 패키지 하나다. 클래스 하나가 그 URL의 API ID 여러 개를 메서드로 가진다.
명세와 1:1로 대응하므로 API ID로 코드를 찾기 쉽다.

| 패키지 | 클래스 | 1차로 쓸 API ID |
|---|---|---|
| `account` | `KiwoomAccountApi` | `kt00018` 계좌평가잔고내역, `kt00001` 예수금상세현황, `ka10075` 미체결, `ka10076` 체결 |
| `order` | `KiwoomOrderApi` | `kt10000` 매수, `kt10001` 매도, `kt10002` 정정, `kt10003` 취소 |
| `stock` | `KiwoomStockApi` | `ka10001` 주식기본정보, `ka10099` 종목정보 리스트, `ka10100` 종목정보 조회 |
| `market` | `KiwoomMarketApi` | `ka10004` 주식호가, `ka10086` 일별주가 |
| `chart` | `KiwoomChartApi` | `ka10081` 일봉, `ka10080` 분봉 |

DTO 규칙:

- 이름은 `Kiwoom` 접두 + 의미로 짓는다 (예: `KiwoomBuyOrderRequest`, `KiwoomBalanceResponse`). 주석에 API ID를 적는다.
  도메인 `dto`의 `XxxRequest`/`XxxResponse`와 헷갈리지 않게 하기 위해서다.
- 필드는 키움 필드명(`stk_cd`, `ord_qty`)을 `@JsonProperty`로 그대로 받는다. 값은 **문자열 그대로** 받는다.
- 응답 숫자는 문자열이다. 숫자 변환과 부호 해석은 `adapter`에서만 한다. 명세에 적힌 형식:
  - 시세 가격(`ka10001` `cur_prc` 등): "부호가 포함된 숫자" (예: `"+181400"`, `"-91200"`).
    `0B` 예제에서 현재가 `10`이 `-20800`, 전일대비 `11`이 `-50`이므로 가격 앞 부호는 등락 방향이다. 가격은 절댓값으로 쓰고 방향은 따로 둔다.
  - `kt00018` 금액·수량: "좌측 0-padding 처리된 부호 포함 15자리 숫자" (예: `"000000017598258"`, `"-00000000196888"`). `BigDecimal`로 읽는다.
  - `kt00018` `stk_cd`: "접두어 1자리 + 종목코드 6자리" (A: 주식, J: ELW, Q: ETN. 예: `A005930`). 시세 종목코드와 맞추려면 접두어를 뗀다.
  - 거래소별 종목코드: KRX `039490`, NXT `039490_NX`, SOR `039490_AL`.
- 명세의 `- stk_cd`처럼 `-`로 시작하는 응답 필드는 리스트 항목이다. 바깥 배열의 키 이름은 `responseExample`로 확인한다.
- 예제 문자열은 JSON 문법이 깨진 경우가 있다 (예: `kt10000` 응답 예제의 쉼표 누락). 예제를 테스트 픽스처로 쓸 때는 고쳐서 쓴다.

### websocket

통신 기반은 [WebSocket 클라이언트 설계 결정](2026-12-05-kiwoom-websocket-client-design.md), 인증·PING은 [LOGIN·PING 설계 결정](2026-12-05-kiwoom-websocket-auth-design.md)을 따른다.
아래 서비스·회원 연결 및 SSE 설명은 후속 통합 방향이며, 이번 통신 기반에서 모두 구현한 내용은 아니다.

REST와 연결 수명이 달라 따로 둔다. 접속 주소는 명세 `mockDomain` 기준 `wss://mockapi.kiwoom.com:10000`, 경로 `/api/websocket`이다.
Vue는 키움에 직접 붙지 않고, 받은 값은 백엔드가 SSE로 브라우저에 보낸다.

- **서비스 연결 (서비스 자격증명, 서버에 1개)**
  - 초기화면에 띄울 종목만 `0B` 주식체결로 `REG`한다. 종목 목록은 서버 설정으로 정한다.
  - 받은 값을 초기화면을 보는 모든 사용자에게 SSE로 나눠 보낸다.
- **회원 연결 (회원 자격증명, 접속 중인 회원별로 1개)**
  - 회원이 보는 종목의 시세(`0B`, 필요하면 `0D` 주식호가잔량)와 계좌 이벤트(`00` 주문체결, `04` 잔고)를 한 연결로 받는다.
  - 계좌 이벤트는 명세 예제처럼 `item`을 빈 문자열로 둔다. 요청에 계좌 필드가 없으므로 이 연결의 토큰이 계좌를 정한다고 본다.
  - 종목 화면에 들어오면 `REG`, 나가면 `REMOVE`한다. 회원이 접속을 끊으면 연결을 닫는다.
  - `00`을 받으면 주문 상태를 갱신하고 해당 회원 SSE로 알린다.
- **등록 한도**: 명세 `rateLimit`은 "실시간 시세 200종목 (국내·미국 합산)"이다. 이 한도가 연결·토큰·앱키 중 무엇 기준인지는 명세에 없다.
  서비스 연결은 초기화면 종목만, 회원 연결은 그 회원이 보는 종목만 등록하므로 어느 기준이어도 정상 사용 범위에서는 닿지 않는다.
- 실시간 수신은 `trnm`이 `REAL`이고 `values`는 `"10"`(현재가), `"11"`(전일대비) 같은 FID 숫자 키다. 키움 FID는 인프라 내부에서만 다룬다.
- #43의 [실시간 응답·내부 이벤트 변환 설계](2026-12-05-kiwoom-realtime-events-design.md)에서는 구조 파싱과 원문 문자열 보존을 WebSocket 응답 모델에, FID 의미 매핑과 값 변환을 어댑터에 모은다. `0B`·`00`·`04`를 내부 이벤트로 변환하며 이벤트 발행·SSE·상태 갱신은 포함하지 않는다.
- `REG`의 `grp_no`, `refresh`는 명세 예제 값(`"1"`)을 따르고, 재연결할 때는 등록 목록을 다시 `REG`한다.
- **명세에 없음**: 연결 직후 인증(LOGIN) 방식, 연결 유지(PING) 방식, 앱키당 동시 연결 수.
  명세에 없는 절차라 이 문서에서 정하지 않는다. 구현 이슈에서 실제 모의투자 서버 동작으로 확인하고, 그 결과와 근거를 이 문서에 추가한다.

### error

- `KiwoomException(code, message, apiId)`: 키움 `return_code`/`return_msg`와 HTTP 오류를 담는다.
- `KiwoomErrorCode`: 명세 최상위 `errorCodeList` 중 처리를 나눠야 하는 코드만 이름을 붙인다.

| 키움 코드 | 뜻 | infra 처리 | 사용자 응답 (`global/error/ErrorCode`) |
|---|---|---|---|
| 8005 | 토큰 무효 | 재발급 후 1회 재시도 | 재시도 실패 시 외부 연동 오류 |
| 8001, 8002 | 앱키/시크릿 검증 실패 | 재시도 안 함 | 회원에게 키 재등록 안내 |
| 8050 | IP 미등록 | 재시도 안 함 | 회원에게 서버 IP 등록 안내 |
| 1700, 1701, 1702 | 호출 한도 초과 | 재시도 안 함 | 잠시 후 다시 시도 |
| 1902, 1903 | 종목 정보 없음 | 재시도 안 함 | 잘못된 입력 |
| 그 외 | | 재시도 안 함 | 외부 연동 오류 (상세는 로그에만) |

키움 메시지를 그대로 클라이언트에 내보내지 않는다. 변환은 `adapter` 또는 도메인 서비스에서 `BusinessException(ErrorCode)`로 한다.
위 표의 사용자 응답 중 지금 `ErrorCode`에 없는 코드(외부 연동 오류, 키 재등록, IP 등록, 한도 초과)는
구현 이슈에서 `ErrorCode`와 [api-spec.md](../api/api-spec.md)의 표에 함께 추가한다.

### adapter

`domain`의 게이트웨이 인터페이스를 구현한다. 키움 DTO를 도메인 모델로 바꾸는 유일한 곳이다.

| 도메인 게이트웨이 | 어댑터 | 쓰는 api |
|---|---|---|
| `domain/account/gateway/AccountGateway` | `KiwoomAccountAdapter` | `account` |
| `domain/order/gateway/OrderGateway` | `KiwoomOrderAdapter` | `order`, `account`(미체결·체결) |
| `domain/stock/gateway/MarketDataGateway` | `KiwoomMarketDataAdapter` | `stock`, `market`, `chart`, `websocket`(시세) |

- 회원 자격증명은 어댑터가 회원 ID로 조회해 `KiwoomCredential`을 만든다. 도메인 서비스는 회원 ID만 넘긴다.
- 서비스 자격증명은 초기화면 콘텐츠와 종목 마스터 배치에서만 쓴다. 로그인한 회원의 조회에 서비스 키를 쓰지 않는다.
- 게이트웨이 메서드는 도메인 언어로 짓는다 (`placeBuyOrder`, `getHoldings`). API ID는 어댑터 안에만 둔다.

## 원장을 맡겼을 때 domain에 남는 것

| 도메인 | 저장하는 것 | 키움에서 가져오는 것 |
|---|---|---|
| `member` | 회원, 암호화한 키움 자격증명 | 없음 |
| `order` | 주문 로그 (회원 ID ↔ 키움 `ord_no`, 요청 내용, 상태) | 주문 결과, 미체결·체결, `00` 이벤트 |
| `account` | 없음 | 잔고(`kt00018`), 예수금(`kt00001`) |
| `portfolio` | 수익률 추이가 필요하면 일별 스냅샷만 | 잔고 조회 결과를 조합 |
| `stock` | 종목 마스터 캐시 (`ka10099`, 하루 1회 갱신. 검색용) | 현재가, 호가, 차트, 실시간 시세 |

`order`에 주문 로그를 두는 이유: 화면에 "내가 넣은 주문"을 보여 주고, `00` 이벤트를 회원 주문과 맞추려면 `ord_no`를 우리가 알고 있어야 한다.

## 제약

- **8010 (토큰을 발급받은 IP와 요청 IP가 다름)**: 토큰 발급과 API 호출은 같은 서버, 같은 출구 IP에서 해야 한다. 서버를 늘리면 토큰 캐시와 출구 IP를 다시 설계해야 한다.
- **8050 (IP 미등록)**: 앱키마다 호출 IP를 등록해야 한다. 회원별 키 방식에서는 회원이 직접 등록하므로, 서버 외부 IP가 바뀌면 모든 회원이 다시 등록해야 한다. 서버 외부 IP를 고정한다.
- **회원 키의 REST 한도를 시세와 주문이 나눠 쓴다**: 실시간 값은 WebSocket으로 받고 같은 API를 REST로 반복 호출하지 않는다. 특히 `kt00018`(초당 1회)은 화면 진입·주문 체결 시에만 호출한다.
- **명세 최신성**: 저장소의 명세는 받은 시점의 사본이다. 원본에 없는 규칙은 추측하지 않는다(위 "근거 원칙").

## 테스트

- `api`·`client`: 키움 서버 대신 `MockRestServiceServer`(또는 WireMock)로 헤더, 연속조회, `return_code` 처리를 확인한다. 픽스처는 명세의 `responseExample`을 고쳐 쓴다.
- `adapter`: 부호 문자열 → 숫자 변환, 리스트 필드 매핑을 단위 테스트한다.
- 실제 모의투자 서버 호출 테스트는 기본 테스트에서 빼고, 키가 있을 때만 따로 실행한다.

## 구현 순서 (제안)

1. `config`, `auth`, `client`, `error` 골격 + `ka10001`(주식기본정보) 하나로 끝까지 연결
2. 회원 자격증명 저장 (member 기능 이슈)
3. `account`, `order` API와 어댑터
4. `websocket` 서비스 연결(초기화면 시세) → SSE
5. `websocket` 회원 연결(회원 시세 + `00`, `04`) → SSE
