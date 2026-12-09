package com.trade101.infra.kiwoom.websocket;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.WebSocket;
import java.time.Duration;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ScheduledThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.ExecutionException;
import okhttp3.WebSocketListener;
import okhttp3.mockwebserver.Dispatcher;
import okhttp3.mockwebserver.MockResponse;
import okhttp3.mockwebserver.MockWebServer;
import okhttp3.mockwebserver.RecordedRequest;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

import static com.trade101.infra.kiwoom.websocket.KiwoomWebSocketClientTest.await;
import static com.trade101.infra.kiwoom.websocket.KiwoomWebSocketClientTest.request;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class KiwoomWebSocketLifecycleTest {
    @Test
    @DisplayName("연결 전에 닫으면 전송 종료가 완료되고 다시 연결할 수 없다")
    void termination_completes_closeBeforeConnect() throws Exception {
        // given
        try (var client = new KiwoomWebSocketClient(HttpClient.newHttpClient(),
                URI.create("ws://localhost"), WebSocketTestServer::token,
                Duration.ofSeconds(2), new KiwoomWebSocketClient.Events() {})) {
            // when
            client.close();
            await(client.termination());

            // then
            assertTrue(client.termination().toCompletableFuture().isDone());
            assertThrows(ExecutionException.class, () -> await(client.connect()));
        }
    }

    @Test
    @DisplayName("키움 응답 타임아웃 이후 전송 종료를 확인할 수 있다")
    void termination_completes_subscriptionTimesOut() throws Exception {
        // given
        try (var server = new RawWebSocketTestServer();
                var client = new KiwoomWebSocketClient(HttpClient.newHttpClient(), server.uri(),
                        WebSocketTestServer::token, Duration.ofSeconds(1),
                        new KiwoomWebSocketClient.Events() {})) {
            await(client.connect());
            await(client.authentication());

            // when
            var request = request(client, "REG");
            assertNotNull(server.requests.poll(3, TimeUnit.SECONDS));
            await(client.termination());

            // then
            assertFalse(client.isAuthenticated());
            assertThrows(ExecutionException.class, () -> await(request));
        }
    }

    @Test
    @DisplayName("핸드셰이크가 늦게 성공해도 종료 확인 전에 늦은 소켓을 정리한다")
    void termination_waitsForLateSocket_closeDuringHandshake() throws Exception {
        // given
        var requested = new CountDownLatch(1);
        var respond = new CountDownLatch(1);
        var events = new WebSocketTestServer.RecordedEvents();
        try (var broker = new MockWebServer()) {
            broker.setDispatcher(new Dispatcher() {
                @Override
                public MockResponse dispatch(RecordedRequest request) throws InterruptedException {
                    requested.countDown();
                    respond.await(3, TimeUnit.SECONDS);
                    return new MockResponse().withWebSocketUpgrade(new WebSocketListener() {});
                }
            });
            URI uri = URI.create(broker.url("/api/websocket").toString().replace("http:", "ws:"));
            try (var client = new KiwoomWebSocketClient(HttpClient.newHttpClient(), uri, WebSocketTestServer::token,
                    Duration.ofSeconds(3), events)) {
                var connection = client.connect();
                assertTrue(requested.await(2, TimeUnit.SECONDS));

                // when
                client.close();
                boolean terminatedTooEarly = client.termination().toCompletableFuture().isDone();
                respond.countDown();
                await(client.termination());

                // then
                assertFalse(terminatedTooEarly);
                assertThrows(ExecutionException.class, () -> await(connection));
                assertEquals(0, events.connections.get());
            } finally {
                respond.countDown();
            }
        }
    }

    @Test
    @DisplayName("원격 Close의 응답 전송이 끝날 때까지 교체 핸드셰이크를 허용하지 않는다")
    void termination_waitsForCloseOutput_remoteInitiatedClose() throws Exception {
        // given
        var http = mock(HttpClient.class);
        var builder = mock(WebSocket.Builder.class);
        var socket = mock(WebSocket.class);
        var uri = URI.create("ws://localhost");
        var receiver = ArgumentCaptor.forClass(WebSocket.Listener.class);
        var response = new CompletableFuture<WebSocket>();
        when(http.newWebSocketBuilder()).thenReturn(builder);
        when(builder.connectTimeout(any())).thenReturn(builder);
        when(builder.buildAsync(eq(uri), receiver.capture())).thenReturn(CompletableFuture.completedFuture(socket));
        when(socket.sendClose(anyInt(), anyString())).thenReturn(response);
        when(socket.sendText(anyString(), anyBoolean())).thenReturn(CompletableFuture.completedFuture(socket));
        try (var client = new KiwoomWebSocketClient(http, uri, WebSocketTestServer::token,
                Duration.ofSeconds(2), new KiwoomWebSocketClient.Events() {})) {
            client.connect();
            receiver.getValue().onOpen(socket);
            var replacement = client.termination().thenRun(() -> verify(socket).abort());

            // when
            receiver.getValue().onClose(socket, 1000, "");
            boolean endedBeforeResponse = replacement.toCompletableFuture().isDone();
            response.complete(socket);

            // then
            assertFalse(endedBeforeResponse);
            await(replacement);
        }
    }

    @ParameterizedTest
    @ValueSource(strings = {"REG", "REMOVE"})
    @DisplayName("분할된 요청 결과는 마지막 프레임 이후 한 번만 완료된다")
    void registerAndRemove_completeOnce_responseFragmented(String operation) throws Exception {
        // given
        var events = new WebSocketTestServer.RecordedEvents();
        var timer = new ScheduledThreadPoolExecutor(1);
        try (var server = new RawWebSocketTestServer();
                var client = new KiwoomWebSocketClient(HttpClient.newHttpClient(), server.uri(), WebSocketTestServer::token,
                        Duration.ofSeconds(2), events, timer)) {
            await(client.connect());
            await(client.authentication());
            var result = request(client, operation).toCompletableFuture();
            assertNotNull(server.requests.poll(3, TimeUnit.SECONDS));

            // when
            server.sendFragment("{\"trnm\":\"" + operation + "\",", true, false);
            boolean completedBeforeLast = completesWithin(result, 100);
            server.sendFragment("\"return_code\":", false, false);
            server.sendFragment("0}", false, true);
            await(result);

            // then
            assertFalse(completedBeforeLast);
            assertTrue(result.isDone());
            assertFalse(result.isCompletedExceptionally());
            assertTrue(events.failures.isEmpty());
        }
    }

    @ParameterizedTest
    @ValueSource(strings = {"REG", "REMOVE"})
    @DisplayName("분할된 실시간 메시지는 마지막 프레임까지 조립한 뒤 한 번 전달된다")
    void registerAndRemove_deliverCompleteRealMessage_realFrameFragmented(String operation) throws Exception {
        // given
        var events = new WebSocketTestServer.RecordedEvents();
        var timer = new ScheduledThreadPoolExecutor(1);
        try (var server = new RawWebSocketTestServer();
                var client = new KiwoomWebSocketClient(HttpClient.newHttpClient(), server.uri(), WebSocketTestServer::token,
                        Duration.ofSeconds(2), events, timer)) {
            await(client.connect());
            await(client.authentication());
            var result = request(client, operation);
            assertNotNull(server.requests.poll(3, TimeUnit.SECONDS));
            String message = "{\"trnm\":\"REAL\",\"data\":[{\"name\":\"주식체결\",\"values\":{\"10\":\"100\"}}]}";

            // when
            server.sendFragment(message.substring(0, 25), true, false);
            var premature = events.real.poll(100, TimeUnit.MILLISECONDS);
            server.sendFragment(message.substring(25), false, true);
            var complete = events.real.poll(3, TimeUnit.SECONDS);
            server.sendText("{\"trnm\":\"" + operation + "\",\"return_code\":0}");
            await(result);

            // then
            assertNull(premature);
            assertEquals(new JsonMapper().readTree(message), complete);
            assertTrue(events.real.isEmpty());
        }
    }

    @Test
    @DisplayName("분할되거나 연속된 JSON 문법 오류 뒤에도 다음 정상 메시지를 수신한다")
    void receive_deliversNextMessage_malformedFramesReceived() throws Exception {
        // given
        var events = new WebSocketTestServer.RecordedEvents();
        var timer = new ScheduledThreadPoolExecutor(1);
        try (var server = new RawWebSocketTestServer();
                var client = new KiwoomWebSocketClient(HttpClient.newHttpClient(), server.uri(), WebSocketTestServer::token,
                        Duration.ofSeconds(2), events, timer)) {
            await(client.connect());
            await(client.authentication());
            var result = request(client, "REG");
            assertNotNull(server.requests.poll(3, TimeUnit.SECONDS));

            // when
            server.sendFragment("{\"trnm\":", true, false);
            byte[] ping = {1};
            server.sendControlPing(ping);
            assertArrayEquals(ping, server.pongs.poll(3, TimeUnit.SECONDS));
            assertTrue(events.failures.isEmpty());
            server.sendFragment("\"REAL\",", false, true);
            server.sendText(" ");
            server.sendText("{} {}");
            server.sendText("{} invalid");
            server.sendText("{\"trnm\":\"REAL\",\"data\":[]}");
            server.sendText("{\"trnm\":\"REG\",\"return_code\":0}");
            await(result);

            // then
            assertEquals(new JsonMapper().readTree("{\"trnm\":\"REAL\",\"data\":[]}"), events.real.poll());
            assertTrue(events.real.isEmpty());
            assertTrue(events.failures.isEmpty());
            assertTrue(events.closed.isEmpty());
        }
    }

    @Test
    @DisplayName("문법이 유효한 배열은 기존 메시지 구조 오류로 연결을 정리한다")
    void receive_rejectsResponseShape_jsonArrayReceived() throws Exception {
        // given
        try (var fixture = new WebSocketTestServer((peer, text) -> peer.send("[]"))) {
            fixture.connect();

            // when
            var result = request(fixture.client, "REG");

            // then
            var error = assertThrows(ExecutionException.class, () -> await(result));
            assertEquals("Message processing failed", error.getCause().getMessage());
            assertSame(error.getCause(), fixture.events.failures.poll(3, TimeUnit.SECONDS));
            fixture.peerDisconnected.get(3, TimeUnit.SECONDS);
            assertTrue(fixture.events.real.isEmpty());
        }
    }

    @ParameterizedTest
    @ValueSource(strings = {"REG", "REMOVE"})
    @DisplayName("원격 정상 종료는 대기 요청과 소켓·타이머를 정리하고 상태를 전달한다")
    void close_releaseResources_remoteClosedWithRequestPending(String operation) throws Exception {
        // given
        try (var fixture = new WebSocketTestServer((peer, text) -> {})) {
            fixture.connect();
            var result = request(fixture.client, operation);
            assertNotNull(fixture.requests.poll(3, TimeUnit.SECONDS));

            // when
            fixture.peer.get().close(1000, "");

            // then
            assertEquals(1000, fixture.events.closed.poll(3, TimeUnit.SECONDS));
            assertThrows(ExecutionException.class, () -> await(result));
            fixture.peerDisconnected.get(3, TimeUnit.SECONDS);
            assertTrue(fixture.timer.awaitTermination(3, TimeUnit.SECONDS));
            assertTrue(fixture.timer.getQueue().isEmpty());
            assertTrue(fixture.events.failures.isEmpty());
        }
    }

    @ParameterizedTest
    @ValueSource(strings = {"REG", "REMOVE"})
    @DisplayName("서버가 먼저 종료하면 대기 요청을 정리하고 Close 응답 프레임을 보낸다")
    void close_sendsCloseReply_remoteClosedWithRequestPending(String operation) throws Exception {
        // given
        var events = new WebSocketTestServer.RecordedEvents();
        var timer = new ScheduledThreadPoolExecutor(1);
        try (var server = new RawWebSocketTestServer(false);
                var client = new KiwoomWebSocketClient(HttpClient.newHttpClient(), server.uri(), WebSocketTestServer::token,
                        Duration.ofSeconds(2), events, timer)) {
            await(client.connect());
            await(client.authentication());
            var result = request(client, operation);
            assertNotNull(server.requests.poll(3, TimeUnit.SECONDS));

            // when
            server.sendClose(1000);

            // then
            assertEquals(1000, server.closeStatusReceived.get(3, TimeUnit.SECONDS));
            assertEquals(1000, events.closed.poll(3, TimeUnit.SECONDS));
            assertThrows(ExecutionException.class, () -> await(result));
            assertTrue(timer.awaitTermination(3, TimeUnit.SECONDS));
            assertTrue(events.failures.isEmpty());
        }
    }

    @ParameterizedTest
    @ValueSource(strings = {"REG", "REMOVE"})
    @DisplayName("TCP 비정상 종료는 대기 요청과 소켓·타이머를 정리하고 오류를 한 번 전달한다")
    void close_releaseResources_tcpDroppedWithRequestPending(String operation) throws Exception {
        // given
        var events = new WebSocketTestServer.RecordedEvents();
        var timer = new ScheduledThreadPoolExecutor(1);
        try (var server = new RawWebSocketTestServer();
                var client = new KiwoomWebSocketClient(HttpClient.newHttpClient(), server.uri(), WebSocketTestServer::token,
                        Duration.ofSeconds(2), events, timer)) {
            await(client.connect());
            await(client.authentication());
            var result = request(client, operation);
            assertNotNull(server.requests.poll(3, TimeUnit.SECONDS));

            // when
            server.closeTcp();

            // then
            assertThrows(ExecutionException.class, () -> await(result));
            var error = events.failures.poll(3, TimeUnit.SECONDS);
            assertNotNull(error);
            assertEquals("Transport failed", error.getMessage());
            server.disconnected.get(3, TimeUnit.SECONDS);
            assertTrue(timer.awaitTermination(3, TimeUnit.SECONDS));
            assertTrue(timer.getQueue().isEmpty());
            assertTrue(events.failures.isEmpty());
            assertTrue(events.closed.isEmpty());
        }
    }

    @ParameterizedTest
    @ValueSource(strings = {"REG", "REMOVE"})
    @DisplayName("응답 타임아웃 이후 지연 결과가 와도 실패 결과를 바꾸거나 후속 요청을 완료하지 않는다")
    void registerAndRemove_keepFailure_lateResponseAfterTimeout(String operation) throws Exception {
        // given
        try (var fixture = new WebSocketTestServer(Duration.ofMillis(500), (peer, text) -> {})) {
            fixture.connect();
            var result = request(fixture.client, operation);
            assertNotNull(fixture.requests.poll(3, TimeUnit.SECONDS));
            var firstError = assertThrows(ExecutionException.class, () -> await(result));

            // when
            fixture.peer.get().send("{\"trnm\":\"" + operation + "\",\"return_code\":0}");
            var subsequent = request(fixture.client, operation);

            // then
            var repeatedError = assertThrows(ExecutionException.class, () -> await(result));
            assertSame(firstError.getCause(), repeatedError.getCause());
            assertThrows(ExecutionException.class, () -> await(subsequent));
            assertTrue(fixture.timer.awaitTermination(3, TimeUnit.SECONDS));
            fixture.peerDisconnected.get(3, TimeUnit.SECONDS);
            assertEquals(1, fixture.events.diagnostics.size());
        }
    }
    @Test
    @DisplayName("상대가 종료 프레임에 응답하지 않으면 종료 대기 시간 후 소켓과 타이머를 정리한다")
    void close_releaseResources_peerDoesNotAcknowledgeClose() throws Exception {
        // given
        var events = new WebSocketTestServer.RecordedEvents();
        var timer = new ScheduledThreadPoolExecutor(1);
        try (var server = new RawWebSocketTestServer(false);
                var client = new KiwoomWebSocketClient(HttpClient.newHttpClient(), server.uri(), WebSocketTestServer::token,
                        Duration.ofMillis(500), events, timer)) {
            await(client.connect());
            await(client.authentication());

            // when
            client.close();
            server.closeReceived.get(3, TimeUnit.SECONDS);

            // then
            var failure = events.failures.poll(3, TimeUnit.SECONDS);
            assertNotNull(failure);
            assertEquals("Close timed out", failure.getMessage());
            assertTrue(timer.awaitTermination(3, TimeUnit.SECONDS));
            server.disconnected.get(3, TimeUnit.SECONDS);
            assertTrue(timer.getQueue().isEmpty());
            assertTrue(events.failures.isEmpty());
            assertTrue(events.closed.isEmpty());
        }
    }


    @Test
    @DisplayName("취소된 요청의 타임아웃이 늦게 실행되어도 새 요청은 정상 처리한다")
    void register_ignoreStaleTimeout_previousRequestCompleted() throws Exception {
        // given
        var events = new WebSocketTestServer.RecordedEvents();
        var timer = new CapturingTimer();
        try (var server = new RawWebSocketTestServer();
                var client = new KiwoomWebSocketClient(HttpClient.newHttpClient(), server.uri(), WebSocketTestServer::token,
                        Duration.ofSeconds(2), events, timer)) {
            await(client.connect());
            await(client.authentication());
            timer.tasks.clear();
            var first = request(client, "REG");
            var oldTimeout = timer.tasks.poll(3, TimeUnit.SECONDS);
            assertNotNull(oldTimeout);
            assertNotNull(server.requests.poll(3, TimeUnit.SECONDS));
            server.sendText("{\"trnm\":\"REG\",\"return_code\":0}");
            await(first);

            // when
            var second = request(client, "REMOVE");
            assertNotNull(server.requests.poll(3, TimeUnit.SECONDS));
            oldTimeout.run();
            server.sendText("{\"trnm\":\"REMOVE\",\"return_code\":0}");

            // then
            assertDoesNotThrow(() -> await(second));
            assertTrue(events.failures.isEmpty());
        }
    }

    @Test
    @DisplayName("실시간 콜백이 실행 중이어도 구독 응답 타임아웃이 진행된다")
    void register_timesOutWhileRealCallbackRuns_responsePending() throws Exception {
        // given
        var events = new BlockingRealEvents();
        var timer = new CapturingTimer();
        try (var server = new RawWebSocketTestServer();
                var client = new KiwoomWebSocketClient(HttpClient.newHttpClient(), server.uri(), WebSocketTestServer::token,
                        Duration.ofSeconds(30), events, timer)) {
            await(client.connect());
            await(client.authentication());
            timer.tasks.clear();
            var result = request(client, "REG");
            var timeout = timer.tasks.poll(3, TimeUnit.SECONDS);
            assertNotNull(timeout);
            assertNotNull(server.requests.poll(3, TimeUnit.SECONDS));
            try {
                server.sendText("{\"trnm\":\"REAL\",\"data\":[]}");
                assertTrue(events.entered.await(3, TimeUnit.SECONDS));

                // when
                CompletableFuture.runAsync(timeout).get(2, TimeUnit.SECONDS);

                // then
                var failure = assertThrows(ExecutionException.class, () -> await(result));
                assertEquals("Response timed out", failure.getCause().getMessage());
                assertTrue(timer.isShutdown());
                server.disconnected.get(3, TimeUnit.SECONDS);
            } finally {
                events.release.countDown();
            }
        }
    }

    @Test
    @DisplayName("실시간 콜백이 끝나기 전에 종료 프레임을 보낸다")
    void close_sendsCloseFrameWhileRealCallbackRuns_connected() throws Exception {
        // given
        var events = new BlockingRealEvents();
        var timer = new CapturingTimer();
        try (var server = new RawWebSocketTestServer(false);
                var client = new KiwoomWebSocketClient(HttpClient.newHttpClient(), server.uri(), WebSocketTestServer::token,
                        Duration.ofSeconds(30), events, timer)) {
            await(client.connect());
            await(client.authentication());
            try {
                server.sendText("{\"trnm\":\"REAL\",\"data\":[]}");
                assertTrue(events.entered.await(3, TimeUnit.SECONDS));

                // when
                CompletableFuture.runAsync(client::close).get(2, TimeUnit.SECONDS);

                // then
                server.closeReceived.get(3, TimeUnit.SECONDS);
            } finally {
                events.release.countDown();
            }
        }
    }

    private static final class BlockingRealEvents implements KiwoomWebSocketClient.Events {
        private final CountDownLatch entered = new CountDownLatch(1);
        private final CountDownLatch release = new CountDownLatch(1);

        @Override
        public void real(JsonNode message) {
            entered.countDown();
            try {
                release.await();
            } catch (InterruptedException interrupted) {
                Thread.currentThread().interrupt();
            }
        }
    }

    private static final class CapturingTimer extends ScheduledThreadPoolExecutor {
        final java.util.concurrent.BlockingQueue<Runnable> tasks = new java.util.concurrent.LinkedBlockingQueue<>();

        CapturingTimer() {
            super(1);
        }

        @Override
        public java.util.concurrent.ScheduledFuture<?> schedule(
                Runnable command, long delay, TimeUnit unit) {
            tasks.add(command);
            return super.schedule(command, delay, unit);
        }
    }

    private boolean completesWithin(java.util.concurrent.CompletableFuture<Void> result, long milliseconds)
            throws Exception {
        try {
            result.get(milliseconds, TimeUnit.MILLISECONDS);
            return true;
        } catch (java.util.concurrent.TimeoutException ignored) {
            return false;
        }
    }

}
