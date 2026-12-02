# Trade101 프로젝트 초기 세팅 설계

작성일: 2026-12-02

## 의도

주식 초보자를 위한 모의투자 서비스(SSAFY 관통 PJT, 2인, 최종발표 2026-12-24)의 개발 뼈대를 만든다.
기존 GitHub 이슈 13개(#1~#14)는 너무 잘게 쪼개져 있고 기획(키움 API·SSE)을 반영하지 못했으므로 전부 닫고,
큰 단위 3개 이슈로 다시 시작한다.

## 목표

- 이슈 → PR → 리뷰 1건 승인 → 스쿼시 머지 흐름을 GitHub가 **강제**한다.
- `backend/`(Spring Boot) + `frontend/`(Vue) 한 저장소에서 둘 다 로컬로 띄우고 서로 통신하는 것까지 확인한다.
- 1차조사 구조(키움 키·토큰·WebSocket은 Spring Boot가 관리, Vue는 SSE만 수신)를 받을 자리를 마련한다.

## 비목표

- 키움 API 실제 연동, 주문/잔고/시세 기능 구현 (세팅 이후 기능 이슈에서 진행)
- 배포 환경 구성 (기존 #14 범위, 기능 개발 후 별도 이슈)
- GitHub Actions CI (기존 #12를 이미 닫음 → 이번 범위에서 제외, 필요하면 나중에 추가)

## 반(反)목표

- 키움 앱키/시크릿키나 DB 비밀번호가 저장소에 커밋되는 것 (저장소가 Public이 되므로 치명적)
- 리뷰 없이 main에 코드가 들어갈 수 있는 상태로 남는 것

## 제약

- 저장소 `whoisyourbias/Trade101`, 무료 플랜. Private에서는 브랜치 보호/Ruleset 불가 → **Public 전환**(사용자 결정).
- 협업자: whoisyourbias(관리자), JangIkhwan.
- 현재 저장소에 커밋이 없다 → 첫 커밋은 main에 직접 push, 그 직후 보호 규칙 적용.
- 로컬: Java 17, Node 20.18.3(nvm), Docker 28. Vite 8은 Node ^20.19 / >=22.12 필요.

## 접근 방식

| 방식 | 내용 | 판단 |
|---|---|---|
| **1. 모노레포 + 개발 서버 분리** | Spring `:8080`, Vite `:5173`(`/api` 프록시), MySQL은 docker compose | **채택**. 프론트 즉시 반영, SSE 구조와 그대로 맞음 |
| 2. 모노레포 + Vue 빌드를 jar에 포함 | jar 하나로 배포 | 개발 루프가 느림. 필요하면 1 위에 빌드 단계만 추가 가능 |
| 3. 저장소 2개 | backend/frontend 분리 | 리뷰 절차가 두 배, API 변경이 PR 2개로 쪼개짐 → 제외 |

## 결정 사항

### 사용자 결정
- 기존 열린 이슈 전부 닫기, 새 이슈는 큰 단위 3개
- 이슈 → PR → 승인 1건 필수 → 스쿼시 머지만 허용
- 저장소 Public 전환
- 구조: 접근 방식 1

### 제안(빌더 판단, 수정 가능)
- 기존 이슈는 `not planned`로 닫고 "새 이슈로 재구성" 코멘트를 남긴다.
- 버전: Spring Boot 4.2.0 / Java 17 / Gradle(Kotlin DSL) Wrapper, Vue 3.5 + TypeScript + Vite 8, Node 24 LTS(`.nvmrc`), MySQL 8.4 LTS.
  - Java 17: 두 사람 모두 추가 설치 없이 시작 가능(Boot 4 최소 버전).
  - Node: 현재 20.18.3은 Vite 8 불가 → `nvm install 24` 필요.
- DB 마이그레이션: Flyway. API 문서: springdoc-openapi. 상태 확인: Actuator `/actuator/health`.
- 패키지: `com.trade101` (도메인별 패키지 구조).
- 프론트 상태/HTTP: Pinia, Vue Router, axios.

## 폴더 구조 (고정)

아래 구조를 고정한다. 기능 개발 시에도 이 틀을 벗어나는 최상위 폴더/패키지를 새로 만들지 않는다.
세팅 단계에서는 각 도메인 폴더에 `.gitkeep` 또는 `package-info.java`만 두고 내용은 비워 둔다.

### 루트

```
Trade101/
├── .github/
│   ├── ISSUE_TEMPLATE/
│   │   ├── feature.md
│   │   └── bug.md
│   └── pull_request_template.md
├── backend/                  # Spring Boot
├── frontend/                 # Vue
├── docs/                     # 아래 "docs" 참고
├── docker-compose.yml        # 로컬 MySQL
├── .env.example              # 환경 변수 예시 (.env는 커밋 금지)
├── .editorconfig
├── .gitignore
└── README.md
```

### backend (도메인별 패키지)

```
backend/
├── build.gradle.kts
├── settings.gradle.kts
├── gradlew, gradlew.bat, gradle/wrapper/
└── src/
    ├── main/
    │   ├── java/com/trade101/
    │   │   ├── Trade101Application.java
    │   │   ├── global/                 # 도메인 공통
    │   │   │   ├── config/             # Web(CORS), JPA, OpenAPI 등 설정
    │   │   │   ├── response/           # 공통 API 응답 형식
    │   │   │   ├── error/              # ErrorCode, BusinessException, GlobalExceptionHandler
    │   │   │   └── health/             # 확인용 health API
    │   │   ├── infra/
    │   │   │   └── kiwoom/             # 키움 REST·WebSocket 클라이언트, 토큰 관리
    │   │   └── domain/
    │   │       ├── member/             # 회원
    │   │       ├── account/            # 계좌·잔고
    │   │       ├── order/              # 주문·체결·취소
    │   │       ├── stock/              # 종목·실시간 시세(SSE)
    │   │       ├── portfolio/          # 포트폴리오
    │   │       └── analysis/           # 투자성향 분석
    │   └── resources/
    │       ├── application.yml
    │       ├── application-local.yml
    │       └── db/migration/           # Flyway: V1__init.sql ...
    └── test/java/com/trade101/
```

각 도메인 패키지 내부는 레이어별로 고정한다:

```
domain/order/
├── controller/
├── service/
├── repository/
├── entity/
└── dto/
```

### frontend (기능별 폴더)

```
frontend/
├── .nvmrc
├── package.json, package-lock.json
├── vite.config.ts, tsconfig*.json, eslint.config.ts, .prettierrc.json
├── index.html
├── public/
└── src/
    ├── main.ts
    ├── App.vue
    ├── api/                # axios 인스턴스(http.ts) + 도메인별 API 함수(order.ts 등)
    ├── assets/             # 전역 스타일, 이미지
    ├── components/         # 여러 화면에서 쓰는 공통 컴포넌트
    ├── layouts/            # DefaultLayout.vue (헤더·사이드 메뉴)
    ├── router/             # index.ts
    ├── stores/             # Pinia 스토어 (도메인별 파일)
    ├── types/              # API 요청/응답 타입
    ├── utils/              # 숫자·금액·날짜 포맷 등
    └── views/              # 라우트 단위 화면, 도메인별 하위 폴더
        ├── home/
        ├── trade/          # 모의투자(시세·주문)
        ├── portfolio/
        └── account/
```

### docs

코드와 함께 바뀌어야 하는 문서만 저장소에 둔다. 기획·회의록·일정은 Notion에 두고 여기에는 링크만 남긴다(중복 관리 금지).

```
docs/
├── README.md                 # 문서 목차 + Notion 팀스페이스 링크
├── convention/               # 협업 규칙
│   ├── git.md                # 브랜치 이름, 커밋 메시지, 이슈→PR→리뷰→스쿼시 머지 흐름
│   ├── backend.md            # 패키지 구조, 네이밍, 응답·예외 규칙
│   └── frontend.md           # 폴더 구조, 컴포넌트·스토어 네이밍
├── design/                   # 기능·구조 설계 문서: YYYY-MM-DD-<주제>-design.md
├── plans/                    # 구현 계획: YYYY-MM-DD-<주제>-plan.md
├── api/
│   ├── api-spec.md           # 우리 API 규약(공통 응답 형식, 에러 코드). 엔드포인트 상세는 Swagger가 기준
│   └── kiwoom/               # 키움 API 정리(TR 코드, 필드 매핑, 호출 한도). Notion 1차조사 요약
├── db/
│   └── erd.md                # ERD(Mermaid) + 테이블 설명. 스키마 원본은 Flyway 마이그레이션
└── setup/
    └── local.md              # 로컬 실행 상세(Node/Java 설치, .env, docker compose, 문제 해결)
```

- 루트 `README.md`는 프로젝트 소개 + 빠른 실행만 두고, 상세는 `docs/` 링크로 넘긴다.
- 세팅 단계에서 내용을 채우는 문서: `docs/README.md`, `convention/*`, `api/api-spec.md`, `setup/local.md`, 이 설계 문서.
  `api/kiwoom/`, `db/erd.md`는 빈 자리(`.gitkeep` 또는 제목만)로 두고 기능 이슈에서 채운다.

## 이슈 구성 (각 이슈 = PR 1개)

### 이슈 A. 협업 규칙 및 저장소 설정
- 루트 `README.md`(소개, 구조, 로컬 실행법, 브랜치/커밋 규칙), `.gitignore`, `.editorconfig`
- `.github/ISSUE_TEMPLATE/`(기능/버그), `.github/pull_request_template.md`(`Closes #` 포함)
- `docs/` 구조 생성: `docs/README.md`, `convention/git.md`, `setup/local.md`(초안), 이 설계 문서와 구현 계획
- 저장소 설정: Public 전환, merge commit·rebase 끄기(스쿼시만), 스쿼시 커밋 메시지 = PR 제목
- main 보호: PR 필수, 승인 1건, 새 커밋 push 시 기존 승인 무효화, 직접 push·강제 push·삭제 금지
- **예외:** 저장소가 비어 있어 이 이슈만 main에 직접 커밋 후 보호를 건다.
- 완료 조건: 보호 적용 후 main 직접 push가 거부되는지, 승인 없는 PR이 머지 불가인지 확인

### 이슈 B. 백엔드 세팅
- `backend/` Spring Boot 프로젝트 (Web, Validation, Data JPA, MySQL, Flyway, Actuator, springdoc, Lombok, Test)
- `docker-compose.yml`(루트): MySQL 8.4, utf8mb4, 볼륨, healthcheck, 앱 전용 계정
- 설정: `application.yml` + `local` 프로필, 비밀값은 환경 변수(`.env`, 커밋 금지) / `.env.example` 커밋
  - 키움 관련 키 자리(`KIWOOM_APP_KEY`, `KIWOOM_SECRET_KEY`, `KIWOOM_BASE_URL` 모의투자 기본값)만 마련
- Flyway 초기 마이그레이션 1개(`V1__init.sql`)
- 공통 API 응답 형식 + 전역 예외 처리(`@RestControllerAdvice`)
- 문서: `docs/convention/backend.md`, `docs/api/api-spec.md`, `docs/setup/local.md` 백엔드 부분
- 확인용 `GET /api/health`(또는 ping) 엔드포인트 + 컨텍스트 로드 테스트
- 완료 조건: `docker compose up -d` → `./gradlew bootRun` → health OK, `./gradlew test` 통과, Swagger UI 열림

### 이슈 C. 프론트 세팅 및 백엔드 연동
- `frontend/` create-vue 기반: TypeScript, Vue Router, Pinia, ESLint + Prettier
- `.nvmrc`, `package-lock.json` 커밋
- 공통 레이아웃(헤더/사이드 메뉴 자리), 라우트 뼈대(홈, 모의투자, 포트폴리오 placeholder)
- axios 인스턴스(`/api` 기준) + Vite dev 프록시 `/api → :8080`
- 문서: `docs/convention/frontend.md`, `docs/setup/local.md` 프론트 부분
- 홈 화면에서 백엔드 health 호출 결과 표시
- 완료 조건: `npm run dev`로 화면에서 백엔드 응답 확인, `npm run build`·`npm run lint` 통과

## 빌더에게 맡기는 것
- 세부 의존성 버전(위 메이저 버전 범위 안), 디렉터리 내부 패키지 이름, 공통 응답 필드 이름, 레이아웃 스타일링
- README 문구, 템플릿 세부 항목
