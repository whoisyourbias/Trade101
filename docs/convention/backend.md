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

## Swagger 명세 작성

- 컨트롤러의 Swagger 명세는 같은 `controller` 패키지의 `XxxApi` 인터페이스에 작성한다. 구현 클래스는 해당 인터페이스를 구현하고 메서드에 `@Override`를 붙인다.
- `@Tag`, `@Operation`, `@Parameter`, Swagger 요청 본문·응답·보안 명세는 인터페이스에 둔다. Spring 요청 매핑·인증·입력 바인딩 어노테이션과 실행 로직은 구현 클래스에 둔다.
- Swagger 어노테이션은 개별 타입을 명시적으로 import하고 사용부에는 `@ApiResponse`, `@RequestBody`처럼 단순 이름을 쓴다. 어노테이션 사용부에 전체 패키지 경로를 쓰거나 와일드카드로 import하지 않는다.
- Swagger `ApiResponse`와 공통 응답 `ApiResponse<T>`의 이름이 충돌하면 인터페이스에서는 Swagger 어노테이션을 import하고 공통 응답 타입에 전체 패키지 경로를 쓴다. Swagger `RequestBody`와 Spring `RequestBody`는 인터페이스와 구현 클래스에서 각각 import한다.
- 기존 코드를 일괄 변경하지 않으며 새로 작성하거나 수정하는 API부터 적용한다. DTO의 스키마 어노테이션은 DTO에 둔다.
- 명세를 이동할 때 기존 HTTP 계약을 보존하고, 생성된 `/v3/api-docs`에서 경로·요청·응답·인증 명세를 확인한다.

```java
// OrderPlacementApi.java (공통 타입 import는 생략)
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.responses.ApiResponse;

public interface OrderPlacementApi {
    @Operation(summary = "모의투자 매수 주문", responses = @ApiResponse(responseCode = "200", description = "접수 확인"))
    com.trade101.global.response.ApiResponse<OrderAcceptedResponse> buy(
            Identity identity, String key, PlaceOrderRequest body,
            HttpServletRequest request, HttpServletResponse response);
}

// OrderPlacementController.java (공통 타입 import와 생성자는 생략)
import com.trade101.global.response.ApiResponse;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/me/orders")
public class OrderPlacementController implements OrderPlacementApi {
    private final OrderPlacementService orderPlacementService;

    @Override
    @PostMapping("/buy")
    public ApiResponse<OrderAcceptedResponse> buy(@AuthenticationPrincipal Identity identity,
            @RequestHeader(value = "Idempotency-Key", required = false) String key,
            @RequestBody PlaceOrderRequest body, HttpServletRequest request, HttpServletResponse response) {
        response.setHeader("Cache-Control", "no-store");
        return ApiResponse.ok(orderPlacementService.buy(identity, key,
                (String) request.getAttribute(OrderRequestIdFilter.ATTRIBUTE), body));
    }
}
```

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

## 서비스 메서드

- 서로 다른 사용자 행위는 의미가 드러나는 public 메서드로 제공한다. 예: 매수 `buy(...)`, 매도 `sell(...)`.
- 공통 처리 절차는 private 메서드나 공통 협력 객체로 재사용한다.
- 코드 중복을 줄이기 위해 서로 다른 행위를 public 메서드의 문자열·boolean 인자로 선택하게 만들지 않는다.

## 타입 명시

- 프로덕션 코드의 지역 변수는 명시적 타입으로 선언하고 `var`를 사용하지 않는다. 반복문과 try-with-resources에도 적용한다.
- 테스트 코드에는 이 규칙을 강제하지 않는다.
- 기존 코드를 일괄 변경하지 않으며 새로 작성하거나 수정하는 코드부터 적용한다.

## 변수 이름

- 주입받는 필드는 타입의 역할을 드러내는 이름으로 작성한다. 예: `OrderLogService orderLogService`, `OrderGateway orderGateway`, `MemberSessionService memberSessionService`.
- 서비스·저장소 객체에 `logs`, `sessions`처럼 컬렉션으로 오해하기 쉬운 이름을 사용하지 않는다.
- 지역 변수도 업무상 의미를 드러낸다. 예: `stockCodeNode`, `orderTypeNode`, `orderLog`.
- 이름을 짧게 만들기 위한 축약보다 호출부의 이해를 우선한다.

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
