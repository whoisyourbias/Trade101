# 에이전트 문서 탐색

## 키움증권 API

키움 API 연동·설계·검토 작업은 먼저 [탐색 가이드](docs/api/kiwoom/README.md)와 [전체 API 색인](docs/api/kiwoom/INDEX.md)을 읽는다.

- `infra/kiwoom` 구현·변경은 [키움 연동 구조 설계](docs/design/2026-12-03-kiwoom-infra-design.md)의 패키지 구조와 책임을 따른다.
- 원본은 `docs/api/kiwoom/kiwoom-rest-api-spec.json`이다. 키움 API·WebSocket의 요청·응답, 오류 코드, 개별 TR 한도는 원본만 근거로 쓴다. 다른 자료와 다르면 원본을 따르고, 원본에 없는 내용은 "명세에 없음"으로 표시한다.
- Trade101이 환경별로 적용하는 운영 상한은 원본의 개별 TR 한도와 구분해 [국내 모의투자 호출 정책](docs/design/2026-12-03-kiwoom-infra-design.md#국내-모의투자-호출-정책)에 기록한다. 정책의 공식 참고 출처, 확인일, 적용 환경, 대상 API 범위를 남기며 원본 명세 값은 그대로 보존한다.
- 색인에서 API ID를 찾은 후 `jq` 또는 Python으로 해당 객체만 읽는다. 2.8MB 원본 전체를 컨텍스트에 넣지 않는다.
- 요청·응답 필드와 필수 여부, 호출 제한은 원본을 근거로 확인한다. ID는 대소문자를 구분한다.
- 최상위 `errorCodeList`는 API가 아니라 오류 코드 배열이다.
- URL 공유, 헤더/본문 구분, WebSocket 항목 및 예제 해석 주의사항은 탐색 가이드를 따른다.
