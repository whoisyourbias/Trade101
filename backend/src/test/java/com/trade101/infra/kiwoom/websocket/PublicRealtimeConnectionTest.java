package com.trade101.infra.kiwoom.websocket;

import com.trade101.global.sse.SseEventPublisher;
import com.trade101.infra.kiwoom.auth.KiwoomCredential;
import com.trade101.infra.kiwoom.auth.KiwoomCredentialProvider;
import com.trade101.infra.kiwoom.config.KiwoomProperties;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import static org.mockito.Mockito.*;

class PublicRealtimeConnectionTest {
    private static RealtimeCommandPacer pacer() {
        return new RealtimeCommandPacer(System::nanoTime, Executors.newSingleThreadScheduledExecutor(), 5);
    }

    @Test
    @DisplayName("공용 종목이 없으면 키움 연결을 만들지 않는다")
    void start_skipsSocket_emptySymbols() {
        // given
        var factory = mock(KiwoomRealtimeClientFactory.class);
        var connections = new PublicRealtimeConnection(mock(KiwoomCredentialProvider.class), factory,
                mock(SseEventPublisher.class), new KiwoomProperties(), pacer());

        // when
        connections.start();
        connections.stop();

        // then
        verifyNoInteractions(factory);
    }

    @Test
    @DisplayName("설정 종목 등록이 실패하면 공용 키움 연결을 정리한다")
    void start_closesSocket_registrationRejected() throws Exception {
        // given
        var properties = new KiwoomProperties();
        properties.setRealtimePublicSymbols(List.of("005930"));
        var provider = mock(KiwoomCredentialProvider.class);
        var credential = new KiwoomCredential("service-key", "test");
        when(provider.getServiceCredential()).thenReturn(credential);
        var factory = mock(KiwoomRealtimeClientFactory.class);
        var client = mock(KiwoomWebSocketClient.class);
        when(factory.create(eq(credential), any())).thenReturn(client);
        when(client.termination()).thenReturn(new CompletableFuture<>());
        when(client.authentication()).thenReturn(CompletableFuture.completedFuture(null));
        when(client.register("1", "1", List.of("005930"), List.of("0B")))
                .thenReturn(CompletableFuture.failedFuture(new IllegalStateException()));

        var closed = new CompletableFuture<Void>();
        doAnswer(invocation -> {
            closed.complete(null);
            return null;
        }).when(client).close();
        var connections = new PublicRealtimeConnection(provider, factory, mock(SseEventPublisher.class), properties,
                pacer());

        // when
        try {
            connections.start();

            // then
            closed.get(5, TimeUnit.SECONDS);
            verify(client).register("1", "1", List.of("005930"), List.of("0B"));
        } finally {
            connections.stop();
        }
    }
}
