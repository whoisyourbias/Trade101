package com.trade101.infra.gms.client;

import com.trade101.infra.gms.config.GmsProperties;
import com.trade101.infra.gms.error.GmsException;
import com.trade101.infra.gms.error.GmsFailureType;
import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.net.http.HttpTimeoutException;
import java.time.Duration;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.OptionalInt;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.stereotype.Component;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.ObjectMapper;

/**
 * SSAFY GMS 경유 비스트리밍 텍스트 생성. 요청 1건당 GMS 요청은 최대 1건이며 재시도는 호출부가 결정한다.
 * 키·입력·응답 본문은 로그와 예외에 남기지 않는다.
 */
@Component
public final class GmsTextClient {
    private static final Logger log = LoggerFactory.getLogger(GmsTextClient.class);
    private static final String RESPONSES_PATH = "/responses";

    private final HttpClient http;
    private final ObjectMapper mapper;
    private final GmsProperties properties;
    private final GmsResponsesParser parser;

    public GmsTextClient(@Qualifier("gmsHttpClient") HttpClient http, ObjectMapper mapper, GmsProperties properties) {
        this.http = http;
        this.mapper = mapper;
        this.properties = properties;
        this.parser = new GmsResponsesParser(mapper);
    }

    public String generate(String input) {
        long started = System.nanoTime();
        try {
            validateBeforeRequest(input);
            String text = requestOnce(input);

            log.debug("GMS text generation succeeded: elapsedMs={}, model={}", elapsedMillis(started), properties.getModel());
            return text;
        } catch (GmsException failure) {
            log.warn("GMS text generation failed: type={}, status={}, elapsedMs={}, model={}",
                    failure.getFailureType(), statusForLog(failure), elapsedMillis(started), properties.getModel());
            throw failure;
        }
    }

    public <T> T generateStructured(GmsStructuredRequest request, Class<T> responseType) {
        long started = System.nanoTime();
        try {
            validateStructuredRequest(request, responseType);
            String text = requestOnce(buildStructuredRequest(request));
            T result;
            try {
                result = mapper.readValue(text, responseType);
            } catch (JacksonException invalidJson) {
                // 파싱 예외는 응답 원문을 담을 수 있으므로 원인으로 연결하지 않는다.
                throw new GmsException(GmsFailureType.INVALID_RESPONSE);
            }
            if (result == null) {
                throw new GmsException(GmsFailureType.INVALID_RESPONSE);
            }

            log.debug("GMS structured generation succeeded: elapsedMs={}, model={}",
                    elapsedMillis(started), properties.getModel());
            return result;
        } catch (GmsException failure) {
            log.warn("GMS structured generation failed: type={}, status={}, elapsedMs={}, model={}",
                    failure.getFailureType(), statusForLog(failure), elapsedMillis(started), properties.getModel());
            throw failure;
        }
    }

    private void validateStructuredRequest(GmsStructuredRequest request, Class<?> responseType) {
        if (!properties.isConfigured()) {
            throw new GmsException(GmsFailureType.CONFIGURATION_MISSING);
        }
        if (request == null || responseType == null || request.instructions() == null
                || request.instructions().isBlank() || request.input() == null || request.input().isBlank()
                || request.schemaName() == null || request.schemaName().isBlank()
                || request.jsonSchema() == null || !request.jsonSchema().isObject()) {
            throw new GmsException(GmsFailureType.INVALID_INPUT);
        }
        long inputLength = (long) request.instructions().codePointCount(0, request.instructions().length())
                + request.input().codePointCount(0, request.input().length());
        if (inputLength > request.maxInputLength()) {
            throw new GmsException(GmsFailureType.INPUT_TOO_LONG);
        }
    }

    private HttpRequest buildStructuredRequest(GmsStructuredRequest request) {
        Map<String, Object> format = Map.of("type", "json_schema", "name", request.schemaName(),
                "strict", true, "schema", request.jsonSchema());
        Map<String, Object> body = Map.of("model", properties.getModel(),
                "instructions", request.instructions(), "input", request.input(),
                "text", Map.of("format", format), "store", false);
        return buildRequest(body);
    }

    private void validateBeforeRequest(String input) {
        // 설정이 없으면 입력과 무관하게 기능을 쓸 수 없으므로 설정을 먼저 확인한다.
        if (!properties.isConfigured()) {
            throw new GmsException(GmsFailureType.CONFIGURATION_MISSING);
        }
        if (input == null || input.isBlank()) {
            throw new GmsException(GmsFailureType.INVALID_INPUT);
        }
        if (exceedsMaxLength(input)) {
            throw new GmsException(GmsFailureType.INPUT_TOO_LONG);
        }
    }

    private boolean exceedsMaxLength(String input) {
        return input.codePointCount(0, input.length()) > properties.getMaxInputLength();
    }

    private String requestOnce(String input) {
        return requestOnce(buildRequest(input));
    }

    private String requestOnce(HttpRequest request) {
        HttpResponse<byte[]> response = send(request);

        int status = response.statusCode();
        if (!isSuccessful(status)) {
            throw new GmsException(classifyStatus(status), status);
        }

        return parser.parse(response.body())
                .orElseThrow(() -> new GmsException(GmsFailureType.INVALID_RESPONSE, status));
    }

    private HttpRequest buildRequest(String input) {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("model", properties.getModel());
        body.put("input", input);
        // 공급자 측에 입력과 응답이 저장되지 않도록 한다.
        body.put("store", false);

        return buildRequest(body);
    }

    private HttpRequest buildRequest(Map<String, Object> body) {
        return HttpRequest.newBuilder(responsesUri())
                .header("Authorization", "Bearer " + properties.getApiKey())
                .header("Content-Type", "application/json")
                .POST(HttpRequest.BodyPublishers.ofByteArray(mapper.writeValueAsBytes(body)))
                .build();
    }

    private URI responsesUri() {
        String baseUrl = properties.getBaseUrl();
        if (baseUrl.endsWith("/")) {
            baseUrl = baseUrl.substring(0, baseUrl.length() - 1);
        }
        return URI.create(baseUrl + RESPONSES_PATH);
    }

    // 본문 수신까지 하나의 기한으로 묶어 호출부의 최대 대기를 요청 제한 시간으로 보장한다.
    private HttpResponse<byte[]> send(HttpRequest request) {
        Duration timeout = properties.getRequestTimeout();
        CompletableFuture<HttpResponse<byte[]>> pending = http.sendAsync(request, HttpResponse.BodyHandlers.ofByteArray());
        try {
            return pending.get(timeout.toNanos(), TimeUnit.NANOSECONDS);
        } catch (TimeoutException expired) {
            pending.cancel(true);
            throw new GmsException(GmsFailureType.TIMEOUT);
        } catch (ExecutionException failed) {
            throw classifyTransportFailure(failed.getCause());
        } catch (InterruptedException interrupted) {
            pending.cancel(true);
            Thread.currentThread().interrupt();
            throw new GmsException(GmsFailureType.PROVIDER_FAILURE);
        }
    }

    private static GmsException classifyTransportFailure(Throwable cause) {
        if (cause instanceof HttpTimeoutException timeout) {
            return new GmsException(GmsFailureType.TIMEOUT, timeout);
        }
        if (cause instanceof IOException io) {
            return new GmsException(GmsFailureType.PROVIDER_FAILURE, io);
        }
        return new GmsException(GmsFailureType.PROVIDER_FAILURE);
    }

    private static boolean isSuccessful(int status) {
        return status >= 200 && status < 300;
    }

    // GMS의 크레딧 소진·키 만료 응답 형식은 안내에 없어 상태 코드로만 분류한다.
    private static GmsFailureType classifyStatus(int status) {
        return switch (status) {
            case 401, 403 -> GmsFailureType.AUTHENTICATION_FAILED;
            case 402, 429 -> GmsFailureType.RATE_LIMITED;
            default -> GmsFailureType.PROVIDER_FAILURE;
        };
    }

    private static String statusForLog(GmsException failure) {
        OptionalInt status = failure.getHttpStatus();
        if (status.isPresent()) {
            return String.valueOf(status.getAsInt());
        }
        return "none";
    }

    private static long elapsedMillis(long started) {
        return TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - started);
    }
}
