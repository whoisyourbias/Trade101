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
docker compose up -d          # MySQL 실행 (healthy 될 때까지 잠시 대기)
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
| `KIWOOM_FIXED_MEMBER_ID` | `1`, 초기 개발용 자격증명을 연결할 양수 회원 ID |

REST URL은 HTTPS, WebSocket URL은 WSS 주소를 사용합니다. 사용자 정보·쿼리·프래그먼트는 URL에 넣지 않습니다.
로컬 기본 프로필은 `backend/` 기준 `../.env`를 읽습니다. 배포에서는 해당 환경 변수를 실행 환경에 주입합니다.
별도 worktree에는 `.env`가 자동 복사되지 않으므로 그 worktree에 별도로 준비하거나 환경 변수를 주입해야 합니다.

`KiwoomProperties`만 외부 설정을 바인딩합니다. 후속 기능은 환경 변수를 직접 읽지 않고
`KiwoomCredentialProvider`를 주입받아 다음 메서드를 사용합니다.

- `getServiceCredential()`: 초기화면 공통 콘텐츠·종목 마스터 배치용 자격증명
- `getMemberCredential(memberId)`: 로그인한 회원의 조회·주문용 자격증명

현재 환경 설정 기반 구현체는 두 경로에 같은 키 쌍을 공급합니다. 회원용은 고정 회원 ID에만 공급하며,
다른 ID나 `null`에는 `KiwoomCredentialNotFoundException`을 던집니다. 서비스 키로 대체하지 않습니다.
고정 ID는 회원 테이블의 존재나 로그인 상태를 보장하지 않는 개발용 식별자입니다.
호출자는 인증된 회원 ID를 전달해야 하며, 추후 회원 기능에서 암호화 저장소 기반 조회로 교체합니다.
공용 실시간 시세는 종목을 설정하면 시작한다. 회원 실시간 연결은 같은 앱키의 동시 접속을 거절한다. 회원 SSE의 운영 인증과 별도 키 공급은 #76에서 연동한다.

앱 키 또는 시크릿 키가 누락·공백이면 애플리케이션 시작에 실패합니다. 이는 설정 존재 여부 검증이며
실제 키 유효성은 토큰 발급 요청에서 확인합니다. 고정 회원 ID와 URL 설정도 시작 시 검증합니다.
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
