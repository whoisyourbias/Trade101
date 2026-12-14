package com.trade101.infra.kiwoom.api.stock;

import com.trade101.global.time.CollectionDeadline;
import com.fasterxml.jackson.annotation.JsonProperty;
import com.trade101.infra.kiwoom.auth.KiwoomCredential;
import com.trade101.infra.kiwoom.client.KiwoomRestClient;
import com.trade101.infra.kiwoom.client.KiwoomPage;
import java.util.List;
import java.util.Optional;
import org.springframework.stereotype.Component;

@Component
public final class KiwoomStockApi {

    private final KiwoomRestClient client;

    public KiwoomStockApi(KiwoomRestClient client) {
        this.client = client;
    }

    /** ka10001 */
    public KiwoomStockBasicInfoResponse getStockBasicInfo(KiwoomCredential credential, String stockCode) {
        var body = client.post(credential, "/api/dostk/stkinfo", "ka10001",
                new KiwoomStockBasicInfoRequest(stockCode), Optional.empty()).body();
        return new KiwoomStockBasicInfoResponse(body.path("cur_prc").stringValue(null), body.path("stk_nm").asString(null),
                body.path("pred_pre").asString(null), body.path("flu_rt").asString(null));
    }

    public KiwoomPage getPopularityRanking(KiwoomCredential credential, Optional<String> nextKey,
                                           CollectionDeadline deadline) {
        return client.post(credential, "/api/dostk/stkinfo", "ka00198", new RankingRequest("1"), nextKey, deadline);
    }

    public KiwoomPage getQuotes(KiwoomCredential credential, List<String> stockCodes,
                                CollectionDeadline deadline) {
        var request = new KiwoomStockBasicInfoRequest(String.join("|", stockCodes));
        return client.post(credential, "/api/dostk/stkinfo", "ka10095", request, Optional.empty(), deadline);
    }

    public KiwoomPage getStockList(KiwoomCredential credential, String market, Optional<String> nextKey) {
        return client.post(credential, "/api/dostk/stkinfo", "ka10099", new StockListRequest(market), nextKey);
    }

    private record StockListRequest(@JsonProperty("mrkt_tp") String market) {}

    private record RankingRequest(@JsonProperty("qry_tp") String period) {}

    private record KiwoomStockBasicInfoRequest(@JsonProperty("stk_cd") String stockCode) {}

    public record KiwoomStockBasicInfoResponse(String currentPrice, String stockName, String changeAmount,
                                                String changeRatePercent) {
        public KiwoomStockBasicInfoResponse(String currentPrice) {
            this(currentPrice, null, null, null);
        }
    }
}
