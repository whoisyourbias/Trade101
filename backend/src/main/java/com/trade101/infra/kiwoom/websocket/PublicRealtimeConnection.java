package com.trade101.infra.kiwoom.websocket;

import com.trade101.domain.stock.gateway.RealtimeStockCode;
import com.trade101.domain.stock.gateway.StockTradeReceived;
import com.trade101.global.event.EventAudience;
import com.trade101.global.sse.SseEventPublisher;
import com.trade101.infra.kiwoom.adapter.KiwoomRealtimeAdapter;
import com.trade101.infra.kiwoom.auth.KiwoomCredentialProvider;
import com.trade101.infra.kiwoom.config.KiwoomProperties;
import jakarta.annotation.PreDestroy;
import java.time.Instant;
import java.util.List;
import java.util.Set;
import java.util.concurrent.Executors;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.RejectedExecutionException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Component;
import tools.jackson.databind.JsonNode;

@Component
class PublicRealtimeConnection {
    private static final Logger log = LoggerFactory.getLogger(PublicRealtimeConnection.class);
    private final KiwoomCredentialProvider credentials;
    private final KiwoomRealtimeClientFactory clients;
    private final SseEventPublisher publisher;
    private final Set<String> symbols;
    private final KiwoomRealtimeAdapter adapter = new KiwoomRealtimeAdapter();
    private final ExecutorService worker = Executors.newSingleThreadExecutor();
    private KiwoomWebSocketClient client;
    private boolean ready;
    private boolean started;

    PublicRealtimeConnection(KiwoomCredentialProvider credentials, KiwoomRealtimeClientFactory clients,
            SseEventPublisher publisher, KiwoomProperties properties) {
        this.credentials = credentials;
        this.clients = clients;
        this.publisher = publisher;
        this.symbols = Set.copyOf(properties.getRealtimePublicSymbols());
    }

    @EventListener(ApplicationReadyEvent.class)
    void start() {
        submit(() -> {
            if (symbols.isEmpty() || started) {
                return;
            }
            started = true;
            client = clients.create(credentials.getServiceCredential(), new KiwoomWebSocketClient.Events() {
                @Override
                public void real(JsonNode message) {
                    Instant receivedAt = Instant.now();
                    submit(() -> receive(message, receivedAt));
                }
            });
            client.termination().whenComplete((result, error) -> submit(() -> {
                ready = false;
                log.info("공용 키움 실시간 연결 종료, 활성 연결 0개");
            }));
            client.connect();
            client.authentication()
                    .thenComposeAsync(ignored -> client.register("1", "1", List.copyOf(symbols), List.of("0B")), worker)
                    .whenCompleteAsync((result, error) -> {
                        if (error == null) {
                            ready = true;
                            log.info("공용 키움 실시간 연결 준비, 활성 연결 1개");
                        } else {
                            client.close();
                        }
                    }, worker);
        });
    }

    private void receive(JsonNode message, Instant receivedAt) {
        if (!ready || !client.isAuthenticated()) {
            return;
        }
        for (var event : adapter.convert(message, EventAudience.service(), receivedAt).events()) {
            if (event.data() instanceof StockTradeReceived trade) {
                String code = RealtimeStockCode.forTrade(trade);
                if (code != null && symbols.contains(code)) {
                    publisher.publish(event);
                }
            }
        }
    }

    private void submit(Runnable task) {
        try {
            worker.execute(task);
        } catch (RejectedExecutionException ignored) {
            // 애플리케이션 종료 뒤 도착한 콜백이다.
        }
    }

    @PreDestroy
    void stop() {
        submit(() -> {
            ready = false;
            if (client != null) {
                client.close();
            }
        });
        worker.shutdown();
    }
}
