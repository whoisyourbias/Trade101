package com.trade101.infra.kiwoom.adapter;

import static com.trade101.infra.kiwoom.adapter.KiwoomAccountValueParser.decimal;
import com.trade101.domain.account.gateway.AccountQueryGateway;
import com.trade101.global.error.BusinessException;
import com.trade101.global.error.ErrorCode;
import com.trade101.infra.kiwoom.api.account.KiwoomAccountApi;
import com.trade101.infra.kiwoom.auth.KiwoomCredential;
import com.trade101.infra.kiwoom.auth.KiwoomCredentialProvider;
import com.trade101.infra.kiwoom.error.KiwoomCredentialNotFoundException;
import org.springframework.stereotype.Component;

@Component
public class KiwoomAccountQueryAdapter implements AccountQueryGateway {
    private final KiwoomCredentialProvider credentials;
    private final KiwoomAccountApi api;

    public KiwoomAccountQueryAdapter(KiwoomCredentialProvider credentials, KiwoomAccountApi api) {
        this.credentials = credentials;
        this.api = api;
    }

    @Override
    public Deposit getDeposit(Long memberId) {
        var credential = credential(memberId);
        var body = api.getDeposit(credential).body();
        var result = new Deposit(decimal(body, "entr"), decimal(body, "ord_alow_amt"),
                decimal(body, "d1_entra"), decimal(body, "d2_entra"));
        credential.requireCurrent();
        return result;
    }

    private KiwoomCredential credential(Long memberId) {
        try {
            return credentials.getMemberCredential(memberId);
        } catch (KiwoomCredentialNotFoundException failure) {
            throw new BusinessException(ErrorCode.KIWOOM_CONNECTION_REQUIRED);
        }
    }
}
