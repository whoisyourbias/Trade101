# 로컬 실행 가이드

## 필요 도구

- Java 17
- Node 24 (nvm 사용: `nvm install 24 && nvm use`)
- Docker

## 환경 변수 (.env)

```bash
cp .env.example .env
```

`.env`의 비어 있는 값(DB 비밀번호, 키움 키 등)을 직접 채웁니다.
`.env`는 커밋하지 않습니다.

## 백엔드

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

#### 프론트 문제 해결

- Node 버전 오류가 나면 `frontend`에서 `nvm use`를 실행합니다. (필요하면 `nvm install 24`)
- `Port 5173 is already in use`가 나오면 포트를 쓰는 다른 프로세스를 종료합니다. 개발 서버 포트는 5173으로 고정되어 있습니다.
- 홈 화면에 `서버 연결 실패`가 보이면 백엔드가 실행 중인지, 포트가 8080인지 확인합니다. 다른 포트라면 `VITE_API_PROXY_TARGET`을 지정합니다.

## 문제 해결
