package com.trade101.infra.kiwoom.adapter;

import com.trade101.domain.stock.gateway.StockMasterGateway;
import com.trade101.infra.kiwoom.api.stock.KiwoomStockApi;
import com.trade101.infra.kiwoom.auth.KiwoomCredentialProvider;
import com.trade101.infra.kiwoom.client.KiwoomPage;
import com.trade101.infra.kiwoom.error.KiwoomException;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import org.springframework.stereotype.Component;
import tools.jackson.databind.JsonNode;

@Component
public final class KiwoomStockMasterAdapter implements StockMasterGateway {
    private final KiwoomStockApi api;
    private final KiwoomCredentialProvider credentials;

    public KiwoomStockMasterAdapter(KiwoomStockApi api, KiwoomCredentialProvider credentials) {
        this.api = api;
        this.credentials = credentials;
    }

    @Override
    public Page getPage(String market, Optional<String> nextKey) {
        KiwoomPage page = api.getStockList(credentials.getServiceCredential(), market, nextKey);
        JsonNode rows = page.body().path("list");
        if (!rows.isArray()) {
            throw KiwoomException.upstream();
        }

        List<Stock> items = new ArrayList<>();
        for (JsonNode row : rows) {
            String code = row.path("code").stringValue("").strip();
            String name = row.path("name").stringValue("").strip();
            // 원본 명세에서 code·name은 필수 항목이 아니다. 한 행 때문에 목록 전체를 버리지 않는다.
            if (code.isEmpty() || name.isEmpty()) {
                continue;
            }
            items.add(new Stock(code, name));
        }
        return new Page(List.copyOf(items), page.nextKey());
    }
}
