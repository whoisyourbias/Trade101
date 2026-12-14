package com.trade101.infra.kiwoom.adapter;

import static com.trade101.infra.kiwoom.adapter.KiwoomAccountValueParser.decimal;
import com.trade101.domain.account.gateway.AccountQueryGateway;
import com.trade101.global.error.BusinessException;
import com.trade101.global.error.ErrorCode;
import com.trade101.infra.kiwoom.api.account.KiwoomAccountApi;
import com.trade101.infra.kiwoom.auth.KiwoomCredential;
import com.trade101.infra.kiwoom.auth.KiwoomCredentialProvider;
import com.trade101.infra.kiwoom.error.KiwoomCredentialNotFoundException;
import com.trade101.infra.kiwoom.error.KiwoomException;
import java.util.ArrayList;
import java.util.Optional;
import org.springframework.stereotype.Component;
import tools.jackson.databind.JsonNode;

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

    @Override
    public BalancePage getBalance(Long memberId, Optional<String> cursor) {
        var credential = credential(memberId);
        var page = api.getBalance(credential, cursor);
        var body = page.body();
        var summary = new BalanceSummary(decimal(body, "tot_pur_amt"), decimal(body, "tot_evlt_amt"),
                decimal(body, "tot_evlt_pl"), decimal(body, "tot_prft_rt"));
        var holdings = new ArrayList<Holding>();
        var rows = body.get("acnt_evlt_remn_indv_tot");
        if (rows != null && !rows.isNull()) {
            if (!rows.isArray()) {
                throw KiwoomException.upstream();
            }
            for (var row : rows) {
                if (!row.isObject()) {
                    throw KiwoomException.upstream();
                }
                holdings.add(holding(row));
            }
        }
        credential.requireCurrent();
        return new BalancePage(summary, holdings, page.nextKey().orElse(null));
    }

    private Holding holding(JsonNode row) {
        var currentPrice = decimal(row, "cur_prc");
        return new Holding(KiwoomAccountValueParser.stockCode(row), KiwoomAccountValueParser.text(row, "stk_nm"),
                KiwoomAccountValueParser.quantity(row, "rmnd_qty"), KiwoomAccountValueParser.quantity(row, "trde_able_qty"),
                decimal(row, "pur_pric"), currentPrice == null ? null : currentPrice.abs(), decimal(row, "pur_amt"),
                decimal(row, "evlt_amt"), decimal(row, "evltv_prft"), decimal(row, "prft_rt"));
    }

    private KiwoomCredential credential(Long memberId) {
        try {
            return credentials.getMemberCredential(memberId);
        } catch (KiwoomCredentialNotFoundException failure) {
            throw new BusinessException(ErrorCode.KIWOOM_CONNECTION_REQUIRED);
        }
    }
}
