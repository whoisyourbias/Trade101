package com.trade101.global.sse;

import java.util.List;
import java.util.UUID;
import com.fasterxml.jackson.annotation.JsonInclude;
import com.trade101.domain.account.gateway.HoldingUpdateReceived;
import com.trade101.domain.order.gateway.OrderUpdateReceived;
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

    public SseEventPublisher(SseConnectionRegistry registry, ObjectMapper mapper) {
        this.registry = registry;
        this.writer = mapper.writer().without(SerializationFeature.INDENT_OUTPUT);
    }

    public void publish(RealtimeEvent event) {
        publish(event, registry.connections(event.audience()));
    }

    public void publishToMember(RealtimeEvent event, UUID expectedStream) {
        Long memberId = event.audience().memberId();
        if (memberId == null) {
            return;
        }
        byte[] frame = encode(event);
        if (frame != null) {
            registry.sendToMember(memberId, expectedStream, frame);
        }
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

    @JsonInclude(JsonInclude.Include.ALWAYS)
    private record Holding(String stockCode, Long holdingQuantity, Long availableOrderQuantity, String observedAt) {}
}
