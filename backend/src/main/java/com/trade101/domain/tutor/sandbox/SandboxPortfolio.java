package com.trade101.domain.tutor.sandbox;

import java.util.List;

public record SandboxPortfolio(
        int tick,
        long cash,
        long reservedCash,
        List<Holding> holdings,
        List<PendingOrder> pendingOrders) {
    public SandboxPortfolio {
        holdings = List.copyOf(holdings);
        pendingOrders = List.copyOf(pendingOrders);
    }
}
