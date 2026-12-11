package com.trade101.infra.kiwoom.websocket;

import com.trade101.infra.kiwoom.auth.KiwoomAuthApi.AccessToken;
import com.trade101.infra.kiwoom.support.ManualScheduler;
import java.net.URI;
import java.net.http.HttpClient;
import java.time.Duration;
import java.util.function.Supplier;

public final class KiwoomRealtimeTestClient {
    private static final HttpClient HTTP = HttpClient.newHttpClient();

    private KiwoomRealtimeTestClient() {
    }

    /** 응답 시점을 가짜 서버가 제어하는 테스트에서는 실제 연결만 열고 프로토콜 타이머는 움직이지 않는다. */
    public static KiwoomWebSocketClient create(URI endpoint, Supplier<AccessToken> tokens,
            KiwoomWebSocketClient.Events events) {
        return new KiwoomWebSocketClient(HTTP, endpoint, tokens, Duration.ofSeconds(5), events, new ManualScheduler());
    }
}
