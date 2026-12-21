package com.trade101.domain.tutor.content;

import com.trade101.domain.tutor.content.model.Material;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalTime;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;
import tools.jackson.databind.JsonNode;

final class MaterialRows {
    private final Set<String> used = new HashSet<>();
    private final JsonNode row;

    private MaterialRows(JsonNode row) {
        this.row = row;
    }

    static Map<String, JsonNode> validate(Material material) {
        Map<String, JsonNode> rows = new HashMap<>();
        Set<String> dates = new HashSet<>();
        Map<String, Integer> priorities = new HashMap<>();
        check(material.data().symbol() == null && material.data().rows() != null
                && !material.data().rows().isEmpty(), "예시 rows 필요");
        for (JsonNode data : material.data().rows()) {
            MaterialRows item = new MaterialRows(data);
            check(rows.put(item.text("id"), data) == null, "행 ID 중복");
            item.validateRow(material.kind(), dates, priorities);
        }
        return rows;
    }

    private void validateRow(Material.Kind kind, Set<String> dates, Map<String, Integer> priorities) {
        switch (kind) {
            case QUOTE -> {
                positive("price");
                positive("previousClose");
                decimal("changeRate");
            }
            case ORDER_BOOK -> {
                String side = side();
                long price = positive("price");
                check(quantity("quantity") > 0, "호가 수량");
                int priority = priorities.merge(side + "/" + price, 1, Integer::sum);
                check(quantity("priority") == priority, "호가 우선순위");
            }
            case ORDER_HISTORY -> {
                time();
                long ordered = quantity("ordered");
                check(ordered > 0 && quantity("filled") + quantity("remaining") == ordered, "주문 수량 합계");
            }
            case ORDER_CONFIRM -> {
                side();
                check(quantity("quantity") > 0, "주문 수량");
                if ("LIMIT".equals(text("orderType"))) {
                    positive("limitPrice");
                } else {
                    check("MARKET".equals(text("orderType")), "주문 유형");
                }
            }
            case BALANCE -> {
                text("symbol");
                check(quantity("quantity") - quantity("reservedQuantity") == quantity("availableQuantity"), "가용 수량");
                check(amount("cash") - amount("reservedCash") == amount("availableCash"), "가용 현금");
            }
            case STATEMENT -> {
                BigDecimal gross = BigDecimal.valueOf(integer("grossProfit"));
                BigDecimal costs = BigDecimal.valueOf(amount("fee")).add(BigDecimal.valueOf(amount("tax")));
                check(gross.subtract(costs).equals(BigDecimal.valueOf(integer("netProfit"))), "순손익");
            }
            case CALENDAR -> {
                check(dates.add(date()), "날짜 중복");
                check(field("isBusinessDay").isBoolean(), "영업일 여부");
            }
            case WITHDRAWAL -> {
                date();
                amount("availableCash");
                amount("withdrawableCash");
            }
            case ASSET_GRAPH -> {
                time();
                text("label");
                amount("amount");
                positive("baseAmount");
                BigDecimal weight = decimal("weight");
                check(weight.signum() >= 0 && weight.compareTo(BigDecimal.valueOf(100)) <= 0, "비중");
            }
            case CANDLE -> {
                date();
                check(Set.of("DAY", "WEEK").contains(text("period")), "봉 주기");
                long open = positive("open");
                long close = positive("close");
                check(positive("low") <= Math.min(open, close) && positive("high") >= Math.max(open, close), "봉 가격");
                amount("volume");
                if (row.has("movingAverage")) {
                    check(decimal("movingAverage").signum() > 0, "이동평균");
                }
            }
        }
        check(used.equals(row.propertyNames()), "허용하지 않은 자료 필드");
    }

    private JsonNode field(String name) {
        used.add(name);
        return row.path(name);
    }

    private String text(String name) {
        JsonNode value = field(name);
        check(value.isString() && !value.asString().isBlank(), name);
        return value.asString();
    }

    private long integer(String name) {
        JsonNode value = field(name);
        check(value.isIntegralNumber() && value.canConvertToLong(), name);
        return value.asLong();
    }

    private long amount(String name) {
        long value = integer(name);
        check(value >= 0, name);
        return value;
    }

    private long quantity(String name) {
        long value = amount(name);
        check(value <= Integer.MAX_VALUE, name);
        return value;
    }

    private long positive(String name) {
        long value = amount(name);
        check(value > 0, name);
        return value;
    }

    private BigDecimal decimal(String name) {
        JsonNode value = field(name);
        check(value.isNumber(), name);
        return value.decimalValue();
    }

    private String side() {
        String value = text("side");
        check(Set.of("BUY", "SELL").contains(value), "매매 방향");
        return value;
    }

    private String date() {
        String value = text("date");
        check(value.length() == 10, "날짜");
        LocalDate.parse(value);
        return value;
    }

    private void time() {
        String value = text("time");
        check(value.length() == 5, "시각");
        LocalTime.parse(value);
    }

    private static void check(boolean valid, String rule) {
        if (!valid) {
            throw new IllegalArgumentException(rule);
        }
    }
}
