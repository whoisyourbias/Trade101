package com.trade101.infra.kiwoom.websocket;

import com.fasterxml.jackson.annotation.JsonIgnore;
import java.util.Map;

/** 계좌정보가 포함될 수 있으므로 응답 직렬화·로그에 사용하지 않는다. */
public record KiwoomRealResponse(
        @JsonIgnore String type, @JsonIgnore String name,
        @JsonIgnore String item, @JsonIgnore Map<String, String> values) {

    public KiwoomRealResponse {
        values = Map.copyOf(values);
    }

    @Override
    public String toString() {
        return "KiwoomRealResponse[REDACTED]";
    }
}
