package com.trade101.infra.kiwoom.client;

import com.trade101.infra.kiwoom.error.KiwoomException;
import java.net.SocketTimeoutException;
import java.net.http.HttpTimeoutException;
import java.util.function.BiFunction;
import org.springframework.http.HttpHeaders;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

public final class KiwoomResponse {
    private KiwoomResponse() {}

    public static JsonNode read(RestClient.RequestHeadersSpec<?> request, ObjectMapper mapper) {
        return read(request, mapper, (body, headers) -> body, false);
    }

    public static void readRevocation(RestClient.RequestHeadersSpec<?> request, ObjectMapper mapper) {
        read(request, mapper, (body, headers) -> body, true);
    }

    static KiwoomPage readPage(RestClient.RequestHeadersSpec<?> request, ObjectMapper mapper) {
        return read(request, mapper, KiwoomPage::from, false);
    }

    private static <T> T read(RestClient.RequestHeadersSpec<?> request, ObjectMapper mapper,
                              BiFunction<JsonNode, HttpHeaders, T> decode, boolean revocation) {
        try {
            return request.exchange((sent, response) -> {
                JsonNode body = mapper.readTree(response.getBody());
                JsonNode code = body == null ? null : body.get("return_code");
                if (code == null || !code.isIntegralNumber() || !code.canConvertToInt()) {
                    throw KiwoomException.upstream();
                }
                KiwoomException.check(response.getStatusCode().is2xxSuccessful(), code.intValue());
                return decode.apply(body, response.getHeaders());
            });
        } catch (JacksonException | RestClientException ex) {
            if (revocation && isTimeout(ex)) {
                throw KiwoomException.revocationUnconfirmed();
            }
            // Transport and parser exceptions can contain raw response text.
            throw KiwoomException.upstream();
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
