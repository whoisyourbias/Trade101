package com.trade101.domain.account.dto;

import com.trade101.domain.account.gateway.AccountQueryGateway.BalanceSummary;
import com.trade101.domain.account.gateway.AccountQueryGateway.Holding;
import java.time.Instant;
import java.util.List;

public record AccountBalanceResponse(BalanceSummary summary, List<Holding> holdings,
        boolean hasMore, String nextCursor, Instant queriedAt) {}
