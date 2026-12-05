package com.trade101.infra.kiwoom.api.stock;

import com.fasterxml.jackson.annotation.JsonProperty;
import com.trade101.infra.kiwoom.auth.KiwoomAuthApi.AccessToken;
import com.trade101.infra.kiwoom.auth.KiwoomCredential;
import com.trade101.infra.kiwoom.client.KiwoomRestClient;
import org.springframework.stereotype.Component;

@Component
public final class KiwoomStockApi {

    private final KiwoomRestClient client;

    public KiwoomStockApi(KiwoomRestClient client) {
        this.client = client;
    }

    /** ka10001 */
    public KiwoomStockBasicInfoResponse getStockBasicInfo(KiwoomCredential credential, AccessToken token,
                                                         String stockCode) {
        var body = client.post(credential, token, "/api/dostk/stkinfo", "ka10001",
                new KiwoomStockBasicInfoRequest(stockCode));
        return new KiwoomStockBasicInfoResponse(body.path("cur_prc").stringValue(null));
    }

    private record KiwoomStockBasicInfoRequest(@JsonProperty("stk_cd") String stockCode) {}

    public record KiwoomStockBasicInfoResponse(String currentPrice) {}
}
