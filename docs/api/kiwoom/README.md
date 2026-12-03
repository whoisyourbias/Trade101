# 키움증권 API 명세 탐색

- [전체 API 색인](INDEX.md): API명·API ID·경로·호출 제한으로 찾기
- [원본 명세](kiwoom-rest-api-spec.json): 사용자가 제공한 JSON 원본을 바이트 변경 없이 보관

## 에이전트 탐색 순서

1. `INDEX.md`에서 기능 이름을 검색해 API ID를 고릅니다.
2. 아래 명령으로 해당 ID의 원본 객체만 읽습니다. 전체 JSON을 한 번에 컨텍스트에 넣지 않습니다.
3. `requestIo`, `responseIo`, `description`, 예제와 호출 제한을 확인한 후 구현합니다.

저장소 루트에서 실행합니다. `jq`가 필요합니다.

```sh
# 이름으로 후보 찾기
rg -n '토큰|현재가|차트|주문|잔고' docs/api/kiwoom/INDEX.md

# API 하나의 전체 명세 (ID는 대소문자 구분)
jq '.au10001' docs/api/kiwoom/kiwoom-rest-api-spec.json

# 요청/응답 필드만 확인
jq '.ka10001 | {apiId, apiNm, url, requestIo, responseIo}' docs/api/kiwoom/kiwoom-rest-api-spec.json

# 오류 코드
jq '.errorCodeList' docs/api/kiwoom/kiwoom-rest-api-spec.json
```

`jq`가 없다면 Python 표준 라이브러리로 조회할 수 있습니다.

```sh
python3 -c 'import json; d=json.load(open("docs/api/kiwoom/kiwoom-rest-api-spec.json")); print(json.dumps(d["au10001"], ensure_ascii=False, indent=2))'
```

## 원본 구조와 해석

최상위는 API ID → 명세 객체의 매핑입니다. 예외인 `errorCodeList`는 오류 코드 배열입니다.

- `apiId`, `apiNm`: API 식별자와 이름
- `method`, `domain`, `mockDomain`, `url`, `contentType`: 원본의 호출 정보
- `rateLimit`, `description`: 호출 제한과 설명
- `requestIo`, `responseIo`: 필드명(`itemId`), 이름, 타입, 길이, 필수 여부, 설명
- `requestExample`, `responseExample`: 문자열 형태의 예제

같은 URL을 여러 API ID가 공유하므로 URL만으로 API를 선택하지 않습니다. 요청 필드 목록에는 헤더 항목도 포함되어 있으므로 모두 본문으로 보내지 말고 각 설명을 확인합니다.

`/api/websocket` 항목도 포함됩니다. 원본에서 메서드가 `POST`로 표시되어 있더라도 이 값만으로 WebSocket 통신 방식을 추정하지 않습니다. 예제 문자열에는 이스케이프와 JSON 문법 오류가 있을 수 있으므로 실행 가능한 JSON이라고 가정하지 않습니다.

이 파일은 제공받은 시점의 명세이며 공식 버전·최신성은 확인되지 않았습니다. 원본에 없는 규칙은 추측해 보완하지 말고 실제 연동 시 공식 문서로 확인합니다. 원본 교체 시 `INDEX.md`도 함께 갱신합니다.
