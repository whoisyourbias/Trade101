package com.trade101.domain.stock.gateway;

import java.util.List;
import java.util.Optional;

public interface StockMasterGateway {
    Page getPage(String market, Optional<String> nextKey);

    record Stock(String code, String name) {}

    record Page(List<Stock> items, Optional<String> nextKey) {}
}
