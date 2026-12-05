package com.trade101.infra.kiwoom.client;

import com.trade101.infra.kiwoom.error.KiwoomException;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

public final class KiwoomResponse {
    private KiwoomResponse() {}

    public static JsonNode read(RestClient.RequestHeadersSpec<?> request, ObjectMapper mapper) {
        try {
            return request.exchange((sent, response) -> {
                JsonNode body = mapper.readTree(response.getBody());
                JsonNode code = body == null ? null : body.get("return_code");
                if (code == null || !code.isIntegralNumber() || !code.canConvertToInt()) {
                    throw KiwoomException.upstream();
                }
                KiwoomException.check(response.getStatusCode().is2xxSuccessful(), code.intValue());
                return body;
            });
        } catch (JacksonException | RestClientException ex) {
            // Transport and parser exceptions can contain raw response text.
            throw KiwoomException.upstream();
        }
    }
}
