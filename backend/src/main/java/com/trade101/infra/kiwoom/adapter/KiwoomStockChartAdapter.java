package com.trade101.infra.kiwoom.adapter;

import com.trade101.domain.stock.dto.StockDetailSelectionRequest.Interval;
import com.trade101.domain.stock.gateway.StockChartGateway;
import com.trade101.global.time.CollectionDeadline;
import com.trade101.infra.kiwoom.api.stock.KiwoomStockChartApi;
import com.trade101.infra.kiwoom.auth.KiwoomCredentialProvider;
import com.trade101.infra.kiwoom.error.KiwoomException;
import java.math.BigDecimal;
import java.time.DayOfWeek;
import java.time.Duration;
import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import java.time.temporal.TemporalAdjusters;
import java.util.HashSet;
import java.util.List;
import java.util.Optional;
import java.util.TreeMap;
import java.util.concurrent.CancellationException;
import java.util.function.BooleanSupplier;
import org.springframework.stereotype.Component;
import tools.jackson.databind.JsonNode;

@Component
public class KiwoomStockChartAdapter implements StockChartGateway {
    private final KiwoomStockChartApi api;
    private final KiwoomCredentialProvider credentials;

    public KiwoomStockChartAdapter(KiwoomStockChartApi api, KiwoomCredentialProvider credentials) {
        this.api = api;
        this.credentials = credentials;
    }

    @Override
    public List<Row> load(long memberId, String code, Interval interval, LocalDate from, LocalDate asOf,
            BooleanSupplier current) {
        var deadline = CollectionDeadline.after(Duration.ofSeconds(8), System::nanoTime);
        var credential = credentials.getMemberCredential(memberId);
        var cursor = Optional.<String>empty();
        var visited = new HashSet<String>();
        var rows = new TreeMap<LocalDate, Row>();
        LocalDate lower = switch (interval) {
            case DAY -> from;
            case WEEK -> from.with(TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY));
            case MONTH -> from.withDayOfMonth(1);
        };
        for (int pageIndex = 0; pageIndex < 8; pageIndex++) {
            if (!current.getAsBoolean()) {
                throw new CancellationException();
            }
            var page = api.get(credential, code, interval, asOf, cursor, deadline);
            var list = page.body().path("result_list");
            if (!list.isArray()) {
                throw KiwoomException.upstream();
            }
            boolean covered = false;
            try {
                for (JsonNode node : list) {
                    LocalDate date = LocalDate.parse(node.path("dt").asString(), DateTimeFormatter.BASIC_ISO_DATE);
                    if (!date.isAfter(lower)) {
                        covered = true;
                    }
                    if (!date.isBefore(lower) && !date.isAfter(asOf)) {
                        long volume = new BigDecimal(node.path("trde_qty").asString()).longValueExact();
                        if (volume < 0) {
                            throw KiwoomException.upstream();
                        }
                        if (volume > 0) {
                            rows.putIfAbsent(date, new Row(date, price(node, "open_pric"), price(node, "high_pric"),
                                    price(node, "low_pric"), price(node, "cur_prc"), volume));
                        }
                    }
                }
            } catch (IllegalArgumentException | ArithmeticException | java.time.DateTimeException error) {
                throw KiwoomException.upstream();
            }
            cursor = page.nextKey();
            if (covered || cursor.isEmpty()) {
                return List.copyOf(rows.values());
            }
            if (!visited.add(cursor.orElseThrow()) || deadline.expired()) {
                throw KiwoomException.upstream();
            }
        }
        throw KiwoomException.upstream();
    }

    private BigDecimal price(JsonNode node, String name) {
        return new BigDecimal(node.path(name).asString()).abs();
    }
}
