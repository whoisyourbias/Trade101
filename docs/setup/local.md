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
(나머지 값은 미리 채워져 있습니다), 비어 있으면 `bootRun`이 해결되지 않은 DB 플레이스홀더 때문에 실패합니다.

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

## 프론트

## 문제 해결

### 백엔드

- **`Communications link failure`**: DB에 연결하지 못한 것입니다. `docker compose ps`로 `mysql`이 healthy인지 확인하세요.
- **`Access denied for user`**: `.env`의 DB 계정/비밀번호가 DB에 저장된 값과 다릅니다. MySQL은 최초 생성 시의 값을 볼륨에 저장하므로 `.env`를 바꿨다면 `docker compose down -v`로 볼륨을 지우고(데이터 삭제) 다시 `docker compose up -d` 하세요.
- **DB 비밀번호 등 변수 누락 / 플레이스홀더 오류**: `.env` 파일이 있는지, 값이 채워졌는지 확인하세요.
- **3306 포트 사용 중**: `.env`에 `DB_PORT=3307`처럼 다른 포트를 지정하고 `docker compose up -d`를 다시 실행하세요. 앱도 같은 `DB_PORT`를 읽습니다.
- **8080 포트 사용 중**: `./gradlew bootRun --args='--server.port=8081'`로 8081 포트에서 실행하세요. 이때 프론트는 `VITE_API_PROXY_TARGET=http://localhost:8081 npm run dev`로 실행하세요.
