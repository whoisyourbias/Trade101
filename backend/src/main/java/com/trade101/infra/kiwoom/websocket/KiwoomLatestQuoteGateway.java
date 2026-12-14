package com.trade101.infra.kiwoom.websocket;

import com.trade101.domain.stock.gateway.LatestQuoteGateway;
import com.trade101.global.event.EventAudience;
import com.trade101.global.event.RealtimeEvent;
import com.trade101.domain.stock.gateway.RealtimeStockCode;
import com.trade101.domain.stock.gateway.StockTradeReceived;
import java.util.Optional;
import org.springframework.stereotype.Component;

@Component
record KiwoomLatestQuoteGateway(PublicRealtimeConnection service, MemberRealtimeConnections members)
        implements LatestQuoteGateway {
    @Override
    public Optional<RealtimeEvent> find(EventAudience audience, String subscriptionCode) {
        if (!RealtimeStockCode.valid(subscriptionCode)) {
            return Optional.empty();
        }
        return Optional.ofNullable(audience.scope() == EventAudience.Scope.SERVICE
                ? service.latest(subscriptionCode)
                : members.latest(audience, subscriptionCode))
                .filter(event -> event.audience().equals(audience)
                        && event.data() instanceof StockTradeReceived trade
                        && subscriptionCode.equals(trade.subscriptionCode()));
    }
}
