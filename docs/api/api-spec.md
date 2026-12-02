# API 규약

우리 API의 공통 규약만 다룬다. **엔드포인트 상세(경로, 요청/응답 필드)는 Swagger가 기준**이다.
앱 실행 후 `http://localhost:8080/swagger-ui/index.html`에서 확인한다.

## 공통 응답 형식

모든 응답은 아래 형태다.

성공:

```json
{
  "success": true,
  "data": { "status": "UP" },
  "error": null
}
```

실패:

```json
{
  "success": false,
  "data": null,
  "error": {
    "code": "INVALID_INPUT",
    "message": "name: must not be blank"
  }
}
```

- 성공이면 `data`에 결과가, `error`는 `null`이다.
- 실패이면 `data`는 `null`이고 `error`에 `code`와 `message`가 들어간다.
- HTTP 상태 코드도 에러 코드에 맞게 함께 내려간다.

## ErrorCode

| code | HTTP 상태 | 기본 메시지 | 사용처 |
|------|-----------|-------------|--------|
| `INVALID_INPUT` | 400 | 잘못된 요청입니다. | 검증 실패, 잘못된 JSON, 누락/잘못된 타입의 파라미터 |
| `NOT_FOUND` | 404 | 요청한 리소스를 찾을 수 없습니다. | 없는 경로, 없는 리소스 |
| `METHOD_NOT_ALLOWED` | 405 | 지원하지 않는 HTTP 메서드입니다. | 허용되지 않은 HTTP 메서드 |
| `INTERNAL_ERROR` | 500 | 서버 오류가 발생했습니다. | 예상하지 못한 오류(상세 내용은 노출하지 않음) |

그 외 Spring MVC가 던지는 4xx(예: 415 지원하지 않는 Content-Type, 406)는 실제 HTTP 상태 코드를 유지하고 `INVALID_INPUT` 코드로 내려간다.

새 코드는 백엔드 `ErrorCode`에 추가하고 이 표도 함께 갱신한다.

## 확인용 API

`GET /api/health` → `{"success":true,"data":{"status":"UP"},"error":null}`

## CORS

`/api/**`는 `http://localhost:5173`(프론트 개발 서버)에서의 요청을 허용한다.
