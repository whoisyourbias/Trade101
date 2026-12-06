package com.trade101.infra.kiwoom.support;

import java.io.IOException;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ObjectNode;

public final class KiwoomRealtimeFixtures {
    public static final JsonMapper MAPPER = new JsonMapper();

    private KiwoomRealtimeFixtures() {}

    public static ObjectNode message(String type) throws IOException {
        try (var input = KiwoomRealtimeFixtures.class.getResourceAsStream("/kiwoom/realtime/" + type + ".json")) {
            return (ObjectNode) MAPPER.readTree(input);
        }
    }

    public static ObjectNode item(ObjectNode message) {
        return (ObjectNode) message.get("data").get(0);
    }

    public static ObjectNode values(ObjectNode message) {
        return (ObjectNode) item(message).get("values");
    }
}
