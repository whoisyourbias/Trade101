package com.trade101.infra.kiwoom.websocket;

import com.trade101.global.sse.SseEventPublisher;
import com.trade101.domain.stock.gateway.StockChartCollectionEvents;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.test.util.ReflectionTestUtils;
import com.trade101.infra.kiwoom.auth.KiwoomCredential;
import com.trade101.infra.kiwoom.auth.KiwoomCredentialProvider;
import com.trade101.infra.kiwoom.config.KiwoomProperties;
import com.trade101.infra.kiwoom.support.KiwoomRealtimeFixtures;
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
    @DisplayName("공용 1초봉 수집은 구독 승인 이후의 현재 소켓 체결만 받는다")
    void receive_forwardsCurrentApprovedTrades_whenCollectionListens() throws Exception {
        // given
        var properties = new KiwoomProperties();
        properties.setRealtimePublicSymbols(List.of("005930"));
        var credentials = mock(KiwoomCredentialProvider.class);
        var credential = new KiwoomCredential("service-key", "test");
        when(credentials.getServiceCredential()).thenReturn(credential);
        var factory = mock(KiwoomRealtimeClientFactory.class);
        var client = mock(KiwoomWebSocketClient.class);
        var ready = new CompletableFuture<Void>();
        var socketEvents = new CompletableFuture<KiwoomWebSocketClient.Events>();
        var registered = new CompletableFuture<StockChartCollectionEvents.Subscription>();
        var trades = new java.util.concurrent.LinkedBlockingQueue<StockChartCollectionEvents.Trade>();
        when(factory.create(eq(credential), any())).thenAnswer(call -> {
            socketEvents.complete(call.getArgument(1));
            return client;
        });
        when(client.termination()).thenReturn(new CompletableFuture<>());
        when(client.authentication()).thenReturn(CompletableFuture.completedFuture(null));
        when(client.register("1", "1", List.of("005930"), List.of("0B"))).thenReturn(ready);
        var events = mock(ApplicationEventPublisher.class);
        doAnswer(call -> {
            Object event = call.getArgument(0);
            if (event instanceof StockChartCollectionEvents.Subscription subscription && !subscription.accepted().isEmpty()) {
                registered.complete(subscription);
            } else if (event instanceof StockChartCollectionEvents.Trade trade) {
                trades.add(trade);
            }
            return null;
        }).when(events).publishEvent(any(Object.class));
        var connections = new PublicRealtimeConnection(credentials, factory, mock(SseEventPublisher.class), properties, pacer());
        ReflectionTestUtils.setField(connections, "collectionEvents", events);

        // when
        try {
            connections.start();
            var callbacks = socketEvents.get(3, TimeUnit.SECONDS);
            callbacks.real(KiwoomRealtimeFixtures.message("0B"));
            org.assertj.core.api.Assertions.assertThat(trades.poll(150, TimeUnit.MILLISECONDS)).isNull();
            ready.complete(null);
            var approved = registered.get(3, TimeUnit.SECONDS);
            callbacks.real(KiwoomRealtimeFixtures.message("0B"));

            // then
            org.assertj.core.api.Assertions.assertThat(approved.accepted()).containsExactly("005930");
            var published = trades.poll(3, TimeUnit.SECONDS);
            org.assertj.core.api.Assertions.assertThat(published).isNotNull();
            org.assertj.core.api.Assertions.assertThat(published.epoch()).isEqualTo(approved.epoch());
            org.assertj.core.api.Assertions.assertThat(published.trade().subscriptionCode()).isEqualTo("005930");
        } finally {
            connections.stop();
        }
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
