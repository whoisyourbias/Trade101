package com.trade101.global.sse;

import java.util.List;
import java.util.UUID;
import java.util.function.BooleanSupplier;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.beans.factory.annotation.Autowired;
import com.fasterxml.jackson.annotation.JsonInclude;
import com.trade101.domain.account.gateway.HoldingUpdateReceived;
import com.trade101.domain.order.gateway.OrderUpdateReceived;
import com.trade101.domain.stock.gateway.RealtimeStatusChanged;
import com.trade101.domain.stock.gateway.StockTradeReceived;
import com.trade101.global.event.RealtimeEvent;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import org.springframework.stereotype.Component;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.ObjectWriter;
import tools.jackson.databind.SerializationFeature;

@Component
public class SseEventPublisher {
    private final SseConnectionRegistry registry;
    private final ObjectWriter writer;
    private ApplicationEventPublisher events;

    @Autowired
    void eventPublisher(ApplicationEventPublisher events) {
        this.events = events;
    }

    public record MemberEvent(UUID streamId, RealtimeEvent event) {}

    public int detailFrameSize(String name, Object payload) {
        return detailFrame(name, payload).length;
    }

    public void publishDetail(long memberId, UUID stream, String name, Object payload, BooleanSupplier current) {
        if (current.getAsBoolean()) {
            registry.sendToMember(memberId, stream, detailFrame(name, payload), current);
        }
    }

    public void publishHistory(long memberId, UUID stream, List<?> parts, Object completion, BooleanSupplier current) {
        var frames = new java.util.ArrayList<byte[]>(parts.size() + 1);
        for (var part : parts) {
            frames.add(detailFrame("stock-detail-history-part", part));
        }
        frames.add(detailFrame("stock-detail-history-complete", completion));
        // 같은 페이지의 등록만 묶고 전송 직전에는 각 조각과 완료를 다시 검증한다.
        if (current.getAsBoolean()) {
            registry.sendBatchToMember(memberId, stream, frames, current);
        }
    }

    private byte[] detailFrame(String name, Object payload) {
        return ("event: " + name + "\ndata: " + writer.writeValueAsString(payload) + "\n\n")
                .getBytes(StandardCharsets.UTF_8);
    }

    public SseEventPublisher(SseConnectionRegistry registry, ObjectMapper mapper) {
        this.registry = registry;
        this.writer = mapper.writer().without(SerializationFeature.INDENT_OUTPUT);
    }

    public void publish(RealtimeEvent event) {
        publish(event, registry.connections(event.audience()));
    }

    public void beginPublicSnapshot(UUID id) {
        var connection = registry.publicConnection(id);
        if (connection != null) {
            connection.beginSnapshot();
        }
    }

    public void retainPublicSymbols(java.util.Set<String> symbols) {
        registry.connections(com.trade101.global.event.EventAudience.service())
                .forEach(connection -> connection.retain(symbols));
    }

    // 공용 작업자에서 초기값을 모두 큐에 넣은 연결만 다음 실시간 전송에 참여한다.
    public void finishPublicSnapshot(UUID connectionId) {
        var connection = registry.publicConnection(connectionId);
        if (connection != null) {
            connection.initialized();
        }
    }

    public void publishLive(RealtimeEvent event) {
        if (event.audience().memberId() != null) {
            return;
        }
        var connections = registry.connections(event.audience());
        if (connections.isEmpty()) {
            return;
        }
        String key = event.data() instanceof StockTradeReceived trade
                ? "stock:" + trade.subscriptionCode() : "realtime-status";
        byte[] bytes = encode(event);
        if (bytes != null) {
            connections.stream().filter(SseConnectionRegistry.Connection::isInitialized)
                    .forEach(connection -> connection.live(key, bytes));
        }
    }

    public void publishToMember(RealtimeEvent event, UUID expectedStream) {
        publishToMember(event, expectedStream, true);
    }

    public void publishToMember(RealtimeEvent event, UUID expectedStream, boolean publishLegacyFrame) {
        Long memberId = event.audience().memberId();
        if (memberId == null) {
            return;
        }
        if (publishLegacyFrame) {
            byte[] frame = encode(event);
            if (frame != null) {
                registry.sendToMember(memberId, expectedStream, frame);
            }
        }
        if (events != null) {
            events.publishEvent(new MemberEvent(expectedStream, event));
        }
    }

    /** 연결 하나에만 보낸다. 복구 중에 새로 열린 SSE에 현재 상태를 알릴 때 쓴다. */
    public void closeUnavailableMemberStream(SseConnectionRegistry.MemberStream stream) {
        byte[] terminal = frame(new Message("realtime-status", new Status(RealtimeStatusChanged.Status.UNAVAILABLE.name())));
        if (terminal != null) {
            registry.sendTerminalToMember(stream, terminal);
        } else {
            registry.closeMemberStream(stream);
        }
    }

    public void publishToConnection(RealtimeEvent event, UUID connectionId) {
        Long memberId = event.audience().memberId();
        if (memberId != null) {
            publishToMember(event, connectionId);
            return;
        }
        var connection = registry.publicConnection(connectionId);
        if (connection == null) {
            return;
        }
        byte[] frame = encode(event);
        if (frame != null) {
            connection.initial(frame);
        }
    }

    public void publicState(String name, Object data, UUID target) {
        if (!List.of("subscription-delay", "market-status", "realtime-status").contains(name)) {
            throw new IllegalArgumentException("Unknown public event");
        }
        byte[] frame = frame(new Message(name, data));
        if (target != null) {
            var connection = registry.publicConnection(target);
            if (connection != null) {
                connection.initial(frame);
            }
            return;
        }
        registry.connections(com.trade101.global.event.EventAudience.service()).stream()
                .filter(SseConnectionRegistry.Connection::isInitialized).forEach(connection -> connection.live(name, frame));
    }

    private void publish(RealtimeEvent event, List<SseConnectionRegistry.Connection> connections) {
        if (connections.isEmpty()) {
            return;
        }

        byte[] frame = encode(event);
        if (frame == null) {
            return;
        }

        Long memberId = event.audience().memberId();
        for (var connection : connections) {
            if (memberId == null) {
                connection.send(frame);
            } else {
                registry.sendToMember(memberId, connection.id(), frame);
            }
        }
    }

    private byte[] encode(RealtimeEvent event) {
        var message = project(event);
        if (message == null) {
            return null;
        }
        return frame(message);
    }

    private byte[] frame(Message message) {
        return ("event: " + message.name + "\ndata: " + writer.writeValueAsString(message.data) + "\n\n")
                .getBytes(StandardCharsets.UTF_8);
    }

    private Message project(RealtimeEvent event) {
        String observedAt = event.receivedAt().toString();
        if (event.data() instanceof StockTradeReceived stock) {
            return new Message("stock-trade", new Stock(stock.stockCode(), stock.currentPrice(), stock.changeAmount(),
                    stock.changeRatePercent(), observedAt));
        }
        if (event.data() instanceof OrderUpdateReceived order) {
            return new Message("order-update", new Order(order.orderNumber(), order.stockCode(), order.status(),
                    order.cumulativeFilledQuantity(), order.remainingQuantity(), observedAt));
        }
        if (event.data() instanceof RealtimeStatusChanged status) {
            return new Message("realtime-status", new Status(status.status().name()));
        }
        if (event.data() instanceof HoldingUpdateReceived holding) {
            return new Message("holding-update", new Holding(holding.stockCode(), holding.holdingQuantity(),
                    holding.availableOrderQuantity(), observedAt));
        }
        return null;
    }

    private record Message(String name, Object data) {}

    @JsonInclude(JsonInclude.Include.ALWAYS)
    private record Stock(String stockCode, BigDecimal currentPrice, BigDecimal changeAmount,
                         BigDecimal changeRatePercent, String observedAt) {}

    @JsonInclude(JsonInclude.Include.ALWAYS)
    private record Order(String orderNumber, String stockCode, OrderUpdateReceived.Status status,
                         Long cumulativeFilledQuantity, Long remainingQuantity, String observedAt) {}

    private record Status(String status) {}

    @JsonInclude(JsonInclude.Include.ALWAYS)
    private record Holding(String stockCode, Long holdingQuantity, Long availableOrderQuantity, String observedAt) {}
}
