package com.trade101.domain.stock.controller;

import com.trade101.domain.stock.dto.StockSearchResponse;
import com.trade101.domain.stock.service.StockSearchService;
import com.trade101.global.response.ApiResponse;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

@RestController
public class StockSearchController implements StockSearchApi {
    private final StockSearchService stockSearchService;

    public StockSearchController(StockSearchService stockSearchService) {
        this.stockSearchService = stockSearchService;
    }

    @Override
    @GetMapping("/api/stocks/search")
    public ApiResponse<StockSearchResponse> search(@RequestParam("q") String query) {
        return ApiResponse.ok(stockSearchService.search(query));
    }
}
