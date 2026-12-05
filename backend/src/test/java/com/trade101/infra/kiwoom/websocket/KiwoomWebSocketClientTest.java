package com.trade101.infra.kiwoom.websocket;

import okhttp3.*;
import okhttp3.mockwebserver.*;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import java.net.URI;
import java.net.ServerSocket;
import java.net.http.HttpClient;
import java.time.Duration;
import java.util.List;
import java.util.concurrent.*;
import static org.junit.jupiter.api.Assertions.*;

class KiwoomWebSocketClientTest {
    private KiwoomWebSocketClient client(URI uri, KiwoomWebSocketClient.Events events) {
        return new KiwoomWebSocketClient(HttpClient.newHttpClient(), uri, () -> "secret-token",
                Duration.ofMillis(700), KiwoomWebSocketProtocol.experimentalLoginPing(), events);
    }
    private URI uri(MockWebServer server) {
        return URI.create(server.url("/api/websocket").toString().replace("http:", "ws:"));
    }
    private void await(CompletionStage<Void> stage) throws Exception {
        stage.toCompletableFuture().get(4, TimeUnit.SECONDS);
    }

    private Throwable outcome(CompletionStage<Void> stage) throws Exception {
        return stage.handle((value, error) ->
                error instanceof CompletionException ? error.getCause() : error)
                .toCompletableFuture().get(4, TimeUnit.SECONDS);
    }

    @Test
    @DisplayName("실험용 LOGIN·PING 가설에서 등록 결과와 실시간 메시지를 처리하고 정상 종료한다")
    void register_processesResponseAndRealMessages_experimentalLoginAndPingAccepted() throws Exception {
        // given
        var requests = new LinkedBlockingQueue<String>();
        var real = new CompletableFuture<Void>();
        var closed = new CompletableFuture<Integer>();
        try (var server = new MockWebServer()) {
            server.enqueue(new MockResponse().withWebSocketUpgrade(new WebSocketListener() {
                @Override public void onMessage(WebSocket ws, String text) {
                    requests.add(text);
                    if (text.contains("LOGIN")) {
                        ws.send("{\"trnm\":\"LOGIN\",\"return_code\":0}");
                        ws.send("{\"trnm\":\"PING\"}");
                    } else if (text.contains("REG")) {
                        ws.send("{\"trnm\":\"REAL\",\"data\":[]}");
                        ws.send("{\"trnm\":\"REG\",\"return_code\":\"0\"}");
                    } else if (text.contains("REMOVE"))
                        ws.send("{\"trnm\":\"REMOVE\",\"return_code\":1,\"return_msg\":\"secret-token\"}");
                }
                @Override public void onClosing(WebSocket ws, int code, String reason) { ws.close(code, ""); }
            }));
            try (var client = client(uri(server), new KiwoomWebSocketClient.Events() {
                public void real(tools.jackson.databind.JsonNode message) { real.complete(null); }
                public void closed(int status) { closed.complete(status); }
            })) {
                // when
                await(client.connect());
                await(client.authentication());
                await(client.register("1", "1", List.of("005930"), List.of("0B")));
                await(real);

                var failure = outcome(client.remove("1", List.of("005930"), List.of("0B")));
                client.close();
                int closeStatus = closed.get(4, TimeUnit.SECONDS);
                var afterClose = client.register("1", "1", List.of("x"), List.of("0B"));

                // then
                assertInstanceOf(KiwoomWebSocketClient.Failure.class, failure);
                assertEquals("Subscription rejected", failure.getMessage());
                assertNull(failure.getCause());
                assertEquals(1000, closeStatus);
                String all = String.join("", requests);
                assertTrue(all.contains("\"item\":[\"005930\"]"));
                assertTrue(all.contains("\"type\":[\"0B\"]"));
                assertTrue(all.contains("\"refresh\":\"1\""));
                assertTrue(all.contains("PING"));
                assertThrows(ExecutionException.class,
                        () -> await(afterClose));
            }
        }
    }

    @Test
    @DisplayName("인증 거절 시 원격 메시지의 민감정보를 예외에 노출하지 않는다")
    void authentication_failsWithoutExposingRemoteMessage_loginRejected() throws Exception {
        // given
        try (var server = new MockWebServer()) {
            server.enqueue(new MockResponse().withWebSocketUpgrade(new WebSocketListener() {
                public void onMessage(WebSocket ws, String text) {
                    ws.send("{\"trnm\":\"LOGIN\",\"return_code\":1,\"return_msg\":\"secret-token\"}");
                }
            }));
            try (var client = client(uri(server), new KiwoomWebSocketClient.Events() {})) {
                await(client.connect());

                // when
                var result = client.authentication();

                // then
                var error = assertThrows(ExecutionException.class, () -> await(result));
                assertEquals("Authentication rejected", error.getCause().getMessage());
                assertNull(error.getCause().getCause());
            }
        }
    }

    @Test
    @DisplayName("등록 응답 시간이 초과되면 연결을 닫고 후속 요청을 거절한다")
    void register_closesConnection_responseTimedOut() throws Exception {
        // given
        try (var server = new MockWebServer()) {
            server.enqueue(new MockResponse().withWebSocketUpgrade(new WebSocketListener() {
                public void onMessage(WebSocket ws, String text) {
                    if (text.contains("LOGIN")) ws.send("{\"trnm\":\"LOGIN\",\"return_code\":0}");
                }
            }));
            try (var client = client(uri(server), new KiwoomWebSocketClient.Events() {})) {
                await(client.connect());
                await(client.authentication());

                // when
                var first = client.register("1", "1", List.of("005930"), List.of("0B"));
                var concurrent = client.remove("1", List.of("005930"), List.of("0B"));
                Throwable timeout = outcome(first);
                var afterTimeout = client.register("1", "1", List.of("005930"), List.of("0B"));

                // then
                assertThrows(ExecutionException.class, () -> await(concurrent));
                assertInstanceOf(KiwoomWebSocketClient.Failure.class, timeout);
                assertEquals("Response timed out", timeout.getMessage());
                assertThrows(ExecutionException.class, () -> await(afterTimeout));
            }
        }
    }

    @Test
    @DisplayName("서버가 연결을 거절하면 연결에 실패한다")
    void connect_fails_serverRefusesConnection() throws Exception {
        // given
        int port;
        try (var reserved = new ServerSocket(0)) { port = reserved.getLocalPort(); }
        try (var client = client(URI.create("ws://localhost:" + port), new KiwoomWebSocketClient.Events() {})) {
            // when
            var result = client.connect();

            // then
            var error = assertThrows(ExecutionException.class, () -> await(result));
            assertEquals("Connection failed", error.getCause().getMessage());
        }
    }

    @Test
    @DisplayName("연결 전에 종료한 클라이언트는 연결을 거절한다")
    void connect_fails_clientClosedBeforeConnection() throws Exception {
        // given
        try (var client = client(URI.create("ws://localhost:1"), new KiwoomWebSocketClient.Events() {})) {
            client.close();

            // when
            var result = client.connect();

            // then
            assertThrows(ExecutionException.class, () -> await(result));
        }
    }

    @Test
    @DisplayName("분할된 인증·실시간 메시지를 조립하고 비정상 연결 종료를 알린다")
    void connect_reportsTransportFailure_fragmentedMessagesReceivedBeforeAbnormalEof() throws Exception {
        // given
        var real = new CompletableFuture<Void>();
        var failed = new CompletableFuture<String>();
        try (var server = new ServerSocket(0)) {
            var peer = CompletableFuture.runAsync(() -> {
                try (var socket = server.accept()) {
                    socket.setSoTimeout(4000);
                    var input = socket.getInputStream();
                    var header = new StringBuilder();
                    while (!header.toString().endsWith("\r\n\r\n")) {
                        int b = input.read();
                        if (b < 0) throw new java.io.EOFException();
                        header.append((char) b);
                    }
                    String key = header.toString().lines()
                            .filter(line -> line.toLowerCase().startsWith("sec-websocket-key:"))
                            .findFirst().orElseThrow().split(":", 2)[1].trim();
                    String accept = java.util.Base64.getEncoder().encodeToString(
                            java.security.MessageDigest.getInstance("SHA-1").digest(
                                    (key + "258EAFA5-E914-47DA-95CA-C5AB0DC85B11")
                                            .getBytes(java.nio.charset.StandardCharsets.US_ASCII)));
                    var out = socket.getOutputStream();
                    out.write(("HTTP/1.1 101 Switching Protocols\r\nUpgrade: websocket\r\n"
                            + "Connection: Upgrade\r\nSec-WebSocket-Accept: " + accept + "\r\n\r\n")
                            .getBytes(java.nio.charset.StandardCharsets.US_ASCII));
                    frame(out, 0x01, "{\"trnm\":\"LOGIN\",");
                    frame(out, 0x80, "\"return_code\":0}");
                    frame(out, 0x01, "{\"trnm\":\"REAL\",");
                    frame(out, 0x80, "\"data\":[]}");
                    real.get(3, TimeUnit.SECONDS);
                    // 종료 프레임 없이 TCP를 끊어 비정상 종료를 재현한다.
                } catch (Exception e) { throw new CompletionException(e); }
            });
            try (var client = client(URI.create("ws://localhost:" + server.getLocalPort()),
                    new KiwoomWebSocketClient.Events() {
                        public void real(tools.jackson.databind.JsonNode message) { real.complete(null); }
                        public void failed(KiwoomWebSocketClient.Failure failure) {
                            failed.complete(failure.getMessage());
                        }
                    })) {
                // when
                await(client.connect());
                await(client.authentication());
                await(real);

                // then
                assertEquals("Transport failed", failed.get(4, TimeUnit.SECONDS));
                peer.get(4, TimeUnit.SECONDS);
            }
        }
    }

    private static void frame(java.io.OutputStream out, int opcode, String text) throws Exception {
        byte[] bytes = text.getBytes(java.nio.charset.StandardCharsets.UTF_8);
        out.write(opcode);
        out.write(bytes.length);
        out.write(bytes);
        out.flush();
    }

    @Test
    @DisplayName("등록 거절 후 해제를 처리하고 종료 시 대기 중인 요청을 실패시킨다")
    void close_failsPendingRequest_subscriptionResponsePending() throws Exception {
        // given
        try (var server = new MockWebServer()) {
            server.enqueue(new MockResponse().withWebSocketUpgrade(new WebSocketListener() {
                private int registrations;
                public void onMessage(WebSocket ws, String text) {
                    if (text.contains("LOGIN")) ws.send("{\"trnm\":\"LOGIN\",\"return_code\":0}");
                    else if (text.contains("REG") && registrations++ == 0)
                        ws.send("{\"trnm\":\"REG\",\"return_code\":1}");
                    else if (text.contains("REMOVE"))
                        ws.send("{\"trnm\":\"REMOVE\",\"return_code\":0}");
                }
                public void onClosing(WebSocket ws, int code, String reason) { ws.close(code, ""); }
            }));
            try (var client = client(uri(server), new KiwoomWebSocketClient.Events() {})) {
                await(client.connect());
                await(client.authentication());

                Throwable rejection = outcome(client.register("1", "1", List.of("005930"), List.of("0B")));
                Throwable removal = outcome(client.remove("1", List.of("005930"), List.of("0B")));
                var pending = client.register("1", "1", List.of("005930"), List.of("0B"));

                // when
                client.close();

                // then
                assertInstanceOf(KiwoomWebSocketClient.Failure.class, rejection);
                assertEquals("Subscription rejected", rejection.getMessage());
                assertNull(removal);
                assertThrows(ExecutionException.class, () -> await(pending));
            }
        }
    }

    @Test
    @DisplayName("실험용 LOGIN 응답 시간이 초과되면 인증에 실패한다")
    void authentication_fails_loginResponseTimedOut() throws Exception {
        // given
        try (var server = new MockWebServer()) {
            server.enqueue(new MockResponse().withWebSocketUpgrade(new WebSocketListener() {}));
            try (var client = client(uri(server), new KiwoomWebSocketClient.Events() {})) {
                await(client.connect());

                // when
                var result = client.authentication();

                // then
                var error = assertThrows(ExecutionException.class, () -> await(result));
                assertEquals("Authentication timed out", error.getCause().getMessage());
            }
        }
    }

    @ParameterizedTest
    @MethodSource("invalidSubscriptions")
    @DisplayName("인증된 연결에서도 유효하지 않은 구독 입력은 전송하지 않고 거절한다")
    void register_rejectsRequest_subscriptionInputInvalid(
            String group, String refresh, List<String> items, List<String> types) throws Exception {
        // given
        var subscriptions = new LinkedBlockingQueue<String>();
        try (var server = new MockWebServer()) {
            server.enqueue(new MockResponse().withWebSocketUpgrade(new WebSocketListener() {
                @Override
                public void onMessage(WebSocket webSocket, String text) {
                    if (text.contains("LOGIN")) {
                        webSocket.send("{\"trnm\":\"LOGIN\",\"return_code\":0}");
                    } else {
                        subscriptions.add(text);
                    }
                }

                @Override
                public void onClosing(WebSocket webSocket, int code, String reason) {
                    webSocket.close(code, "");
                }
            }));
            try (var client = client(uri(server), new KiwoomWebSocketClient.Events() {})) {
                await(client.connect());
                await(client.authentication());

                // when
                var result = client.register(group, refresh, items, types);

                // then
                var error = assertThrows(ExecutionException.class, () -> await(result));
                assertEquals("Invalid subscription", error.getCause().getMessage());
                assertTrue(subscriptions.isEmpty());
            }
        }
    }

    private static java.util.stream.Stream<Arguments> invalidSubscriptions() {
        return java.util.stream.Stream.of(
                Arguments.of(null, "1", List.of("005930"), List.of("0B")),
                Arguments.of(" ", "1", List.of("005930"), List.of("0B")),
                Arguments.of("12345", "1", List.of("005930"), List.of("0B")),
                Arguments.of("1", "2", List.of("005930"), List.of("0B")),
                Arguments.of("1", "1", null, List.of("0B")),
                Arguments.of("1", "1", java.util.Arrays.asList((String) null), List.of("0B")),
                Arguments.of("1", "1", List.of("005930"), null),
                Arguments.of("1", "1", List.of("005930"), List.of()),
                Arguments.of("1", "1", List.of("005930"), java.util.Arrays.asList((String) null)),
                Arguments.of("1", "1", List.of("005930"), List.of("0BB")));
    }

}
