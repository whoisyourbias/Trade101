package com.trade101.infra.kiwoom.adapter;

import static com.trade101.infra.kiwoom.adapter.KiwoomAccountValueParser.text;
import com.trade101.domain.order.gateway.OrderSide;
import com.trade101.infra.kiwoom.error.KiwoomException;
import java.time.LocalTime;
import java.time.format.DateTimeFormatter;
import java.time.format.DateTimeParseException;
import java.time.format.ResolverStyle;
import tools.jackson.databind.JsonNode;

final class KiwoomOrderQueryValueParser {
    private static final DateTimeFormatter TIME = DateTimeFormatter.ofPattern("HHmmss")
            .withResolverStyle(ResolverStyle.STRICT);

    private KiwoomOrderQueryValueParser() {}

    static String stockCode(JsonNode row) {
        String value = text(row, "stk_cd");
        if (value != null && !value.matches("[0-9A-Z]{6}")) {
            throw KiwoomException.upstream();
        }
        return value;
    }

    static String orderNumber(JsonNode row, String field) {
        String value = text(row, field);
        if (value != null && !value.matches("[0-9]+")) {
            throw KiwoomException.upstream();
        }
        return "orig_ord_no".equals(field) && "0000000".equals(value) ? null : value;
    }

    static String category(JsonNode row) {
        String value = text(row, "io_tp_nm");
        return value == null ? null : value.replaceFirst("^[+-]", "");
    }

    static OrderSide side(JsonNode row) {
        String value = category(row);
        if (value == null) {
            return null;
        }
        if (value.startsWith("매수")) {
            return OrderSide.BUY;
        }
        if (value.startsWith("매도")) {
            return OrderSide.SELL;
        }
        return OrderSide.UNKNOWN;
    }

    static String orderedTime(JsonNode row, String field) {
        String value = text(row, field);
        if (value == null) {
            return null;
        }
        if (!value.matches("[0-9]{6}")) {
            throw KiwoomException.upstream();
        }
        try {
            LocalTime.parse(value, TIME);
        } catch (DateTimeParseException failure) {
            throw KiwoomException.upstream();
        }
        return value;
    }
}
