package com.trade101.infra.kiwoom.client;

import com.trade101.global.time.CollectionDeadline;
import com.trade101.infra.kiwoom.auth.KiwoomAuthApi.AccessToken;
import com.trade101.infra.kiwoom.auth.KiwoomCredential;
import com.trade101.infra.kiwoom.auth.KiwoomTokenProvider;
import com.trade101.infra.kiwoom.error.KiwoomException;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.Optional;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.http.MediaType;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;
import tools.jackson.databind.ObjectMapper;

@Component("kiwoomApiClient")
public final class KiwoomRestClient {
    private static final MediaType JSON_UTF8 = new MediaType(MediaType.APPLICATION_JSON, StandardCharsets.UTF_8);

    private final RestClient http;
    private final RestClient memberHttp;
    private final KiwoomRateLimiter limiter;
    private final ObjectMapper mapper;
    private final KiwoomTokenProvider tokens;

    public KiwoomRestClient(RestClient http, KiwoomRateLimiter limiter, ObjectMapper mapper, KiwoomTokenProvider tokens) {
        this(http, http, limiter, mapper, tokens);
    }

    @Autowired
    public KiwoomRestClient(@Qualifier("kiwoomRestClient") RestClient http,
            @Qualifier("kiwoomMemberMockRestClient") RestClient memberHttp,
            KiwoomRateLimiter limiter, ObjectMapper mapper, KiwoomTokenProvider tokens) {
        this.http = http;
        this.memberHttp = memberHttp;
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

        CollectionDeadline requestDeadline = deadline;
        if (requestDeadline == null && credential.memberScope() != null) {
            requestDeadline = CollectionDeadline.after(Duration.ofSeconds(5), System::nanoTime);
        }
        var token = tokens.get(credential, requestDeadline);
        try {
            return send(credential, token, path, apiId, body, nextKey, requestDeadline);
        } catch (KiwoomException failure) {
            if (!failure.isInvalidToken()) {
                throw failure;
            }
            tokens.invalidate(credential, token);
        }

        var refreshed = tokens.get(credential, requestDeadline);
        try {
            return send(credential, refreshed, path, apiId, body, nextKey, requestDeadline);
        } catch (KiwoomException failure) {
            if (failure.isInvalidToken()) {
                tokens.invalidate(credential, refreshed);
            }
            throw failure;
        }
    }

    private KiwoomPage send(KiwoomCredential credential, AccessToken token, String path, String apiId,
                            Object body, Optional<String> nextKey, CollectionDeadline deadline) {
        var target = credential.memberScope() == null ? http : memberHttp;
        var request = target.post().uri(path).contentType(JSON_UTF8)
                .headers(headers -> {
                    headers.setBearerAuth(token.value());
                    nextKey.ifPresent(key -> {
                        headers.set("cont-yn", "Y");
                        headers.set("next-key", key);
                    });
                })
                .header("api-id", apiId).body(body);
        return KiwoomResponse.readPage(request, mapper, limiter, credential.appKey(), apiId, deadline, credential::requireCurrent);
    }
}
