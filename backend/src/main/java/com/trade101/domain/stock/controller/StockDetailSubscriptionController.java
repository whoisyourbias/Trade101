package com.trade101.domain.stock.controller;

import com.trade101.domain.member.service.MemberSessionService.Identity;
import com.trade101.domain.stock.dto.StockDetailSelectionRequest;
import com.trade101.domain.stock.service.StockDetailSelectionService;
import com.trade101.domain.stock.service.StockDetailChartService;
import com.trade101.global.response.ApiResponse;
import java.time.LocalDate;
import java.util.UUID;
import java.util.concurrent.CompletionStage;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/stocks/detail-subscription")
class StockDetailSubscriptionController {
    private final StockDetailSelectionService selections;

    private final StockDetailChartService charts;

    StockDetailSubscriptionController(StockDetailSelectionService selections, StockDetailChartService charts) {
        this.selections = selections;
        this.charts = charts;
    }

    @PostMapping("/history")
    ResponseEntity<ApiResponse<Confirmation>> history(@AuthenticationPrincipal Identity identity,
            @RequestBody History request) {
        charts.history(identity, request.streamEpoch(), request.selectionVersion(), request.syncVersion(), request.before());
        return ResponseEntity.accepted().body(ApiResponse.ok(new Confirmation(request.selectionVersion())));
    }

    record History(UUID streamEpoch, long selectionVersion, long syncVersion, LocalDate before) {}

    @PutMapping
    CompletionStage<ResponseEntity<ApiResponse<Confirmation>>> select(@AuthenticationPrincipal Identity identity,
            @RequestBody StockDetailSelectionRequest request) {
        return selections.select(identity, request).thenApply(ignored ->
                ResponseEntity.accepted().body(ApiResponse.ok(new Confirmation(request.selectionVersion()))));
    }

    @DeleteMapping
    ApiResponse<Confirmation> remove(@AuthenticationPrincipal Identity identity, @RequestBody Deletion request) {
        selections.remove(identity, request.streamEpoch(), request.selectionVersion());
        return ApiResponse.ok(new Confirmation(request.selectionVersion()));
    }

    record Confirmation(long selectionVersion) {}
    record Deletion(UUID streamEpoch, long selectionVersion) {}
}
