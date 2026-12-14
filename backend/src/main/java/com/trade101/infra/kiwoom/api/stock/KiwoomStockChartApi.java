package com.trade101.infra.kiwoom.api.stock;

import com.fasterxml.jackson.annotation.JsonProperty;
import com.trade101.domain.stock.dto.StockDetailSelectionRequest.Interval;
import com.trade101.global.time.CollectionDeadline;
import com.trade101.infra.kiwoom.auth.KiwoomCredential;
import com.trade101.infra.kiwoom.client.KiwoomPage;
import com.trade101.infra.kiwoom.client.KiwoomRestClient;
import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import java.util.Optional;
import org.springframework.stereotype.Component;

@Component
public class KiwoomStockChartApi {
    private final KiwoomRestClient client;

    public KiwoomStockChartApi(KiwoomRestClient client) {
        this.client = client;
    }

    public KiwoomPage get(KiwoomCredential credential, String code, Interval interval, LocalDate date,
            Optional<String> nextKey, CollectionDeadline deadline) {
        String apiId = switch (interval) {
            case DAY -> "ka11081";
            case WEEK -> "ka11082";
            case MONTH -> "ka11083";
        };
        return client.post(credential, "/api/dostk/chart", apiId,
                new Request(code, date.format(DateTimeFormatter.BASIC_ISO_DATE), "1"), nextKey, deadline);
    }

    private record Request(@JsonProperty("stk_cd") String code, @JsonProperty("base_dt") String date,
                           @JsonProperty("upd_stkpc_tp") String adjusted) {}
}
