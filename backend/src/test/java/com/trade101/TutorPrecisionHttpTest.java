package com.trade101;

import static org.assertj.core.api.Assertions.assertThat;

import java.math.BigInteger;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.web.client.RestClient;
import tools.jackson.databind.JsonNode;

@Import(TutorIntegrationTest.CatalogConfig.class)
class TutorPrecisionHttpTest extends TutorHttpSupport {
    @Test
    @DisplayName("로그인한 회원이 큰 금액을 제출하고 같은 이력으로 재시도하면 1원 차이를 구분한다")
    void check_preservesPrecision_largeMarketValue() {
        // given
        RestClient client = authenticatedClient();
        String token = csrf(client);
        String base = "/api/me/tutor/tutorials/pnlBig/";
        var buy = tutorContentCatalog.findTutorial("pnlBig").orElseThrow().steps().get(0).solution();
        var amount = new BigInteger("18446744073709551614");
        var right = Map.of("stepId", "value", "answer", Map.of("type", "NUMBER", "value", amount, "unit", "원"));
        var wrong = Map.of("stepId", "value", "answer", Map.of("type", "NUMBER",
                "value", amount.add(BigInteger.ONE), "unit", "원"));
        var wrongBody = Map.of("actions", List.of(buy, wrong));

        // when
        var entry = submit(client, token, base + "portfolio", Map.of("stepId", "value", "actions", List.of(buy)));
        var correct = submit(client, token, base + "checkpoints", Map.of("actions", List.of(buy, right)));
        var repeated = submit(client, token, base + "checkpoints", Map.of("actions", List.of(buy, right)));
        var first = submit(client, token, base + "checkpoints", wrongBody);
        var retry = submit(client, token, base + "checkpoints", wrongBody);
        var blocked = client.post().uri(base + "portfolio").contentType(MediaType.APPLICATION_JSON)
                .header("X-CSRF-TOKEN", token)
                .body(json.writeValueAsString(Map.of("stepId", "next", "actions", List.of(buy, wrong))))
                .exchange((request, response) -> {
                    assertThat(response.getStatusCode().value()).isEqualTo(400);
                    return json.readTree(response.getBody()).at("/error/code").asString();
                });
        var exhausted = submit(client, token, base + "checkpoints", Map.of("actions", List.of(buy, wrong, wrong)));
        var after = submit(client, token, base + "portfolio", Map.of("stepId", "next", "actions", List.of(buy, right)));

        var afterExhaustion = submit(client, token, base + "portfolio",
                Map.of("stepId", "next", "actions", List.of(buy, wrong, wrong)));

        // then
        assertThat(blocked).isEqualTo("TUTOR_ACTION_LOG_INVALID");
        assertThat(afterExhaustion.get("portfolio")).isEqualTo(entry.get("portfolio"));
        assertThat(entry.at("/portfolio/holdings/0/marketValue").toString()).isEqualTo(amount.toString());
        assertThat(correct.get("result").asString()).isEqualTo("CORRECT");
        assertThat(correct.get("attempt").asInt()).isOne();
        assertThat(repeated).isEqualTo(correct);
        assertThat(first.get("result").asString()).isEqualTo("INCORRECT");
        assertThat(first.get("attempt").asInt()).isOne();
        assertThat(first.has("revealedAnswer")).isFalse();
        assertThat(retry).isEqualTo(first);
        assertThat(exhausted.get("attempt").asInt()).isEqualTo(2);
        assertThat(exhausted.get("result").asString()).isEqualTo("EXHAUSTED");
        for (JsonNode response : List.of(correct, first, exhausted)) {
            assertThat(response.get("portfolio")).isEqualTo(entry.get("portfolio"));
        }
        assertThat(exhausted.at("/revealedAnswer/value").toString()).isEqualTo(amount.toString());
        assertThat(after.get("portfolio")).isEqualTo(entry.get("portfolio"));
    }
}
