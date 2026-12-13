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

    private record KiwoomDepositRequest(@JsonProperty("qry_tp") String queryType) {}
}
