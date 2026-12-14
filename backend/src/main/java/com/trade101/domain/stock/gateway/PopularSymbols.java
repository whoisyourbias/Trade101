package com.trade101.domain.stock.gateway;

import java.util.List;

public record PopularSymbols(List<String> codes) {
    public PopularSymbols {
        codes = List.copyOf(codes);
    }
}
