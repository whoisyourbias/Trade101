package com.trade101.infra.kiwoom.websocket;

import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

import com.trade101.infra.kiwoom.auth.KiwoomAuthApi.AccessToken;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.WebSocket;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

class KiwoomWebSocketDispatchTest {
    @ParameterizedTest
    @ValueSource(strings = {"LOGIN", "REG"})
    @DisplayName("전송 순서를 기다리는 개인 로그인과 등록 프레임은 권한 종료 후 인계되지 않는다")
    void send_dropsQueuedMemberFrame_whenPermissionEnds(String blockedFrame) throws Exception {
        // given
        var socket = mock(WebSocket.class);
        var http = mock(HttpClient.class);
        var builder = mock(WebSocket.Builder.class);
        var listener = new AtomicReference<WebSocket.Listener>();
        when(http.newWebSocketBuilder()).thenReturn(builder);
        when(builder.connectTimeout(any())).thenReturn(builder);
        when(builder.buildAsync(any(), any())).thenAnswer(call -> {
            listener.set(call.getArgument(1));
            return CompletableFuture.completedFuture(socket);
        });
        var frontOfQueue = new CompletableFuture<WebSocket>();
        when(socket.sendText(anyString(), eq(true))).thenReturn(frontOfQueue);
        when(socket.sendClose(anyInt(), anyString())).thenReturn(CompletableFuture.completedFuture(socket));
        var active = new AtomicBoolean(true);
        var tokenAllowed = new CompletableFuture<Void>();
        var token = new AccessToken("test-token", Instant.parse("2099-01-01T00:00:00Z"));
        try (var client = new KiwoomWebSocketClient(http, URI.create("ws://localhost/test"),
                () -> { tokenAllowed.join(); return token; }, Duration.ofSeconds(5),
                new KiwoomWebSocketClient.Events() {}, transmission -> {
                    if (!active.get()) {
                        return CompletableFuture.failedFuture(new IllegalStateException("Retired member session"));
                    }
                    return transmission.get();
                })) {
            client.connect();
            listener.get().onOpen(socket);

            CompletableFuture<Void> terminal;
            if ("LOGIN".equals(blockedFrame)) {
                listener.get().onText(socket, "{\"trnm\":\"PING\"}", true);
                verify(socket).sendText(contains("PING"), eq(true));
                terminal = client.authentication().toCompletableFuture();
                tokenAllowed.complete(null);
            } else {
                tokenAllowed.complete(null);
                verify(socket, timeout(1_000)).sendText(contains("LOGIN"), eq(true));
                listener.get().onText(socket, "{\"trnm\":\"LOGIN\",\"return_code\":0}", true);
                terminal = client.register("1", "1", List.of("005930"), List.of("0B")).toCompletableFuture();
            }

            // when
            active.set(false);
            frontOfQueue.complete(socket);

            // then
            assertThatThrownBy(() -> terminal.get(2, TimeUnit.SECONDS))
                    .isInstanceOf(ExecutionException.class).hasCauseInstanceOf(KiwoomWebSocketClient.Failure.class);
            verify(socket, never()).sendText(contains(blockedFrame), eq(true));
        } finally {
            tokenAllowed.complete(null);
        }
    }
}
