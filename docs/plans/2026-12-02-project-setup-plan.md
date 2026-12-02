# Trade101 프로젝트 초기 세팅 구현 계획

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** 기존 이슈를 정리하고, 리뷰·스쿼시 머지가 강제되는 저장소 위에 Spring Boot + Vue + MySQL 로컬 개발 뼈대를 만든다.

**Architecture:** 모노레포(`backend/`, `frontend/`). 로컬에서 MySQL은 docker compose, Spring Boot는 `:8080`, Vite dev 서버는 `:5173`에서 `/api`를 `:8080`으로 프록시한다. 모든 API는 공통 응답 `ApiResponse<T>`로 감싼다.

**Tech Stack:** Spring Boot 4.2.0, Java 17, Gradle Kotlin DSL, MySQL 8.4, Flyway, springdoc-openapi 3.x, Testcontainers / Vue 3.5, TypeScript, Vite 8, Vue Router, Pinia, axios, Vitest, ESLint + Prettier, Node 24.

**Spec:** `docs/design/2026-12-02-project-setup-design.md` (폴더 구조는 이 문서의 "폴더 구조 (고정)"을 그대로 따른다)

## Global Constraints

- 저장소: `whoisyourbias/Trade101`, 기본 브랜치 `main`, 협업자 `whoisyourbias`, `JangIkhwan`
- 이슈 → PR → 승인 1건 → 스쿼시 머지. merge commit·rebase merge 비활성. 관리자도 예외 없음(`enforce_admins: true`)
- 이슈 A의 첫 커밋만 main 직접 push 허용. 그 뒤로는 모두 PR
- 브랜치 이름: `<type>/<이슈번호>-<영문-슬러그>` (예: `chore/16-backend-setup`). type: `feat`, `fix`, `chore`, `docs`, `refactor`, `test`
- 커밋/PR 제목: `<type>: <한글 요약> (#이슈번호)`. 스쿼시 커밋 메시지 = PR 제목. PR 본문에 `Closes #이슈번호`
- 비밀값(`.env`, 키움 키, DB 비밀번호)은 절대 커밋하지 않는다. `.env.example`만 커밋
- 패키지 루트 `com.trade101`. 최상위 폴더/패키지는 스펙의 고정 구조 밖에 만들지 않는다
- Java 17, Node 24(`.nvmrc` = `24`), MySQL 이미지 `mysql:8.4`
- 포트: MySQL `3306`, backend `8080`, frontend `5173`
- 이 세팅에서는 키움 API를 호출하지 않는다. 설정 키 자리만 둔다

## 공통 계약 (Task 3~6이 공유)

```
ApiResponse<T> = { success: boolean, data: T | null, error: { code: string, message: string } | null }
GET /api/health  → 200 { success: true, data: { status: "UP" }, error: null }
ErrorCode: INVALID_INPUT(400), NOT_FOUND(404), INTERNAL_ERROR(500)
```

## Review Focus

1. **DB가 안 떠 있거나 `.env`가 없을 때 `bootRun`** → 원인을 알 수 있는 오류로 실패해야 한다. `docs/setup/local.md` 문제 해결 절에 증상과 해결법을 적는다(Task 4).
2. **잘못된 요청 바디(검증 실패)** → 400, `error.code = "INVALID_INPUT"`, message에 필드 이름 포함. 테스트로 고정(Task 3).
3. **존재하지 않는 `/api/...` 경로** → 404, `ApiResponse` 형식, `NOT_FOUND`. 테스트로 고정(Task 3).
4. **예상 못 한 예외** → 500, `INTERNAL_ERROR`, 응답에 스택트레이스·예외 클래스명 미포함. 테스트로 고정(Task 3).
5. **백엔드가 꺼져 있을 때 프론트 홈** → 빈 화면이 아니라 "서버 연결 실패" 상태 표시. 테스트로 고정(Task 6).

추가 확인: `.env`가 `git check-ignore`에 걸리는지 Task 1, Task 2에서 확인한다.

---

## 파일 맵

| 경로 | 책임 | Task |
|---|---|---|
| `README.md`, `.gitignore`, `.editorconfig`, `.env.example` | 루트 소개·무시 규칙·환경 변수 예시 | 1 (`.env.example`은 2에서 보강) |
| `.github/ISSUE_TEMPLATE/{feature,bug}.md`, `.github/pull_request_template.md` | 이슈/PR 양식 | 1 |
| `docs/README.md`, `docs/convention/git.md`, `docs/setup/local.md` | 문서 목차, git 규칙, 로컬 실행 | 1 (local.md는 4·6에서 보강) |
| `docs/{plans,design,api/kiwoom,db}/` | 문서 자리 | 1 |
| `docker-compose.yml` | 로컬 MySQL | 2 |
| `backend/**` 빌드·설정·Flyway | 백엔드 프로젝트 | 2 |
| `backend/.../global/response`, `global/error` | 공통 응답·예외 | 3 |
| `backend/.../global/health`, `global/config` | health API, OpenAPI·CORS | 4 |
| `docs/convention/backend.md`, `docs/api/api-spec.md` | 백엔드 규칙·API 규약 | 4 |
| `frontend/**` 스캐폴드, layouts, router, views | 프론트 프로젝트·화면 뼈대 | 5 |
| `frontend/src/api/http.ts`, `api/health.ts`, `types/api.ts`, `views/home` | API 연동 | 6 |
| `docs/convention/frontend.md` | 프론트 규칙 | 6 |

---

### Task 0: 기존 이슈 정리 및 새 이슈 생성

**Files:** 없음 (GitHub만 변경)

**Interfaces:**
- Produces: 새 이슈 번호 3개 — 이하 `#15`(협업 규칙), `#16`(백엔드), `#17`(프론트). 실제 번호를 이 계획 실행 기록에 적어 둔다.

- [x] **Step 1: 열린 이슈 13개 닫기**

```bash
for n in $(gh issue list --state open --limit 100 --json number -q '.[].number'); do
  gh issue close "$n" --reason "not planned" --comment "이슈 단위를 크게 재구성하면서 닫습니다. 새 세팅 이슈로 대체됩니다."
done
```

- [x] **Step 2: 확인** — `gh issue list --state open` 결과가 비어 있어야 한다.

- [x] **Step 3: 새 이슈 3개 생성** — 제목은 아래와 같이 하고, 본문에는 스펙의 "이슈 구성" 절 해당 항목(작업 범위 + 완료 조건 체크리스트)과 스펙 링크를 넣는다.
  - `[Setup] 협업 규칙 및 저장소 설정`
  - `[Setup] 백엔드 세팅 (Spring Boot·MySQL)`
  - `[Setup] 프론트 세팅 및 백엔드 연동 (Vue)`

- [x] **Step 4: 확인** — `gh issue list --state open`에 3개만 보인다. 번호를 기록한다.

---

### Task 1: 이슈 A — 저장소 뼈대, 문서, 보호 규칙

**Files:**
- Create: `README.md`, `.gitignore`, `.editorconfig`, `.env.example`
- Create: `.github/ISSUE_TEMPLATE/feature.md`, `.github/ISSUE_TEMPLATE/bug.md`, `.github/pull_request_template.md`
- Create: `docs/README.md`, `docs/convention/git.md`, `docs/setup/local.md`
- Create: `docs/api/kiwoom/.gitkeep`, `docs/db/erd.md`(제목 + "기능 이슈에서 작성" 한 줄)
- Existing: `docs/design/2026-12-02-project-setup-design.md`, `docs/plans/2026-12-02-project-setup-plan.md`

**Interfaces:**
- Produces: 보호된 `main`. 이후 Task는 모두 브랜치 + PR로만 들어간다.

- [ ] **Step 1: 파일 작성**
  - `.gitignore`: `.env`, `.env.*`(단 `!.env.example`), `.idea/`, `.vscode/`(단 `!.vscode/extensions.json`), `.DS_Store`, `backend/build/`, `backend/.gradle/`, `frontend/node_modules/`, `frontend/dist/`, `*.log`
  - `.editorconfig`: UTF-8, LF, 마지막 줄 개행; `*.java` 4칸, 나머지 2칸
  - `.env.example`: `MYSQL_ROOT_PASSWORD=`, `DB_NAME=trade101`, `DB_USERNAME=trade101`, `DB_PASSWORD=`, `KIWOOM_BASE_URL=https://mockapi.kiwoom.com`, `KIWOOM_APP_KEY=`, `KIWOOM_SECRET_KEY=` (값 없는 키는 주석으로 "직접 입력" 표시)
  - `README.md`: 한 줄 소개(주식 초보자를 위한 모의투자 서비스), 팀원, 기술 스택, 폴더 구조 요약, 빠른 실행 3줄(`docker compose up -d` / `cd backend && ./gradlew bootRun` / `cd frontend && npm run dev`), `docs/README.md` 링크
  - `docs/README.md`: `docs/` 각 폴더 설명 목차 + Notion 팀스페이스 링크 `https://app.notion.com/p/PJT-fce2f7e9de6e823db086818f58b5b77f`
  - `docs/convention/git.md`: Global Constraints의 브랜치·커밋·PR 규칙, 흐름(이슈 생성 → 브랜치 → PR(`Closes #`) → 상대방 승인 1건 → Squash and merge → 브랜치 자동 삭제), 리뷰 반영 후 승인이 초기화된다는 안내
  - `docs/setup/local.md`: 필요 도구(Java 17, Node 24 via `nvm install 24 && nvm use`, Docker), `.env` 만들기(`cp .env.example .env`), 이후 절은 "백엔드"/"프론트"/"문제 해결" 제목만
  - 템플릿: feature = 목적 / 작업 범위 / 완료 조건 체크리스트; bug = 증상 / 재현 방법 / 기대 동작; PR = `Closes #`, 변경 내용, 확인 방법, 체크리스트(비밀값 커밋 없음, 로컬 실행 확인)

- [ ] **Step 2: 비밀값 무시 확인**

Run: `touch .env && git check-ignore .env && rm .env`
Expected: `.env` 출력

- [ ] **Step 3: 첫 커밋 및 main 직접 push (유일한 예외)**

```bash
git add -A
git commit -m "chore: 저장소 구조 및 협업 규칙 세팅 (#15)"
git push -u origin main
```

- [ ] **Step 4: Public 전환 및 머지 방식 설정**

```bash
gh repo edit whoisyourbias/Trade101 --visibility public --accept-visibility-change-consequences
gh repo edit whoisyourbias/Trade101 --enable-merge-commit=false --enable-rebase-merge=false \
  --enable-squash-merge --delete-branch-on-merge
gh api -X PATCH repos/whoisyourbias/Trade101 -f squash_merge_commit_title=PR_TITLE -f squash_merge_commit_message=PR_BODY
```

- [ ] **Step 5: main 보호 규칙 적용**

```bash
gh api -X PUT repos/whoisyourbias/Trade101/branches/main/protection --input - <<'EOF'
{
  "required_status_checks": null,
  "enforce_admins": true,
  "required_pull_request_reviews": {
    "required_approving_review_count": 1,
    "dismiss_stale_reviews": true
  },
  "restrictions": null,
  "required_linear_history": true,
  "allow_force_pushes": false,
  "allow_deletions": false
}
EOF
```

- [ ] **Step 6: 보호 동작 확인**

Run: `git commit --allow-empty -m "test" && git push origin main`
Expected: `protected branch hook declined` 류로 거부. 이후 `git reset --hard HEAD~1`로 로컬 테스트 커밋 제거.

Run: `gh api repos/whoisyourbias/Trade101 -q '{v:.visibility,m:.allow_merge_commit,r:.allow_rebase_merge,s:.allow_squash_merge}'`
Expected: `{"m":false,"r":false,"s":true,"v":"public"}`

- [ ] **Step 7: 이슈 A 닫기** — PR이 없으므로 `gh issue close 15 --comment "첫 커밋 <sha>로 반영, main 보호 적용 확인"`.

---

### Task 2: 이슈 B (1/3) — 백엔드 프로젝트 생성, MySQL, Flyway

브랜치: `chore/16-backend-setup` (Task 2~4는 이 브랜치에서 커밋, Task 4 끝에 PR 1개)

**Files:**
- Create: `docker-compose.yml`
- Create: `backend/` (Initializr 생성물), `backend/src/main/resources/application.yml`, `application-local.yml`, `db/migration/V1__init.sql`
- Create: `backend/src/main/java/com/trade101/{infra/kiwoom,domain/{member,account,order,stock,portfolio,analysis}}/package-info.java`
- Create: `backend/src/test/java/com/trade101/Trade101ApplicationTests.java`, `TestcontainersConfiguration.java`
- Modify: `.env.example` (필요 시)

**Interfaces:**
- Produces: 실행 가능한 `./gradlew bootRun`(local 프로필), `./gradlew test` 기반 테스트(Testcontainers MySQL `mysql:8.4`, `@ServiceConnection`). 설정 속성 `trade101.kiwoom.base-url`, `trade101.kiwoom.app-key`, `trade101.kiwoom.secret-key`.

- [ ] **Step 1: 프로젝트 생성**

```bash
curl -s https://start.spring.io/starter.zip \
  -d type=gradle-project-kotlin -d language=java -d bootVersion=4.2.0 -d javaVersion=17 \
  -d groupId=com.trade101 -d artifactId=backend -d name=trade101 -d packageName=com.trade101 \
  -d dependencies=web,validation,data-jpa,mysql,flyway,actuator,lombok,testcontainers \
  -o /tmp/backend.zip && unzip -q /tmp/backend.zip -d backend
```
메인 클래스 이름을 `Trade101Application`으로 맞춘다. `build.gradle.kts`에 `org.springdoc:springdoc-openapi-starter-webmvc-ui`(Boot 4 호환 3.x 최신)를 추가한다.

- [ ] **Step 2: `docker-compose.yml`** — 서비스 `mysql`: `image: mysql:8.4`, 루트 `.env`의 `MYSQL_ROOT_PASSWORD`/`DB_NAME`/`DB_USERNAME`/`DB_PASSWORD`를 `MYSQL_*` 변수로 매핑, `command: --character-set-server=utf8mb4 --collation-server=utf8mb4_0900_ai_ci`, 포트 `3306:3306`, 이름 있는 볼륨 `trade101-mysql`, healthcheck `mysqladmin ping -h localhost`.

- [ ] **Step 3: 설정 파일**
  - `application.yml`: `spring.application.name=trade101`, `spring.profiles.default=local`, `spring.jpa.hibernate.ddl-auto=validate`, `spring.jpa.open-in-view=false`, `trade101.kiwoom.*` = `${KIWOOM_BASE_URL:https://mockapi.kiwoom.com}`, `${KIWOOM_APP_KEY:}`, `${KIWOOM_SECRET_KEY:}`, actuator 노출 `health`
  - `application-local.yml`: `spring.config.import=optional:file:../.env[.properties]`, datasource `jdbc:mysql://localhost:3306/${DB_NAME}`, `${DB_USERNAME}`, `${DB_PASSWORD}`
  - `V1__init.sql`: 실제 테이블 없이 주석 한 줄(스키마 시작점). 기능 테이블은 기능 이슈에서 추가

- [ ] **Step 4: 도메인 패키지 자리** — 위 Files의 `package-info.java`를 각 한 줄 Javadoc(도메인 설명)과 함께 생성. 도메인 하위 레이어 폴더(controller 등)는 만들지 않는다(빈 폴더는 git에 남지 않음, 규칙은 Task 4 문서에 명시).

- [ ] **Step 5: 컨텍스트 테스트** — `Trade101ApplicationTests.contextLoads()`가 `@Import(TestcontainersConfiguration.class)`로 MySQL 컨테이너 위에서 뜨고 Flyway V1이 적용되는지 확인.

Run: `cd backend && ./gradlew test`
Expected: `BUILD SUCCESSFUL`

- [ ] **Step 6: 로컬 실행 확인**

Run: `cp .env.example .env`(비밀번호 입력) → `docker compose up -d` → `docker compose ps`가 `healthy` → `cd backend && ./gradlew bootRun` → `curl localhost:8080/actuator/health`
Expected: `{"status":"UP"...}`

- [ ] **Step 7: 커밋** — `git status`에 `.env`가 없음을 확인하고 `chore: 백엔드 프로젝트 및 로컬 MySQL 구성 (#16)`.

---

### Task 3: 이슈 B (2/3) — 공통 응답과 전역 예외 처리

**Files:**
- Create: `backend/src/main/java/com/trade101/global/response/ApiResponse.java`
- Create: `backend/src/main/java/com/trade101/global/error/{ErrorCode,BusinessException,ErrorDetail,GlobalExceptionHandler}.java`
- Test: `backend/src/test/java/com/trade101/global/error/GlobalExceptionHandlerTest.java`

**Interfaces:**
- Produces:
  - `record ApiResponse<T>(boolean success, T data, ErrorDetail error)` + `static <T> ApiResponse<T> ok(T data)`, `static ApiResponse<Void> fail(ErrorCode code, String message)`
  - `record ErrorDetail(String code, String message)`
  - `enum ErrorCode { INVALID_INPUT(HttpStatus.BAD_REQUEST, "잘못된 요청입니다."), NOT_FOUND(HttpStatus.NOT_FOUND, "요청한 리소스를 찾을 수 없습니다."), INTERNAL_ERROR(HttpStatus.INTERNAL_SERVER_ERROR, "서버 오류가 발생했습니다.") }` — `getStatus()`, `getMessage()`
  - `class BusinessException extends RuntimeException` — 생성자 `(ErrorCode)`, `(ErrorCode, String message)`, `getErrorCode()`
  - `@RestControllerAdvice GlobalExceptionHandler` — `BusinessException`→코드의 상태, `MethodArgumentNotValidException`→`INVALID_INPUT`(message = `"<필드>: <기본 메시지>"`, 여러 개면 `, `로 연결), `NoResourceFoundException`→`NOT_FOUND`, 그 외 `Exception`→`INTERNAL_ERROR`(고정 메시지, 원인은 서버 로그에만 `log.error`)

- [ ] **Step 1: 실패하는 테스트 작성** — `@WebMvcTest` + 테스트 전용 `@RestController`(테스트 클래스 내부 static 클래스)로 아래를 검증:
  - `validationFailure_returns400`: `POST /test/validate` 바디 `{"name":""}`(`@NotBlank name`) → 400, `$.success=false`, `$.data` null, `$.error.code="INVALID_INPUT"`, `$.error.message` contains `"name"`
  - `businessException_usesErrorCodeStatus`: `GET /test/business` → `throw new BusinessException(ErrorCode.NOT_FOUND)` → 404, `$.error.code="NOT_FOUND"`
  - `unknownPath_returns404InApiResponse`: `GET /api/does-not-exist` → 404, `$.error.code="NOT_FOUND"`
  - `unexpectedException_hidesDetails`: `GET /test/boom` → `throw new IllegalStateException("secret-detail")` → 500, `$.error.code="INTERNAL_ERROR"`, 응답 본문에 `secret-detail`·`IllegalStateException` 미포함

- [ ] **Step 2: 실패 확인** — `./gradlew test --tests '*GlobalExceptionHandlerTest'` → 컴파일 실패(클래스 없음).

- [ ] **Step 3: 구현** — 위 Interfaces의 클래스 작성. `ApiResponse`는 null 필드도 직렬화되게 둔다(프론트 타입과 일치).

- [ ] **Step 4: 통과 확인** — 같은 명령 → 4개 PASS.

- [ ] **Step 5: 커밋** — `feat: 공통 응답 형식 및 전역 예외 처리 (#16)`

---

### Task 4: 이슈 B (3/3) — health API, Swagger, CORS, 백엔드 문서, PR

**Files:**
- Create: `backend/src/main/java/com/trade101/global/health/{HealthController,HealthResponse}.java`
- Create: `backend/src/main/java/com/trade101/global/config/{OpenApiConfig,WebConfig}.java`
- Test: `backend/src/test/java/com/trade101/global/health/HealthControllerTest.java`
- Create: `docs/convention/backend.md`, `docs/api/api-spec.md`
- Modify: `docs/setup/local.md` (백엔드, 문제 해결 절)

**Interfaces:**
- Consumes: `ApiResponse.ok(T)` (Task 3)
- Produces: `GET /api/health` → `ApiResponse<HealthResponse>`, `record HealthResponse(String status)`, status는 `"UP"` 고정. Swagger UI `/swagger-ui/index.html`. CORS: `/api/**`에 `http://localhost:5173` 허용.

- [ ] **Step 1: 실패하는 테스트** — `HealthControllerTest.health_returnsUp`: `@WebMvcTest(HealthController.class)`, `GET /api/health` → 200, `$.success=true`, `$.data.status="UP"`, `$.error` null.

- [ ] **Step 2: 실패 확인** — `./gradlew test --tests '*HealthControllerTest'` → 실패.

- [ ] **Step 3: 구현** — `HealthController`, `OpenApiConfig`(제목 `Trade101 API`, 버전 `v1`), `WebConfig`(CORS).

- [ ] **Step 4: 전체 테스트** — `./gradlew test` → `BUILD SUCCESSFUL`.

- [ ] **Step 5: 수동 확인** — `bootRun` 후 `curl localhost:8080/api/health` → `{"success":true,"data":{"status":"UP"},"error":null}`; 브라우저로 `localhost:8080/swagger-ui/index.html` 열림.

- [ ] **Step 6: 문서**
  - `docs/convention/backend.md`: 스펙의 backend 고정 구조와 도메인 내부 레이어(`controller/service/repository/entity/dto`), 엔티티는 `entity`·요청/응답은 `dto`의 `XxxRequest`/`XxxResponse`, 컨트롤러는 항상 `ApiResponse` 반환, 예외는 `BusinessException(ErrorCode)`로 던지고 새 코드는 `ErrorCode`에 추가, 스키마 변경은 Flyway `V<n>__<설명>.sql`만(ddl-auto=validate)
  - `docs/api/api-spec.md`: 공통 계약 블록, ErrorCode 표, "엔드포인트 상세는 Swagger 기준"
  - `docs/setup/local.md` 백엔드 절: `docker compose up -d` → `./gradlew bootRun`, Swagger 주소. 문제 해결: (1) `Communications link failure` → `docker compose ps`로 DB healthy 확인, (2) `Access denied for user` → `.env` 값과 볼륨 초기화(`docker compose down -v`) 안내, (3) DB 비번 변수 누락 → `.env` 존재 확인

- [ ] **Step 7: 커밋 & PR**

```bash
git add -A && git commit -m "feat: health API, Swagger, CORS 및 백엔드 문서 (#16)"
git push -u origin chore/16-backend-setup
gh pr create --title "chore: 백엔드 세팅 (#16)" --body "Closes #16 ..." --reviewer JangIkhwan
```
Expected: PR 생성, 리뷰 대기. 승인 전에는 머지 버튼이 비활성.

---

### Task 5: 이슈 C (1/2) — Vue 프로젝트, 레이아웃, 라우트

브랜치: `chore/17-frontend-setup` (main에서 분기. B의 머지를 기다리지 않아도 되며, 공통 계약만 따른다)

**Files:**
- Create: `frontend/` (create-vue 생성물), `frontend/.nvmrc`
- Create: `frontend/src/layouts/DefaultLayout.vue`
- Create: `frontend/src/views/{home/HomeView.vue,trade/TradeView.vue,portfolio/PortfolioView.vue,account/AccountView.vue}`
- Modify: `frontend/src/router/index.ts`, `frontend/src/App.vue`
- Create: `frontend/src/{api,components,stores,types,utils}/.gitkeep`(이후 파일이 생기면 제거)
- Test: `frontend/src/router/__tests__/router.spec.ts`

**Interfaces:**
- Produces: 라우트 이름·경로 `home:/`, `trade:/trade`, `portfolio:/portfolio`, `account:/account`. `DefaultLayout`은 헤더(서비스명 "Trade101")와 위 4개 메뉴 링크, `<RouterView />`를 가진다.

- [ ] **Step 1: 생성** — `nvm install 24 && nvm use 24` 후 `npm create vue@latest frontend -- --ts --router --pinia --vitest --eslint-with-prettier`. 데모 컴포넌트(HelloWorld, TheWelcome, icons, AboutView, counter store)는 삭제. `.nvmrc`에 `24`.

- [ ] **Step 2: 실패하는 테스트** — `router.spec.ts`: 4개 경로 각각 `router.push(path)` 후 `router.currentRoute.value.name`이 기대 이름과 일치.

- [ ] **Step 3: 실패 확인** — `npm run test:unit -- --run` → 실패.

- [ ] **Step 4: 구현** — 라우터, 레이아웃, placeholder 뷰(각 화면 제목 한 줄). 뷰는 lazy import.

- [ ] **Step 5: 확인** — `npm run test:unit -- --run`, `npm run lint`, `npm run build` 모두 성공. `npm run dev`로 4개 메뉴 이동 확인.

- [ ] **Step 6: 커밋** — `chore: Vue 프로젝트 및 공통 레이아웃·라우트 구성 (#17)`

---

### Task 6: 이슈 C (2/2) — API 클라이언트, 백엔드 연동, 프론트 문서, PR

**Files:**
- Create: `frontend/src/types/api.ts`, `frontend/src/api/http.ts`, `frontend/src/api/health.ts`
- Modify: `frontend/vite.config.ts`, `frontend/src/views/home/HomeView.vue`
- Test: `frontend/src/views/home/__tests__/HomeView.spec.ts`
- Create: `docs/convention/frontend.md`; Modify: `docs/setup/local.md` (프론트 절)

**Interfaces:**
- Consumes: 공통 계약 `GET /api/health` (Task 4)
- Produces:
  - `types/api.ts`: `interface ApiError { code: string; message: string }`, `interface ApiResponse<T> { success: boolean; data: T | null; error: ApiError | null }`
  - `api/http.ts`: `export const http` = axios 인스턴스(`baseURL: '/api'`, `timeout: 5000`)
  - `api/health.ts`: `export function getHealth(): Promise<{ status: string }>` — `success=false`면 `error.message`로 throw
  - `vite.config.ts`: `server.proxy['/api'] = { target: 'http://localhost:8080', changeOrigin: true }`

- [ ] **Step 1: 실패하는 테스트** — `HomeView.spec.ts`, `api/health`를 `vi.mock`:
  - `shows server status when health succeeds`: `getHealth` → `{status:'UP'}` → 화면에 `서버 상태: UP`
  - `shows connection failure when backend is down`: `getHealth` reject → 화면에 `서버 연결 실패`

- [ ] **Step 2: 실패 확인** — `npm run test:unit -- --run` → 실패.

- [ ] **Step 3: 구현** — 위 Interfaces 작성. `HomeView`는 마운트 시 `getHealth()` 호출, 로딩 중 `확인 중...`.

- [ ] **Step 4: 확인** — 테스트·lint·build 통과. 백엔드 켠 상태에서 `npm run dev` → 홈에 `서버 상태: UP`; 백엔드 끈 상태 → `서버 연결 실패`.

- [ ] **Step 5: 문서** — `docs/convention/frontend.md`: 스펙의 frontend 고정 구조, 화면은 `views/<도메인>/XxxView.vue`, API 호출은 `api/<도메인>.ts`에서만(컴포넌트에서 axios 직접 호출 금지), 응답 타입은 `types/`, 스토어 `stores/<도메인>.ts`의 `useXxxStore`. `docs/setup/local.md` 프론트 절: `nvm use` → `npm ci` → `npm run dev`, 프록시 설명, 문제 해결(Node 버전 오류 → `nvm use`).

- [ ] **Step 6: 커밋 & PR** — `feat: API 클라이언트 및 백엔드 health 연동 (#17)` 후 push, `gh pr create --title "chore: 프론트 세팅 및 백엔드 연동 (#17)" --body "Closes #17 ..." --reviewer JangIkhwan`.

---

## 실행 범위의 끝

PR 2개(B, C)가 리뷰 대기 상태가 되면 이 계획은 끝난다. 승인과 스쿼시 머지는 팀원이 한다(관리자도 승인 없이 머지 불가). C를 B보다 먼저 머지해도 동작에는 문제가 없지만, 연동 수동 확인은 B 머지 후 main에서 한 번 더 한다.
