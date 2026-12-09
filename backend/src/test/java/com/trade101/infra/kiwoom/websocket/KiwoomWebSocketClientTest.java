package com.trade101.infra.kiwoom.websocket;

import java.net.ServerSocket;
import java.net.URI;
import java.net.http.HttpClient;
import java.time.Duration;
import java.util.Arrays;
import java.util.List;
import java.util.concurrent.CompletionStage;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.stream.Stream;
import okhttp3.mockwebserver.MockResponse;
import okhttp3.mockwebserver.MockWebServer;
import okhttp3.mockwebserver.SocketPolicy;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.ValueSource;
import tools.jackson.databind.json.JsonMapper;

import static org.junit.jupiter.api.Assertions.*;

class KiwoomWebSocketClientTest {
    private static final JsonMapper MAPPER = new JsonMapper();

    @Test
    @DisplayName("LOGIN 인증 후 추가 메시지 없이 등록 요청을 처리한다")
    void register_allowsSubscriptionWithoutExtraMessages_authenticated() throws Exception {
        // given
        try (var fixture = new WebSocketTestServer((peer, text) ->
                peer.send("{\"trnm\":\"REG\",\"return_code\":0}"))) {
            // when
            fixture.connect();
            String unsolicited = fixture.requests.poll(100, TimeUnit.MILLISECONDS);
            await(fixture.client.register("1", "1", List.of("005930"), List.of("0B")));

            // then
            assertNull(unsolicited);
            assertEquals(1, fixture.events.connections.get());
            assertEquals("REG", MAPPER.readTree(fixture.requests.take()).path("trnm").asText());
            assertTrue(fixture.timer.getQueue().isEmpty());
        }
    }

    @ParameterizedTest
    @MethodSource("subscriptions")
    @DisplayName("등록·해제 요청은 여러 종목·타입과 빈 종목을 포함해 정확한 JSON으로 전송한다")
    void registerAndRemove_serializeAllFields_subscriptionRequested(
            String operation, String group, String refresh, List<String> items, List<String> types,
            String expected) throws Exception {
        // given
        try (var fixture = new WebSocketTestServer((peer, text) ->
                peer.send("{\"trnm\":\"" + operation + "\",\"return_code\":0}"))) {
            fixture.connect();

            // when
            await(request(fixture.client, operation, group, refresh, items, types));

            // then
            assertEquals(MAPPER.readTree(expected), MAPPER.readTree(fixture.requests.poll(3, TimeUnit.SECONDS)));
            assertTrue(fixture.requests.isEmpty());
        }
    }

    static Stream<Arguments> subscriptions() {
        return Stream.of(
                Arguments.of("REG", "1234", "0", List.of("005930", "039490_NX"), List.of("0B", "0D"),
                        """
                        {"trnm":"REG","grp_no":"1234","refresh":"0",
                         "data":[{"item":["005930","039490_NX"],"type":["0B","0D"]}]}
                        """),
                Arguments.of("REG", "1", "1", List.of(""), List.of("00", "04"),
                        """
                        {"trnm":"REG","grp_no":"1","refresh":"1","data":[{"item":[""],"type":["00","04"]}]}
                        """),
                Arguments.of("REMOVE", "2", "1", List.of("005930", "039490_NX"), List.of("0B", "0D"),
                        """
                        {"trnm":"REMOVE","grp_no":"2","refresh":"1",
                         "data":[{"item":["005930","039490_NX"],"type":["0B","0D"]}]}
                        """),
                Arguments.of("REMOVE", "1", "1", List.of(""), List.of("00"),
                        """
                        {"trnm":"REMOVE","grp_no":"1","refresh":"1","data":[{"item":[""],"type":["00"]}]}
                        """));
    }

    @ParameterizedTest
    @MethodSource("successfulResponses")
    @DisplayName("등록·해제는 숫자 또는 문자열 성공 코드를 받으면 정상 완료된다")
    void registerAndRemove_completeRequest_successResponseReceived(String operation, String code) throws Exception {
        // given
        try (var fixture = new WebSocketTestServer((peer, text) ->
                peer.send("{\"trnm\":\"" + operation + "\",\"return_code\":" + code + "}"))) {
            fixture.connect();

            // when
            var result = request(fixture.client, operation);

            // then
            assertDoesNotThrow(() -> await(result));
            assertTrue(fixture.events.failures.isEmpty());
        }
    }

    static Stream<Arguments> successfulResponses() {
        return Stream.of(
                Arguments.of("REG", "0"), Arguments.of("REG", "\"0\""),
                Arguments.of("REMOVE", "0"), Arguments.of("REMOVE", "\"0\""));
    }

    @ParameterizedTest
    @MethodSource("subscriptionRejections")
    @DisplayName("등록·해제 거절 코드를 원문 없이 분류해 전달한다")
    void registerAndRemove_classifiesRejection_rejectionCodeReceived(
            String operation, String code, KiwoomWebSocketClient.SubscriptionRejection expected) throws Exception {
        // given
        try (var fixture = new WebSocketTestServer((peer, text) -> peer.send(
                "{\"trnm\":\"" + operation + "\",\"return_code\":" + code
                        + ",\"return_msg\":\"secret raw message\"}"))) {
            fixture.connect();

            // when
            var result = request(fixture.client, operation);

            // then
            var error = assertThrows(ExecutionException.class, () -> await(result));
            var failure = assertInstanceOf(KiwoomWebSocketClient.Failure.class, error.getCause());
            assertEquals(expected, failure.subscriptionRejection());
            assertFalse(failure.getMessage().contains(code));
            assertFalse(failure.getMessage().contains("secret raw message"));
        }
    }

    static Stream<Arguments> subscriptionRejections() {
        return Stream.of("REG", "REMOVE").flatMap(operation -> Stream.of(
                Arguments.of(operation, "105110", KiwoomWebSocketClient.SubscriptionRejection.RATE_LIMITED),
                Arguments.of(operation, "105115", KiwoomWebSocketClient.SubscriptionRejection.LIMIT_EXCEEDED),
                Arguments.of(operation, "105118", KiwoomWebSocketClient.SubscriptionRejection.LIMIT_EXCEEDED),
                Arguments.of(operation, "305003", KiwoomWebSocketClient.SubscriptionRejection.OTHER),
                Arguments.of(operation, "1", KiwoomWebSocketClient.SubscriptionRejection.OTHER)));
    }

    @Test
    @DisplayName("등록 거절이 아닌 실패는 등록 거절 분류가 없다")
    void connect_hasNoSubscriptionRejection_connectionFails() throws Exception {
        // given
        int port;
        try (var socket = new ServerSocket(0)) {
            port = socket.getLocalPort();
        }
        var events = new WebSocketTestServer.RecordedEvents();
        var client = new KiwoomWebSocketClient(HttpClient.newHttpClient(),
                URI.create("ws://127.0.0.1:" + port + "/api/websocket"), () -> null, Duration.ofSeconds(1), events);

        // when
        var error = assertThrows(ExecutionException.class, () -> await(client.connect()));

        // then
        var failure = assertInstanceOf(KiwoomWebSocketClient.Failure.class, error.getCause());
        assertEquals(KiwoomWebSocketClient.SubscriptionRejection.NONE, failure.subscriptionRejection());
    }

    @ParameterizedTest
    @ValueSource(strings = {"REG", "REMOVE"})
    @DisplayName("등록·해제 거절은 요청 실패와 상위 계층 이벤트로 전달된다")
    void registerAndRemove_reportFailure_requestRejected(String operation) throws Exception {
        // given
        try (var fixture = new WebSocketTestServer((peer, text) ->
                peer.send("{\"trnm\":\"" + operation + "\",\"return_code\":1}"))) {
            fixture.connect();

            // when
            var result = request(fixture.client, operation);

            // then
            var error = assertThrows(ExecutionException.class, () -> await(result));
            assertEquals("Subscription rejected", error.getCause().getMessage());
            var event = fixture.events.failures.poll(3, TimeUnit.SECONDS);
            assertSame(error.getCause(), event);
        }
    }

    @ParameterizedTest
    @ValueSource(strings = {"REG", "REMOVE"})
    @DisplayName("다른 종류의 요청 결과와 실시간 메시지는 대기 중인 요청을 완료시키지 않는다")
    void registerAndRemove_waitForMatchingResponse_realAndUnrelatedResponsesReceived(String operation) throws Exception {
        // given
        try (var fixture = new WebSocketTestServer((peer, text) -> {})) {
            fixture.connect();
            var result = request(fixture.client, operation).toCompletableFuture();
            fixture.requests.poll(3, TimeUnit.SECONDS);
            var peer = fixture.peer.get();
            String unrelated = operation.equals("REG") ? "REMOVE" : "REG";

            // when
            peer.send("{\"trnm\":\"" + unrelated + "\",\"return_code\":0}");
            peer.send("{\"trnm\":\"REAL\",\"data\":[{\"item\":\"005930\",\"values\":{\"10\":\"100\"}}]}");
            var before = fixture.events.real.poll(3, TimeUnit.SECONDS);
            boolean completedBeforeResponse = result.isDone();
            peer.send("{\"trnm\":\"" + operation + "\",\"return_code\":0}");
            await(result);
            peer.send("{\"trnm\":\"REAL\",\"data\":[{\"item\":\"005930\",\"values\":{\"10\":\"101\"}}]}");
            var after = fixture.events.real.poll(3, TimeUnit.SECONDS);

            // then
            assertFalse(completedBeforeResponse);
            assertNotNull(before);
            assertNotNull(after);
            assertEquals("100", before.path("data").get(0).path("values").path("10").asText());
            assertEquals("101", after.path("data").get(0).path("values").path("10").asText());
            assertTrue(fixture.events.real.isEmpty());
        }
    }

    @ParameterizedTest
    @ValueSource(strings = {"REG", "REMOVE"})
    @DisplayName("잘못된 JSON으로 구독 요청을 완료하지 않고 같은 연결의 정상 응답을 기다린다")
    void registerAndRemove_completeMatchingResponse_malformedResponseReceived(String operation) throws Exception {
        // given
        try (var fixture = new WebSocketTestServer((peer, text) -> {})) {
            fixture.connect();
            var result = request(fixture.client, operation).toCompletableFuture();
            assertNotNull(fixture.requests.poll(3, TimeUnit.SECONDS));
            var peer = fixture.peer.get();
            var deadline = fixture.timer.getQueue().peek();
            assertNotNull(deadline);

            // when
            peer.send("{\"trnm\":");
            peer.send("{\"trnm\":\"REAL\"}");
            assertNotNull(fixture.events.real.poll(3, TimeUnit.SECONDS));

            // then
            assertFalse(result.isDone());
            assertSame(deadline, fixture.timer.getQueue().peek());
            peer.send("{\"trnm\":\"" + operation + "\",\"return_code\":0}");
            await(result);
            assertTrue(fixture.events.failures.isEmpty());
            assertTrue(fixture.timer.getQueue().isEmpty());
            assertEquals(1, fixture.events.connections.get());
        }
    }

    @ParameterizedTest
    @ValueSource(strings = {"REG", "REMOVE"})
    @DisplayName("잘못된 JSON 뒤 정상 구독 응답이 없으면 기존 기한에 시간 초과로 처리한다")
    void registerAndRemove_timesOutAtOriginalDeadline_malformedResponseOnly(String operation) throws Exception {
        // given
        try (var fixture = new WebSocketTestServer((peer, text) -> {})) {
            fixture.connect();
            var result = request(fixture.client, operation);
            assertNotNull(fixture.requests.poll(3, TimeUnit.SECONDS));
            var deadline = fixture.timer.getQueue().peek();
            assertNotNull(deadline);

            // when
            var peer = fixture.peer.get();
            peer.send("{\"trnm\":");
            peer.send("{\"trnm\":\"REAL\"}");
            assertNotNull(fixture.events.real.poll(3, TimeUnit.SECONDS));

            // then
            assertSame(deadline, fixture.timer.getQueue().peek());
            var error = assertThrows(ExecutionException.class, () -> await(result));
            assertEquals("Response timed out", error.getCause().getMessage());
            assertSame(error.getCause(), fixture.events.failures.poll(3, TimeUnit.SECONDS));
            fixture.peerDisconnected.get(3, TimeUnit.SECONDS);
            assertTrue(fixture.events.failures.isEmpty());
        }
    }

    @ParameterizedTest
    @ValueSource(strings = {"REG", "REMOVE"})
    @DisplayName("응답 시간이 초과되면 요청과 연결을 정리하고 후속 요청을 거절한다")
    void registerAndRemove_releaseResources_responseTimedOut(String operation) throws Exception {
        // given
        try (var fixture = new WebSocketTestServer(Duration.ofMillis(500), (peer, text) -> {})) {
            fixture.connect();

            // when
            var result = request(fixture.client, operation);
            var failure = fixture.events.failures.poll(3, TimeUnit.SECONDS);

            // then
            assertNotNull(failure);
            assertEquals("Response timed out", failure.getMessage());
            assertThrows(ExecutionException.class, () -> await(result));
            assertTrue(fixture.timer.awaitTermination(3, TimeUnit.SECONDS));
            assertTrue(fixture.timer.getQueue().isEmpty());
            fixture.peerDisconnected.get(3, TimeUnit.SECONDS);
            assertThrows(ExecutionException.class, () -> await(request(fixture.client, operation)));
            assertTrue(fixture.events.failures.isEmpty());
        }
    }

    @Test
    @DisplayName("서버가 연결을 거절하면 연결 실패를 상위 계층에 전달한다")
    void connect_reportsFailure_serverRefusesConnection() throws Exception {
        // given
        int port;
        try (var reserved = new ServerSocket(0)) {
            port = reserved.getLocalPort();
        }
        var events = new WebSocketTestServer.RecordedEvents();
        try (var client = new KiwoomWebSocketClient(HttpClient.newHttpClient(),
                URI.create("ws://localhost:" + port), WebSocketTestServer::token, Duration.ofSeconds(2), events)) {
            // when
            var result = client.connect();

            // then
            var error = assertThrows(ExecutionException.class, () -> await(result));
            assertEquals("Connection failed", error.getCause().getMessage());
            assertNotNull(events.failures.poll(3, TimeUnit.SECONDS));
        }
    }

    @Test
    @DisplayName("서버가 핸드셰이크를 완료하지 않으면 연결 대기를 종료하고 타이머를 정리한다")
    void connect_releasesResources_handshakeTimedOut() throws Exception {
        // given
        try (var server = new MockWebServer()) {
            server.enqueue(new MockResponse().setSocketPolicy(SocketPolicy.NO_RESPONSE));
            var timer = new java.util.concurrent.ScheduledThreadPoolExecutor(1);
            var events = new WebSocketTestServer.RecordedEvents();
            URI uri = URI.create(server.url("/api/websocket").toString().replace("http:", "ws:"));
            try (var client = new KiwoomWebSocketClient(HttpClient.newHttpClient(), uri, WebSocketTestServer::token,
                    Duration.ofMillis(500), events, timer)) {
                // when
                var result = client.connect();

                // then
                assertThrows(ExecutionException.class, () -> await(result));
                assertTrue(timer.awaitTermination(3, TimeUnit.SECONDS));
                assertTrue(timer.getQueue().isEmpty());
                assertEquals(0, events.connections.get());
                assertNotNull(events.failures.poll(3, TimeUnit.SECONDS));
                assertTrue(events.failures.isEmpty());
            }
        }
    }

    @ParameterizedTest
    @ValueSource(strings = {"REG", "REMOVE"})
    @DisplayName("종료를 반복 호출해도 대기 요청은 실패하고 정상 종료 이벤트는 한 번만 전달된다")
    void close_releasesResourcesOnce_subscriptionPending(String operation) throws Exception {
        // given
        try (var fixture = new WebSocketTestServer((peer, text) -> {})) {
            fixture.connect();
            var result = request(fixture.client, operation);
            fixture.requests.poll(3, TimeUnit.SECONDS);

            // when
            fixture.client.close();
            fixture.client.close();

            // then
            assertThrows(ExecutionException.class, () -> await(result));
            assertEquals(1000, fixture.events.closed.poll(3, TimeUnit.SECONDS));
            assertEquals(1000, fixture.peerClosing.get(3, TimeUnit.SECONDS));
            fixture.peerDisconnected.get(3, TimeUnit.SECONDS);
            assertTrue(fixture.timer.awaitTermination(3, TimeUnit.SECONDS));
            assertTrue(fixture.timer.getQueue().isEmpty());
            assertTrue(fixture.events.closed.isEmpty());
            assertTrue(fixture.events.failures.isEmpty());
            assertThrows(ExecutionException.class, () -> await(request(fixture.client, operation)));
        }
    }

    @Test
    @DisplayName("연결 전에 종료하면 재접속을 거절하고 타이머를 종료한다")
    void connect_rejectsRequest_clientClosedBeforeConnection() throws Exception {
        // given
        try (var fixture = new WebSocketTestServer((peer, text) -> {})) {
            fixture.client.close();

            // when
            var result = fixture.client.connect();

            // then
            assertThrows(ExecutionException.class, () -> await(result));
            assertTrue(fixture.timer.awaitTermination(3, TimeUnit.SECONDS));
            assertEquals(0, fixture.events.connections.get());
        }
    }

    @ParameterizedTest
    @MethodSource("invalidSubscriptions")
    @DisplayName("유효하지 않은 구독 입력은 전송하지 않고 실패 결과를 반환한다")
    void register_rejectsRequest_subscriptionInputInvalid(
            String group, String refresh, List<String> items, List<String> types) throws Exception {
        // given
        try (var fixture = new WebSocketTestServer((peer, text) -> {})) {
            fixture.connect();

            // when
            var result = assertDoesNotThrow(() -> fixture.client.register(group, refresh, items, types));

            // then
            var error = assertThrows(ExecutionException.class, () -> await(result));
            assertEquals("Invalid subscription", error.getCause().getMessage());
            assertTrue(fixture.requests.isEmpty());
        }
    }


    @Test
    @DisplayName("요청 결과 대기 중에는 추가 요청을 거절하고 기존 요청은 정상 처리한다")
    void register_rejectsConcurrentRequest_previousResponsePending() throws Exception {
        // given
        try (var fixture = new WebSocketTestServer((peer, text) -> {})) {
            fixture.connect();
            var first = request(fixture.client, "REG");
            assertNotNull(fixture.requests.poll(3, TimeUnit.SECONDS));

            // when
            var concurrent = request(fixture.client, "REMOVE");
            fixture.peer.get().send("{\"trnm\":\"REG\",\"return_code\":0}");
            await(first);

            // then
            var error = assertThrows(ExecutionException.class, () -> await(concurrent));
            assertEquals("Request unavailable", error.getCause().getMessage());
            assertTrue(fixture.requests.isEmpty());
            assertTrue(fixture.events.failures.isEmpty());
        }
    }

    static Stream<Arguments> invalidSubscriptions() {
        return Stream.of(
                Arguments.of(null, "1", List.of("005930"), List.of("0B")),
                Arguments.of(" ", "1", List.of("005930"), List.of("0B")),
                Arguments.of("12345", "1", List.of("005930"), List.of("0B")),
                Arguments.of("1", null, List.of("005930"), List.of("0B")),
                Arguments.of("1", "2", List.of("005930"), List.of("0B")),
                Arguments.of("1", "1", null, List.of("0B")),
                Arguments.of("1", "1", Arrays.asList((String) null), List.of("0B")),
                Arguments.of("1", "1", List.of("005930"), null),
                Arguments.of("1", "1", List.of("005930"), List.of()),
                Arguments.of("1", "1", List.of("005930"), Arrays.asList((String) null)),
                Arguments.of("1", "1", List.of("005930"), List.of("0BB")));
    }

    static CompletionStage<Void> request(KiwoomWebSocketClient client, String operation) {
        return request(client, operation, "1", "1", List.of("005930"), List.of("0B"));
    }

    static CompletionStage<Void> request(KiwoomWebSocketClient client, String operation,
            String group, String refresh, List<String> items, List<String> types) {
        return operation.equals("REG") ? client.register(group, refresh, items, types)
                : client.remove(group, items, types);
    }

    static void await(CompletionStage<Void> stage) throws Exception {
        stage.toCompletableFuture().get(5, TimeUnit.SECONDS);
    }
}
