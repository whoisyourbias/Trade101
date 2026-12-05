package com.trade101.infra.kiwoom.client;

import com.trade101.infra.kiwoom.auth.KiwoomAuthApi.AccessToken;
import com.trade101.infra.kiwoom.auth.KiwoomCredential;
import com.trade101.infra.kiwoom.auth.KiwoomTokenProvider;
import com.trade101.infra.kiwoom.error.KiwoomException;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.http.MediaType;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

@Component("kiwoomApiClient")
public final class KiwoomRestClient {
    private static final MediaType JSON_UTF8 = new MediaType(MediaType.APPLICATION_JSON, StandardCharsets.UTF_8);
    private static final int INVALID_TOKEN = 8005;

    private final RestClient http;
    private final KiwoomRateLimiter limiter;
    private final ObjectMapper mapper;
    private final KiwoomTokenProvider tokens;

    public KiwoomRestClient(@Qualifier("kiwoomRestClient") RestClient http,
                            KiwoomRateLimiter limiter, ObjectMapper mapper, KiwoomTokenProvider tokens) {
        this.http = http;
        this.limiter = limiter;
        this.mapper = mapper;
        this.tokens = tokens;
    }

    public JsonNode post(KiwoomCredential credential, String path, String apiId, Object body) {
        if (!path.startsWith("/api/") || path.contains("\\")) {
            throw new IllegalArgumentException("Expected a Kiwoom API path");
        }
        var token = tokens.get(credential);
        try {
            return send(credential, token, path, apiId, body);
        } catch (KiwoomException failure) {
            if (!isInvalidToken(failure)) {
                throw failure;
            }
            tokens.invalidate(credential, token);
        }

        var refreshed = tokens.get(credential);
        try {
            return send(credential, refreshed, path, apiId, body);
        } catch (KiwoomException failure) {
            if (isInvalidToken(failure)) {
                tokens.invalidate(credential, refreshed);
            }
            throw failure;
        }
    }

    private static boolean isInvalidToken(KiwoomException failure) {
        return Integer.valueOf(INVALID_TOKEN).equals(failure.getReturnCode());
    }

    private JsonNode send(KiwoomCredential credential, AccessToken token, String path, String apiId, Object body) {
        var request = http.post().uri(path).contentType(JSON_UTF8)
                .headers(headers -> headers.setBearerAuth(token.value()))
                .header("api-id", apiId).body(body);
        limiter.acquire(credential.appKey(), apiId, Duration.ofSeconds(1));
        return KiwoomResponse.read(request, mapper);
    }
}
