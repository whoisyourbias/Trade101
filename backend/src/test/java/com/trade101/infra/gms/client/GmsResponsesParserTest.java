package com.trade101.infra.gms.client;

import static org.assertj.core.api.Assertions.assertThat;

import java.nio.charset.StandardCharsets;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.json.JsonMapper;

class GmsResponsesParserTest {

    private final GmsResponsesParser parser = new GmsResponsesParser(JsonMapper.builder().build());

    @Test
    @DisplayName("메시지의 output_text 여러 개를 순서대로 이어 붙이고 다른 항목은 무시한다")
    void parse_joinsOutputTexts_completedResponseWithMixedItems() {
        // given
        byte[] body = bytes("""
                {"status":"completed","output":[
                  {"type":"reasoning","summary":[{"type":"summary_text","text":"무시"}]},
                  {"type":"message","content":[
                    {"type":"output_text","text":"거래량은 "},
                    {"type":"refusal","refusal":"무시"},
                    {"type":"output_text","text":"거래된 주식 수다."}
                  ]}
                ]}
                """);

        // when
        var text = parser.parse(body);

        // then
        assertThat(text).contains("거래량은 거래된 주식 수다.");
    }

    @Test
    @DisplayName("완료 상태가 아니면 텍스트가 있어도 결과를 돌려주지 않는다")
    void parse_returnsEmpty_incompleteStatus() {
        // given
        byte[] body = bytes("""
                {"status":"incomplete","output":[{"type":"message","content":[{"type":"output_text","text":"부분"}]}]}
                """);

        // when
        var text = parser.parse(body);

        // then
        assertThat(text).isEmpty();
    }

    @Test
    @DisplayName("거절 콘텐츠만 있으면 결과를 돌려주지 않는다")
    void parse_returnsEmpty_refusalOnly() {
        // given
        byte[] body = bytes("""
                {"status":"completed","output":[{"type":"message","content":[{"type":"refusal","refusal":"no"}]}]}
                """);

        // when
        var text = parser.parse(body);

        // then
        assertThat(text).isEmpty();
    }

    @Test
    @DisplayName("JSON이 아니거나 output이 없으면 결과를 돌려주지 않는다")
    void parse_returnsEmpty_malformedBody() {
        // given
        byte[] notJson = bytes("<html>bad gateway</html>");
        byte[] noOutput = bytes("{\"status\":\"completed\"}");

        // when
        var first = parser.parse(notJson);
        var second = parser.parse(noOutput);

        // then
        assertThat(first).isEmpty();
        assertThat(second).isEmpty();
    }

    private static byte[] bytes(String value) {
        return value.getBytes(StandardCharsets.UTF_8);
    }
}
