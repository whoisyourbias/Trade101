package com.trade101.infra.kiwoom.client;

import com.trade101.global.error.BusinessException;
import com.trade101.global.time.CollectionDeadline;
import com.trade101.global.observability.StockChartTrace;
import com.trade101.infra.kiwoom.auth.KiwoomCredential;
import com.trade101.infra.kiwoom.error.KiwoomException;
import java.io.FilterInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.SocketTimeoutException;
import java.net.http.HttpTimeoutException;
import java.time.Duration;
import java.util.Set;
import java.util.function.BiFunction;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.slf4j.MDC;
import org.springframework.http.HttpHeaders;
import org.springframework.http.client.ClientHttpResponse;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.DeserializationFeature;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.ObjectReader;

public final class KiwoomResponse {
    private static final Logger LOG = LoggerFactory.getLogger(KiwoomResponse.class);
    private static final Set<String> CHART_API_IDS = Set.of("ka11079", "ka11080", "ka11081", "ka11082", "ka11083");

    private KiwoomResponse() {}

    public static JsonNode readIssue(RestClient.RequestHeadersSpec<?> request, ObjectMapper mapper,
                                     KiwoomRateLimiter limiter, KiwoomCredential credential, CollectionDeadline deadline) {
        return read(request, mapper, limiter, credential.appKey(), "au10001", false, deadline, (body, headers) -> body, credential, () -> {});
    }

    public static void readRevocation(RestClient.RequestHeadersSpec<?> request, ObjectMapper mapper,
                                      KiwoomRateLimiter limiter, String appKey) {
        read(request, mapper, limiter, appKey, "au10002", false, null, (body, headers) -> body, null, () -> {});
    }

    static KiwoomPage readPage(RestClient.RequestHeadersSpec<?> request, ObjectMapper mapper,
                               KiwoomRateLimiter limiter, KiwoomCredential credential, String apiId, CollectionDeadline deadline,
                               Runnable beforeSend) {
        return read(request, mapper, limiter, credential.appKey(), apiId, true, deadline, KiwoomPage::from, credential, beforeSend);
    }

    public record OrderResponse(int status, JsonNode body, String logMessage) {
        public OrderResponse(int status, JsonNode body) {
            this(status, body, null);
        }

        OrderResponse withLogMessage(KiwoomCredential credential, String... accessTokens) {
            JsonNode messageNode = body == null ? null : body.get("return_msg");
            if (messageNode == null || !messageNode.isString()) {
                return this;
            }
            // 원문은 주문 판정에 필요하므로 로그용 문자열만 마스킹한다.
            String message = messageNode.stringValue()
                    .replace(credential.appKey(), "[REDACTED]")
                    .replace(credential.secretKey(), "[REDACTED]");
            for (String accessToken : accessTokens) {
                message = message.replace(accessToken, "[REDACTED]");
            }
            message = message.replaceAll("(?i)(Bearer\\s+)[^\\s,;)]+", "$1[REDACTED]")
                    .replaceAll("(?i)((?:app[_-]?key|secret[_-]?key|(?:access[_-]?)?token)\\s*[:=]\\s*)[^\\s,;)]+", "$1[REDACTED]")
                    .replaceAll("(?<!\\d)(?:\\d{4}-\\d{4}(?:-\\d{2})?|\\d{8,}(?:-\\d{2})?)(?!\\d)", "[REDACTED]")
                    .replaceAll("[\\p{Cc}\\p{Zl}\\p{Zp}]", " ");
            return new OrderResponse(status, body, message);
        }

        public boolean invalidToken() {
            if (status != 200 || body == null || !body.isObject()) {
                return false;
            }
            JsonNode returnCodeNode = body.get("return_code");
            JsonNode returnMessageNode = body.get("return_msg");
            JsonNode orderNumberNode = body.get("ord_no");
            return returnCodeNode != null && returnCodeNode.isIntegralNumber()
                    && returnCodeNode.canConvertToInt() && returnCodeNode.intValue() == 8005
                    && returnMessageNode != null && returnMessageNode.isString()
                    && (orderNumberNode == null || orderNumberNode.isNull()
                    || (orderNumberNode.isString() && orderNumberNode.stringValue().isEmpty()));
        }
    }

    static OrderResponse readOrder(RestClient.RequestHeadersSpec<?> request, ObjectMapper mapper,
            KiwoomRateLimiter limiter, KiwoomCredential credential, String apiId, CollectionDeadline deadline) {
        boolean[] exchangeStarted = {false};
        try {
            request.attribute(DeadlineAwareKiwoomRequestFactory.DEADLINE_ATTRIBUTE, deadline);
            request.attribute(DeadlineAwareKiwoomRequestFactory.MEMBER_CREDENTIAL_ATTRIBUTE, credential);
            try (ClientHttpResponse response = limiter.dispatch(credential.appKey(), apiId, Duration.ofSeconds(1), deadline, () -> {
                credential.requireCurrent();
                // exchange 시작 후에는 키움 도착을 부정할 수 없으므로 미전송으로 되돌리지 않는다.
                exchangeStarted[0] = true;
                return exchange(request, apiId, deadline, System.nanoTime());
            })) {
                int status = response.getStatusCode().value();
                // 중복 키를 덮어쓰면 접수 응답을 8005로 오인해 주문을 재전송할 수 있다.
                ObjectReader orderReader = mapper.reader().with(DeserializationFeature.FAIL_ON_READING_DUP_TREE_KEY);
                return new OrderResponse(status, readBody(response, orderReader, true, deadline, apiId, status).body());
            }
        } catch (BusinessException failure) {
            if (failure instanceof KiwoomException kiwoomFailure && kiwoomFailure.isResponseReadTimeout()) {
                LOG.error("키움 주문 응답 읽기 시간 초과 requestId={} apiId={}", MDC.get("orderRequestId"), apiId);
            }
            throw KiwoomException.orderFailure(failure.getErrorCode(), !exchangeStarted[0]);
        } catch (IOException | RuntimeException failure) {
            String message = "키움 주문 통신 오류";
            if (isTimeout(failure)) {
                message = "키움 주문 응답 시간 초과";
            } else if (failure instanceof JacksonException) {
                message = "키움 주문 응답 파싱 오류";
            }
            LOG.error("{} requestId={} apiId={} exceptionType={}", message, MDC.get("orderRequestId"), apiId,
                    failure.getClass().getSimpleName());
            throw KiwoomException.orderFailure(com.trade101.global.error.ErrorCode.KIWOOM_UPSTREAM_ERROR, !exchangeStarted[0]);
        }
    }

    private static <T> T read(RestClient.RequestHeadersSpec<?> request, ObjectMapper mapper,
                              KiwoomRateLimiter limiter, String appKey, String apiId,
                              boolean businessRequest, CollectionDeadline deadline,
                              BiFunction<JsonNode, HttpHeaders, T> decode, KiwoomCredential credential, Runnable beforeSend) {
        if (deadline != null) {
            request.attribute(DeadlineAwareKiwoomRequestFactory.DEADLINE_ATTRIBUTE, deadline);
        }
        if (credential != null && credential.memberScope() != null) {
            request.attribute(DeadlineAwareKiwoomRequestFactory.MEMBER_CREDENTIAL_ATTRIBUTE, credential);
        }
        Runnable guard = credential == null ? () -> {} : credential::requireCurrent;
        T result;
        DecodedBody decoded;
        long queued = System.nanoTime();
        try (var response = dispatch(request, limiter, appKey, apiId, deadline, guard, beforeSend, queued)) {
            int status = response.getStatusCode().value();
            decoded = readBody(response, mapper.reader(), businessRequest, deadline, apiId, status);
            JsonNode body = decoded.body();
            guard.run();
            JsonNode code = body == null ? null : body.get("return_code");
            if (code == null || !code.isIntegralNumber() || !code.canConvertToInt()) {
                throw KiwoomException.upstream();
            }
            KiwoomException.check(response.getStatusCode().is2xxSuccessful(), code.intValue());
            if (deadline != null && deadline.expired()) {
                throw KiwoomException.upstream();
            }
            result = decode.apply(body, response.getHeaders());
        } catch (IOException | JacksonException | RestClientException ex) {
            guard.run();
            if ("au10002".equals(apiId) && isTimeout(ex)) {
                throw KiwoomException.revocationUnconfirmed();
            }
            // Transport and parser exceptions can contain raw response text.
            throw KiwoomException.upstream();
        }
        if (decoded.traceId() != null && CHART_API_IDS.contains(apiId)) {
            StockChartTrace.duration(decoded.traceId(), "kiwoom_call", decoded.lastReadAt() - queued);
        }
        return result;
    }

    private static ClientHttpResponse dispatch(RestClient.RequestHeadersSpec<?> request, KiwoomRateLimiter limiter,
                                               String appKey, String apiId, CollectionDeadline deadline, Runnable guard,
                                               Runnable beforeSend, long queued) {
        try {
            Runnable ready = () -> {
                trace(deadline, apiId, "rate_wait", null, queued, System.nanoTime());
                beforeSend.run();
            };
            if (beforeSend instanceof KiwoomRateLimiter.CancellableCheck check) {
                ready = new KiwoomRateLimiter.CancellableCheck(ready, check.invalidated());
            }
            return limiter.dispatch(appKey, apiId, Duration.ofSeconds(1), deadline, ready, () -> {
                long checking = System.nanoTime();
                guard.run();
                trace(deadline, apiId, "credential_check", null, checking, System.nanoTime());
                return exchange(request, apiId, deadline, System.nanoTime());
            });
        } catch (java.util.concurrent.CancellationException cancelled) {
            trace(deadline, apiId, "cancelled", null, queued, System.nanoTime());
            throw cancelled;
        } catch (BusinessException failure) {
            trace(deadline, apiId, "pre_send_" + failure.getErrorCode().name(), null, queued, System.nanoTime());
            throw failure;
        }
    }

    private static ClientHttpResponse exchange(RestClient.RequestHeadersSpec<?> request,
                                               String apiId, CollectionDeadline deadline, long started) {
        try {
            return request.exchange((sent, received) -> {
                var response = awaitStatus(received);
                trace(deadline, apiId, "headers", response.getStatusCode().value(), started, System.nanoTime());
                return response;
            }, false);
        } catch (RestClientException failure) {
            trace(deadline, apiId, isTimeout(failure) ? "headers_timeout" : "headers_error",
                    null, started, System.nanoTime());
            throw failure;
        }
    }

    private record DecodedBody(JsonNode body, String traceId, long lastReadAt) {}

    private static DecodedBody readBody(ClientHttpResponse response, ObjectReader reader, boolean businessRequest,
                                         CollectionDeadline deadline, String apiId, int status) throws IOException {
        long started = System.nanoTime();
        try {
            DecodedBody body = decodeBody(response.getBody(), reader);
            trace(deadline, apiId, "body", status, started, System.nanoTime());
            return body;
        } catch (IOException | JacksonException failure) {
            boolean timeout = isTimeout(failure);
            trace(deadline, apiId, timeout ? "body_timeout" : "body_error", status, started, System.nanoTime());
            if (businessRequest && timeout && status >= 200 && status < 300) {
                throw KiwoomException.responseReadTimeout();
            }
            throw failure;
        }
    }

    private static DecodedBody decodeBody(InputStream stream, ObjectReader baseReader) throws IOException {
        String traceId = StockChartTrace.current();
        ObjectReader reader = baseReader.with(DeserializationFeature.FAIL_ON_TRAILING_TOKENS);
        if (traceId == null) {
            return new DecodedBody(reader.readTree(stream), null, 0);
        }
        var measured = new TimedBody(stream);
        long started = System.nanoTime();
        try {
            JsonNode body = reader.readTree(measured);
            return new DecodedBody(body, traceId, measured.lastReadAt);
        } finally {
            long elapsed = System.nanoTime() - started;
            StockChartTrace.duration(traceId, "kiwoom_body_read", measured.readNanos);
            StockChartTrace.duration(traceId, "kiwoom_json_decode", Math.max(0, elapsed - measured.readNanos));
        }
    }

    private static final class TimedBody extends FilterInputStream {
        private long readNanos;
        private long lastReadAt;

        private TimedBody(InputStream body) {
            super(body);
        }

        @Override
        public int read() throws IOException {
            long started = System.nanoTime();
            try {
                return super.read();
            } finally {
                recordRead(started);
            }
        }

        @Override
        public int read(byte[] buffer, int offset, int length) throws IOException {
            long started = System.nanoTime();
            try {
                return super.read(buffer, offset, length);
            } finally {
                recordRead(started);
            }
        }

        private void recordRead(long started) {
            // 스트리밍 해석과 읽기가 교차하므로 마지막 읽기 이후의 검증 시간은 호출 시간에서 제외한다.
            lastReadAt = System.nanoTime();
            readNanos += lastReadAt - started;
        }
    }

    private static ClientHttpResponse awaitStatus(ClientHttpResponse response) throws IOException {
        try {
            // Some request factories return before a response status is available.
            response.getStatusCode();
            return response;
        } catch (IOException | RuntimeException failure) {
            response.close();
            throw failure;
        }
    }

    private static void trace(CollectionDeadline deadline, String apiId, String stage, Integer status,
                              long started, long finished) {
        if (!"body".equals(stage) && !stage.startsWith("body_")) {
            StockChartTrace.duration(StockChartTrace.current(), "kiwoom_" + stage, finished - started);
        }
        if (deadline != null) {
            LOG.debug("Kiwoom collectionId={} apiId={} stage={} status={} elapsedMs={}",
                    MDC.get("collectionId"), apiId, stage, status == null ? "none" : status,
                    Duration.ofNanos(finished - started).toMillis());
        }
    }

    private static boolean isTimeout(Throwable failure) {
        for (Throwable cause = failure; cause != null; cause = cause.getCause()) {
            if (cause instanceof SocketTimeoutException || cause instanceof HttpTimeoutException) {
                return true;
            }
        }
        return false;
    }
}
