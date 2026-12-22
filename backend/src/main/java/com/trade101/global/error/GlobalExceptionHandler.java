package com.trade101.global.error;

import com.trade101.global.response.ApiResponse;
import jakarta.servlet.http.HttpServletRequest;
import java.util.Arrays;
import java.util.stream.Collectors;
import lombok.extern.slf4j.Slf4j;
import org.springframework.http.HttpStatusCode;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.web.ErrorResponse;
import org.springframework.web.bind.MethodArgumentNotValidException;
import org.springframework.web.bind.MissingServletRequestParameterException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.context.request.async.AsyncRequestNotUsableException;
import org.springframework.web.context.request.async.AsyncRequestTimeoutException;
import org.springframework.web.method.annotation.HandlerMethodValidationException;
import org.springframework.web.method.annotation.MethodArgumentTypeMismatchException;
import org.springframework.web.servlet.HandlerMapping;
import org.springframework.web.servlet.resource.NoResourceFoundException;

@Slf4j
@RestControllerAdvice
public class GlobalExceptionHandler {

    @ExceptionHandler(BusinessException.class)
    public ResponseEntity<ApiResponse<Void>> handleBusiness(BusinessException e) {
        ErrorCode code = e.getErrorCode();
        var response = ResponseEntity.status(code.getStatus());
        if (code == ErrorCode.SSE_AUTHENTICATION_REQUIRED || code == ErrorCode.SSE_CONNECTION_EXISTS
                || code == ErrorCode.SSE_INITIALIZATION_FAILED) {
            response.contentType(MediaType.APPLICATION_JSON);
        }
        return response.body(ApiResponse.fail(code, e.getMessage()));
    }

    @ExceptionHandler(MethodArgumentNotValidException.class)
    public ResponseEntity<ApiResponse<Void>> handleValidation(MethodArgumentNotValidException e) {
        String message = e.getBindingResult().getFieldErrors().stream()
                .map(f -> f.getField() + ": " + f.getDefaultMessage())
                .collect(Collectors.joining(", "));
        if (message.isEmpty()) {
            message = ErrorCode.INVALID_INPUT.getMessage();
        }
        return ResponseEntity.status(ErrorCode.INVALID_INPUT.getStatus())
                .body(ApiResponse.fail(ErrorCode.INVALID_INPUT, message));
    }

    @ExceptionHandler({
            HttpMessageNotReadableException.class,
            MissingServletRequestParameterException.class,
            MethodArgumentTypeMismatchException.class,
            HandlerMethodValidationException.class
    })
    public ResponseEntity<ApiResponse<Void>> handleBadRequest(Exception e) {
        ErrorCode code = ErrorCode.INVALID_INPUT;
        return ResponseEntity.status(code.getStatus()).body(ApiResponse.fail(code, code.getMessage()));
    }

    @ExceptionHandler(NoResourceFoundException.class)
    public ResponseEntity<ApiResponse<Void>> handleNoResource(NoResourceFoundException e) {
        ErrorCode code = ErrorCode.NOT_FOUND;
        return ResponseEntity.status(code.getStatus()).body(ApiResponse.fail(code, code.getMessage()));
    }

    // SSE 타임아웃/클라이언트 연결 종료는 ApiResponse로 변환하지 않고 Spring 기본 처리에 맡긴다.
    @ExceptionHandler({AsyncRequestTimeoutException.class, AsyncRequestNotUsableException.class})
    public void handleAsync(Exception e) throws Exception {
        log.debug("Async request ended: {}", e.getMessage());
        throw e;
    }

    // 나머지 Spring MVC 예외(405, 415, 406 등)는 모두 ErrorResponse를 구현한다.
    // ErrorResponse는 인터페이스라 @ExceptionHandler에 직접 쓸 수 없어 catch-all에서 분기한다.
    private ResponseEntity<ApiResponse<Void>> handleSpringMvc(ErrorResponse e) {
        HttpStatusCode status = e.getStatusCode();
        ErrorCode code;
        if (status.value() == 404) {
            code = ErrorCode.NOT_FOUND;
        } else if (status.value() == 405) {
            code = ErrorCode.METHOD_NOT_ALLOWED;
        } else if (status.is4xxClientError()) {
            code = ErrorCode.INVALID_INPUT;
        } else {
            code = ErrorCode.INTERNAL_ERROR;
        }
        return ResponseEntity.status(status).headers(e.getHeaders()).body(ApiResponse.fail(code, code.getMessage()));
    }

    @ExceptionHandler(Exception.class)
    public ResponseEntity<ApiResponse<Void>> handleUnexpected(Exception e, HttpServletRequest request) {
        if (e instanceof ErrorResponse errorResponse) {
            return handleSpringMvc(errorResponse);
        }
        Object pattern = request.getAttribute(HandlerMapping.BEST_MATCHING_PATTERN_ATTRIBUTE);
        if (pattern instanceof String route && route.startsWith("/api/me/tutor/")) {
            // 학습 기록이나 답변이 포함될 수 있는 예외 메시지와 실제 경로 값은 남기지 않는다.
            String location = Arrays.stream(e.getStackTrace())
                    .filter(frame -> frame.getClassName().startsWith("com.trade101."))
                    .findFirst().map(StackTraceElement::toString).orElse("unknown");
            log.error("Unexpected tutor error on {}: {} at {}", route, e.getClass().getName(), location);
        } else {
            log.error("Unexpected error", e);
        }
        ErrorCode code = ErrorCode.INTERNAL_ERROR;
        return ResponseEntity.status(code.getStatus()).body(ApiResponse.fail(code, code.getMessage()));
    }
}
