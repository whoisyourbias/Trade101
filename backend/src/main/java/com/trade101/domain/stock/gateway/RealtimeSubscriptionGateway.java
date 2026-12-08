package com.trade101.domain.stock.gateway;

import com.trade101.global.sse.SseMemberIdentity;
import java.util.concurrent.CompletionStage;

public interface RealtimeSubscriptionGateway {
    CompletionStage<Void> change(SseMemberIdentity.Owner owner, String stockCode, boolean subscribed);
}
