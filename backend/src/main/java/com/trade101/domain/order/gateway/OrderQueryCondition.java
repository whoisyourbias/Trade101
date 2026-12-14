package com.trade101.domain.order.gateway;

import java.util.Optional;

public record OrderQueryCondition(String stockCode, OrderSideFilter side, Optional<String> cursor) {}
