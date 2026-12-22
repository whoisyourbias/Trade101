# GMS 구조화 응답 확장 설계

작성일: 2026-12-22 · 이슈: [#167](https://github.com/whoisyourbias/Trade101/issues/167) · 기반 설계: [GMS 연동 구조 설계](2026-12-10-gms-infra-design.md)

## 의도

AI 학습 리포트(#167)가 GMS에서 고정 규칙과 회원별 학습 데이터를 나눠 보내고, 정해진 JSON 형식의 응답을 받도록 기존 `GmsTextClient`를 확장한다.
리포트 입력은 개념·문항 원문과 시도 이력을 담아 기존 입력 상한 4,000자를 넘으므로, 기존 기능의 상한은 유지하면서 호출별로 상한을 정할 수 있게 한다.

## 근거

- [GMS 연동 구조 설계](2026-12-10-gms-infra-design.md): GMS는 원 공급자 요청 형식을 그대로 중계한다. 현재 클라이언트는 OpenAI Responses API에 `{"model", "input", "store": false}`만 보낸다.
- OpenAI Responses API 규격: `instructions`(지시문), `text.format`(`json_schema` 구조화 출력) 필드
- GMS가 `instructions`와 `text.format`을 그대로 전달하는지는 안내에 없다. 실연동으로 확인한다([검증](#검증)).

## 비목표

Spring AI 도입, 스트리밍, 재시도, 도구 호출, 대화 이력, 임베딩. 리포트의 입력 데이터 선택과 프롬프트 규칙은 리포트 설계에서 다룬다.

## 결정: Spring AI 대신 `GmsTextClient` 확장

| 기준 | `GmsTextClient` 확장 | Spring AI 도입 |
|---|---|---|
| GMS 연동 | Responses API 경로·인증·`store: false`를 실연동으로 확인함 | 다시 검증해야 한다. OpenAI 모듈의 기본 경로는 Chat Completions API다 |
| 실패 분류 | `GmsFailureType`을 그대로 쓴다 | 프레임워크 예외를 다시 분류해야 한다. 기본 재시도를 끄지 않으면 요청 1건이 여러 번 호출될 수 있다 |
| 제한 시간 | 본문 수신까지 하나의 기한으로 보장한다 | HTTP 클라이언트 설정으로 다시 맞춰야 한다 |
| 구조화 출력 | `text.format`과 Jackson 역직렬화를 직접 구현한다 | 응답→record 변환과 스키마 생성을 제공한다 |
| 의존성 | 추가 없음 | 추가하고 Spring Boot 4.2와 호환되는 버전을 확인해야 한다 |

- #167은 동기 호출 1회, JSON 응답, 실패 시 502만 필요하다. Spring AI의 주된 이점인 구조화 출력은 수십 줄로 구현할 수 있다.
- 반대로 Spring AI로 바꾸면 이미 검증한 연동을 다시 검증해야 하고, 이것이 발표 일정 안에서 가장 큰 위험이다.
- **다시 검토할 시점:** 보류한 #154(RAG 채팅)를 재개할 때 검토한다. 임베딩·검색·대화 이력을 직접 만들어야 하는 시점이라 도입 이점이 가장 크다.

## 공개 계약

```java
// 기존 계약 유지
public String generate(String input)

// 추가
public <T> T generateStructured(GmsStructuredRequest request, Class<T> responseType)
```

`GmsStructuredRequest`

| 필드 | 필수 | 의미 |
|---|---|---|
| `instructions` | 예 | 호출마다 같은 규칙과 출력 지침 |
| `input` | 예 | 호출마다 달라지는 데이터 |
| `schemaName` | 예 | `text.format.name` |
| `jsonSchema` | 예 | `text.format.schema`. 소비 기능이 응답 타입에 맞춰 정의한다 |
| `maxInputLength` | 예 | 이 호출의 입력 상한(코드 포인트). 0 이하이면 `IllegalArgumentException` |

- 클라이언트는 `Class<T>`와 스키마만 받고 소비 기능의 도메인 타입에 의존하지 않는다.
- 기본 상한(`trade101.gms.max-input-length`, 4,000)은 `generate`에만 적용한다. 다른 기능의 안전장치는 바꾸지 않는다.
- 리포트 상한 값은 리포트 기능이 설정으로 정해 요청에 담는다. 이력이 가장 많을 때의 입력 길이를 테스트로 측정한 뒤 여유를 두고 정한다. 예상 범위는 1만 5천~2만 자다.

## 호출 흐름

`generateStructured(request, responseType)`

1. 설정 확인: 기존과 같다. 비어 있으면 `CONFIGURATION_MISSING`
2. 입력 확인: `instructions`나 `input`이 `null`·공백뿐이면 `INVALID_INPUT`. 둘을 합친 코드 포인트 수가 `maxInputLength`를 넘으면 `INPUT_TOO_LONG`
3. `POST {base-url}/responses` 1회 전송

   ```json
   {
     "model": "...",
     "instructions": "...",
     "input": "...",
     "text": { "format": { "type": "json_schema", "name": "...", "strict": true, "schema": { } } },
     "store": false
   }
   ```

4. 상태 코드 분류와 응답 해석은 기존과 같다([GMS 연동 구조 설계](2026-12-10-gms-infra-design.md#응답-해석)).
5. 출력 텍스트를 `responseType`으로 역직렬화한다.

1~2에서 끝나면 외부 요청은 0건이고, 그 밖에는 정확히 1건이다.

## 파싱 책임

| 단계 | 내용 | 맡는 곳 |
|---|---|---|
| 응답 해석 | Responses API 응답에서 출력 텍스트 추출 | 클라이언트 (`GmsResponsesParser`) |
| 역직렬화 | 출력 텍스트 → `responseType` | 클라이언트 |
| 내용 검증 | 필수 문장 존재, 길이 상한, 보정 규칙 | 소비 기능 |

- JSON이 깨진 응답은 "GMS가 쓸 수 없는 응답을 보냈다"는 기존 `INVALID_RESPONSE`와 같은 실패다. 클라이언트가 분류하면 소비 기능은 실패 유형 하나만 처리하면 된다.
- 스키마를 보내는 곳과 응답을 읽는 곳을 같은 계층에 두어 요청 형식과 해석이 어긋나지 않게 한다.
- 길이 상한처럼 기능마다 다른 규칙은 infra가 알 필요가 없으므로 소비 기능이 검증한다.

## 실패 분류 추가

기존 [실패 분류](2026-12-10-gms-infra-design.md#실패-분류)에 아래를 더한다.

| 상황 | 실패 유형 |
|---|---|
| `instructions` 공백 | `INVALID_INPUT` |
| `instructions`+`input` 코드 포인트 수가 `maxInputLength` 초과 | `INPUT_TOO_LONG` |
| 출력 텍스트가 JSON이 아니거나 `responseType`으로 변환되지 않음 | `INVALID_RESPONSE` |
| GMS가 `text.format`을 지원하지 않아 4xx 반환 | `PROVIDER_FAILURE` (기존 규칙). 실연동에서 관찰하면 [대안](#textformat-미지원-시-대안)을 적용한다 |

역직렬화 실패의 원인 예외는 응답 원문을 담을 수 있으므로 `GmsException`에 연결하지 않는다. 로그에도 응답 원문과 입력을 남기지 않는다. 기존 [비밀값·입력 원문 보호](2026-12-10-gms-infra-design.md#비밀값입력-원문-보호) 규칙과 같다.

## 소비 기능과의 경계

[기반 설계](2026-12-10-gms-infra-design.md#패키지-구조)에 따라 도메인은 `infra/gms`를 import하지 않는다.

```
domain/tutor/gateway/   리포트 문장 생성 인터페이스와 도메인 실패 예외
infra/gms/adapter/      인터페이스 구현. generateStructured 호출, GmsException → 도메인 실패 예외로 변환
domain/tutor/service/   생성 결과 내용 검증. 도메인 실패 예외나 검증 실패면 502
```

- 리포트는 `GmsFailureType` 전부를 생성 실패(502)로 처리한다(#167 완료 조건). 실패 유형은 로그로 구분한다.
- 502에 쓸 `ErrorCode` 이름과 메시지는 #167 API 명세에서 정한다.
- 재시도는 하지 않는다. 기존 결정대로 재시도 여부는 소비 기능이 정하며, 리포트는 회원이 다시 요청하는 것으로 대신한다.

## `text.format` 미지원 시 대안

실연동에서 GMS가 `text.format`을 거부하면 `text` 필드를 빼고 보낸다. 스키마는 `instructions` 끝에 JSON 형식 지침으로 붙이고, 역직렬화 전에 출력 앞뒤의 코드 블록 표시(```` ``` ````) 한 겹만 벗긴다. 공개 계약과 실패 분류는 바꾸지 않는다.

## 검증

- 자동 테스트(MockWebServer)
  - 요청 본문에 `instructions`, `input`, `text.format`, `store: false`가 담기는지
  - 상한 경계: 합계가 `maxInputLength`이면 전송하고, 1자 넘으면 외부 요청 0건으로 `INPUT_TOO_LONG`
  - 정상 JSON 역직렬화, 깨진 JSON·필드 타입 불일치 시 `INVALID_RESPONSE`, 예외와 로그에 응답 원문이 없는지
  - 기존 `generate`의 동작과 기본 상한 4,000이 그대로인지
- 실연동(`gmsLiveVerification`): 비민감 입력으로 `instructions`와 `text.format` 요청 1건을 보낸다. 결과는 기반 설계의 [실연동 관찰](2026-12-10-gms-infra-design.md#실연동-관찰) 표에 확인일과 함께 기록한다.

## 미결

| 항목 | 정하는 곳 |
|---|---|
| GMS의 `instructions`·`text.format` 전달 여부 | 실연동 확인 |
| 리포트 입력 상한 값 | 최대 이력 길이 측정 후 #167 |
| 리포트 응답 스키마와 내용 검증 규칙 | #167 리포트 설계 |
| 502 `ErrorCode` 이름·메시지 | #167 API 명세 |
