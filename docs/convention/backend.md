# 백엔드 컨벤션

## 패키지 구조 (고정)

최상위 패키지는 `com.trade101` 아래 `global`, `infra`, `domain` 세 가지만 둔다. 새 최상위 패키지를 만들지 않는다.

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

## 도메인 내부 레이어

각 도메인 패키지 내부는 아래 레이어로 나눈다.

```
domain/order/
├── controller/
├── service/
├── repository/
├── entity/
├── dto/
└── gateway/      # 외부 연동 인터페이스 (필요한 도메인만)
```

- 엔티티는 `entity`에 둔다.
- 요청/응답 객체는 `dto`에 두고 `XxxRequest` / `XxxResponse`로 이름 짓는다. 엔티티를 API로 직접 노출하지 않는다.
- 키움 등 외부 연동은 `gateway`에 인터페이스로 두고, 구현은 `infra`에 둔다. 도메인은 `infra` 클래스를 import하지 않는다. 키움 연동 구조는 [키움 연동 구조 설계](../design/2026-12-03-kiwoom-infra-design.md)를 따른다.

## API 응답

- 일반 컨트롤러는 `ApiResponse<T>`를 반환한다. 성공은 `ApiResponse.ok(data)`. SSE 연결 성공은 [SSE 계약](../api/sse.md)의 스트림 형식을 따른다.
- 응답 형식과 에러 코드는 [api-spec.md](../api/api-spec.md)를 따른다.

## 예외 처리

- 비즈니스 오류는 `BusinessException(ErrorCode)`로 던진다. 컨트롤러에서 직접 에러 응답을 만들지 않는다.
- 새 오류가 필요하면 `ErrorCode`에 코드를 추가한다.
- 변환은 `GlobalExceptionHandler`가 맡는다. 예상하지 못한 예외의 상세 내용은 클라이언트에 노출하지 않는다.

## DB 스키마

- 스키마 변경은 Flyway 마이그레이션 `src/main/resources/db/migration/V<n>__<설명>.sql`로만 한다. 이미 적용된 파일은 수정하지 않고 새 버전을 추가한다.
- `spring.jpa.hibernate.ddl-auto=validate`이므로 Hibernate가 스키마를 바꾸지 않는다. 엔티티와 마이그레이션이 다르면 앱이 시작되지 않는다.

## 코드 가독성

- 복잡한 검증 조건은 의미를 드러내는 이름의 메서드로 분리한다.
- 하나의 메서드가 여러 책임을 수행하면 처리 단계별로 메서드를 분리한다.
- 메서드 안에서 처리 맥락이 바뀌면 빈 줄로 구분한다.
- 조건문·예외 처리를 한 줄로 압축하지 않고 중괄호와 줄바꿈을 사용한다.
- 단순히 메서드 수를 늘리기보다 호출부에서 의도와 흐름이 쉽게 읽히도록 작성한다.

## 주석

- 코드만으로 이해할 수 있는 주석은 작성하지 않고, 기존의 불필요한 주석은 삭제한다.
- 코드만으로 알기 어려운 이유·제약·주의사항만 한글로 설명한다.

## 테스트

WebSocket을 포함한 모든 백엔드 테스트에 다음 규칙을 적용한다.

- 테스트 메서드에는 기대 동작을 설명하는 한글 `@DisplayName`을 반드시 붙인다.
- 메서드명은 `테스트대상메서드이름_기대하는행위_테스트조건()` 형식으로 작성한다.
  예: `getServiceCredential_returnsConfiguredCredential_credentialsConfigured()`.
- 본문은 `// given`(준비), `// when`(실행), `// then`(검증)으로 구분한다.

- 컨트롤러는 `@WebMvcTest`로, 전체 컨텍스트와 DB는 Testcontainers 기반 테스트로 확인한다.
- `./gradlew test`가 통과해야 PR을 올린다.
