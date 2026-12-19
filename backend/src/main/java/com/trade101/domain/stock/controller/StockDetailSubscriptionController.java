package com.trade101.domain.stock.controller;

import com.trade101.domain.member.service.MemberSessionService.Identity;
import com.trade101.domain.stock.dto.StockDetailSelectionRequest;
import com.trade101.domain.stock.service.StockDetailSelectionService;
import com.trade101.domain.stock.service.StockDetailChartService;
import com.trade101.global.response.ApiResponse;
import com.trade101.global.observability.StockChartTrace;
import jakarta.servlet.http.HttpServletResponse;
import java.time.LocalDate;
import java.time.Instant;
import com.trade101.global.error.BusinessException;
import com.trade101.global.error.ErrorCode;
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
    ResponseEntity<ApiResponse<HistoryConfirmation>> history(@AuthenticationPrincipal Identity identity,
            @RequestBody History request, HttpServletResponse response) {
        var traceId = "chart-" + UUID.randomUUID();
        response.setHeader("X-Chart-Request-Id", traceId);
        long entered = System.nanoTime();
        try (var trace = StockChartTrace.open(traceId)) {
            try {
                var resultTraceId = admitHistory(identity, request);
                return ResponseEntity.accepted().body(ApiResponse.ok(
                        new HistoryConfirmation(request.selectionVersion(), resultTraceId)));
            } finally {
                StockChartTrace.phase("history_http_admission", entered);
            }
        }
    }

    private String admitHistory(Identity identity, History request) {
        int fields = (request.before() == null ? 0 : 1) + (request.beforeTime() == null ? 0 : 1)
                + (request.gapId() == null ? 0 : 1);
        if (fields != 1 || request.beforeTime() != null && request.beforeTime().getNano() != 0
                || request.gapBefore() != null && (request.gapId() == null || request.gapBefore().getNano() != 0)) {
            throw new BusinessException(ErrorCode.INVALID_INPUT);
        }
        if (request.purpose() == HistoryPurpose.CONTEXT) {
            return admitContextHistory(identity, request);
        }
        if (request.before() != null) {
            return charts.history(identity, request.streamEpoch(), request.selectionVersion(), request.syncVersion(), request.before());
        }
        return charts.tickHistory(identity, request.streamEpoch(), request.selectionVersion(), request.syncVersion(),
                request.beforeTime(), request.gapId(), request.gapBefore());
    }

    private String admitContextHistory(Identity identity, History request) {
        if (request.gapId() != null) {
            throw new BusinessException(ErrorCode.INVALID_INPUT);
        }
        if (request.before() != null) {
            return charts.contextHistory(identity, request.streamEpoch(), request.selectionVersion(),
                    request.syncVersion(), request.before());
        }
        return charts.contextTickHistory(identity, request.streamEpoch(), request.selectionVersion(),
                request.syncVersion(), request.beforeTime());
    }

    enum HistoryPurpose { DISPLAY, CONTEXT }

    record HistoryConfirmation(long selectionVersion, String resultTraceId) {}

    record History(UUID streamEpoch, long selectionVersion, long syncVersion, LocalDate before, Instant beforeTime,
                   String gapId, Instant gapBefore, HistoryPurpose purpose) {}

    @PostMapping("/correction-retry")
    ResponseEntity<ApiResponse<Confirmation>> retryCorrection(@AuthenticationPrincipal Identity identity,
            @RequestBody CorrectionRetry request) {
        charts.retryCorrection(identity, request.streamEpoch(), request.selectionVersion(), request.syncVersion());
        return ResponseEntity.accepted().body(ApiResponse.ok(new Confirmation(request.selectionVersion())));
    }

    record CorrectionRetry(UUID streamEpoch, long selectionVersion, long syncVersion) {}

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
