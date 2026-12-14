package com.trade101.domain.stock.controller;

import com.trade101.domain.member.service.MemberSessionService.Identity;
import com.trade101.domain.stock.dto.StockDetailSelectionRequest;
import com.trade101.domain.stock.service.StockDetailSelectionService;
import com.trade101.global.response.ApiResponse;
import java.util.UUID;
import java.util.concurrent.CompletionStage;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/stocks/detail-subscription")
class StockDetailSubscriptionController {
    private final StockDetailSelectionService selections;

    StockDetailSubscriptionController(StockDetailSelectionService selections) {
        this.selections = selections;
    }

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
