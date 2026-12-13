package com.trade101.infra.kiwoom.api.account;

import com.fasterxml.jackson.annotation.JsonProperty;
import com.fasterxml.jackson.annotation.JsonInclude;
import com.trade101.infra.kiwoom.auth.KiwoomCredential;
import com.trade101.infra.kiwoom.client.KiwoomPage;
import com.trade101.infra.kiwoom.client.KiwoomRestClient;
import java.util.Optional;
import org.springframework.stereotype.Component;

@Component
public class KiwoomAccountApi {
    private final KiwoomRestClient client;

    public KiwoomAccountApi(KiwoomRestClient client) {
        this.client = client;
    }

    /** kt00001: 일반조회만 사용한다. */
    public KiwoomPage getDeposit(KiwoomCredential credential) {
        return client.post(credential, "/api/dostk/acnt", "kt00001",
                new KiwoomDepositRequest("2"), Optional.empty());
    }

    /** kt00018: KRX 합산 조회 조건을 후속 페이지에도 유지한다. */
    public KiwoomPage getBalance(KiwoomCredential credential, Optional<String> cursor) {
        return client.post(credential, "/api/dostk/acnt", "kt00018",
                new KiwoomBalanceRequest("1", "KRX"), cursor);
    }

    /** ka10075: KRX 조회 조건을 후속 페이지에도 유지한다. */
    public KiwoomPage getUnfilled(KiwoomCredential credential, String stockCode, String side,
            Optional<String> cursor) {
        return client.post(credential, "/api/dostk/acnt", "ka10075",
                new KiwoomUnfilledRequest(stockCode == null ? "0" : "1", side, stockCode, "1"), cursor);
    }

    /** ka10076: 주문번호 검색 기준은 사용하지 않는다. */
    public KiwoomPage getExecutions(KiwoomCredential credential, String stockCode, String side,
            Optional<String> cursor) {
        return client.post(credential, "/api/dostk/acnt", "ka10076",
                new KiwoomExecutionsRequest(stockCode == null ? "0" : "1", side, stockCode, "1"), cursor);
    }

    @JsonInclude(JsonInclude.Include.NON_NULL)
    private record KiwoomUnfilledRequest(@JsonProperty("all_stk_tp") String stockType,
            @JsonProperty("trde_tp") String side, @JsonProperty("stk_cd") String stockCode,
            @JsonProperty("stex_tp") String exchange) {}

    @JsonInclude(JsonInclude.Include.NON_NULL)
    private record KiwoomExecutionsRequest(@JsonProperty("qry_tp") String queryType,
            @JsonProperty("sell_tp") String side, @JsonProperty("stk_cd") String stockCode,
            @JsonProperty("stex_tp") String exchange) {}

    private record KiwoomBalanceRequest(@JsonProperty("qry_tp") String queryType,
            @JsonProperty("dmst_stex_tp") String exchange) {}

    private record KiwoomDepositRequest(@JsonProperty("qry_tp") String queryType) {}
}
