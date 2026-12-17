package com.trade101.infra.kiwoom.api.order;

import com.fasterxml.jackson.annotation.JsonProperty;
import com.trade101.infra.kiwoom.auth.KiwoomCredential;
import com.trade101.infra.kiwoom.client.KiwoomRestClient;
import com.trade101.infra.kiwoom.client.KiwoomResponse.OrderResponse;
import org.springframework.stereotype.Component;

@Component
public class KiwoomOrderApi {
    private final KiwoomRestClient kiwoomRestClient;

    public KiwoomOrderApi(KiwoomRestClient kiwoomRestClient) {
        this.kiwoomRestClient = kiwoomRestClient;
    }

    /** kt10000·kt10001: KRX 현금 매수·매도 요청이다. */
    public OrderResponse place(KiwoomCredential credential, boolean buy, KiwoomOrderRequest request) {
        return kiwoomRestClient.postOrder(credential, buy ? "kt10000" : "kt10001", request);
    }

    public OrderResponse amend(KiwoomCredential credential, KiwoomAmendOrderRequest request) {
        return kiwoomRestClient.postOrder(credential, "kt10002", request);
    }

    public OrderResponse cancel(KiwoomCredential credential, KiwoomCancelOrderRequest request) {
        return kiwoomRestClient.postOrder(credential, "kt10003", request);
    }

    // kt10002
    public record KiwoomAmendOrderRequest(@JsonProperty("dmst_stex_tp") String exchange,
            @JsonProperty("orig_ord_no") String targetOrderNumber, @JsonProperty("stk_cd") String stockCode,
            @JsonProperty("mdfy_qty") String quantity, @JsonProperty("mdfy_uv") String price) {}

    // kt10003
    public record KiwoomCancelOrderRequest(@JsonProperty("dmst_stex_tp") String exchange,
            @JsonProperty("orig_ord_no") String targetOrderNumber, @JsonProperty("stk_cd") String stockCode,
            @JsonProperty("cncl_qty") String quantity) {}

    public record KiwoomOrderRequest(@JsonProperty("dmst_stex_tp") String exchange,
            @JsonProperty("stk_cd") String stockCode, @JsonProperty("ord_qty") String quantity,
            @JsonProperty("ord_uv") String price, @JsonProperty("trde_tp") String type) {}
}
