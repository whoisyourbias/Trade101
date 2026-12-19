package com.trade101.domain.stock.service;

import com.trade101.domain.stock.gateway.StockMasterGateway.Stock;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/** 한 번의 정상 수집 결과로 만든 불변 종목 목록. */
public final class StockSearchCatalog {
    static final int MAX_RESULTS = 20;

    private final List<Entry> entries;
    private final Instant loadedAt;

    private StockSearchCatalog(List<Entry> entries, Instant loadedAt) {
        this.entries = entries;
        this.loadedAt = loadedAt;
    }

    /** 종목코드가 겹치면 먼저 들어온 항목을 유지한다. */
    public static StockSearchCatalog of(List<Listing> listings, Instant loadedAt) {
        if (listings.isEmpty()) {
            throw new IllegalArgumentException("종목 목록이 비어 있습니다.");
        }

        Map<String, Entry> entriesByCode = new LinkedHashMap<>();
        for (Listing listing : listings) {
            Entry entry = Entry.of(listing.market(), listing.stock());
            entriesByCode.putIfAbsent(entry.stockCode(), entry);
        }

        List<Entry> sortedEntries = new ArrayList<>(entriesByCode.values());
        sortedEntries.sort(Comparator.comparing(Entry::stockCode));
        return new StockSearchCatalog(List.copyOf(sortedEntries), loadedAt);
    }

    /** 코드순으로 정렬돼 있어 앞에서부터 담으면 결과도 코드순이고 중복이 없다. */
    public List<Entry> search(String query) {
        String queryKey = normalize(query);
        List<Entry> matches = new ArrayList<>();
        for (Entry entry : entries) {
            if (entry.matches(queryKey)) {
                matches.add(entry);
            }
            if (matches.size() == MAX_RESULTS) {
                break;
            }
        }
        return List.copyOf(matches);
    }

    public List<Entry> entries() {
        return entries;
    }

    public Instant loadedAt() {
        return loadedAt;
    }

    public int size() {
        return entries.size();
    }

    public record Listing(StockMarket market, Stock stock) {}

    public record Entry(String stockCode, String stockName, StockMarket market, String codeKey, String nameKey) {
        static Entry of(StockMarket market, Stock stock) {
            return new Entry(stock.code(), stock.name(), market, normalize(stock.code()), normalize(stock.name()));
        }

        boolean matches(String queryKey) {
            return codeKey.equals(queryKey) || nameKey.contains(queryKey);
        }
    }

    static String normalize(String value) {
        return value.strip().toUpperCase(Locale.ROOT);
    }
}
