package com.trade101.infra.gms.client;

import java.util.Optional;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

/** OpenAI Responses 성공 본문에서 생성 텍스트를 꺼낸다. 실패 분류는 호출부가 한다. */
final class GmsResponsesParser {
    private static final String COMPLETED = "completed";

    private final ObjectMapper mapper;

    GmsResponsesParser(ObjectMapper mapper) {
        this.mapper = mapper;
    }

    Optional<String> parse(byte[] body) {
        JsonNode root;
        try {
            root = mapper.readTree(body);
        } catch (JacksonException malformed) {
            return Optional.empty();
        }

        if (root == null || !COMPLETED.equals(root.path("status").asString(""))) {
            return Optional.empty();
        }

        String text = joinOutputTexts(root.path("output"));
        if (text.isBlank()) {
            return Optional.empty();
        }
        return Optional.of(text);
    }

    // output에는 추론·도구 항목이 섞일 수 있으므로 message의 output_text만 생성 텍스트로 본다.
    private static String joinOutputTexts(JsonNode output) {
        var text = new StringBuilder();
        for (JsonNode item : output) {
            if (!"message".equals(item.path("type").asString(""))) {
                continue;
            }
            for (JsonNode content : item.path("content")) {
                if ("output_text".equals(content.path("type").asString(""))) {
                    text.append(content.path("text").asString(""));
                }
            }
        }
        return text.toString();
    }
}
