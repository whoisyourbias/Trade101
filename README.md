# Trade101

주식 초보자를 위한 모의투자 서비스입니다. (SSAFY 관통 프로젝트)

## 팀원

- whoisyourbias
- JangIkhwan

## 기술 스택

| 영역 | 스택 |
|---|---|
| Backend | Java 17, Spring Boot, Gradle(Kotlin DSL), Flyway, springdoc-openapi |
| Frontend | Vue 3, TypeScript, Vite, Pinia, Vue Router, axios |
| DB | MySQL 8.4 (docker compose) |

## 폴더 구조

```
Trade101/
├── backend/     # Spring Boot (도메인별 패키지)
├── frontend/    # Vue (기능별 폴더)
├── docs/        # 협업 규칙, 설계, API, DB, 로컬 실행 문서
└── .github/     # 이슈·PR 템플릿
```

## 빠른 실행

```bash
cp .env.example .env   # 비밀번호 값 채우기
docker compose up -d
(cd backend && ./gradlew bootRun)                   # 터미널 1
cd frontend && nvm use && npm ci && npm run dev     # 터미널 2
```

자세한 방법은 [로컬 실행 가이드](docs/setup/local.md)를 참고하세요.

## 협업 규칙

이슈 생성 → 브랜치 → PR → 상대방 승인 1건 → Squash and merge 순서로 진행합니다.
브랜치 이름과 커밋 메시지 규칙은 [docs/convention/git.md](docs/convention/git.md)에 있습니다.

## 문서

문서 목차는 [docs/README.md](docs/README.md)를 참고하세요.
