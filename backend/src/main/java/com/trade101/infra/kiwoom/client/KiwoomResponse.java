package com.trade101.infra.kiwoom.client;

import com.trade101.global.time.CollectionDeadline;
import com.trade101.infra.kiwoom.error.KiwoomException;
import java.io.IOException;
import java.net.SocketTimeoutException;
import java.net.http.HttpTimeoutException;
import java.time.Duration;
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

public final class KiwoomResponse {
    private static final Logger LOG = LoggerFactory.getLogger(KiwoomResponse.class);

    private KiwoomResponse() {}

    public static JsonNode readIssue(RestClient.RequestHeadersSpec<?> request, ObjectMapper mapper,
                                     KiwoomRateLimiter limiter, String appKey, CollectionDeadline deadline) {
        return read(request, mapper, limiter, appKey, "au10001", false, deadline, (body, headers) -> body);
    }

    public static void readRevocation(RestClient.RequestHeadersSpec<?> request, ObjectMapper mapper,
                                      KiwoomRateLimiter limiter, String appKey) {
        read(request, mapper, limiter, appKey, "au10002", false, null, (body, headers) -> body);
    }

    static KiwoomPage readPage(RestClient.RequestHeadersSpec<?> request, ObjectMapper mapper,
                               KiwoomRateLimiter limiter, String appKey, String apiId, CollectionDeadline deadline) {
        return read(request, mapper, limiter, appKey, apiId, true, deadline, KiwoomPage::from);
    }

    private static <T> T read(RestClient.RequestHeadersSpec<?> request, ObjectMapper mapper,
                              KiwoomRateLimiter limiter, String appKey, String apiId,
                              boolean businessRequest, CollectionDeadline deadline,
                              BiFunction<JsonNode, HttpHeaders, T> decode) {
        if (deadline != null) {
            request.attribute(DeadlineAwareKiwoomRequestFactory.DEADLINE_ATTRIBUTE, deadline);
        }
        long started = System.nanoTime();
        try (var response = limiter.dispatch(appKey, apiId, Duration.ofSeconds(1), deadline,
                () -> exchange(request, apiId, deadline))) {
            int status = response.getStatusCode().value();
            trace(deadline, apiId, "headers", status, started);
            JsonNode body = readBody(response, mapper, businessRequest, deadline, apiId, status);
            JsonNode code = body == null ? null : body.get("return_code");
            if (code == null || !code.isIntegralNumber() || !code.canConvertToInt()) {
                throw KiwoomException.upstream();
            }
            KiwoomException.check(response.getStatusCode().is2xxSuccessful(), code.intValue());
            if (deadline != null && deadline.expired()) {
                throw KiwoomException.upstream();
            }
            return decode.apply(body, response.getHeaders());
        } catch (IOException | JacksonException | RestClientException ex) {
            if ("au10002".equals(apiId) && isTimeout(ex)) {
                throw KiwoomException.revocationUnconfirmed();
            }
            // Transport and parser exceptions can contain raw response text.
            throw KiwoomException.upstream();
        }
    }

    private static ClientHttpResponse exchange(RestClient.RequestHeadersSpec<?> request,
                                               String apiId, CollectionDeadline deadline) {
        long started = System.nanoTime();
        try {
            return request.exchange((sent, received) -> awaitStatus(received), false);
        } catch (RestClientException failure) {
            trace(deadline, apiId, isTimeout(failure) ? "headers_timeout" : "headers_error", 0, started);
            throw failure;
        }
    }

    private static JsonNode readBody(ClientHttpResponse response, ObjectMapper mapper, boolean businessRequest,
                                     CollectionDeadline deadline, String apiId, int status) throws IOException {
        long started = System.nanoTime();
        try {
            JsonNode body = mapper.reader().with(DeserializationFeature.FAIL_ON_TRAILING_TOKENS)
                    .readTree(response.getBody());
            trace(deadline, apiId, "body", status, started);
            return body;
        } catch (IOException | JacksonException failure) {
            boolean timeout = isTimeout(failure);
            trace(deadline, apiId, timeout ? "body_timeout" : "body_error", status, started);
            if (businessRequest && timeout && status >= 200 && status < 300) {
                throw KiwoomException.responseReadTimeout();
            }
            throw failure;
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

    private static void trace(CollectionDeadline deadline, String apiId, String stage, int status, long started) {
        if (deadline != null) {
            LOG.debug("Kiwoom collectionId={} apiId={} stage={} status={} elapsedMs={}",
                    MDC.get("collectionId"), apiId, stage, status,
                    Duration.ofNanos(System.nanoTime() - started).toMillis());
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
