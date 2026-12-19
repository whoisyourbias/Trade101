package com.trade101.domain.stock.service;

/** 종목 검색 대상 시장. 선언 순서가 수집 순서다. */
public enum StockMarket {
    KOSPI("0"),
    KOSDAQ("10");

    private final String kiwoomMarketCode;

    StockMarket(String kiwoomMarketCode) {
        this.kiwoomMarketCode = kiwoomMarketCode;
    }

    public String kiwoomMarketCode() {
        return kiwoomMarketCode;
    }
}
