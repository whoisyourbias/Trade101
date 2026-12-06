package com.trade101.infra.kiwoom.websocket;

import java.util.Map;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import static com.trade101.infra.kiwoom.support.KiwoomRealtimeFixtures.*;
import static org.junit.jupiter.api.Assertions.*;

class KiwoomRealResponseParserTest {
    private final KiwoomRealResponseParser parser = new KiwoomRealResponseParser();

    @ParameterizedTest
    @ValueSource(strings = {"0B", "00", "04"})
    @DisplayName("명세 예제의 모든 FID를 문자열 변경 없이 보존한다")
    void parse_preservesEveryFid_specExample(String type) throws Exception {
        // given
        var message = message(type);
        var source = values(message);
        source.put("99999", "  +000123  ");
        source.put("99998", "");

        // when
        var result = parser.parse(message);
        var response = result.responses().get(0).response();

        // then
        assertTrue(result.problems().isEmpty());
        assertEquals(type, response.type());
        assertEquals("005930", response.item());
        assertEquals(source.size(), response.values().size());
        for (var field : source.properties()) {
            assertEquals(field.getValue().asText(), response.values().get(field.getKey()));
        }
        assertTrue(response.values().containsKey("99998"));
        assertFalse(response.values().containsKey("99997"));
        assertThrows(UnsupportedOperationException.class, () -> response.values().put("10", "0"));
        source.put("10", "changed");
        assertNotEquals("changed", response.values().get("10"));
    }

    @ParameterizedTest
    @ValueSource(strings = {"null", "[]", "{}", "{\"trnm\":\"REG\",\"data\":[]}",
            "{\"trnm\":\"REAL\"}", "{\"trnm\":\"REAL\",\"data\":{}}"})
    @DisplayName("REAL 봉투 구조가 아니면 원문 없는 구조 오류를 반환한다")
    void parse_reportsEnvelopeProblem_invalidStructure(String json) {
        // given
        var message = MAPPER.readTree(json);

        // when
        var result = parser.parse(message);

        // then
        assertTrue(result.responses().isEmpty());
        assertEquals(new KiwoomRealtimeProblem(-1, KiwoomRealtimeProblem.Reason.INVALID_STRUCTURE),
                result.problems().get(0));
        assertEquals(1, result.problems().size());
    }

    @ParameterizedTest
    @ValueSource(strings = {"null", "[]", "{}", "{\"type\":0,\"values\":{}}",
            "{\"type\":\"0B\",\"values\":[]}", "{\"type\":\"0B\",\"values\":{\"10\":123}}",
            "{\"type\":\"0B\",\"values\":{\"10\":null}}",
            "{\"type\":\"0B\",\"item\":[],\"values\":{}}"})
    @DisplayName("잘못된 항목 뒤의 정상 항목도 응답 모델로 만든다")
    void parse_preservesFollowingItem_invalidItem(String json) throws Exception {
        // given
        var message = message("0B");
        var data = message.putArray("data");
        data.add(MAPPER.readTree(json));
        data.add(item(message("04")));

        // when
        var result = parser.parse(message);

        // then
        assertEquals(1, result.responses().size());
        assertEquals(1, result.responses().get(0).index());
        assertEquals("04", result.responses().get(0).response().type());
        assertEquals(0, result.problems().get(0).index());
    }

    @Test
    @DisplayName("민감한 FID와 이름은 문자열 출력과 JSON 직렬화에서 숨긴다")
    void parse_redactsResponse_sensitiveFieldsPresent() {
        // given
        var response = new KiwoomRealResponse("00", "secret-token", "private-account",
                Map.of("9201", "private-account", "unknown", "secret-token"));

        // when
        String printed = response.toString();
        String serialized = MAPPER.writeValueAsString(response);

        // then
        assertEquals("KiwoomRealResponse[REDACTED]", printed);
        assertEquals("{}", serialized);
    }
}
