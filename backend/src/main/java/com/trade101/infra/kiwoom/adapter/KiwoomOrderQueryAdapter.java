package com.trade101.infra.kiwoom.adapter;

import static com.trade101.infra.kiwoom.adapter.KiwoomAccountValueParser.*;
import static com.trade101.infra.kiwoom.adapter.KiwoomOrderQueryValueParser.*;
import com.trade101.domain.order.gateway.OrderQueryGateway;
import com.trade101.domain.order.gateway.OrderQueryCondition;
import com.trade101.domain.order.gateway.OrderSideFilter;
import com.trade101.global.error.BusinessException;
import com.trade101.global.error.ErrorCode;
import com.trade101.infra.kiwoom.api.account.KiwoomAccountApi;
import com.trade101.infra.kiwoom.auth.KiwoomCredential;
import com.trade101.infra.kiwoom.auth.KiwoomCredentialProvider;
import com.trade101.infra.kiwoom.error.KiwoomCredentialNotFoundException;
import com.trade101.infra.kiwoom.error.KiwoomException;
import java.util.ArrayList;
import java.util.List;
import java.util.function.Function;
import org.springframework.stereotype.Component;
import tools.jackson.databind.JsonNode;

@Component
public class KiwoomOrderQueryAdapter implements OrderQueryGateway {
    private final KiwoomCredentialProvider credentials;
    private final KiwoomAccountApi api;

    public KiwoomOrderQueryAdapter(KiwoomCredentialProvider credentials, KiwoomAccountApi api) {
        this.credentials = credentials;
        this.api = api;
    }

    @Override
    public UnfilledPage getUnfilled(Long memberId, OrderQueryCondition condition) {
        var credential = credential(memberId);
        var page = api.getUnfilled(credential, condition.stockCode(), sideCode(condition.side()), condition.cursor());
        var items = rows(page.body(), "oso", this::unfilled);
        credential.requireCurrent();
        return new UnfilledPage(items, page.nextKey().orElse(null));
    }

    @Override
    public ExecutionPage getExecutions(Long memberId, OrderQueryCondition condition) {
        var credential = credential(memberId);
        var page = api.getExecutions(credential, condition.stockCode(), sideCode(condition.side()), condition.cursor());
        var items = rows(page.body(), "cntr", this::execution);
        credential.requireCurrent();
        return new ExecutionPage(items, page.nextKey().orElse(null));
    }

    private UnfilledOrder unfilled(JsonNode row) {
        return new UnfilledOrder(orderNumber(row, "ord_no"), orderNumber(row, "orig_ord_no"),
                KiwoomOrderQueryValueParser.stockCode(row), text(row, "stk_nm"), side(row), category(row),
                text(row, "trde_tp"), text(row, "ord_stt"), quantity(row, "ord_qty"), decimal(row, "ord_pric"),
                quantity(row, "oso_qty"), decimal(row, "cntr_tot_amt"), orderedTime(row, "tm"));
    }

    private OrderExecution execution(JsonNode row) {
        return new OrderExecution(orderNumber(row, "ord_no"), orderNumber(row, "orig_ord_no"),
                KiwoomOrderQueryValueParser.stockCode(row), text(row, "stk_nm"), side(row), category(row),
                text(row, "trde_tp"), text(row, "ord_stt"), quantity(row, "ord_qty"), decimal(row, "ord_pric"),
                quantity(row, "oso_qty"), decimal(row, "cntr_pric"), quantity(row, "cntr_qty"), orderedTime(row, "ord_tm"));
    }

    private <T> List<T> rows(JsonNode body, String field, Function<JsonNode, T> convert) {
        var result = new ArrayList<T>();
        var rows = body.get(field);
        if (rows == null || rows.isNull()) {
            return result;
        }
        if (!rows.isArray()) {
            throw KiwoomException.upstream();
        }
        for (var row : rows) {
            if (!row.isObject()) {
                throw KiwoomException.upstream();
            }
            result.add(convert.apply(row));
        }
        return result;
    }

    private String sideCode(OrderSideFilter side) {
        return switch (side) {
            case ALL -> "0";
            case SELL -> "1";
            case BUY -> "2";
        };
    }

    private KiwoomCredential credential(Long memberId) {
        try {
            return credentials.getMemberCredential(memberId);
        } catch (KiwoomCredentialNotFoundException failure) {
            throw new BusinessException(ErrorCode.KIWOOM_CONNECTION_REQUIRED);
        }
    }
}
