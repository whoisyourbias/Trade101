# 프로젝트 개요와 설계

[보고서 목차](README.md) · 1~20쪽

### 01쪽 Trade101 : AI 코치와 함께하는 모의투자 학습 서비스

강명환(팀장, 풀스택) · 장익환(풀스택)

2026년 12월 23일 기준으로 작성한 SSAFY 관통 프로젝트 보고서다. 서비스 내 메뉴 이름은 AI 튜터이며, 이 보고서에서는 학습 기록을 풀어 설명하는 역할을 AI 코치라고 부른다.

근거 · [개요](https://github.com/whoisyourbias/Trade101/blob/1e8d155fa9ae1128713a7fe1bd2b90e4516478d1/README.md) · [초기 목표](https://github.com/whoisyourbias/Trade101/blob/1e8d155fa9ae1128713a7fe1bd2b90e4516478d1/docs/design/2026-12-02-project-setup-design.md) · [로고](https://github.com/whoisyourbias/Trade101/blob/1e8d155fa9ae1128713a7fe1bd2b90e4516478d1/frontend/public/mark.svg)

### 02쪽 보고서 구성

AI가 만든 문항이 어떤 판단을 요구하는지, 실제로 적용한 수정안과 검증 기록을 살펴본다.

- 01   프로젝트 개요 (03쪽), 06   AI 문항 검증과 학습 코치 (21쪽)
- 02   요구사항 분석 (06쪽), 07   기술적 문제와 해결 과정 (39쪽)
- 03   기술 스택과 시스템 구조 (09쪽), 08   테스트와 검증 (42쪽)
- 04   데이터베이스 설계 (13쪽), 09   최종 구현 결과 (45쪽)
- 05   주요 기능 설계와 구현 (16쪽), 10   프로젝트 회고 (48쪽)

주문 실습을 먼저 경험하고, 문항을 검수한 방법과 실제 수정 결과를 살펴본다. 마지막으로 같은 정답이라도 풀이 과정에 따라 피드백이 달라지는지 확인한다.

근거 · [학습 목표](https://github.com/whoisyourbias/Trade101/pull/169#discussion_r4996989375) · [검증 논의](https://github.com/whoisyourbias/Trade101/pull/169#discussion_r4998407245)

## 1. 프로젝트 개요

### 03쪽 · 1.1 취소 버튼을 누르기 전, 몇 주가 남았을까?

10주를 주문했다. 취소 창을 열고 확인을 누르기 전까지 2주가 더 체결됐다.

- **10시 정각**  4주가 체결돼 6주가 남았다.
- **1분 뒤**  체결 수량은 6주로 늘었다. 지금 취소할 수 있는 수량은 4주다.

> 화면 · 2-3 수업의 가상 주문 내역과 선택지

2-3 수업의 두 번째 실습이다. 초보자가 처음 본 숫자와 현재 주문 상태를 혼동할 수 있다는 가설에서 출발했다. 최신 시각의 미체결 수량을 찾아 판단하는 것이 이 연습의 목적이다. 실제 회원의 오답률을 조사한 결과는 없다.

근거 · [2-3 수업](https://github.com/whoisyourbias/Trade101/blob/1e8d155fa9ae1128713a7fe1bd2b90e4516478d1/backend/src/main/resources/tutor/tutorials/tutorial-2-3.json) · [학습 목표](https://github.com/whoisyourbias/Trade101/pull/169#discussion_r4996989375) · [실습 화면](https://github.com/whoisyourbias/Trade101/blob/1e8d155fa9ae1128713a7fe1bd2b90e4516478d1/frontend/src/views/tutor/TutorStepPanel.vue)

### 04쪽 · 1.2 · 1.3 모의투자와 반복 학습을 한 서비스에서

같은 주문 개념을 실시간 시장과 조건이 고정된 연습 문제에서 각각 경험한다.

- **키움 모의투자**  연결한 모의계좌에서 주문을 넣고, 체결 내역과 잔고를 확인한다.
- **튜토리얼**  정해진 가격과 가상 잔고로 다시 풀 수 있다. 키움 계좌가 없어도 된다.
- **AI 학습 리포트**  학습 기록에서 첫 시도와 재시도를 구분해 어디서 도움이 필요했는지 설명한다.

두 경로의 데이터가 섞이지 않는다. 튜토리얼에서 주문해도 키움에는 전달되지 않는다. AI 코치가 참고하는 자료는 완료된 학습과 퀴즈 기록이다. 모의계좌의 거래 성과를 평가하거나 매매를 권유하지 않는다.

근거 · [기획 논의](https://github.com/whoisyourbias/Trade101/discussions/61) · [라우터](https://github.com/whoisyourbias/Trade101/blob/1e8d155fa9ae1128713a7fe1bd2b90e4516478d1/frontend/src/router/index.ts) · [가상 계좌](https://github.com/whoisyourbias/Trade101/blob/1e8d155fa9ae1128713a7fe1bd2b90e4516478d1/docs/design/2026-12-22-tutorial-portfolio-pnl-design.md) · [생성 규칙](https://github.com/whoisyourbias/Trade101/blob/1e8d155fa9ae1128713a7fe1bd2b90e4516478d1/backend/src/main/resources/tutor/report-instructions.md)

### 05쪽 · 1.4 개발 기간과 역할 분담

2026년 12월 2일 첫 커밋을 시작으로 12월 23일까지의 작업을 담았다. 최종 발표는 12월 24일 예정이다.

| 기간 | 강명환  ·  팀장, 풀스택 | 장익환  ·  풀스택 |
| --- | --- | --- |
| 12.02~12.11 | 프로젝트 설정, 인증, 키움 REST와 SSE | 키움 연동 기반, WebSocket과 이벤트 해석 |
| 12.14~12.19 | 종목 검색과 차트, 포트폴리오 화면 | 계좌 조회, 주문 API와 주문 화면 |
| 12.21~12.23 | 튜터 화면과 실습, 문항 검수, 영상, 배포 | 학습 판정, 계좌 수업, AI 리포트와 품질 실험 |

main에 반영한 68개 커밋의 작성자와 PR을 기준으로 대표 작업을 정리했다. 강명환은 주문 로그 교착도 수정했고, 장익환은 초기 튜터 설계에서 학습 리포트 중심으로 전환하는 작업을 맡았다. 두 팀원 모두 서버와 화면을 구현했다.

근거 · [초기 목표](https://github.com/whoisyourbias/Trade101/blob/1e8d155fa9ae1128713a7fe1bd2b90e4516478d1/docs/design/2026-12-02-project-setup-design.md) · [변경 이력](https://github.com/whoisyourbias/Trade101/commits/1e8d155fa9ae1128713a7fe1bd2b90e4516478d1/) · [#79](https://github.com/whoisyourbias/Trade101/pull/79) · [#51](https://github.com/whoisyourbias/Trade101/pull/51) · [#148](https://github.com/whoisyourbias/Trade101/pull/148) · [#177](https://github.com/whoisyourbias/Trade101/pull/177) · [#190](https://github.com/whoisyourbias/Trade101/pull/190) · [#192](https://github.com/whoisyourbias/Trade101/pull/192) · [#197](https://github.com/whoisyourbias/Trade101/pull/197)

## 2. 요구사항 분석

### 06쪽 · 2.1 사용자가 할 수 있어야 하는 일

모의주문 확인과 학습 결과 설명을 각각 확인 가능한 요구사항으로 나눴다.

| 번호 | 요구사항 | 완료를 확인하는 행동 |
| --- | --- | --- |
| F1 | 가입과 계좌 연결 | 이메일 인증 후 로그인하고 모의계좌를 등록한다. |
| F2 | 종목 탐색 | 종목을 찾아 차트와 현재가 갱신을 확인한다. |
| F3 | 주문 관리 | 주문 후 잔량을 확인하고 미체결분을 정정하거나 취소한다. |
| F4 | 포트폴리오 | 예수금, 주문 가능 금액, 보유 종목과 평가손익을 구별한다. |
| F5 | 투자 학습 | 실습을 마치고 퀴즈를 제출해 판정과 해설을 확인한다. |
| F6 | AI 학습 리포트 | 첫 시도와 재시도 기록을 반영한 설명을 다시 조회한다. |

F1~F6은 이 보고서의 추적 번호다. 47쪽에서 각 항목의 구현과 검증 근거를 구분한다. 학습 추천과 자유 질의응답은 초기 아이디어에 있었지만 현재 제출 범위에서 제외했다.

근거 · [라우터](https://github.com/whoisyourbias/Trade101/blob/1e8d155fa9ae1128713a7fe1bd2b90e4516478d1/frontend/src/router/index.ts) · [계좌와 주문](https://github.com/whoisyourbias/Trade101/blob/1e8d155fa9ae1128713a7fe1bd2b90e4516478d1/docs/design/2026-12-08-account-order-requirements-design.md) · [학습 설계](https://github.com/whoisyourbias/Trade101/blob/1e8d155fa9ae1128713a7fe1bd2b90e4516478d1/docs/design/2026-12-21-ai-tutor-redesign.md) · [추천 제외](https://github.com/whoisyourbias/Trade101/pull/169#discussion_r4997999174) · [발행 설계](https://github.com/whoisyourbias/Trade101/blob/1e8d155fa9ae1128713a7fe1bd2b90e4516478d1/docs/design/2026-12-22-ai-learning-report-design.md)

### 07쪽 · 2.2 오류가 나도 지켜야 할 조건

실패 상황에서 사용자에게 어떤 정보가 남고, 같은 요청이 몇 번 실행되는지 확인한다.

| 품질 기준 | 설계 원칙 | 확인할 상황 |
| --- | --- | --- |
| 회원 격리 | 서버 세션과 현재 회원의 연결 정보를 확인한다. | 미연결 회원의 계좌 요청을 차단한다. |
| 주문 중복 방지 | 같은 주문의 재전송을 식별한다. | 결과가 불명확할 때 자동 주문을 막는다. |
| 시세 복구 | 재접속 후 최신 상태를 다시 전달한다. | 차트와 가격이 같은 종목에 속하는지 본다. |
| 학습 신뢰성 | 서버가 채점과 숙달 여부를 결정한다. | AI 생성 실패 후 기존 리포트를 보존한다. |

시세는 연결 복구가 중요하고 주문은 중복 실행 방지가 중요하다. 따라서 연결이 끊겼을 때 조회와 주문에 서로 다른 재시도 방식을 적용했다. 보고서에서 관찰한 지연은 목표치나 서비스 보장값으로 사용하지 않는다.

근거 · [실시간 규약](https://github.com/whoisyourbias/Trade101/blob/1e8d155fa9ae1128713a7fe1bd2b90e4516478d1/docs/api/sse.md) · [주문 규약](https://github.com/whoisyourbias/Trade101/blob/1e8d155fa9ae1128713a7fe1bd2b90e4516478d1/docs/api/api-spec.md) · [발행 검증](https://github.com/whoisyourbias/Trade101/blob/1e8d155fa9ae1128713a7fe1bd2b90e4516478d1/docs/verification/ai-learning-report.md) · [인증](https://github.com/whoisyourbias/Trade101/blob/1e8d155fa9ae1128713a7fe1bd2b90e4516478d1/docs/design/2026-12-03-login-flow-design.md)

### 08쪽 · 2.3 유스케이스 다이어그램

로그인만으로 학습할 수 있다. 종목 상세, 모의주문과 잔고 조회에는 키움 연결이 필요하다.

```mermaid
flowchart LR
    V[방문자] --- P([인기 종목 조회와 검색])
    M[로그인 회원] --- T([가상 실습과 퀴즈])
    M --- R([학습 리포트 요청])
    K[계좌 연결 회원] --- S([종목 상세와 시세 구독])
    K --- O([모의주문과 체결 조회])
    K --- B([예수금과 잔고 조회])
    P --- W[키움 모의투자]
    S --- W
    O --- W
    B --- W
    R ---|새로 생성할 때| G[SSAFY GMS]
```

사용자 유형은 추가로 쓸 수 있는 기능을 나타낸다. 로그인 회원도 공개 시세를 보고, 계좌 연결 회원도 학습할 수 있다. GMS는 리포트를 새로 쓸 때만 사용한다. /tutorial은 서비스 안내이며 실습은 /tutor에서 시작한다.

근거 · [라우터](https://github.com/whoisyourbias/Trade101/blob/1e8d155fa9ae1128713a7fe1bd2b90e4516478d1/frontend/src/router/index.ts) · [튜터 API](https://github.com/whoisyourbias/Trade101/blob/1e8d155fa9ae1128713a7fe1bd2b90e4516478d1/frontend/src/api/tutor.ts) · [발행 검증](https://github.com/whoisyourbias/Trade101/blob/1e8d155fa9ae1128713a7fe1bd2b90e4516478d1/docs/verification/ai-learning-report.md)

## 3. 기술 스택과 시스템 아키텍처

### 09쪽 · 3.1 서비스를 구성하는 기술

브라우저는 화면과 상태를 관리하고 서버는 회원 정보, 외부 연결과 학습 판정을 관리한다.

| 영역 | 사용 기술 | 주요 용도 |
| --- | --- | --- |
| 웹 화면 | Vue 3, TypeScript, Vite, Pinia | 탐색과 주문 입력, 실시간 화면 상태 |
| 시세 차트 | Lightweight Charts, SSE | 과거 가격과 현재가 표시 |
| 서버 | Java 17, Spring Boot 4.2, Security | 회원 인증, 주문과 학습 규칙 |
| 데이터 | MySQL 8.4, JPA, JDBC, Flyway | 관계형 데이터 저장과 스키마 변경 관리 |
| 자동 검증 | JUnit, Testcontainers, Vitest | 실제 MySQL 통합 검사와 Vue 동작 확인 |

구현 버전은 빌드 명세로 확인했다. 주문 로그처럼 SQL과 잠금 순서를 직접 제어해야 하는 곳에는 JDBC를 쓴다. 외부 API 호출은 개별 연동 모듈이 처리한다.

근거 · [서버 구성](https://github.com/whoisyourbias/Trade101/blob/1e8d155fa9ae1128713a7fe1bd2b90e4516478d1/backend/build.gradle.kts) · [화면 구성](https://github.com/whoisyourbias/Trade101/blob/1e8d155fa9ae1128713a7fe1bd2b90e4516478d1/frontend/package.json) · [개요](https://github.com/whoisyourbias/Trade101/blob/1e8d155fa9ae1128713a7fe1bd2b90e4516478d1/README.md) · [주문 로그](https://github.com/whoisyourbias/Trade101/blob/1e8d155fa9ae1128713a7fe1bd2b90e4516478d1/backend/src/main/java/com/trade101/domain/order/service/OrderLogService.java)

### 10쪽 · 3.2 전체 시스템 아키텍처

스테이징에서는 한 대의 EC2에서 Nginx와 Spring Boot를 실행하고 MySQL은 RDS에서 운영한다.

```mermaid
flowchart LR
    V[Vue 브라우저] -->|HTTPS| W
    subgraph EC2[EC2 · Docker Compose]
      W[Nginx] -->|API 프록시| S[Spring Boot]
      S -->|SSE| W
    end
    W -->|SSE| V
    S <-->|TLS| M[(RDS MySQL)]
    S <-->|REST와 WebSocket| K[키움 모의투자]
    S <-->|리포트 작성| G[SSAFY GMS]
    S -->|인증 메일| E[Amazon SES]
    A[비공개 S3] --> D[CloudFront]
    D -->|수업 영상| V
```

Nginx는 정적 파일을 제공하고 /api를 Spring Boot로 전달한다. 서버가 데이터베이스와 외부 서비스를 호출한다. main의 서버·화면 CI가 모두 성공하면 ECR 이미지와 SSM으로 배포한다. 단일 서버 재시작 시 세션과 실시간 연결이 끊길 수 있다.

근거 · [배포 설계](https://github.com/whoisyourbias/Trade101/blob/1e8d155fa9ae1128713a7fe1bd2b90e4516478d1/docs/design/2026-12-22-staging-deploy-design.md) · [스테이징](https://github.com/whoisyourbias/Trade101/blob/1e8d155fa9ae1128713a7fe1bd2b90e4516478d1/docs/verification/staging-deploy.md) · [실시간 규약](https://github.com/whoisyourbias/Trade101/blob/1e8d155fa9ae1128713a7fe1bd2b90e4516478d1/docs/api/sse.md)

### 11쪽 · 3.3 외부 시스템과 주고받는 데이터

키움의 실시간 연결은 백엔드가 관리한다. 브라우저는 서버가 보내는 이벤트를 구독한다.

| 대상 | 연결과 데이터 | 처리 경계 |
| --- | --- | --- |
| 키움 REST | 계좌 조회와 모의주문 요청 | 서버에서 회원별 키와 토큰 관리 |
| 키움 WebSocket | 주식 체결, 주문 체결, 잔고 이벤트 | 공용 및 회원 전용 SSE로 전달 |
| SSAFY GMS | 학습 판정과 지문을 담은 요청 | 구조화된 한국어 설명 수신 |
| Amazon SES | 이메일 확인과 비밀번호 재설정 | 인증 링크 전달 |
| S3와 CloudFront | 수업별 개념 영상 | 브라우저가 영상 파일 재생 |

키움 0B는 주식 체결, 00은 주문 체결, 04는 잔고를 뜻한다. 국내 모의 REST 업무 요청은 서비스 정책으로 앱키와 TR별 초당 1회로 관리한다. 이 값은 키움의 모든 API에 적용되는 한도라는 뜻이 아니다.

근거 · [인프라](https://github.com/whoisyourbias/Trade101/blob/1e8d155fa9ae1128713a7fe1bd2b90e4516478d1/docs/design/2026-12-03-kiwoom-infra-design.md) · [잔고 관찰](https://github.com/whoisyourbias/Trade101/blob/1e8d155fa9ae1128713a7fe1bd2b90e4516478d1/docs/verification/kiwoom-holding-update.md) · [발행 설계](https://github.com/whoisyourbias/Trade101/blob/1e8d155fa9ae1128713a7fe1bd2b90e4516478d1/docs/design/2026-12-22-ai-learning-report-design.md) · [영상 검증](https://github.com/whoisyourbias/Trade101/blob/1e8d155fa9ae1128713a7fe1bd2b90e4516478d1/docs/verification/tutor-intro/README.md) · [배포 설계](https://github.com/whoisyourbias/Trade101/blob/1e8d155fa9ae1128713a7fe1bd2b90e4516478d1/docs/design/2026-12-22-staging-deploy-design.md)

### 12쪽 · 3.4 주문 처리 클래스 다이어그램

주문 서비스는 실행 권한을 얻고 외부로 주문을 보낸 뒤 그 결과를 저장한다.

```mermaid
classDiagram
    OrderPlacementApi <|.. OrderPlacementController
    OrderPlacementController --> OrderPlacementService : buy / sell / amend / cancel
    OrderPlacementService --> OrderLogService : acquire / complete
    OrderLogService --> OrderLogRepository : JDBC
    OrderPlacementService --> OrderGateway : placeOrder
    OrderGateway <|.. KiwoomOrderAdapter
    KiwoomOrderAdapter --> KiwoomOrderApi
    KiwoomOrderApi --> KiwoomRestClient : postOrder
```

컨트롤러는 주문 서비스를 호출한다. 서비스는 OrderLogService를 통해 실행 권한을 확보하고 OrderGateway를 호출한다. 이 인터페이스를 구현한 KiwoomOrderAdapter가 키움 응답을 해석한다. 실행 권한 확보와 결과 기록은 서로 다른 트랜잭션이다.

근거 · [주문 서비스](https://github.com/whoisyourbias/Trade101/blob/1e8d155fa9ae1128713a7fe1bd2b90e4516478d1/backend/src/main/java/com/trade101/domain/order/service/OrderPlacementService.java) · [주문 로그](https://github.com/whoisyourbias/Trade101/blob/1e8d155fa9ae1128713a7fe1bd2b90e4516478d1/backend/src/main/java/com/trade101/domain/order/service/OrderLogService.java) · [주문 어댑터](https://github.com/whoisyourbias/Trade101/blob/1e8d155fa9ae1128713a7fe1bd2b90e4516478d1/backend/src/main/java/com/trade101/infra/kiwoom/adapter/KiwoomOrderAdapter.java)

## 4. 데이터베이스 설계

### 13쪽 · 4.1 회원과 학습 기록의 ERD

회원의 완료 회차를 기준으로 실습 결과와 퀴즈 답안을 묶는다. 리포트는 회원마다 최신 한 건을 보관한다.

```mermaid
erDiagram
    members ||..o{ member_auth_links : "인증 링크를 발급받는다"
    members ||--o| member_kiwoom_connections : "활성 연결을 갖는다"
    members ||..o{ order_logs : "주문을 요청한다"
    members ||..o{ tutorial_completions : "튜토리얼을 완료한다"
    members ||..o{ quiz_attempts : "퀴즈를 제출한다"
    tutorial_completions ||--o{ tutorial_step_results : "실습 결과를 남긴다"
    tutorial_completions ||..o| quiz_attempts : "한 번 제출한다"
    quiz_attempts ||--o{ quiz_attempt_answers : "답안을 갖는다"
    members ||..o| learning_reports : "최신 리포트를 갖는다"
    members ||--o| learning_report_generations : "리포트 생성 권한을 갖는다"
    tutorial_completions ||..o{ learning_reports : "마지막 완료로 반영된다"
    quiz_attempts |o..o{ learning_reports : "마지막 제출로 반영된다"
    stock_chart_series ||--o{ stock_chart_generations : "데이터 판을 갖는다"
    stock_chart_generations ||--o{ stock_chart_bars : "확정 봉을 갖는다"
    stock_chart_generations ||--o{ stock_chart_coverage : "확인 범위를 갖는다"
    stock_chart_series ||--o{ stock_chart_close_evidence : "거래일별 마감 확인을 갖는다"
    stock_chart_series ||--o{ stock_chart_maintenance_jobs : "점검을 예약한다"
    stock_chart_series ||--o{ stock_chart_collection_progress : "장중 수집 위치를 기록한다"
    stock_chart_series ||--o{ stock_chart_collection_gaps : "미확인 구간을 기록한다"
```

수업을 다시 마치면 새 완료 회차를 만든다. 각 회차에는 퀴즈 제출이 없거나 한 건이다. 리포트는 마지막으로 반영한 완료 ID와 퀴즈 제출 ID를 참조한다. 그림은 핵심 외래키만 발췌했고, 전체 관계와 실제 키는 별도 ERD에서 확인할 수 있다.

근거 · [ERD](https://github.com/whoisyourbias/Trade101/blob/1e8d155fa9ae1128713a7fe1bd2b90e4516478d1/docs/db/erd.md) · [스키마](https://github.com/whoisyourbias/Trade101/tree/1e8d155fa9ae1128713a7fe1bd2b90e4516478d1/backend/src/main/resources/db/migration) · [발행 설계](https://github.com/whoisyourbias/Trade101/blob/1e8d155fa9ae1128713a7fe1bd2b90e4516478d1/docs/design/2026-12-22-ai-learning-report-design.md)

### 14쪽 · 4.2 18개 테이블에 저장하는 정보

계좌 잔고와 체결 내역은 키움에서 조회한다. 서비스는 요청 처리와 학습에 필요한 기록을 저장한다.

| 데이터 영역 | 테이블 수 | 기록과 관계 |
| --- | --- | --- |
| 회원 및 연결 | 3 | 회원별 인증 링크 여러 건과 활성 연결 최대 한 건 |
| 주문 | 1 | 회원별 주문 요청, 중복 식별 정보와 접수 결과 |
| 학습과 리포트 | 6 | 완료 회차, 실습 결과, 퀴즈와 답안, 최신 리포트와 생성 권한 |
| 차트 이력 | 8 | 시계열별 버전, 확정 봉, 수집 범위와 누락 구간 관리 |

Flyway V1~V11의 애플리케이션 테이블을 집계했다. 차트는 종목별 확정 이력을 재사용하며 계좌 원장과 분리한다. 수업 원문과 문항 정의는 버전을 관리하는 JSON 파일로 유지한다.

근거 · [ERD](https://github.com/whoisyourbias/Trade101/blob/1e8d155fa9ae1128713a7fe1bd2b90e4516478d1/docs/db/erd.md) · [스키마](https://github.com/whoisyourbias/Trade101/tree/1e8d155fa9ae1128713a7fe1bd2b90e4516478d1/backend/src/main/resources/db/migration) · [시세 검증](https://github.com/whoisyourbias/Trade101/blob/1e8d155fa9ae1128713a7fe1bd2b90e4516478d1/docs/verification/stock-detail-sse.md) · [계좌와 주문](https://github.com/whoisyourbias/Trade101/blob/1e8d155fa9ae1128713a7fe1bd2b90e4516478d1/docs/design/2026-12-08-account-order-requirements-design.md)

### 15쪽 · 4.3 기록을 합칠 때와 분리할 때

똑같이 보이는 두 요청이나 두 답안을 언제 같은 기록으로 볼지 정했다.

- **주문 재전송**  회원과 요청 키로 중복 실행을 막는다. 같은 키에 다른 요청을 보내면 충돌로 처리한다.
- **수업 재도전**  과거 회차는 보존한다. 같은 문항은 가장 최근에 판정한 결과로 현재 상태를 계산한다.
- **문항 교체**  수업과 개념을 유지해도 바뀐 문항에는 새 ID를 준다. 이전 답을 새 문제의 정답으로 세지 않는다.

예를 들어 2-3의 기존 퀴즈는 수량만 묻고, 바뀐 퀴즈는 정정과 취소도 구별하게 한다. 같은 개념을 다뤄도 문항의 평가 기준이 바뀌므로 두 결과를 분리한다. 기존 수강자의 화면과 이력 호환성은 별도 확인이 필요하다.

근거 · [ERD](https://github.com/whoisyourbias/Trade101/blob/1e8d155fa9ae1128713a7fe1bd2b90e4516478d1/docs/db/erd.md) · [주문 규약](https://github.com/whoisyourbias/Trade101/blob/1e8d155fa9ae1128713a7fe1bd2b90e4516478d1/docs/api/api-spec.md) · [평가 검증](https://github.com/whoisyourbias/Trade101/blob/1e8d155fa9ae1128713a7fe1bd2b90e4516478d1/docs/verification/concept-learning-evaluation.md) · [검수 기록](https://github.com/whoisyourbias/Trade101/blob/1e8d155fa9ae1128713a7fe1bd2b90e4516478d1/docs/verification/tutor-curation/README.md)

## 5. 주요 기능 설계와 구현

### 16쪽 · 5.1 회원 인증과 키움 모의계좌 연결

학습을 시작하는 데 증권사 앱키가 필요하지 않도록 서비스 가입과 계좌 연결을 분리했다.

- **회원 가입**  이메일 인증 링크를 확인한다. 비밀번호는 Argon2로 해시해 저장한다.
- **로그인**  Spring Security가 서버 세션을 관리한다. 변경 요청에는 CSRF 토큰을 확인한다.
- **모의계좌 연결**  회원이 등록한 키로 계좌 기능을 연다. 연결하지 않은 회원은 설정 화면으로 안내한다.

모의계좌 연결이 없어도 로그인한 회원은 튜터 홈에 접근할 수 있다. 계좌 키를 교체하거나 삭제할 수 있으며, 미연결 회원의 주문에 서비스 공용 키를 대신 사용하지 않는다.

근거 · [인증](https://github.com/whoisyourbias/Trade101/blob/1e8d155fa9ae1128713a7fe1bd2b90e4516478d1/docs/design/2026-12-03-login-flow-design.md) · [보안 설정](https://github.com/whoisyourbias/Trade101/blob/1e8d155fa9ae1128713a7fe1bd2b90e4516478d1/backend/src/main/java/com/trade101/global/config/SecurityConfig.java) · [라우터](https://github.com/whoisyourbias/Trade101/blob/1e8d155fa9ae1128713a7fe1bd2b90e4516478d1/frontend/src/router/index.ts) · [#79](https://github.com/whoisyourbias/Trade101/pull/79)

### 17쪽 · 5.2 종목 검색과 실시간 시세

인기 종목의 첫 화면은 조회 결과로 채우고, 바뀐 가격은 SSE로 받는다.

- **4,333종목**  12월 18일 키움 모의 서버에서 코스피 2,495종목과 코스닥 1,838종목을 수집했다.
- **650개 봉**  12월 15일 두 종목의 시가·고가·저가·종가와 거래량이 키움 원본과 일치했다.
- **398ms**  장중 현재가 57건에서 서버 수신부터 로컬 Chrome 반영까지 걸린 시간의 95백분위다.

홈 공용 시세와 회원의 상세 시세를 분리했다. 상세 화면은 저장된 과거 봉을 재사용하고 현재 구간을 갱신한다. 398ms는 두 종목의 특정 시간대 관찰값이며 거래소에서 앱까지의 전체 지연을 뜻하지 않는다.

근거 · [종목 수집](https://github.com/whoisyourbias/Trade101/blob/1e8d155fa9ae1128713a7fe1bd2b90e4516478d1/docs/verification/stock-search.md) · [실시간 규약](https://github.com/whoisyourbias/Trade101/blob/1e8d155fa9ae1128713a7fe1bd2b90e4516478d1/docs/api/sse.md) · [시세 검증](https://github.com/whoisyourbias/Trade101/blob/1e8d155fa9ae1128713a7fe1bd2b90e4516478d1/docs/verification/stock-detail-sse.md) · [#143](https://github.com/whoisyourbias/Trade101/pull/143)

### 18쪽 · 5.3 모의주문의 접수와 체결 확인

주문번호를 받은 뒤에도 어떤 수량이 거래됐는지 체결 내역에서 확인해야 한다.

- **주문 확인**  종목과 가격, 수량을 확인한 뒤 매수 또는 매도를 최종 제출한다.
- **체결 확인**  주문번호로 접수와 체결 이벤트를 연결한다. 미체결 지정가 주문은 가격을 고치거나 일부 또는 전부 취소할 수 있다.

> 화면 · Vue 매수 확인 화면에 입력한 예시 주문

예시 화면은 Vue 주문 패널에 테스트 응답을 넣어 최종 제출 직전까지 진행한 모습이다. 실제 주문을 보내지 않았다. 결과가 미확인이라면 재주문보다 체결·미체결 내역 확인을 우선한다.

근거 · [주문 패널 검증](https://github.com/whoisyourbias/Trade101/blob/1e8d155fa9ae1128713a7fe1bd2b90e4516478d1/frontend/scripts/stock-order-panel.mjs) · [주문 화면](https://github.com/whoisyourbias/Trade101/blob/1e8d155fa9ae1128713a7fe1bd2b90e4516478d1/docs/verification/stock-order-placement.md) · [정정 설계](https://github.com/whoisyourbias/Trade101/blob/1e8d155fa9ae1128713a7fe1bd2b90e4516478d1/docs/design/2026-12-17-order-amend-cancel-design.md) · [#148](https://github.com/whoisyourbias/Trade101/pull/148)

### 19쪽 · 5.4 주가가 움직여도 잔고는 그대로일 수 있다

삼성전자 1주를 키움 모의계좌에서 보유한 약 45초 동안 주식 체결 시세 351건을 받았다.

- **매수 직후**  잔고 이벤트에서 보유 1주를 확인했다.
- **보유 중**  시세가 바뀌는 동안 추가 잔고 이벤트는 없었다.
- **화면 처리**  잔고 기준 시각을 보여 주고, 변경 신호가 오면 새로고침을 안내한다.

> 화면 · 포트폴리오 화면. 금액과 보유 내역은 테스트 데이터다.

12월 15일의 한 관찰이다. 잔고 이벤트가 일정한 주기로 온다고 가정하지 않았다. 포트폴리오에서는 주문 가능 금액과 예수금, 보유 수량과 주문 가능 수량을 각각 표시한다.

근거 · [잔고 관찰](https://github.com/whoisyourbias/Trade101/blob/1e8d155fa9ae1128713a7fe1bd2b90e4516478d1/docs/verification/kiwoom-holding-update.md) · [계좌 화면](https://github.com/whoisyourbias/Trade101/blob/1e8d155fa9ae1128713a7fe1bd2b90e4516478d1/frontend/src/views/portfolio/PortfolioView.vue) · [계좌 조회](https://github.com/whoisyourbias/Trade101/blob/1e8d155fa9ae1128713a7fe1bd2b90e4516478d1/docs/verification/kiwoom-account-query.md)

### 20쪽 · 5.5 개념 영상과 실습, 완료 퀴즈

18개 수업에서 기본 용어부터 주문과 결제, 포트폴리오와 차트까지 연습한다.

- **18편의 영상**  첫 실습 전에 영상을 보거나 바로 연습한다. 자막을 선택하면 해당 장면부터 재생한다.
- **실습과 퀴즈**  가상 계좌에서 주문하거나 표를 읽어 답한다. 수업을 마치고 퀴즈로 응용 여부를 확인한다.

> 화면 · 2-3 수업 개념 영상의 시작 화면

기본 용어 2개, 주문 5개, 결제 4개, 포트폴리오 4개, 차트 3개다. 영상은 총 17분 36초이며 시청을 강제하지 않는다. 영상을 다시 봐도 실습 입력과 판정을 유지한다. 화면에는 2-3 수업의 실제 포스터를 사용했다.

근거 · [영상 검증](https://github.com/whoisyourbias/Trade101/blob/1e8d155fa9ae1128713a7fe1bd2b90e4516478d1/docs/verification/tutor-intro/README.md) · [수업 검증](https://github.com/whoisyourbias/Trade101/blob/1e8d155fa9ae1128713a7fe1bd2b90e4516478d1/docs/verification/tutor-content.md) · [2-3 수업](https://github.com/whoisyourbias/Trade101/blob/1e8d155fa9ae1128713a7fe1bd2b90e4516478d1/backend/src/main/resources/tutor/tutorials/tutorial-2-3.json) · [#180](https://github.com/whoisyourbias/Trade101/pull/180)
