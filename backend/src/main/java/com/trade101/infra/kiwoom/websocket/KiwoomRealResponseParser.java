package com.trade101.infra.kiwoom.websocket;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import tools.jackson.databind.JsonNode;

import static com.trade101.infra.kiwoom.websocket.KiwoomRealtimeProblem.Reason.INVALID_STRUCTURE;

public final class KiwoomRealResponseParser {
    public Result parse(JsonNode message) {
        if (!isRealEnvelope(message)) {
            return new Result(List.of(), List.of(new KiwoomRealtimeProblem(-1, INVALID_STRUCTURE)));
        }

        var responses = new ArrayList<IndexedResponse>();
        var problems = new ArrayList<KiwoomRealtimeProblem>();
        JsonNode data = message.get("data");
        for (int index = 0; index < data.size(); index++) {
            JsonNode entry = data.get(index);
            if (!isResponse(entry)) {
                problems.add(new KiwoomRealtimeProblem(index, INVALID_STRUCTURE));
                continue;
            }

            var values = new LinkedHashMap<String, String>();
            for (var field : entry.get("values").properties()) {
                values.put(field.getKey(), field.getValue().asText());
            }
            var response = new KiwoomRealResponse(entry.get("type").asText(), optionalText(entry, "name"),
                    optionalText(entry, "item"), values);
            responses.add(new IndexedResponse(index, response));
        }
        return new Result(responses, problems);
    }

    private boolean isRealEnvelope(JsonNode message) {
        return message != null && message.isObject()
                && message.path("trnm").isString() && "REAL".equals(message.path("trnm").asText())
                && message.path("data").isArray();
    }

    private boolean isResponse(JsonNode entry) {
        if (!entry.isObject() || !entry.path("type").isString() || entry.path("type").asText().isBlank()
                || !isOptionalText(entry, "name") || !isOptionalText(entry, "item")
                || !entry.path("values").isObject()) {
            return false;
        }
        for (var field : entry.get("values").properties()) {
            if (!field.getValue().isString()) {
                return false;
            }
        }
        return true;
    }

    private boolean isOptionalText(JsonNode entry, String field) {
        return !entry.has(field) || entry.get(field).isString();
    }

    private String optionalText(JsonNode entry, String field) {
        return entry.has(field) ? entry.get(field).asText() : null;
    }

    public record IndexedResponse(int index, KiwoomRealResponse response) {}

    public record Result(List<IndexedResponse> responses, List<KiwoomRealtimeProblem> problems) {
        public Result {
            responses = List.copyOf(responses);
            problems = List.copyOf(problems);
        }
    }
}
