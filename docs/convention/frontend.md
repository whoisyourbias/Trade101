# 프론트엔드 컨벤션

Vue 3 + TypeScript + Vite + Pinia + Vue Router 기반이다. 아래 구조를 고정하며, `src/` 아래에 새 최상위 폴더를 만들지 않는다.

## 폴더 구조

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

## 규칙

- 화면은 `views/<도메인>/XxxView.vue`에 둔다. (예: `views/trade/TradeView.vue`)
- 여러 화면에서 쓰는 컴포넌트만 `components/`에 둔다. 한 화면에서만 쓰면 해당 `views/<도메인>/` 아래에 둔다.
- API 호출은 `api/<도메인>.ts`에서만 한다. 컴포넌트·스토어에서 axios를 직접 호출하지 않고, `api/http.ts`의 `http` 인스턴스를 거친 API 함수를 사용한다.
- API 요청/응답 타입은 `types/`에 둔다. 공통 응답 형식은 `types/api.ts`의 `ApiResponse<T>`이며, API 함수는 실패 시 `ApiError(code, message, status)`(`api/errors.ts`)를 던진다. 화면은 `error.message`를 보여주거나 `code`로 분기한다.
- 스토어는 `stores/<도메인>.ts`에 두고 `useXxxStore` 이름을 쓴다. (예: `stores/order.ts` → `useOrderStore`)
- 테스트는 대상 옆 `__tests__/`에 `*.spec.ts`로 둔다.
- 컴포넌트 파일명은 PascalCase, 그 외 파일은 camelCase 또는 소문자 도메인명을 쓴다.

## 검사 명령

`npm run lint`, `npm run test:unit -- --run`, `npm run build`가 모두 통과해야 PR을 올린다.
