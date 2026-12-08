# Implementation Plan · 서비스·회원 실시간 연결 및 구독 생명주기

**브랜치** — `feat/46-websocket-subscription-lifecycle`

**작성일** — 2026-12-08

**명세** — [기능 명세](spec.md) · [GitHub #46](https://github.com/whoisyourbias/Trade101/issues/46)

## Summary

공용 키움 WebSocket 1개에서 설정 종목의 시세를 수신해 공용 SSE로 전송한다. 인증된 회원의 SSE가 열리면 회원 키움 연결 1개에 계좌 이벤트와 요청 종목을 구독한다. WebSocket 소유자·연결 세대와 SSE UUID를 확인한 뒤 기존 #43 변환과 #44 SSE 발행기를 거쳐 전달한다. 일시 단절에는 30초를 허용하고, 만료나 로그아웃은 전달을 즉시 차단한 뒤 연결과 구독을 정리한다.

## Technical Context

| 항목 | 계획 |
| --- | --- |
| 언어와 실행 환경 | Java 17, Spring Boot 4.2.0, Spring MVC/Tomcat, Gradle |
| 기존 의존성 | #42 클라이언트, #43 REAL 변환, #44 SSE 레지스트리·발행기, `KiwoomCredentialProvider`와 토큰 공급자 |
| 저장 | 단일 서버 프로세스 메모리의 연결·구독 상태. 서비스 테스트 종목은 서버 설정. DB 스키마 변경 범위 없음 |
| 테스트 | JUnit, MockMvc, 기존 가짜 WebSocket과 임베디드 Tomcat HTTP 지원. 단조 시간·예약 실행을 대체하는 테스트 시계 |
| 성능·동시성 | 서버의 공용 WebSocket 최대 1개, 회원의 WebSocket 최대 1개, 연결당 승인 대기 작업 최대 1개. 늦은 예약 실행과 관계없이 유예 30초 적용 |
| 선행 조건 | #44 PR #74는 `4fa00c6`으로 머지됐다. 구현 기준 `origin/main`은 후속 수신 격리 변경을 포함한 `bd8b86d`이며, 공용·회원 경로와 통지 계약을 확인했다 |
| 실행 범위 | 백엔드 통합 및 화면 없는 검증. 현 운영 회원 인증은 #76, 초기화면 반영은 #55, 키움 장애 복원은 #47 경계 |
| 모의투자 검증 | 공용 시세 종단에 승인된 서비스 키 1쌍과 허용 출구 IP 필요. 실제 공용·회원 동시 관찰에는 별도 승인된 회원 키 필요 |

## Constitution Check

`.specify/memory/constitution.md`는 초기 템플릿 상태다. 이 계획에서는 적용 가능한 Trade101 저장소 지침과 설계 문서를 기준으로 검토했다.

| 기준 | 조사 전 | 설계 후 |
| --- | --- | --- |
| Git 컨벤션, 별도 worktree, 이슈 번호 | 통과 | #46 기존 worktree 재사용, 문서 커밋 형식 유지 |
| `com.trade101` 경계와 기존 기능 보존 | 통과 | 전송과 키움 연동을 기존 패키지에 배치하고 회원 요청만 도메인 경계로 노출 |
| 원본과 설계의 구분 | 통과 | 원본 REG·REMOVE·REAL, 인증 설계의 LOGIN·PING, #41 관찰 결과를 구분 |
| 민감정보와 회원 인증 | 통과 | 이벤트 수신자를 서버 소유권으로 결정하고 등록 요청에 회원 ID·키를 받지 않는다. #44 페이로드 허용 목록 사용 |
| #46 완료 조건과 검증 가능성 | 통과 | 가짜 키움→실제 HTTP SSE 흐름, 결정적 시간·경합 검증, 승인된 모의투자 공용 종단 절차를 설계 |

## Project Structure

### Documentation (this feature)

| 산출물 | 역할 |
| --- | --- |
| [research.md](research.md) | 의존성과 기술 선택 근거 |
| [data-model.md](data-model.md) | 연결·구독 상태와 경합 규칙 |
| [contracts/realtime-subscriptions.md](contracts/realtime-subscriptions.md) | HTTP·SSE와 내부 생명주기 계약 |
| [quickstart.md](quickstart.md) | 자동 및 실제 모의 환경 검증 절차 |

### Source Code (repository root)

```text
backend/
  src/main/java/com/trade101/
    domain/stock/{controller,dto,gateway}/  회원 종목 구독 요청과 유효성 검증
    global/{sse,error}/                    #44 연결·발행의 UUID 경계와 공통 오류
    infra/kiwoom/{adapter,config,websocket}/ 세대별 상태 조정, client와 REAL 변환 재사용
  src/main/resources/                      공용 테스트 종목 설정 매핑
  src/test/java/com/trade101/               HTTP 계약, 연결·구독 경합, 가짜 키움→SSE 종단
docs/api/                                 공통 오류표와 필요한 SSE 문서 보완
```

**배치 결정** — 구독 HTTP는 `domain/stock`의 gateway를 통해 키움 구현을 호출한다. SSE 계층은 전송·연결 통지·승인된 데이터 투영을 담당한다. 키움 통합 계층은 서비스·회원 연결과 등록을 조정한다. 프런트엔드는 #55에서 기존 공용 SSE 계약을 소비하며, #46 검증은 HTTP 클라이언트로 수행한다.

## 구현 순서

1. **기준 확인** — 머지된 #44의 공용·회원 경로, 등록 UUID와 통지의 잠금 경계, 회원 인증 접점 및 브라우저 전달 필드를 확인한다. [조사](research.md#44-sse를-연결-수명의-출발점으로-사용)
2. **공용 종단** — 설정이 비어 있으면 공용 키움 연결을 시작하지 않는다. 종목을 설정한 서버는 시작할 때 공용 WebSocket 1개를 열어 LOGIN 승인 뒤 설정 종목만 등록한다. 방문자 수와 무관하며 애플리케이션 종료 시 닫는다.
3. **회원 연결과 구독** — SSE 시작에서 회원 자격증명을 확인하고 계좌 등록 완료 후 종목 요청을 처리한다. 회원별 요청을 직렬화해 승인 이후에만 종목 상태를 변경한다. [계약](contracts/realtime-subscriptions.md)
4. **종료·복구 경합** — 단조 시계, SSE UUID, 연결 세대로 타이머·늦은 이벤트·로그아웃을 대조한다. 실제 종료가 확인될 때까지 교체 연결을 대기시킨다. [상태 모델](data-model.md)
5. **완료 조건 검증** — 고정 회원 A·B 및 공용 수신자를 연결해 가짜 키움 REAL부터 전달을 확인한다. 실제 모의 키움의 공용 `0B` 전달은 별도 항목으로 실행한다. [실행·검증](quickstart.md)
