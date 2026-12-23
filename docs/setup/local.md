# 로컬 실행 가이드

## 필요 도구

- Java 17
- Node 24 (nvm 사용: `nvm install 24` 후 `frontend/`에서 `nvm use`)
- Docker

## 환경 변수 (.env)

```bash
cp .env.example .env
```

`.env`의 비어 있는 값(DB 비밀번호, 키움 키 등)을 직접 채웁니다.
`.env`는 커밋하지 않습니다.

`cp .env.example .env`와 비밀번호 입력은 **필수**입니다. `DB_PASSWORD`와 `MYSQL_ROOT_PASSWORD`를 채워야 하며
`KIWOOM_APP_KEY`와 `KIWOOM_SECRET_KEY`도 채워야 합니다.
DB 설정이 비어 있으면 플레이스홀더 오류로, 키움 키가 비어 있으면 키움 설정 검증 오류로 시작에 실패합니다.

## 백엔드

저장소 루트에서 DB를 띄운 뒤 `backend/`에서 앱을 실행합니다. `.env`가 준비되어 있어야 하며, 앱이 `../.env`를 직접 읽습니다.

```bash
docker compose up -d mysql mailpit   # MySQL이 healthy가 될 때까지 기다린다
cd backend
./gradlew bootRun
```

- health: <http://localhost:8080/api/health> → `{"success":true,"data":{"status":"UP"},"error":null}`
- Swagger UI: <http://localhost:8080/swagger-ui/index.html>
- 테스트: `./gradlew test` (Docker 필요)

## 키움 인프라 설정

| 환경 변수 | 기본값 / 의미 |
|---|---|
| `KIWOOM_BASE_URL` | `https://mockapi.kiwoom.com` |
| `KIWOOM_WEBSOCKET_URL` | `wss://mockapi.kiwoom.com:10000/api/websocket` |
| `KIWOOM_APP_KEY` | 필수, 모의투자 앱 키 |
| `KIWOOM_SECRET_KEY` | 필수, 모의투자 시크릿 키 |
| `KIWOOM_REALTIME_PUBLIC_SYMBOLS` | 기본값은 빈 목록. 공용 키움 연결의 국내 종목 코드를 쉼표로 구분한다. 예: `005930,000660` |

스테이징도 같은 서비스 키를 사용합니다. 스테이징으로 시연하는 동안에는 로컬 앱을 끄거나 [로컬의 실시간 연결을 끕니다](staging.md#키움-서비스-키를-로컬과-함께-쓸-때).

REST URL은 HTTPS, WebSocket URL은 WSS 주소를 사용합니다. 사용자 정보·쿼리·프래그먼트는 URL에 넣지 않습니다.
로컬 기본 프로필은 `backend/` 기준 `../.env`를 읽습니다. 배포에서는 해당 환경 변수를 실행 환경에 주입합니다.
별도 worktree에는 `.env`가 자동 복사되지 않으므로 그 worktree에 별도로 준비하거나 환경 변수를 주입해야 합니다.

`KiwoomProperties`만 외부 설정을 바인딩합니다. 후속 기능은 환경 변수를 직접 읽지 않고
`KiwoomCredentialProvider`를 주입받아 다음 메서드를 사용합니다.

- `getServiceCredential()`: 초기화면 공통 콘텐츠·종목 마스터 배치용 자격증명
- `getMemberCredential(memberId)`: 로그인한 회원의 조회·주문용 자격증명

서비스 키는 기존 환경 설정에서 읽고, 회원 키는 로그인한 회원의 현재 연결을 DB에서 확인한다.
회원 기능에서 서비스 키를 대신 사용하지 않는다. 회원 등록과 개인 요청은 키움 모의투자 환경을 사용한다.
공용 실시간 시세는 종목을 설정하면 시작한다. 회원 실시간 연결은 서비스와 회원의 앱키가 같으면 열지 않는다.
회원 SSE의 세션 인증과 로그아웃 연결은 별도 연동이 필요하다.

서비스 앱키 또는 시크릿키가 누락·공백이면 애플리케이션 시작에 실패한다. 서비스 키 유효성은 발급 요청에서 확인한다.
자격증명과 설정 객체는 문자열 출력에서 값을 숨기고 JSON 직렬화에서 비밀 필드를 제외합니다.
객체에서 꺼낸 키 문자열을 직접 로그·예외 메시지·응답에 넣지 않아야 합니다.

테스트는 가짜 키를 사용하며 실제 키움 서버를 호출하지 않습니다. 전체 컨텍스트 테스트에도 가짜 키가 설정되어 있습니다.
Docker 없이 키움 REST와 공개 오류 응답 계약을 집중 검증하려면 `backend/`에서 실행합니다.

```bash
SPRING_PROFILES_ACTIVE=test ./gradlew test \
  --tests 'com.trade101.infra.kiwoom.*' \
  --tests 'com.trade101.global.error.GlobalExceptionHandlerTest'
```

Docker가 실행 중이면 전체 테스트와 JaCoCo 보고서를 생성합니다. 전체 테스트는 Testcontainers로 MySQL을 시작합니다.

```bash
SPRING_PROFILES_ACTIVE=test ./gradlew test jacocoTestReport
```

`backend/build/reports/tests/test/index.html`에서 `KiwoomErrorContractTest`와
`GlobalExceptionHandlerTest`의 실행 결과를 확인합니다. 라인·분기 커버리지는
`backend/build/reports/jacoco/test/html/index.html`에서 확인합니다.

## GMS 설정

SSAFY GMS는 AI 텍스트 생성에만 쓰는 선택 설정입니다. 비워 두어도 서버는 기동하고 로그인·시세 기능은 그대로 동작하며,
GMS 텍스트 생성 요청만 외부 호출 없이 설정 오류(`CONFIGURATION_MISSING`)로 거절됩니다.

| 환경 변수 | 기본값 / 의미 |
|---|---|
| `GMS_API_KEY` | 선택. 팀에서 승인한 GMS 키. 서버에서만 사용하고 클라이언트 코드에 넣지 않는다 |
| `GMS_BASE_URL` | 선택. GMS 안내의 OpenAI 엔드포인트. 저장소에 기록하지 않고 실행 환경에서 주입한다. HTTPS만 허용 |
| `GMS_MODEL` | `gpt-6-luna` |
| `GMS_REQUEST_TIMEOUT` | `30s`. 연결부터 응답 본문 수신까지 기다리는 전체 시간 |
| `GMS_MAX_INPUT_LENGTH` | `4000`. 유니코드 코드 포인트 수 기준 입력 상한 |

후속 기능은 환경 변수를 직접 읽지 않고 `GmsTextClient.generate(input)`을 어댑터에서 주입받아 사용합니다.
자동 재시도는 없으며, 실패는 `GmsException`의 `GmsFailureType`으로 구분합니다.
구조와 실패 분류는 [GMS 연동 설계](../design/2026-12-10-gms-infra-design.md)를 따릅니다.

### 검증

```bash
cd backend
./gradlew test --tests 'com.trade101.infra.gms.*'   # 키 없이 가짜 GMS 응답으로 확인
TRADE101_GMS_LIVE_VERIFY=1 GMS_BASE_URL=<GMS 접속 주소> GMS_API_KEY=<팀 키> ./gradlew gmsLiveVerification   # 실제 GMS 1건, 크레딧 사용
```

실연동 검증은 개인정보가 없는 고정 문장 1건만 보내고 모델·소요 시간·성공 여부만 출력합니다.
잔여 크레딧과 만료일은 필요할 때 GMS 안내의 키 정보 API로 직접 확인합니다.

## 회원 인증과 메일

- 브라우저 앱은 `http://localhost:5173`에서 실행한다. 확인·재설정 링크는 Mailpit 웹 UI `http://localhost:8025`에서 연다.
- Mailpit SMTP 1025와 UI 8025는 로컬 루프백에만 열며, 외부 메일은 발송하지 않는다.
- 로컬 키움 연결을 시험하는 경우 `TRADE101_SERVER_EGRESS_IP`와 별도의 암호화·지문 키를 `.env`에 넣는다. 두 키는 각각 `openssl rand -base64 32`로 생성한다.
- 운영에서는 로컬 이외의 Spring 프로필과 DB 접속 설정을 지정한다. 앱의 HTTPS 주소(`TRADE101_PUBLIC_URL`), 키움에 등록할 외부 IP, 암호화·지문 키, `TRADE101_MAIL_TRANSPORT=ses`, `TRADE101_MAIL_REGION`, `TRADE101_MAIL_FROM`을 주입한다.
- 프록시 뒤에서 운영하는 경우 `TRADE101_TRUSTED_PROXY_PATTERN`에 백엔드로 연결하는 프록시 IP만 일치하는 정규식을 넣는다(예: `10[.]0[.]0[.]10`). 프록시는 외부에서 받은 전달 헤더를 정리하고 실제 클라이언트 주소로 `X-Forwarded-For`를 설정한다. 설정을 생략하면 Tomcat은 전달 헤더를 무시하고 직접 연결 주소를 인증 요청 제한에 사용한다.
- 운영 메일 전송 방식이 SES와 일치하고 발신자·리전·공개 HTTPS 주소가 유효해야 서버가 시작된다. 공개 주소에는 경로, 쿼리 또는 프래그먼트를 넣지 않는다.
- SES 실행 역할은 검증된 발신자에 `ses:SendEmail` 권한이 필요하다. 샌드박스에서 검증한 수신함만 사용할 수 있으며, 일반 운영 발송은 해당 리전의 운영 승인이 필요하다. 브라우저가 메일 링크의 경로를 바로 열면 웹 서버가 Vue 앱을 제공해야 한다.
- 기존 암호문을 읽어야 하는 키 교체에서는 `TRADE101_MEMBER_PREVIOUS_ENCRYPTION_KEYS`에 `이전키ID:base64값` 묶음을 콤마로 구분해 주입한다. 지문 키 교체는 활성 연결 간 중복을 방지하는 별도 데이터 전환과 함께 한다.

## 프론트

```bash
cd frontend
nvm use          # .nvmrc 기준 Node 24
npm ci
npm run dev      # http://localhost:5173
```

개발 서버는 `/api` 요청을 백엔드(`http://localhost:8080`)로 프록시합니다. 그래서 브라우저에서는 CORS 설정 없이 `/api/...`를 호출할 수 있습니다.
백엔드를 다른 포트로 띄웠다면 `VITE_API_PROXY_TARGET`으로 대상을 바꿉니다. (셸 환경 변수로 읽습니다)

```bash
VITE_API_PROXY_TARGET=http://localhost:8082 npm run dev
```

백엔드가 켜져 있으면 홈 화면에 `서버 상태: UP`, 꺼져 있으면 `서버 연결 실패`가 표시됩니다.

검사: `npm run lint`, `npm run test:unit -- --run`, `npm run build`

## CI

GitHub Actions의 `CI` workflow는 `main` 대상 PR과 `main` push에서 실행됩니다.
Actions 화면에서 수동 실행도 가능합니다. Backend와 Frontend는 독립적으로 실행됩니다.

- Backend: Java 17에서 `./gradlew --no-daemon build`로 테스트와 빌드를 수행합니다.
  `SPRING_PROFILES_ACTIVE=test`로 로컬 `.env` 로딩을 제외하고, 기존 Testcontainers가 MySQL 8.4를 시작합니다.
  키움 자격증명은 기존 테스트의 가짜 키를 사용하므로 GitHub Secrets 등록이 필요하지 않습니다.
- Frontend: `.nvmrc`의 Node 버전에서 `npm ci`, `npm run lint:check`,
  `npm run test:unit -- --run`, `npm run build`를 수행합니다.
  `lint:check`는 파일을 수정하지 않으며, `build`에는 타입 검사가 포함됩니다.
- Gradle/npm 의존성을 캐시하고, 같은 브랜치에 새 실행이 생기면 이전 실행을 취소합니다.

로컬에서 CI와 같은 검사를 실행하려면 백엔드는 Docker가 실행 중인 상태에서
`SPRING_PROFILES_ACTIVE=test ./gradlew --no-daemon build`를 실행하고,
프론트는 위 명령을 순서대로 실행합니다. 코드 자동 수정은 기존 `npm run lint`를 사용합니다.

GitHub의 `main` 보호 규칙에 `Backend`, `Frontend`를 필수 검사로 등록합니다.
최신 `main` 반영과 리뷰 승인 1건도 필요합니다. 저장소의 Auto-merge를 켜고
PR에서 `gh pr merge <PR번호> --auto --squash`로 예약하면 조건 충족 후 자동 머지됩니다.
자세한 조건은 [Git 협업 규칙](../convention/git.md#merge-after-review)을 참고하세요.

## 프론트 문제 해결

- Node 버전 오류가 나면 `frontend`에서 `nvm use`를 실행합니다. (필요하면 `nvm install 24`)
- `Port 5173 is already in use`가 나오면 포트를 쓰는 다른 프로세스를 종료합니다. 개발 서버 포트는 5173으로 고정되어 있습니다.
- 홈 화면에 `서버 연결 실패`가 보이면 백엔드가 실행 중인지, 포트가 8080인지 확인합니다. 다른 포트라면 `VITE_API_PROXY_TARGET`을 지정합니다.

## 문제 해결

### 백엔드

- **`Communications link failure`**: DB에 연결하지 못한 것입니다. `docker compose ps`로 `mysql`이 healthy인지 확인하세요.
- **`Access denied for user`**: `.env`의 DB 계정/비밀번호가 DB에 저장된 값과 다릅니다. MySQL은 최초 생성 시의 값을 볼륨에 저장하므로 `.env`를 바꿨다면 `docker compose down -v`로 볼륨을 지우고(데이터 삭제) 다시 `docker compose up -d` 하세요.
- **DB 비밀번호 등 변수 누락 / 플레이스홀더 오류**: `.env` 파일이 있는지, 값이 채워졌는지 확인하세요.
- **3306 포트 사용 중**: `.env`에 `DB_PORT=3307`처럼 다른 포트를 지정하고 `docker compose up -d`를 다시 실행하세요. 앱도 같은 `DB_PORT`를 읽습니다.
- **8080 포트 사용 중**: `./gradlew bootRun --args='--server.port=8081'`로 8081 포트에서 실행하세요. 이때 프론트는 `VITE_API_PROXY_TARGET=http://localhost:8081 npm run dev`로 실행하세요.

### 저장 차트 정정 점검

저장된 일·주·월봉의 수정주가 정기 점검과 화면이 없는 종목의 1초·일·주·월봉 마감 재확인은 공용 시세 수집 키로 수행합니다. 같은 시장·가격 기준의 회원 조회와 값이 일치하고 대상 TR의 공용 키 권한이 확인된 환경에서 Spring 설정 trade101.stock-chart.maintenance-enabled를 true로 지정합니다. 로컬 기본값은 false입니다. 회원 요청의 이력 보충과 열린 차트의 마감 후 재확인에는 해당 회원의 키가 사용됩니다.
