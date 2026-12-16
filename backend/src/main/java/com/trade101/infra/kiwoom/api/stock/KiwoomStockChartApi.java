package com.trade101.infra.kiwoom.api.stock;

import com.fasterxml.jackson.annotation.JsonProperty;
import com.trade101.domain.stock.dto.StockDetailSelectionRequest.Interval;
import com.trade101.domain.stock.gateway.StockChartGateway.SelectionGuard;
import com.trade101.global.time.CollectionDeadline;
import com.trade101.infra.kiwoom.client.KiwoomRateLimiter;
import com.trade101.infra.kiwoom.auth.KiwoomCredential;
import com.trade101.infra.kiwoom.client.KiwoomPage;
import com.trade101.infra.kiwoom.client.KiwoomRestClient;
import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import java.util.Optional;
import java.util.concurrent.CancellationException;
import java.util.function.BooleanSupplier;
import org.springframework.stereotype.Component;

@Component
public class KiwoomStockChartApi {
    private final KiwoomRestClient client;

    public KiwoomStockChartApi(KiwoomRestClient client) {
        this.client = client;
    }

    public KiwoomPage get(KiwoomCredential credential, String code, Interval interval, LocalDate date,
            Optional<String> nextKey, CollectionDeadline deadline, BooleanSupplier current) {
        Runnable beforeSend = () -> {
            if (!current.getAsBoolean()) {
                throw new CancellationException();
            }
        };
        if (current instanceof SelectionGuard selection) {
            beforeSend = new KiwoomRateLimiter.CancellableCheck(beforeSend, selection.invalidated());
        }
        if (interval.tickBased()) {
            return client.post(credential, "/api/dostk/chart", "ka11079",
                    new TickRequest(code, "1", "1"), nextKey, deadline, beforeSend);
        }
        if (interval == Interval.MINUTE || interval == Interval.HOUR) {
            return client.post(credential, "/api/dostk/chart", "ka11080", new MinuteRequest(code,
                    interval == Interval.HOUR ? "60" : "1", "1", date.format(DateTimeFormatter.BASIC_ISO_DATE)),
                    nextKey, deadline, beforeSend);
        }
        String apiId = switch (interval) {
            case DAY -> "ka11081";
            case WEEK -> "ka11082";
            case MONTH -> "ka11083";
            default -> throw new IllegalArgumentException("Expected a daily, weekly or monthly chart");
        };
        return client.post(credential, "/api/dostk/chart", apiId,
                new Request(code, date.format(DateTimeFormatter.BASIC_ISO_DATE), "1"), nextKey, deadline, beforeSend);
    }

    private record TickRequest(@JsonProperty("stk_cd") String code, @JsonProperty("tic_scope") String scope,
                               @JsonProperty("upd_stkpc_tp") String adjusted) {}

    private record MinuteRequest(@JsonProperty("stk_cd") String code, @JsonProperty("tic_scope") String scope,
                                 @JsonProperty("upd_stkpc_tp") String adjusted,
                                 @JsonProperty("base_dt") String date) {}

    private record Request(@JsonProperty("stk_cd") String code, @JsonProperty("base_dt") String date,
                           @JsonProperty("upd_stkpc_tp") String adjusted) {}
}
