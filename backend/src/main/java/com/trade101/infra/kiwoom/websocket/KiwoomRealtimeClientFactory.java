package com.trade101.infra.kiwoom.websocket;

import com.trade101.infra.kiwoom.auth.KiwoomAuthApi.AccessToken;
import com.trade101.infra.kiwoom.auth.KiwoomCredential;
import com.trade101.infra.kiwoom.auth.KiwoomTokenProvider;
import com.trade101.infra.kiwoom.config.KiwoomProperties;
import java.net.URI;
import java.net.http.HttpClient;
import java.time.Duration;
import org.springframework.stereotype.Component;

@Component
public class KiwoomRealtimeClientFactory {
    private static final Duration TIMEOUT = Duration.ofSeconds(5);
    private final HttpClient http = HttpClient.newBuilder().connectTimeout(TIMEOUT).build();
    private final KiwoomTokenProvider tokens;
    private final URI endpoint;

    public KiwoomRealtimeClientFactory(KiwoomTokenProvider tokens, KiwoomProperties properties) {
        this.tokens = tokens;
        this.endpoint = URI.create(properties.getWebsocketUrl());
    }

    public KiwoomWebSocketClient create(KiwoomCredential credential, KiwoomWebSocketClient.Events events) {
        return new KiwoomWebSocketClient(http, endpoint, () -> tokens.get(credential), TIMEOUT, events);
    }

    /** LOGIN에서 무효로 거절된 토큰만 버려 다음 연결이 새 토큰을 받게 한다. */
    public void invalidate(KiwoomCredential credential, AccessToken rejected) {
        if (rejected != null) {
            tokens.invalidate(credential, rejected);
        }
    }
}
