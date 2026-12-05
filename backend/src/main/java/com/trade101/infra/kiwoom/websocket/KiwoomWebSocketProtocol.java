package com.trade101.infra.kiwoom.websocket;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

public interface KiwoomWebSocketProtocol {
    String login(JsonMapper mapper, String token);

    boolean isLogin(JsonNode message);

    String heartbeatReply(JsonMapper mapper, JsonNode message);

    /** LOGIN과 JSON PING 절차는 원본 명세에 없다. 실제 서버 검증 전까지 테스트 가설로만 사용한다. */
    static KiwoomWebSocketProtocol experimentalLoginPing() {
        return new KiwoomWebSocketProtocol() {
            @Override
            public String login(JsonMapper mapper, String token) {
                return mapper.createObjectNode().put("trnm", "LOGIN").put("token", token).toString();
            }

            @Override
            public boolean isLogin(JsonNode message) {
                return "LOGIN".equals(message.path("trnm").asText());
            }

            @Override
            public String heartbeatReply(JsonMapper mapper, JsonNode message) {
                return "PING".equals(message.path("trnm").asText()) ? message.toString() : null;
            }
        };
    }
}
