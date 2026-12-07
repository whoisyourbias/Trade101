package com.trade101.domain.stock.controller;

import com.trade101.domain.stock.dto.PopularStockSnapshotResponse;
import com.trade101.domain.stock.service.PopularStockSnapshotService;
import com.trade101.global.error.BusinessException;
import com.trade101.global.response.ApiResponse;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.responses.ApiResponses;
import jakarta.servlet.http.HttpServletResponse;
import java.time.Instant;
import java.util.UUID;
import java.util.concurrent.TimeUnit;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.CacheControl;
import org.springframework.http.HttpHeaders;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
public final class PopularStockController {
    private static final Logger LOG = LoggerFactory.getLogger(PopularStockController.class);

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
        Instant startedAt = Instant.now();
        long started = System.nanoTime();
        String requestId = UUID.randomUUID().toString();
        response.setHeader("X-Request-Id", requestId);
        int status = HttpServletResponse.SC_INTERNAL_SERVER_ERROR;
        try {
            var snapshot = service.getSnapshot();
            status = HttpServletResponse.SC_OK;
            return ApiResponse.ok(snapshot);
        } catch (BusinessException failure) {
            status = failure.getErrorCode().getStatus().value();
            throw failure;
        } finally {
            LOG.debug("Popular stock requestId={} startedAt={} status={} elapsedMs={}", requestId, startedAt, status,
                    TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - started));
        }
    }
}
