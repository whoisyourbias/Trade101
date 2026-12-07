# KiwoomWebSocketClient 로컬 검증

결정 이유와 실제 수신 미검증 상태는 [설계 결정](../design/2026-12-05-kiwoom-websocket-client-design.md)에 기록한다.

## 사용

호출자가 HttpClient, 접속 URI, KiwoomAuthApi, KiwoomCredential, 양수 timeout, Events를 주입한다.
이미 관리 중인 토큰은 Supplier<AccessToken>으로 공급할 수도 있다.
클라이언트는 자동 접속하지 않으며 HttpClient의 수명은 호출자가 관리한다.
Events 구현체의 작성·주입 책임은 [콜백 구현 책임](../design/2026-12-05-kiwoom-websocket-auth-design.md#events-콜백-구현-책임)을 따른다.

connect() 성공은 handshake 완료다. 이후 비동기로 토큰을 조회하고 LOGIN을 전송한다.
authentication() 성공을 기다린 뒤 구독하며, 현재 상태는 isAuthenticated()로 조회한다.
토큰 REST 발급은 기존 KiwoomAuthApi를 재사용한다. 인증 실패 시 자동 재발급·재시도하지 않는다.

JSON·일반 문자열 PING은 인증 전에도 원본 텍스트 그대로 반환하며 REAL로 전달하지 않는다.
표준 Ping/Pong 제어 프레임은 Java WebSocket 기본 처리에 맡긴다.
공식 근거와 프로젝트의 선택은 [LOGIN·PING 설계 결정](../design/2026-12-05-kiwoom-websocket-auth-design.md)에 기록한다.

register(group, refresh, items, types), remove(group, items, types)는 결과 응답까지
기다리는 CompletionStage를 반환한다. 명세에 요청 식별자가 없어 연결당 한 요청만
대기할 수 있다. 대기 중 추가 요청은 거절한다.
응답 타임아웃 후 연결을 폐기해 지연 응답이 다음 요청에 연결되지 않게 한다.
종료된 클라이언트는 재사용하지 않으며 자동 재접속도 하지 않는다.
인증된 연결은 JSON 문법 오류가 난 텍스트를 건너뛰고 다음 메시지를 수신한다.
구독 응답 기한은 유지하며 인증 전 문법 오류에는 기존 연결 실패 처리를 적용한다.

close()는 정상 종료 프레임을 보내고, 상대 응답이 없으면 timeout 후 소켓을 폐기한다.
대기 요청은 종료 시작 시 실패한다. 원격 종료·통신 오류·타임아웃도 소켓과 타이머를 정리한다.
Events 콜백은 빠르게 반환해야 하며 클라이언트 future를 동기 대기하면 안 된다.
REAL은 FID 변환 없이 상위 계층에 전달한다. 수신자도 원문을 로그에 기록하지 않아야 한다.

## 명세 근거

[원본 명세 탐색 가이드](../api/kiwoom/README.md)의 방식으로 0B와 00 객체를 조회한다.
REG·REMOVE 요청 필드와 결과 코드, REAL 구분은 원본을 따른다.
로컬 구현의 최대 텍스트 길이 1Mi 문자와 timeout은 키움 서버의 한도가 아니다.

## 로컬 테스트 범위

실제 서버·키·시크릿·토큰·계좌 없이 테스트 실행 중 PC 내부에 서버를 띄운다.
가짜 서버에서 수신한 요청 JSON과 클라이언트의 결과·이벤트·자원 정리를 검증한다.

| 테스트 클래스 | 검증 범위 |
|---|---|
| KiwoomWebSocketClientTest | 잘못된 JSON 뒤 REG·REMOVE 정상 응답과 기존 기한 만료, 인증 후 추가 메시지 없이 요청, REG·REMOVE 전체 JSON 비교(여러 종목·타입·빈 종목), 숫자·문자열 성공 코드, 거절과 실패 이벤트, REAL 전후 수신 및 다른 요청 결과 무시, 응답 타임아웃, 연결 거절·핸드셰이크 미완료, 반복 종료, 입력 누락·오류 |
| KiwoomWebSocketLifecycleTest | 분할·연속 JSON 문법 오류 뒤 정상 수신과 유효한 JSON 배열의 구조 오류, REG·REMOVE 및 REAL 분할 수신, 마지막 조각 전 미완료·전달 보류, 원격 정상 종료·TCP 단절 중 대기 요청 정리, 늦은 결과·취소된 타임아웃 무시, 종료 응답 누락 시 강제 정리 |
| KiwoomWebSocketPrivacyTest | 인증 후 잘못된 JSON 뒤 정상 이벤트·응답 처리와 민감정보 비노출, 가짜 키·시크릿·토큰·계좌가 포함된 요청 거절 원문·잘못된 JSON·종료 사유·핸드셰이크 오류에 대한 예외 원인·스택·실패 이벤트·표준 출력 비노출 |
| KiwoomWebSocketAuthenticationTest | 인증 전 JSON 문법 오류의 실패·정리 및 민감정보 비노출, LOGIN 전체 JSON, 기존 토큰 REST 발급 재사용, 연결·인증 결과 분리, 성공·거절·누락 코드·타임아웃, 인증 전 구독 차단, 토큰 조회 지연·오류, 종료 경합·인증 초기화·민감정보 보호 |
| KiwoomRealtimeReceiveTest | 문법 오류 앞뒤 정상 0B·00·04 이벤트의 순서·전달 횟수, 같은 연결의 구독 응답 완료, 정상 REAL 내 항목별 오류 격리 |
| KiwoomWebSocketPingTest | JSON·추가 필드·일반 문자열 원문 유지, 인증 대기 중 echo, REAL 이벤트 미전달, 분할 PING 조립, 표준 Ping/Pong 제어 프레임 구분 |

타이머는 테스트에서 주입해 종료 및 대기 큐 정리를 확인한다.
소켓 종료는 상대 서버의 종료 프레임 수신·단절 관찰로 확인한다.
로컬 테스트 결과는 실제 키움 연동 성공의 증거가 아니다.

## 실제 서버에서 확인할 미완료 항목

원본 JSON에는 LOGIN·JSON PING 형식과 절차가 없다. 사용자 요청에 따라 공식 GitHub 구현을
추가로 확인해 구현했지만, 실제 모의 서버 검증 결과는 아니다.

점검 종료 후 별도 검증할 항목:

- 실제 모의 서버 접속 및 필요한 인증 절차
- 연결 유지 절차와 장시간 연결 유지
- 앱키·토큰당 동시 연결 제약
- REG·REMOVE 실제 응답 및 계좌 이벤트 등록
- 실제 연결 종료 동작
