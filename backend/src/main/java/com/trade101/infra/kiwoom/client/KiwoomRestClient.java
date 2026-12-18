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
        return post(credential, path, apiId, body, nextKey, deadline, () -> {});
    }

    public KiwoomPage post(KiwoomCredential credential, String path, String apiId, Object body,
                           Optional<String> nextKey, CollectionDeadline deadline, Runnable beforeSend) {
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
            return send(credential, token, path, apiId, body, nextKey, requestDeadline, beforeSend);
        } catch (KiwoomException failure) {
            if (!failure.isInvalidToken()) {
                throw failure;
            }
            tokens.invalidate(credential, token);
        }

        var refreshed = tokens.get(credential, requestDeadline);
        try {
            return send(credential, refreshed, path, apiId, body, nextKey, requestDeadline, beforeSend);
        } catch (KiwoomException failure) {
            if (failure.isInvalidToken()) {
                tokens.invalidate(credential, refreshed);
            }
            throw failure;
        }
    }

    public KiwoomResponse.OrderResponse postOrder(KiwoomCredential credential, String apiId, Object body) {
        boolean orderTransmitted = false;
        CollectionDeadline orderDeadline = CollectionDeadline.after(Duration.ofSeconds(5), System::nanoTime);
        AccessToken accessToken;
        try {
            accessToken = tokens.get(credential, orderDeadline);
        } catch (com.trade101.global.error.BusinessException failure) {
            throw KiwoomException.orderFailure(failure.getErrorCode(), true);
        } catch (RuntimeException failure) {
            throw KiwoomException.orderFailure(com.trade101.global.error.ErrorCode.KIWOOM_UPSTREAM_ERROR, true);
        }
        String firstAccessToken = accessToken.value();
        try {
            for (int attempt = 0; attempt < 2; attempt++) {
                RestClient orderHttpClient = credential.memberScope() == null ? http : memberHttp;
                RestClient.RequestBodySpec orderRequest = orderHttpClient.post().uri("/api/dostk/ordr").contentType(JSON_UTF8)
                        .header("authorization", "Bearer " + accessToken.value()).header("api-id", apiId).body(body);
                KiwoomResponse.OrderResponse orderResponse;
                try {
                    orderResponse = KiwoomResponse.readOrder(orderRequest, mapper, limiter, credential, apiId, orderDeadline);
                } catch (KiwoomException failure) {
                    throw KiwoomException.orderFailure(failure.getErrorCode(), !orderTransmitted && failure.isDefinitelyNotSent());
                }
                orderTransmitted = true;
                if (!orderResponse.invalidToken()) {
                    return orderResponse.withLogMessage(credential, firstAccessToken, accessToken.value());
                }
                tokens.invalidate(credential, accessToken);
                if (attempt == 1) {
                    return orderResponse.withLogMessage(credential, firstAccessToken, accessToken.value());
                }
                accessToken = tokens.get(credential, orderDeadline);
            }
            throw KiwoomException.upstream();
        } catch (KiwoomException failure) {
            throw KiwoomException.orderFailure(failure.getErrorCode(), !orderTransmitted && failure.isDefinitelyNotSent());
        } catch (com.trade101.global.error.BusinessException failure) {
            throw KiwoomException.orderFailure(failure.getErrorCode(), !orderTransmitted);
        } catch (RuntimeException failure) {
            throw KiwoomException.orderFailure(com.trade101.global.error.ErrorCode.KIWOOM_UPSTREAM_ERROR, !orderTransmitted);
        }
    }

    private KiwoomPage send(KiwoomCredential credential, AccessToken token, String path, String apiId,
                            Object body, Optional<String> nextKey, CollectionDeadline deadline, Runnable beforeSend) {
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
        return KiwoomResponse.readPage(request, mapper, limiter, credential, apiId, deadline, beforeSend);
    }
}
