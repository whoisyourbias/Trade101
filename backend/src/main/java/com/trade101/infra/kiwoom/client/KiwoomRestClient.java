package com.trade101.infra.kiwoom.client;

import com.trade101.global.time.CollectionDeadline;
import com.trade101.infra.kiwoom.auth.KiwoomAuthApi.AccessToken;
import com.trade101.infra.kiwoom.auth.KiwoomCredential;
import com.trade101.infra.kiwoom.auth.KiwoomTokenProvider;
import com.trade101.infra.kiwoom.error.KiwoomException;
import java.nio.charset.StandardCharsets;
import java.util.Optional;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.http.MediaType;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;
import tools.jackson.databind.ObjectMapper;

@Component("kiwoomApiClient")
public final class KiwoomRestClient {
    private static final MediaType JSON_UTF8 = new MediaType(MediaType.APPLICATION_JSON, StandardCharsets.UTF_8);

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

    public KiwoomPage post(KiwoomCredential credential, String path, String apiId, Object body,
                           Optional<String> nextKey) {
        return post(credential, path, apiId, body, nextKey, null);
    }

    public KiwoomPage post(KiwoomCredential credential, String path, String apiId, Object body,
                           Optional<String> nextKey, CollectionDeadline deadline) {
        if (!path.startsWith("/api/") || path.contains("\\")) {
            throw new IllegalArgumentException("Expected a Kiwoom API path");
        }
        if (nextKey.filter(String::isBlank).isPresent()) {
            throw new IllegalArgumentException("Expected a non-blank continuation key");
        }

        var token = tokens.get(credential, deadline);
        try {
            return send(credential, token, path, apiId, body, nextKey, deadline);
        } catch (KiwoomException failure) {
            if (!failure.isInvalidToken()) {
                throw failure;
            }
            tokens.invalidate(credential, token);
        }

        var refreshed = tokens.get(credential, deadline);
        try {
            return send(credential, refreshed, path, apiId, body, nextKey, deadline);
        } catch (KiwoomException failure) {
            if (failure.isInvalidToken()) {
                tokens.invalidate(credential, refreshed);
            }
            throw failure;
        }
    }

    private KiwoomPage send(KiwoomCredential credential, AccessToken token, String path, String apiId,
                            Object body, Optional<String> nextKey, CollectionDeadline deadline) {
        var request = http.post().uri(path).contentType(JSON_UTF8)
                .headers(headers -> {
                    headers.setBearerAuth(token.value());
                    nextKey.ifPresent(key -> {
                        headers.set("cont-yn", "Y");
                        headers.set("next-key", key);
                    });
                })
                .header("api-id", apiId).body(body);
        return KiwoomResponse.readPage(request, mapper, limiter, credential.appKey(), apiId, deadline);
    }
}
