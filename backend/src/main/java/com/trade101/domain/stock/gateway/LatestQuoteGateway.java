package com.trade101.domain.stock.gateway;

import com.trade101.global.event.EventAudience;
import com.trade101.global.event.RealtimeEvent;
import java.util.Optional;

public interface LatestQuoteGateway {
    Optional<RealtimeEvent> find(EventAudience audience, String subscriptionCode);
}
