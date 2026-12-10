package com.trade101.infra.kiwoom.support;

import java.net.http.HttpClient;
import java.net.http.WebSocket;
import java.util.concurrent.CompletionStage;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;

/** 같은 앱키를 쓰는 다른 프로그램이 먼저 요청을 보낸 상황을 만드는 최소 WebSocket 클라이언트. */
public final class KiwoomRawRealtimeClient implements WebSocket.Listener, AutoCloseable {
    private final LinkedBlockingQueue<String> messages = new LinkedBlockingQueue<>();
    private final StringBuilder partial = new StringBuilder();
    private WebSocket socket;

    public static KiwoomRawRealtimeClient login(KiwoomFakeRealtimeServer server, String appKey) throws Exception {
        var client = new KiwoomRawRealtimeClient();
        client.socket = HttpClient.newHttpClient().newWebSocketBuilder()
                .buildAsync(server.uri(), client).get(4, TimeUnit.SECONDS);
        client.request("{\"trnm\":\"LOGIN\",\"token\":\"" + KiwoomFakeRealtimeServer.token(appKey) + "\"}");
        return client;
    }

    /** 같은 앱키로 REG를 {@code count}건 보내 1초 요청 창을 채운다. */
    public static void exhaustRegistrations(KiwoomFakeRealtimeServer server, String appKey, int count)
            throws Exception {
        try (var client = login(server, appKey)) {
            for (int index = 0; index < count; index++) {
                client.request("{\"trnm\":\"REG\",\"grp_no\":\"9\",\"refresh\":\"1\",\"data\":[{\"item\":[\""
                        + String.format("%06d", 900_000 + index) + "\"],\"type\":[\"0B\"]}]}");
            }
        }
    }

    public String request(String message) throws InterruptedException {
        socket.sendText(message, true).join();
        String response = messages.poll(4, TimeUnit.SECONDS);
        if (response == null) {
            throw new AssertionError("Fake Kiwoom server did not respond");
        }
        return response;
    }

    @Override
    public CompletionStage<?> onText(WebSocket webSocket, CharSequence data, boolean last) {
        partial.append(data);
        if (last) {
            messages.add(partial.toString());
            partial.setLength(0);
        }
        webSocket.request(1);
        return null;
    }

    @Override
    public void close() {
        socket.abort();
    }
}
