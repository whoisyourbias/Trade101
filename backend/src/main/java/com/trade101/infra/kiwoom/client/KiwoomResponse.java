package com.trade101.infra.kiwoom.client;

import com.trade101.infra.kiwoom.error.KiwoomException;
import java.io.IOException;
import java.net.SocketTimeoutException;
import java.net.http.HttpTimeoutException;
import java.time.Duration;
import java.util.function.BiFunction;
import org.springframework.http.HttpHeaders;
import org.springframework.http.client.ClientHttpResponse;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

public final class KiwoomResponse {
    private KiwoomResponse() {}

    public static JsonNode readIssue(RestClient.RequestHeadersSpec<?> request, ObjectMapper mapper,
                                     KiwoomRateLimiter limiter, String appKey) {
        return read(request, mapper, limiter, appKey, "au10001", false, (body, headers) -> body);
    }

    public static void readRevocation(RestClient.RequestHeadersSpec<?> request, ObjectMapper mapper,
                                      KiwoomRateLimiter limiter, String appKey) {
        read(request, mapper, limiter, appKey, "au10002", false, (body, headers) -> body);
    }

    static KiwoomPage readPage(RestClient.RequestHeadersSpec<?> request, ObjectMapper mapper,
                               KiwoomRateLimiter limiter, String appKey, String apiId) {
        return read(request, mapper, limiter, appKey, apiId, true, KiwoomPage::from);
    }

    private static <T> T read(RestClient.RequestHeadersSpec<?> request, ObjectMapper mapper,
                              KiwoomRateLimiter limiter, String appKey, String apiId,
                              boolean businessRequest, BiFunction<JsonNode, HttpHeaders, T> decode) {
        try (var response = limiter.dispatch(appKey, apiId, Duration.ofSeconds(1),
                () -> request.exchange((sent, received) -> awaitStatus(received), false))) {
            JsonNode body = readBody(response, mapper, businessRequest);
            JsonNode code = body == null ? null : body.get("return_code");
            if (code == null || !code.isIntegralNumber() || !code.canConvertToInt()) {
                throw KiwoomException.upstream();
            }
            KiwoomException.check(response.getStatusCode().is2xxSuccessful(), code.intValue());
            return decode.apply(body, response.getHeaders());
        } catch (IOException | JacksonException | RestClientException ex) {
            if ("au10002".equals(apiId) && isTimeout(ex)) {
                throw KiwoomException.revocationUnconfirmed();
            }
            // Transport and parser exceptions can contain raw response text.
            throw KiwoomException.upstream();
        }
    }

    private static JsonNode readBody(ClientHttpResponse response, ObjectMapper mapper,
                                     boolean businessRequest) throws IOException {
        try {
            return mapper.readTree(response.getBody());
        } catch (IOException | JacksonException failure) {
            if (businessRequest && isTimeout(failure) && response.getStatusCode().is2xxSuccessful()) {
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

    private static boolean isTimeout(Throwable failure) {
        for (Throwable cause = failure; cause != null; cause = cause.getCause()) {
            if (cause instanceof SocketTimeoutException || cause instanceof HttpTimeoutException) {
                return true;
            }
        }
        return false;
    }
}
