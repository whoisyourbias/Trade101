package com.trade101.infra.kiwoom.api.account;

import com.fasterxml.jackson.annotation.JsonProperty;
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

    private record KiwoomBalanceRequest(@JsonProperty("qry_tp") String queryType,
            @JsonProperty("dmst_stex_tp") String exchange) {}

    private record KiwoomDepositRequest(@JsonProperty("qry_tp") String queryType) {}
}
