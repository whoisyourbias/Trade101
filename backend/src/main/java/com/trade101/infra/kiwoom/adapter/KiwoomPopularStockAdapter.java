package com.trade101.infra.kiwoom.adapter;

import com.trade101.domain.stock.gateway.PopularStockGateway;
import com.trade101.infra.kiwoom.api.stock.KiwoomStockApi;
import com.trade101.infra.kiwoom.client.KiwoomPage;
import com.trade101.infra.kiwoom.auth.KiwoomCredentialProvider;
import com.trade101.infra.kiwoom.error.KiwoomException;
import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.time.format.DateTimeParseException;
import java.time.format.ResolverStyle;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.regex.Pattern;
import org.springframework.stereotype.Component;
import tools.jackson.databind.JsonNode;

@Component
public final class KiwoomPopularStockAdapter implements PopularStockGateway {
    private static final Pattern KRX_CODE = Pattern.compile("[0-9A-Z]{6}");
    private static final DateTimeFormatter REFERENCE_TIME =
            DateTimeFormatter.ofPattern("uuuuMMddHHmmss").withResolverStyle(ResolverStyle.STRICT);
    private final KiwoomStockApi api;
    private final KiwoomCredentialProvider credentials;

    public KiwoomPopularStockAdapter(KiwoomStockApi api, KiwoomCredentialProvider credentials) {
        this.api = api;
        this.credentials = credentials;
    }

    @Override
    public RankingPage getRanking(Optional<String> nextKey) {
        KiwoomPage page;
        try {
            page = api.getPopularityRanking(credentials.getServiceCredential(), nextKey);
        } catch (KiwoomException failure) {
            if (failure.isResponseReadTimeout()) {
                throw new RankingReadTimeout();
            }
            throw failure;
        }

        var rows = page.body().path("item_inq_rank");
        if (!rows.isArray()) {
            throw KiwoomException.upstream();
        }
        var rankings = new ArrayList<Ranking>();
        for (JsonNode row : rows) {
            String code = text(row, "stk_cd");
            String name = text(row, "stk_nm");
            int rank = rank(row);
            if (KRX_CODE.matcher(code).matches() && !name.isEmpty() && rank > 0) {
                BigDecimal price = decimal(row, "past_curr_prc");
                rankings.add(new Ranking(code, name, rank, price == null ? null : price.abs(),
                        decimal(row, "base_comp_chgr"), decimal(row, "prev_base_chgr"), referenceAt(row)));
            }
        }
        if (!rows.isEmpty() && rankings.isEmpty()) {
            throw KiwoomException.upstream();
        }
        return new RankingPage(List.copyOf(rankings), page.nextKey());
    }

    private static LocalDateTime referenceAt(JsonNode row) {
        try {
            return LocalDateTime.parse(text(row, "dt") + text(row, "tm"), REFERENCE_TIME);
        } catch (DateTimeParseException ignored) {
            return null;
        }
    }

    private static int rank(JsonNode row) {
        try {
            return Integer.parseInt(text(row, "bigd_rank"));
        } catch (NumberFormatException ignored) {
            return 0;
        }
    }

    private static BigDecimal decimal(JsonNode row, String key) {
        try {
            return new BigDecimal(text(row, key));
        } catch (NumberFormatException ignored) {
            return null;
        }
    }

    private static String text(JsonNode row, String key) {
        return row.path(key).stringValue("").trim();
    }
}
