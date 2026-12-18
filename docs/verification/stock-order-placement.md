# 모의투자 주문 패널 검증 (#138)

확인일 2026-12-18

[기능 설계](../design/2026-12-18-stock-order-placement-design.md)의 T01~T36을 제어된 주문 응답과 기존 주문 로그 테스트로 검증했다.

## 실행 결과

| 검증 | 환경 및 명령 | 결과 |
| --- | --- | --- |
| 백엔드 전체 | Java 17, `./gradlew test --offline` | 1,010건, 실패 0건, 오류 0건, 기존 외부 실시간·브라우저 부하 검증 3건 건너뜀 |
| 백엔드 HTTP 경곗값 추가 검증 | `./gradlew test --offline --tests 'com.trade101.domain.order.controller.OrderPlacementControllerTest'` | 49건, 실패·오류 0건 |
| 프론트엔드 전체 | Node 24.17.0, `npm run test:unit -- --run` | 23개 파일, 235건 통과 |
| 프론트엔드 정적 검사 및 빌드 | `npm run lint:check`, `npm run build` | 통과 |
| 브라우저 | 빌드 이후 `node scripts/stock-order-panel.mjs` | Chrome 1280×900 지정가 매수, 390×844 시장가 매도 및 지연 응답 중 화면 이동 통과 |

백엔드 전체 실행 이후 HTTP 경곗값 검증 4건을 추가하고 해당 컨트롤러 테스트 전체를 다시 실행했다. 이후 변경은 테스트와 검증 문서에 한정된다.

## 인수 시나리오

| ID | 검증 근거 | 결과 |
| --- | --- | --- |
| T01~T02, T26~T29 | `StockDetailView.spec.ts`: 현재 종목·방향, 닫기·재열기 초기화, 종목 이동 후 늦은 응답 무시, 미확인 후 명시적 새 주문, SSE 가격 갱신 중 입력 및 확인 조건 유지 | 통과 |
| T03~T09 | `StockOrderPanel.spec.ts`: 시장가 전환과 가격 초기화, 정수 입력 경곗값·오류, 확인 및 수정, 최종 제출 전 POST 없음 | 통과 |
| T10~T13 | `order.spec.ts`: 매수·매도 × 지정가·시장가, 종목코드 원문, JSON 정수, 시장가 가격 생략, CSRF 및 멱등성 헤더, 10초 주문 타임아웃 | 통과 |
| T14~T15 | `StockOrderPanel.spec.ts`, `order.spec.ts`: 동기 연속 이벤트와 응답 대기 중 수정·닫기 차단, CSRF 조회 실패 시 POST 없음 | 통과 |
| T16~T20, T25 | `StockOrderPanel.spec.ts`, `order.spec.ts`: 접수 번호 원문, 거절 후 새 UUID, 처리 중·미확인 안내, 비정상 성공 응답 거절 | 통과 |
| T21~T24 | `order.spec.ts`, `StockOrderPanel.spec.ts`, `auth.spec.ts`: POST 이후 타임아웃·연결 실패, CSRF 갱신, 한도 오류 및 동일 UUID 명시적 재제출 | 통과 |
| T30 | `scripts/stock-order-panel.mjs`: 제어된 HTTP·SSE 응답으로 데스크톱·모바일 패널 및 차트 배치, 주문 입력·확인·접수, 지연 응답과 종목 이동 | 통과 |
| T31~T34 | `OrderPlacementServiceTest`, `OrderPlacementControllerTest`: 두 방향의 종목코드 및 경곗값 게이트웨이 전달, 부적합 종목·JSON 입력 거절, 시장가 가격 생략 계약 | 통과 |
| T35~T36 | `OrderPlacementIntegrationTest`: MySQL Testcontainers 멱등성 회귀, 생성된 `/v3/api-docs`의 두 경로·입력 패턴·범위·세션·UUID 헤더·응답 명세 | 통과 |

## 구현 확인

- 주문 방향은 패널을 열 때 선택한다. 열린 패널에서는 현재 주문을 닫은 뒤 다른 방향을 선택할 수 있다. 제출 중에는 닫기와 수정도 차단한다.
- 주문 전송이 확실히 시작되지 않은 오류는 명시적 재제출을 제공한다. 확인 조건이 같으면 UUID를 유지하고, 확정 거절 또는 변경된 조건의 새 주문에는 새 UUID를 사용한다.
- 처리 중, 접수 여부가 불명확한 응답, 비정상 성공 응답은 추가 POST 없이 결과를 안내한다.
- 실제 키움 모의투자 주문 실행 및 체결 관찰은 이번 자동 검증에서 수행하지 않았다.
