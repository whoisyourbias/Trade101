package com.trade101.infra.kiwoom.websocket;

import com.trade101.infra.kiwoom.auth.KiwoomAuthApi.AccessToken;
import java.util.List;
import java.util.Locale;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

final class KiwoomWebSocketProtocol {
    enum MessageType {
        LOGIN, PING, REG, REMOVE, REAL, OTHER
    }

    record Message(MessageType type, JsonNode body) {
        @Override
        public String toString() {
            return "Message[type=" + type + "]";
        }
    }

    private final JsonMapper mapper = new JsonMapper();

    String login(AccessToken token) {
        if (token == null || token.value() == null || token.value().isBlank()) {
            throw new IllegalArgumentException("Access token unavailable");
        }

        return mapper.createObjectNode().put("trnm", "LOGIN").put("token", token.value()).toString();
    }

    String subscription(String requestedOperation, String group, String refresh,
            List<String> items, List<String> types) {
        var body = mapper.createObjectNode()
                .put("trnm", requestedOperation)
                .put("grp_no", group)
                .put("refresh", refresh);
        var data = body.putArray("data").addObject();

        var itemArray = data.putArray("item");
        items.forEach(itemArray::add);

        var typeArray = data.putArray("type");
        types.forEach(typeArray::add);

        return body.toString();
    }

    Message parse(String text) {
        if ("PING".equalsIgnoreCase(text.strip())) {
            return new Message(MessageType.PING, null);
        }

        JsonNode body = mapper.readTree(text);
        if (body != null && body.isTextual() && "PING".equalsIgnoreCase(body.asText().strip())) {
            return new Message(MessageType.PING, body);
        }
        if (body == null || !body.isObject()) {
            throw new IllegalArgumentException("Invalid response");
        }

        String name = body.path("trnm").asText().toUpperCase(Locale.ROOT);
        MessageType type = switch (name) {
            case "LOGIN" -> MessageType.LOGIN;
            case "PING" -> MessageType.PING;
            case "REG" -> MessageType.REG;
            case "REMOVE" -> MessageType.REMOVE;
            case "REAL" -> MessageType.REAL;
            default -> MessageType.OTHER;
        };
        return new Message(type, body);
    }

    boolean successful(JsonNode message) {
        return "0".equals(message.path("return_code").asText());
    }
}
