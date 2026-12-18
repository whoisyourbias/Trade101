package com.trade101.domain.stock.service;

import com.trade101.domain.stock.dto.StockSearchResponse;
import com.trade101.domain.stock.service.StockSearchCatalog.Entry;
import com.trade101.global.error.BusinessException;
import com.trade101.global.error.ErrorCode;
import java.util.List;
import org.springframework.stereotype.Service;

@Service
public class StockSearchService {
    private volatile StockSearchCatalog catalog;

    public StockSearchResponse search(String query) {
        validateQuery(query);

        StockSearchCatalog currentCatalog = catalog;
        List<StockSearchResponse.Item> items = currentCatalog.search(query).stream()
                .map(StockSearchService::toItem)
                .toList();
        return new StockSearchResponse(items);
    }

    void replaceCatalog(StockSearchCatalog newCatalog) {
        catalog = newCatalog;
    }

    private static void validateQuery(String query) {
        if (query == null || query.isBlank()) {
            throw new BusinessException(ErrorCode.INVALID_INPUT);
        }
    }

    private static StockSearchResponse.Item toItem(Entry entry) {
        return new StockSearchResponse.Item(entry.stockCode(), entry.stockName(), entry.market().name());
    }
}
