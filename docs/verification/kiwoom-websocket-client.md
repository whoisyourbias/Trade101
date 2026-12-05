# KiwoomWebSocketClient 로컬 검증

## 사용
클라이언트는 Spring 빈이나 자동 시작 훅을 등록하지 않는다.
호출자가 HttpClient, URI, Supplier<String> 토큰 공급자, 양수 timeout,
KiwoomWebSocketProtocol, Events를 주입하고 connect()를 호출한다.
현재 브랜치에는 KiwoomProperties, Credential, TokenProvider 구현이 없어
새 토큰 발급·캐시는 추가하지 않았다. 공급자는 추후 기존 공급자로 연결한다.

connect()는 전송 연결 성공, authentication()은 별도 인증 결과다.
register(group, refresh, items, types), remove(group, items, types)는
결과 응답까지 기다리는 CompletionStage를 반환한다. 요청 결과의 식별자는
명세에 없으므로 연결당 한 요청만 허용한다. 동시 요청은 실패한다.
응답 타임아웃 후 연결을 폐기해 지연 응답이 다음 요청으로 연결되지 않게 한다.
클라이언트는 종료 후 재사용하지 않는다. 자동 재접속은 없다.
Events 콜백은 빠르게 반환해야 하며 클라이언트 future를 동기 대기하면 안 된다.
REAL은 FID 변환 없이 상위 계층으로 전달한다.

## 명세 근거
원본 0B requestIo / responseIo / requestExample / responseExample.
REG·REMOVE, grp_no, refresh, data.item/type, return_code와 REAL을 따른다.
그룹 기본 예제는 1, refresh=1이며 remove도 필수 refresh를 포함한다.
숫자 및 문자열 0 결과를 처리한다. 원격 메시지·이유·예외 원인은 진단에 넣지 않는다.
REAL 원문은 업무 이벤트 수신자에게만 전달되므로 수신자도 로그에 기록하지 않아야 한다.
로컬 구현의 메시지 최대 크기 1MiB와 timeout은 키움 한도가 아니다.

## 실험 가설과 미완료 검증
LOGIN 요청(token), LOGIN 결과(return_code), JSON PING echo는 **명세에 없음**.
experimentalLoginPing()은 로컬 테스트 가설이며 실제 키움 검증 결과가 아니다.
실제 서버 인증 방식이 다르면 프로토콜 전략을 교체한다.

점검 종료 후 별도 확인할 항목:
- 실제 모의 서버 접속 및 LOGIN 필드·성공/거절 형식
- JSON PING 내용·주기·echo 여부 및 장시간 연결 유지
- 앱키/토큰당 동시 연결 제약
- REG·REMOVE 실제 응답 형식 및 계좌 이벤트 등록
- 실제 연결 종료 동작

로컬 테스트는 자격증명 없이 MockWebServer와 raw TCP WebSocket 서버를 사용한다.
연결 거절, 인증 거절, 응답 타임아웃, 정상 종료, TCP 비정상 종료,
분할 텍스트, REAL 혼합 수신, REG 성공/REMOVE 실패, 민감 메시지 제거를 확인한다.
