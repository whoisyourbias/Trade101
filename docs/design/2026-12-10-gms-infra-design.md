# SSAFY GMS 연동(infra/gms) 구조 설계

작성일: 2026-12-10 · 이슈: [#87](https://github.com/whoisyourbias/Trade101/issues/87)

## 의도

후속 AI 기능이 GMS 인증, 요청 전송, 응답 해석, 오류 처리를 다시 만들지 않도록 공통 텍스트 생성 클라이언트를 둔다.
첫 범위는 모델 1종의 비스트리밍 텍스트 생성이다.

## 근거

- SSAFY GMS 빠른 시작 안내 (2026-12-10 확인)
  - GMS는 원 공급자 요청 형식을 그대로 중계하며, 엔드포인트만 GMS 주소 뒤에 원래 호스트와 경로를 붙인 형태로 바꾼다.
  - GMS 접속 주소는 저장소에 기록하지 않고 `GMS_BASE_URL`로 실행 환경에서 주입한다.
  - OpenAI 모델은 `Authorization: Bearer <GMS 키>`를 쓴다.
  - 키는 팀 단위로 발급되고 크레딧과 만료일이 있다. 클라이언트 코드에 하드코딩하지 않는다.
- OpenAI Responses API 규격 (요청·응답 형식, 401·429 오류)
- 안내에 없는 동작은 "안내에 없음"으로 표시한다.

## 비목표

채팅 화면, 사용자 대상 API, 대화 저장, 스트리밍, 도구 호출, 임베딩, 잔여 크레딧 조회. 각 기능 이슈에서 다룬다.

## 패키지 구조

```
infra/gms/
├── config/   GmsProperties(trade101.gms 바인딩·형식 검증), GmsConfig(gmsHttpClient 빈)
├── client/   GmsTextClient(공개 호출 계약), GmsResponsesParser(응답 해석)
└── error/    GmsFailureType, GmsException
```

- 도메인은 `infra/gms`를 import하지 않는다. 후속 기능은 자기 도메인 `gateway`에 인터페이스를 두고
  `infra/gms/adapter`에서 `GmsTextClient`를 감싸 구현한다. 사용자 응답용 `ErrorCode`도 그 이슈에서 추가한다.

## 호출 흐름

`GmsTextClient.generate(input)`

1. 설정 확인: 접속 주소·키·모델 중 하나라도 비면 `CONFIGURATION_MISSING` (접속 주소에는 기본값이 없다)
2. 입력 확인: `null`·공백뿐이면 `INVALID_INPUT`, 코드 포인트 수가 상한(기본 4,000)을 넘으면 `INPUT_TOO_LONG`
3. `POST {base-url}/responses`, 본문 `{"model", "input", "store": false}` 1회 전송
4. 상태 코드 분류, 2xx면 응답 해석

1~2에서 끝나면 외부 요청은 0건, 그 외에는 정확히 1건이다.

## 실패 분류

| 상황 | 실패 유형 | 근거 |
|---|---|---|
| HTTP 401, 403 (키 만료 포함) | `AUTHENTICATION_FAILED` | OpenAI 규격. GMS 키 만료 응답은 안내에 없음 |
| HTTP 402, 429 (크레딧 소진 포함) | `RATE_LIMITED` | OpenAI 규격. GMS 크레딧 소진 응답은 안내에 없음 |
| 전체 제한 시간 또는 연결 제한 시간 초과 | `TIMEOUT` | |
| 5xx, 그 밖의 4xx, 연결 거부 | `PROVIDER_FAILURE` | 400·404(잘못된 모델명 등)도 여기에 포함되며 로그의 상태 코드로 구분한다 |
| 2xx인데 `status`≠`completed`, 해석 불가, 텍스트 없음·공백 | `INVALID_RESPONSE` | |

GMS 실연동에서 관찰한 상태 코드는 아래 "실연동 관찰" 절에 확인일과 함께 기록한다.
관찰값이 위 표와 다르면 분류와 테스트를 함께 바꾼다.

## 응답 해석

`output[]`에는 추론·도구 항목이 섞일 수 있으므로 `type: "message"` 항목의 `type: "output_text"` 텍스트만
순서대로 이어 붙인다. `refusal` 콘텐츠는 생성 텍스트로 보지 않는다.

## 결정과 이유

- **재시도 없음**: 재시도마다 팀 공용 크레딧이 소모되고, 재시도 여부와 사용자 안내는 기능마다 다르다.
  공통 연동은 실패 유형만 정확히 돌려주고 재시도는 소비 기능이 정한다.
- **요청 제한 시간 = 전체 대기 시간(기본 30초)**: 연결부터 본문 수신까지를 하나의 기한으로 묶는다.
  `HttpClient.sendAsync` 결과를 기한 안에서만 기다리고, 넘으면 취소한다. 연결 대기는 그 안에서 최대 5초다.
  `RestClient`의 읽기 제한 시간은 본문 수신까지 적용된다는 근거가 없고 연결 대기와 합산되어 제외했다.
- **입력 상한 4,000자(코드 포인트)**: 실수로 긴 텍스트를 보내 크레딧을 소모하는 것을 GMS 호출 전에 막는다.
  한글 완성형은 1자로 세며, 결합 문자·이모지 조합은 화면 글자 수보다 크게 셀 수 있다.
- **키 누락은 기동 허용, 잘못된 값은 기동 실패**: GMS는 선택 기능이라 키 없이도 기존 기능이 동작해야 한다.
  반면 HTTPS가 아닌 주소, 0 이하의 제한 시간·상한은 오설정이므로 기동 시 드러낸다. 키움 설정과 다른 점이다.
- **`store: false`**: 공급자 측에 입력과 응답이 저장되지 않게 한다. GMS가 이 값을 그대로 전달하는지는 안내에 없다.

## 비밀값·입력 원문 보호

- `GmsProperties.toString()`은 내용을 가리고 키는 `@JsonIgnore`한다.
- 로그는 실패 시 `WARN`(유형, 상태 코드, 소요 시간, 모델), 성공 시 `DEBUG`(소요 시간, 모델)만 남긴다.
- `GmsException` 메시지는 유형과 상태 코드만 담는다. 원인으로는 시간 초과·I/O 예외만 연결하고,
  응답 본문을 담을 수 있는 예외는 연결하지 않는다. 오류 응답 본문은 해석하지 않는다.

## 검증

- 자동 테스트: `./gradlew test`에서 MockWebServer로 정상·입력·설정·상태 코드·시간 초과·비정상 응답과
  로그·예외 비노출을 확인한다.
- 실연동: `gms-live` 태그 테스트를 `TRADE101_GMS_LIVE_VERIFY=1 ./gradlew gmsLiveVerification`으로만 실행한다.
  절차는 [로컬 실행 가이드](../setup/local.md#gms-설정)를 따른다.

## 실연동 관찰

| 항목 | 결과 | 확인일 |
|---|---|---|
| `gpt-6-luna` 텍스트 생성 | 로컬 macOS에서 `gmsLiveVerification`으로 실제 SSAFY GMS에 요청해 비민감 텍스트 1건 생성 성공 | 2026-12-11 16:18 KST |
| 잘못된 키의 상태 코드 | 동일한 경로에 잘못된 키로 요청 1건 전송. HTTP 401, `AUTHENTICATION_FAILED` | 2026-12-11 16:19 KST |
| `text-embedding-3-small` 임베딩 | `{GMS_BASE_URL}/embeddings`에 비민감 문장 1건 요청. HTTP 200, 1536차원, 23토큰. `GmsTextClient`의 범위 밖이며 [AI 튜터 설계](2026-12-19-ai-tutor-design.md) #154에서 연동한다 | 2026-12-19 21:52 KST |
| `instructions`·`text.format`(`json_schema`) | `/responses`에 비민감 문장으로 케이스당 1건 요청. 모두 HTTP 200, 지시문 반영과 스키마대로의 JSON 출력 확인. 상세는 [GMS 구조화 응답 확장 설계](2026-12-22-gms-structured-response-design.md#실연동-관찰) | 2026-12-22 |
| 크레딧 소진·키 만료 상태 코드 | 안내에 없음, 미관찰 | - |
| `store` 전달 여부 | 안내에 없음 | - |

`GMS_BASE_URL`은 OpenAI 프록시 경로의 `/v1`까지만 지정한다. `GmsTextClient`가 호출 시 `/responses`를 붙인다.
