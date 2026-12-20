package com.trade101;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.context.annotation.Import;
import org.springframework.web.client.RestClient;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

@Import(TestcontainersConfiguration.class)
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT, properties = {
        "trade101.kiwoom.app-key=test-app-key",
        "trade101.kiwoom.secret-key=test-secret-key",
        "trade101.gms.api-key="
})
class TutorApiDocumentationTest {
    @LocalServerPort int port;
    @Autowired ObjectMapper json;

    @Test
    @DisplayName("실행 중인 서버의 Swagger는 상세·체크포인트·단계 진입 잔고의 요청·응답과 인증을 명시한다")
    void getApiDocs_describesTutorContract_runningServer() {
        // given
        RestClient client = RestClient.create("http://localhost:" + port);

        // when
        JsonNode document = json.readTree(client.get().uri("/v3/api-docs").retrieve().body(String.class));

        // then
        String base = "/api/me/tutor/tutorials/{tutorialId}";
        JsonNode detail = document.get("paths").get(base).get("get");
        JsonNode checkpoint = document.get("paths").get(base + "/checkpoints").get("post");
        JsonNode portfolio = document.get("paths").get(base + "/portfolio").get("post");
        for (JsonNode operation : List.of(detail, checkpoint, portfolio)) {
            assertThat(operation.get("security").toString()).contains("memberSession");
            assertThat(operation.get("responses").has("200")).isTrue();
            assertThat(operation.get("responses").has("401")).isTrue();
            assertThat(operation.get("responses").has("404")).isTrue();
            assertThat(operation.get("parameters").toString()).contains("tutorialId");
        }
        assertThat(detail.get("responses").get("200").toString()).contains("TutorialDetailResponse");
        assertThat(checkpoint.get("responses").get("200").toString()).contains("CheckpointResponse");
        assertThat(checkpoint.get("requestBody").get("required").asBoolean()).isTrue();
        assertThat(checkpoint.get("requestBody").toString()).contains("TutorActionsRequest");
        assertThat(checkpoint.get("parameters").toString()).contains("X-CSRF-TOKEN");
        assertThat(checkpoint.get("responses").has("400")).isTrue();
        assertThat(checkpoint.get("responses").has("403")).isTrue();
        JsonNode schemas = document.at("/components/schemas");
        assertThat(schemas.get("TutorActionsRequest").get("required").toString()).contains("actions");
        assertThat(schemas.get("PortfolioResponse").at("/properties/cash/description").asString()).contains("예약 현금을 포함");
        assertThat(schemas.get("TutorialDetailResponse").get("properties").has("quiz")).isFalse();
        for (String field : List.of("expected", "solution", "feedback")) {
            assertThat(schemas.get("TutorialStepResponse").get("properties").has(field)).isFalse();
        }
        assertThat(portfolio.get("description").asString())
                .contains("판정하지 않고 저장하지 않는 조회", "ACTION 단계가 없을 때만 빈 기록");
        assertThat(portfolio.get("requestBody").get("required").asBoolean()).isTrue();
        assertThat(portfolio.get("requestBody").toString()).contains("StepPortfolioRequest");
        assertThat(portfolio.get("responses").get("200").toString()).contains("StepPortfolioResponse");
        assertThat(portfolio.get("parameters").toString()).contains("X-CSRF-TOKEN");
        assertThat(portfolio.get("responses").has("400")).isTrue();
        assertThat(portfolio.get("responses").has("403")).isTrue();
        assertThat(schemas.get("StepPortfolioRequest").get("required").toString()).contains("stepId", "actions");
        assertThat(schemas.get("StepPortfolioRequest").at("/properties/stepId/minLength").asInt()).isEqualTo(1);
        assertThat(document.at("/components/securitySchemes/memberSession/name").asString()).isEqualTo("JSESSIONID");
    }
}
