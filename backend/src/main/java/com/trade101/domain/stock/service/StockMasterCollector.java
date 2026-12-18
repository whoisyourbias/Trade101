package com.trade101.domain.stock.service;

import com.trade101.domain.stock.gateway.StockMasterGateway;
import com.trade101.domain.stock.gateway.StockMasterGateway.Page;
import com.trade101.domain.stock.gateway.StockMasterGateway.Stock;
import com.trade101.domain.stock.service.StockSearchCatalog.Listing;
import java.time.Instant;
import java.util.ArrayList;
import java.util.EnumMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import org.springframework.stereotype.Component;

/**
 * 코스피·코스닥 종목 목록을 연속조회 끝까지 받아 하나의 검색 목록으로 만든다.
 * 호출 한도는 게이트웨이 아래의 키움 호출 제한기가 지키므로 여기서 대기하지 않는다.
 */
@Component
public class StockMasterCollector {
    // 원본 명세에 한 페이지 건수가 없다. 약 2,700종목 규모에서 공급자 이상으로 끝나지 않는 수집을 막는 여유 상한이다.
    static final int MAX_PAGES_PER_MARKET = 100;

    private final StockMasterGateway stockMasterGateway;

    public StockMasterCollector(StockMasterGateway stockMasterGateway) {
        this.stockMasterGateway = stockMasterGateway;
    }

    public CollectionResult collect(Instant loadedAt) {
        List<Listing> listings = new ArrayList<>();
        Map<StockMarket, Integer> stockCountByMarket = new EnumMap<>(StockMarket.class);
        for (StockMarket market : StockMarket.values()) {
            List<Stock> stocks = collectMarket(market);
            stockCountByMarket.put(market, stocks.size());
            for (Stock stock : stocks) {
                listings.add(new Listing(market, stock));
            }
        }

        if (listings.isEmpty()) {
            throw new IllegalStateException("수집한 종목이 없습니다.");
        }
        return new CollectionResult(StockSearchCatalog.of(listings, loadedAt), Map.copyOf(stockCountByMarket));
    }

    private List<Stock> collectMarket(StockMarket market) {
        List<Stock> stocks = new ArrayList<>();
        Set<String> usedNextKeys = new HashSet<>();
        Optional<String> nextKey = Optional.empty();
        for (int pageNumber = 1; pageNumber <= MAX_PAGES_PER_MARKET; pageNumber++) {
            Page page = stockMasterGateway.getPage(market.kiwoomMarketCode(), nextKey);
            stocks.addAll(page.items());

            if (page.nextKey().isEmpty()) {
                return stocks;
            }
            if (!usedNextKeys.add(page.nextKey().get())) {
                throw new IllegalStateException(market + " 연속조회 키가 반복됐습니다.");
            }
            nextKey = page.nextKey();
        }
        throw new IllegalStateException(market + " 연속조회가 " + MAX_PAGES_PER_MARKET + "페이지를 넘었습니다.");
    }

    public record CollectionResult(StockSearchCatalog catalog, Map<StockMarket, Integer> stockCountByMarket) {}
}
