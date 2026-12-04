# 에이전트 문서 탐색

## 키움증권 API

키움 API 연동·설계·검토 작업은 먼저 [탐색 가이드](docs/api/kiwoom/README.md)와 [전체 API 색인](docs/api/kiwoom/INDEX.md)을 읽는다.

- `infra/kiwoom` 구현·변경은 [키움 연동 구조 설계](docs/design/2026-12-03-kiwoom-infra-design.md)의 패키지 구조와 책임을 따른다.
- 원본은 `docs/api/kiwoom/kiwoom-rest-api-spec.json`이다. 키움 API·WebSocket의 한도·명세·정보는 원본만 근거로 쓴다. Notion 조사 자료 등 다른 자료와 다르면 원본을 따르고, 원본에 없는 내용은 다른 자료로 채우지 말고 "명세에 없음"으로 표시한다.
- 색인에서 API ID를 찾은 후 `jq` 또는 Python으로 해당 객체만 읽는다. 2.8MB 원본 전체를 컨텍스트에 넣지 않는다.
- 요청·응답 필드와 필수 여부, 호출 제한은 원본을 근거로 확인한다. ID는 대소문자를 구분한다.
- 최상위 `errorCodeList`는 API가 아니라 오류 코드 배열이다.
- URL 공유, 헤더/본문 구분, WebSocket 항목 및 예제 해석 주의사항은 탐색 가이드를 따른다.
