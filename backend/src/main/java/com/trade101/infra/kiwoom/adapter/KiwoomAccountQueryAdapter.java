package com.trade101.infra.kiwoom.adapter;

import static com.trade101.infra.kiwoom.adapter.KiwoomAccountValueParser.decimal;
import com.trade101.domain.account.gateway.AccountQueryGateway;
import com.trade101.global.error.BusinessException;
import com.trade101.global.error.ErrorCode;
import com.trade101.infra.kiwoom.api.account.KiwoomAccountApi;
import com.trade101.infra.kiwoom.auth.KiwoomCredential;
import com.trade101.infra.kiwoom.auth.KiwoomCredentialProvider;
import com.trade101.infra.kiwoom.client.KiwoomPage;
import com.trade101.infra.kiwoom.error.KiwoomCredentialNotFoundException;
import com.trade101.infra.kiwoom.error.KiwoomException;
import java.util.ArrayList;
import java.util.Optional;
import java.util.concurrent.TimeUnit;
import java.util.function.Function;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;
import tools.jackson.databind.JsonNode;

@Slf4j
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
        return query(memberId, "kt00001", false, api::getDeposit, page -> {
            var body = page.body();
            return new Deposit(decimal(body, "entr"), decimal(body, "ord_alow_amt"),
                    decimal(body, "d1_entra"), decimal(body, "d2_entra"));
        });
    }

    @Override
    public BalancePage getBalance(Long memberId, Optional<String> cursor) {
        return query(memberId, "kt00018", cursor.isPresent(),
                credential -> api.getBalance(credential, cursor), this::balance);
    }

    private BalancePage balance(KiwoomPage page) {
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
        return new BalancePage(summary, holdings, page.nextKey().orElse(null));
    }

    private <T> T query(Long memberId, String apiId, boolean continuation,
            Function<KiwoomCredential, KiwoomPage> request, Function<KiwoomPage, T> map) {
        long started = System.nanoTime();
        String stage = "CREDENTIAL_LOOKUP";
        try {
            var credential = credential(memberId);
            stage = "KIWOOM_REQUEST";
            var page = request.apply(credential);
            stage = "RESPONSE_MAPPING";
            var result = map.apply(page);
            stage = "CONNECTION_CHECK";
            credential.requireCurrent();
            log.debug("키움 계좌 조회 완료 memberId={} apiId={} continuation={} elapsedMs={}",
                    memberId, apiId, continuation, elapsedMillis(started));
            return result;
        } catch (BusinessException failure) {
            log.warn("키움 계좌 조회 실패 memberId={} apiId={} continuation={} stage={} errorCode={} elapsedMs={}",
                    memberId, apiId, continuation, stage, failure.getErrorCode(), elapsedMillis(started));
            throw failure;
        } catch (RuntimeException failure) {
            // 예외 메시지·원인에는 자격증명이나 계좌 응답이 포함될 수 있다.
            log.error("키움 계좌 조회 실패 memberId={} apiId={} continuation={} stage={} errorCode=INTERNAL_ERROR exceptionType={} elapsedMs={}",
                    memberId, apiId, continuation, stage, failure.getClass().getSimpleName(), elapsedMillis(started));
            throw failure;
        }
    }

    private long elapsedMillis(long started) {
        return TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - started);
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
