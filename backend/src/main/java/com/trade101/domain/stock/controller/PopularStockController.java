package com.trade101.domain.stock.controller;

import com.trade101.domain.stock.dto.PopularStockSnapshotResponse;
import com.trade101.domain.stock.service.PopularStockSnapshotService;
import com.trade101.global.response.ApiResponse;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.responses.ApiResponses;
import org.springframework.http.CacheControl;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.http.HttpHeaders;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
public final class PopularStockController {
    private final PopularStockSnapshotService service;

    public PopularStockController(PopularStockSnapshotService service) {
        this.service = service;
    }

    @Operation(summary = "인기 국내주식 순위와 기준 시점 정보 조회")
    @ApiResponses({
        @io.swagger.v3.oas.annotations.responses.ApiResponse(responseCode = "200", description = "조회 성공"),
        @io.swagger.v3.oas.annotations.responses.ApiResponse(responseCode = "503", description = "순위 준비 중 또는 조회 실패")
    })
    @GetMapping("/api/stocks/popular")
    public ApiResponse<PopularStockSnapshotResponse> getPopularStocks(HttpServletResponse response) {
        response.setHeader(HttpHeaders.CACHE_CONTROL, CacheControl.noStore().getHeaderValue());
        return ApiResponse.ok(service.getSnapshot());
    }
}
