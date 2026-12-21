package com.trade101.domain.tutor.content.model;

import com.fasterxml.jackson.annotation.JsonInclude;
import java.util.List;
import tools.jackson.databind.JsonNode;

public record Material(Kind kind, Source source, Data data) {
    public enum Kind {
        QUOTE, ORDER_BOOK, ORDER_HISTORY, ORDER_CONFIRM, BALANCE, STATEMENT, CALENDAR,
        WITHDRAWAL, ASSET_GRAPH, CANDLE
    }

    public enum Source {
        EXAMPLE, PORTFOLIO
    }

    @JsonInclude(JsonInclude.Include.NON_NULL)
    public record Data(List<JsonNode> rows, String symbol) {
        public Data {
            if (rows != null) {
                rows = rows.stream().map(row -> row.<JsonNode>deepCopy()).toList();
            }
        }

        @Override
        public List<JsonNode> rows() {
            return rows == null ? null : rows.stream().map(row -> row.<JsonNode>deepCopy()).toList();
        }
    }
}
