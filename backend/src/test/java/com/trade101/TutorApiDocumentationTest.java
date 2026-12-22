package com.trade101;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.reset;

import com.trade101.domain.tutor.content.PracticeCatalog;
import com.trade101.domain.tutor.content.TutorContentCatalog;
import com.trade101.domain.tutor.content.model.LearningArea;
import com.trade101.domain.tutor.content.model.StepType;
import com.trade101.domain.tutor.dto.QuizAnswerRequest;
import com.trade101.domain.tutor.repository.TutorialCompletionRepository;
import com.trade101.domain.tutor.repository.TutorialStepResultRepository;
import java.math.BigInteger;
import java.net.CookieManager;
import java.net.http.HttpClient;
import java.util.ArrayList;
import java.util.Map;
import java.util.UUID;
import org.springframework.http.MediaType;
import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.crypto.password.PasswordEncoder;
import java.util.List;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.context.annotation.Import;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import org.springframework.web.client.RestClient;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

@Import(TestcontainersConfiguration.class)
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT, properties = {
        "trade101.kiwoom.app-key=test-app-key",
        "trade101.kiwoom.secret-key=test-secret-key",
        "server.servlet.session.cookie.secure=false",
        "trade101.gms.api-key="
})
class TutorApiDocumentationTest {
    @LocalServerPort int port;
    @Autowired ObjectMapper json;
    @Autowired JdbcTemplate jdbc;
    @Autowired PasswordEncoder passwordEncoder;
    @MockitoSpyBean TutorContentCatalog tutorContentCatalog;
    @MockitoSpyBean TutorialCompletionRepository tutorialCompletionRepository;
    @MockitoSpyBean TutorialStepResultRepository tutorialStepResultRepository;
    private static final String HOME = "/api/me/tutor/home";
    private static final String COMPLETE = "/api/me/tutor/tutorials/tutorial-01/completions";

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
        for (String wrapper : List.of("CheckpointResponse", "StepPortfolioResponse")) {
            assertThat(schemas.at("/" + wrapper + "/properties/portfolio").toString()).contains("PortfolioResponse");
        }
        assertThat(schemas.at("/PortfolioResponse/properties/holdings/items").toString()).contains("HoldingResponse");
        assertThat(schemas.at("/PortfolioResponse/properties").propertyNames()).contains(
                "totalPurchaseAmount", "totalMarketValue", "totalUnrealizedPnl", "totalReturnRate", "realizedPnl", "totalAssets");
        assertThat(schemas.at("/HoldingResponse/properties").propertyNames()).contains(
                "purchaseAmount", "averagePrice", "marketValue", "unrealizedPnl", "returnRate", "weight");
        assertThat(schemas.at("/HoldingResponse/properties/weight/description").asString()).contains("현금", "%");
        assertThat(schemas.at("/PortfolioResponse/properties/realizedPnl/description").asString()).contains("누적", "원");
        assertThat(schemas.get("TutorialDetailResponse").get("properties").has("quiz")).isFalse();
        for (String field : List.of("expected", "solution", "feedback")) {
            assertThat(schemas.get("TutorialStepResponse").get("properties").has(field)).isFalse();
        }
        assertThat(schemas.at("/TutorialDetailResponse/properties/area").isMissingNode()).isFalse();
        assertThat(schemas.at("/TutorialStepResponse/properties").propertyNames())
                .contains("guided", "material", "answerSpec").doesNotContain("expectedAnswer");
        assertThat(schemas.at("/TutorActionRequest/properties").has("answer")).isTrue();
        assertThat(schemas.at("/CheckpointResponse/properties/revealedAnswer/description").asString())
                .contains("EXHAUSTED");
        assertThat(portfolio.get("description").asString())
                .contains("판정하지 않고 저장하지 않는 조회", "ACTION·ANSWER 단계가 없을 때만 빈 기록");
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

    @Test
    @DisplayName("실행 중인 Swagger는 완료·퀴즈 제출의 요청·응답·인증과 정답 공개 범위를 명시한다")
    void getApiDocs_describesCompletionAndQuiz_runningServer() {
        // given
        RestClient client = RestClient.create("http://localhost:" + port);

        // when
        JsonNode document = json.readTree(client.get().uri("/v3/api-docs").retrieve().body(String.class));

        // then
        JsonNode completion = document.at("/paths").get("/api/me/tutor/tutorials/{tutorialId}/completions").get("post");
        JsonNode attempt = document.at("/paths").get("/api/me/tutor/tutorial-completions/{completionId}/quiz-attempt").get("post");
        for (JsonNode operation : List.of(completion, attempt)) {
            assertThat(operation.get("security").toString()).contains("memberSession");
            assertThat(operation.get("parameters").toString()).contains("X-CSRF-TOKEN");
            assertThat(operation.at("/requestBody/required").asBoolean()).isTrue();
            for (String code : List.of("200", "400", "401", "403", "404")) {
                assertThat(operation.get("responses").has(code)).isTrue();
            }
        }
        assertThat(completion.get("parameters").toString()).contains("tutorialId");
        assertThat(completion.get("requestBody").toString()).contains("TutorActionsRequest");
        assertThat(completion.at("/responses/200").toString()).contains("CompletionResponse");
        assertThat(attempt.get("parameters").toString()).contains("completionId");
        assertThat(attempt.get("requestBody").toString()).contains("QuizAttemptRequest");
        assertThat(attempt.at("/responses/200").toString()).contains("QuizAttemptResponse");
        assertThat(attempt.at("/responses/409/description").asString()).contains("TUTOR_QUIZ_LOCKED");
        JsonNode schemas = document.at("/components/schemas");
        assertThat(schemas.at("/QuizAttemptRequest/required").toString()).contains("answers");
        assertThat(schemas.at("/QuizResponse/properties").has("finalFeedback")).isFalse();
        assertThat(schemas.at("/QuizQuestionResponse/properties").has("answerId")).isFalse();
        assertThat(schemas.at("/QuizQuestionResponse/properties").has("explanation")).isFalse();
        assertThat(schemas.at("/QuizResultResponse/properties").has("answerId")).isTrue();
        assertThat(schemas.at("/QuizResultResponse/properties").has("explanation")).isTrue();
        JsonNode reviewConcepts = schemas.at("/FinalFeedbackResponse/properties/reviewConcepts");
        assertThat(reviewConcepts.path("type").asString()).isEqualTo("array");
        assertRequiredProperties(resolve(document, reviewConcepts.path("items")), "id", "name");
    }

    @Test
    @DisplayName("실행 중인 서버에서 로그인·완료·퀴즈 제출·재제출 잠김의 전체 HTTP 흐름이 동작한다")
    void submit_completesAndGradesOnce_authenticatedHttpFlow() {
        // given
        var member = login();
        RestClient client = member.client();
        String token = member.token();
        var tutorial = tutorContentCatalog.findTutorial("tutorial-01").orElseThrow();
        var actions = tutorial.steps().stream().filter(step -> step.type() == StepType.ACTION)
                .map(step -> step.solution()).toList();
        var answers = new ArrayList<QuizAnswerRequest>();
        for (int index = 0; index < tutorial.quiz().questions().size(); index++) {
            var question = tutorial.quiz().questions().get(index);
            String choiceId = index == 0 ? question.answerId() : question.choices().stream()
                    .filter(choice -> !choice.id().equals(question.answerId())).findFirst().orElseThrow().id();
            answers.add(new QuizAnswerRequest(question.id(), choiceId));
        }

        // when
        String base = "/api/me/tutor/tutorials/tutorial-01/";
        var first = actions.subList(0, 1);
        var submitted = submit(client, token, base + "checkpoints", Map.of("actions", first)).get("portfolio");
        var entered = submit(client, token, base + "portfolio", Map.of("actions", first, "stepId", "s4")).get("portfolio");
        var completion = client.post().uri("/api/me/tutor/tutorials/tutorial-01/completions")
                .contentType(MediaType.APPLICATION_JSON).header("X-CSRF-TOKEN", token)
                .body(json.writeValueAsString(Map.of("actions", actions))).retrieve().toEntity(String.class);
        JsonNode completed = json.readTree(completion.getBody()).get("data");
        String path = "/api/me/tutor/tutorial-completions/" + completed.get("completionId").asLong() + "/quiz-attempt";
        var attempt = client.post().uri(path).contentType(MediaType.APPLICATION_JSON).header("X-CSRF-TOKEN", token)
                .body(json.writeValueAsString(Map.of("answers", answers))).retrieve().toEntity(String.class);
        int repeatedStatus = client.post().uri(path).contentType(MediaType.APPLICATION_JSON).header("X-CSRF-TOKEN", token)
                .body(json.writeValueAsString(Map.of("answers", answers)))
                .exchange((request, response) -> response.getStatusCode().value());

        // then
        assertThat(submitted.get("totalMarketValue").asLong()).isEqualTo(50000);
        assertThat(entered.get("totalMarketValue").asLong()).isEqualTo(51000);
        assertThat(entered.get("totalAssets").asLong()).isEqualTo(1001000);
        assertThat(entered.get("totalReturnRate").asDouble()).isEqualTo(2);
        assertThat(entered.at("/holdings/0/averagePrice").asLong()).isEqualTo(10000);
        assertThat(completion.getHeaders().getCacheControl()).isEqualTo("no-store");
        assertThat(completed.get("quiz").has("finalFeedback")).isFalse();
        for (JsonNode question : completed.at("/quiz/questions")) {
            assertThat(question.has("answerId")).isFalse();
            assertThat(question.has("explanation")).isFalse();
        }
        JsonNode graded = json.readTree(attempt.getBody()).get("data");
        assertThat(attempt.getHeaders().getCacheControl()).isEqualTo("no-store");
        assertThat(graded.get("score").asInt()).isEqualTo(1);
        assertThat(graded.get("passed").asBoolean()).isFalse();
        assertThat(graded.at("/finalFeedback/source").asString()).isEqualTo("TEMPLATE");
        JsonNode reviewConcepts = graded.at("/finalFeedback/reviewConcepts");
        assertThat(reviewConcepts.size()).isGreaterThan(0);
        for (JsonNode concept : reviewConcepts) {
            assertThat(concept.propertyNames()).containsExactlyInAnyOrder("id", "name");
        }
        assertThat(repeatedStatus).isEqualTo(409);
    }

    private record MemberClient(long id, RestClient client, String token) {
    }

    private MemberClient login() {
        String email = UUID.randomUUID() + "@test.example";
        String password = "Tutorial157-test!";
        jdbc.update("""
                INSERT INTO members (email_delivery, email_lookup, password_hash, email_verified_at)
                VALUES (?, ?, ?, CURRENT_TIMESTAMP(6))
                """, email, email, passwordEncoder.encode(password));
        RestClient client = RestClient.builder().baseUrl("http://localhost:" + port)
                .requestFactory(new JdkClientHttpRequestFactory(HttpClient.newBuilder()
                        .cookieHandler(new CookieManager()).build())).build();
        String token = csrf(client);
        client.post().uri("/api/auth/login").contentType(MediaType.APPLICATION_JSON)
                .header("X-CSRF-TOKEN", token).body(json.writeValueAsString(Map.of("email", email, "password", password)))
                .retrieve().toBodilessEntity();
        long id = jdbc.queryForObject("SELECT id FROM members WHERE email_lookup = ?", Long.class, email);
        return new MemberClient(id, client, csrf(client));
    }

    private String csrf(RestClient client) {
        return json.readTree(client.get().uri("/api/auth/csrf").retrieve().body(String.class)).at("/data/token").asString();
    }

    @Test
    @DisplayName("로그인한 회원이 큰 금액을 제출하고 같은 이력으로 재시도하면 1원 차이를 구분한다")
    void check_preservesPrecision_largeMarketValue() {
        // given
        var member = login();
        RestClient client = member.client();
        String token = member.token();
        doReturn(PracticeCatalog.load().findTutorial("pnlBig")).when(tutorContentCatalog).findTutorial("pnlBig");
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

    private JsonNode submit(RestClient client, String token, String path, Map<String, ?> body) {
        String response = client.post().uri(path).contentType(MediaType.APPLICATION_JSON)
                .header("X-CSRF-TOKEN", token).body(json.writeValueAsString(body)).retrieve().body(String.class);
        return json.readTree(response).get("data");
    }

    @Test
    @DisplayName("실행 중인 Swagger는 세션만으로 조회하는 홈의 영역과 수업, 오류 응답을 명시한다")
    void getApiDocs_describesTutorHome_runningServer() {
        // given
        RestClient client = RestClient.create("http://localhost:" + port);

        // when
        JsonNode document = json.readTree(client.get().uri("/v3/api-docs").retrieve().body(String.class));

        // then
        JsonNode operation = document.path("paths").path("/api/me/tutor/home").path("get");
        assertThat(operation.isObject()).isTrue();
        assertThat(operation.path("operationId").asString()).isEqualTo("getTutorHome");
        assertThat(operation.at("/security/0/memberSession").isArray()).isTrue();
        JsonNode scheme = document.at("/components/securitySchemes/memberSession");
        assertThat(scheme.path("name").asString()).isEqualTo("JSESSIONID");
        assertThat(scheme.path("in").asString()).isEqualTo("cookie");
        assertThat(operation.has("requestBody")).isFalse();
        assertThat(operation.path("parameters").size()).isZero();
        assertThat(operation.path("responses").propertyNames()).containsExactlyInAnyOrder("200", "401", "500");
        for (String status : List.of("200", "401", "500")) {
            JsonNode response = operation.path("responses").path(status);
            JsonNode cacheControl = response.at("/headers/Cache-Control");
            assertThat(cacheControl.path("required").asBoolean()).isTrue();
            assertThat(cacheControl.at("/schema/type").asString()).isEqualTo("string");
            assertThat(cacheControl.at("/schema/pattern").asString()).isEqualTo("(^|,\\s*)no-store(\\s*,|$)");
            JsonNode schema = resolve(document, response.at("/content/application~1json/schema"));
            assertRequiredProperties(schema, "success", "data", "error");
            JsonNode properties = schema.path("properties");
            assertThat(properties.at("/success/type").asString()).isEqualTo("boolean");
            JsonNode success = properties.at("/success/const");
            assertThat(success.isBoolean()).isTrue();
            assertThat(success.asBoolean()).isEqualTo(status.equals("200"));
            if (status.equals("200")) {
                assertThat(properties.at("/error/type").asString()).isEqualTo("null");
                assertHomeSchema(document, resolve(document, properties.get("data")));
            } else {
                String code = status.equals("401") ? "AUTH_REQUIRED" : "INTERNAL_ERROR";
                assertThat(response.path("description").asString()).contains(code);
                assertThat(properties.at("/data/type").asString()).isEqualTo("null");
                JsonNode error = resolve(document, properties.get("error"));
                assertRequiredProperties(error, "code", "message");
                assertThat(error.at("/properties/code/type").asString()).isEqualTo("string");
                assertThat(error.at("/properties/code/const").asString()).isEqualTo(code);
                assertThat(error.at("/properties/message/type").asString()).isEqualTo("string");
                assertThat(error.at("/properties/message/minLength").asInt()).isOne();
            }
        }
    }

    private void assertRequiredProperties(JsonNode schema, String... names) {
        assertThat(schema.path("properties").propertyNames()).containsExactlyInAnyOrder(names);
        assertThat(schema.path("required").values()).extracting(JsonNode::asString).containsExactlyInAnyOrder(names);
        assertThat(schema.path("additionalProperties").isBoolean()).isTrue();
        assertThat(schema.path("additionalProperties").asBoolean()).isFalse();
    }

    private void assertHomeSchema(JsonNode document, JsonNode home) {
        assertRequiredProperties(home, "areas");
        JsonNode areas = home.at("/properties/areas");
        assertThat(areas.path("minItems").asInt()).isEqualTo(5);
        assertThat(areas.path("maxItems").asInt()).isEqualTo(5);
        JsonNode areaSchema = resolve(document, areas.path("items"));
        assertAreaOrder(document, areas, areaSchema);
        assertRequiredProperties(areaSchema, "area", "tutorials");
        JsonNode area = areaSchema.path("properties");
        assertThat(area.at("/tutorials/type").asString()).isEqualTo("array");
        assertThat(area.at("/tutorials/minItems").asInt(0)).isZero();
        JsonNode lessonSchema = resolve(document, area.at("/tutorials/items"));
        assertRequiredProperties(lessonSchema,
                "id", "order", "title", "description", "concepts", "estimatedMinutes", "status");
        JsonNode lesson = lessonSchema.path("properties");
        assertThat(lesson.at("/id/maxLength").asInt()).isEqualTo(50);
        assertThat(lesson.at("/estimatedMinutes/type").asString()).isEqualTo("integer");
        assertThat(lesson.at("/estimatedMinutes/minimum").asInt()).isOne();
        assertThat(lesson.at("/status/enum").toString()).isEqualTo("[\"INCOMPLETE\",\"COMPLETED\"]");
        JsonNode conceptSchema = resolve(document, lesson.at("/concepts/items"));
        assertRequiredProperties(conceptSchema, "id", "name");
        JsonNode concept = conceptSchema.path("properties");
        for (JsonNode field : List.of(lesson.get("title"), lesson.get("description"), concept.get("name"))) {
            assertThat(field.path("minLength").asInt()).isOne();
            assertThat(field.path("pattern").asString()).isEqualTo("\\S");
        }
    }

    private void assertAreaOrder(JsonNode document, JsonNode areas, JsonNode areaSchema) {
        List<String> expectedOrder = List.of("BASIC", "ORDER", "SETTLEMENT", "PORTFOLIO", "CHART");
        assertThat(areaSchema.at("/properties/area/enum").values()).extracting(JsonNode::asString)
                .containsExactlyElementsOf(expectedOrder);
        JsonNode positions = areas.path("prefixItems");
        assertThat(positions.size()).isEqualTo(expectedOrder.size());
        for (int index = 0; index < expectedOrder.size(); index++) {
            JsonNode position = positions.get(index);
            assertThat(resolve(document, position.at("/allOf/0"))).isEqualTo(areaSchema);
            JsonNode fixedArea = position.at("/properties/area");
            assertThat(fixedArea.path("type").asString()).isEqualTo("string");
            assertThat(fixedArea.path("const").asString()).isEqualTo(expectedOrder.get(index));
        }
    }

    private JsonNode resolve(JsonNode document, JsonNode schema) {
        return schema.has("$ref") ? document.at(schema.get("$ref").asString().substring(1)) : schema;
    }

    @Test
    @DisplayName("각 회원의 홈은 완료 직후 갱신되고 퀴즈 미제출·불통과·통과와 재수강으로 달라지지 않는다")
    void getTutorHome_reflectsOnlyOwnCompletions_twoMembers() {
        // given
        var first = login();
        var other = login();
        assertHome(first);
        assertHome(other);

        // when
        long original = complete(first, "tutorial-01");
        assertHome(first, "tutorial-01");
        assertThat(grade(first, original, false).path("passed").asBoolean()).isFalse();
        assertHome(first, "tutorial-01");
        long repeated = complete(first, "tutorial-01");
        assertThat(grade(first, repeated, true).path("passed").asBoolean()).isTrue();
        assertHome(first, "tutorial-01");
        complete(first, "tutorial-03");

        // then
        assertThat(repeated).isNotEqualTo(original);
        assertHome(first, "tutorial-01", "tutorial-03");
        assertHome(other);
    }

    @Test
    @DisplayName("인증 전과 기존 세션을 무효화한 뒤에는 홈과 완료가 차단되고 새 이력이 없다")
    void getTutorHome_rejectsRequest_invalidSession() {
        // given
        var anonymous = RestClient.create("http://localhost:" + port);
        var member = login();

        // when
        assertError(anonymous.get().uri(HOME), 401, "AUTH_REQUIRED");
        assertError(anonymous.post().uri(COMPLETE).body("{}"), 401, "AUTH_REQUIRED");
        assertError(member.client().post().uri(COMPLETE).contentType(MediaType.APPLICATION_JSON)
                .body(actions("tutorial-01")), 403, "CSRF_INVALID");
        jdbc.update("UPDATE members SET auth_version = auth_version + 1 WHERE id = ?", member.id());

        // then
        assertError(member.client().get().uri(HOME), 401, "AUTH_REQUIRED");
        assertError(completionRequest(member), 401, "AUTH_REQUIRED");
        assertThat(completionCount(member)).isZero();
    }

    @Test
    @DisplayName("홈 이력 조회 오류는 500이며 복구 후 기존 완료가 다시 보인다")
    void getTutorHome_restoresStatus_lookupFailure() {
        // given
        var member = login();
        complete(member, "tutorial-01");
        doThrow(new IllegalStateException("lookup failure")).when(tutorialCompletionRepository)
                .findCompletedTutorialIds(member.id());

        // when
        assertError(member.client().get().uri(HOME), 500, "INTERNAL_ERROR");
        reset(tutorialCompletionRepository);

        // then
        assertHome(member, "tutorial-01");
    }

    private void assertHome(MemberClient member, String... completedIds) {
        var response = member.client().get().uri(HOME).retrieve().toEntity(String.class);
        assertThat(response.getStatusCode().value()).isEqualTo(200);
        assertThat(response.getHeaders().getCacheControl()).contains("no-store");
        var body = json.readTree(response.getBody());
        assertThat(body.path("success").asBoolean()).isTrue();
        assertThat(body.path("error").isNull()).isTrue();
        var areas = body.at("/data/areas");
        assertThat(areas.size()).isEqualTo(5);
        var completed = new ArrayList<String>();
        var incomplete = new ArrayList<String>();
        for (LearningArea area : LearningArea.values()) {
            var section = areas.get(area.ordinal());
            assertThat(section.path("area").asString()).isEqualTo(area.name());
            var tutorials = section.path("tutorials");
            var expected = tutorContentCatalog.tutorialsInOrder().stream().filter(item -> item.area() == area).toList();
            assertThat(tutorials.isArray()).isTrue();
            assertThat(tutorials.size()).isEqualTo(expected.size());
            for (int index = 0; index < expected.size(); index++) {
                var lesson = expected.get(index);
                var actual = tutorials.get(index);
                assertThat(actual.path("id").asString()).isEqualTo(lesson.id());
                assertThat(actual.path("order").asInt()).isEqualTo(lesson.order());
                assertThat(actual.path("title").asString()).isEqualTo(lesson.title());
                assertThat(actual.path("description").asString()).isEqualTo(lesson.description());
                assertThat(actual.path("estimatedMinutes").asInt()).isEqualTo(lesson.estimatedMinutes());
                var concepts = lesson.concepts().stream().map(id -> Map.of(
                        "id", id, "name", tutorContentCatalog.findConcept(id).orElseThrow().name())).toList();
                JsonNode expectedConcepts = json.valueToTree(concepts);
                assertThat(actual.path("concepts")).isEqualTo(expectedConcepts);
                String status = actual.path("status").asString();
                assertThat(status).isIn("COMPLETED", "INCOMPLETE");
                if (lesson.id().matches("tutorial-0[123]")) {
                    (status.equals("COMPLETED") ? completed : incomplete).add(lesson.id());
                } else {
                    assertThat(status).isEqualTo("INCOMPLETE");
                }
            }
        }
        assertThat(completed).containsExactly(completedIds);
        assertThat(incomplete).containsExactlyElementsOf(List.of("tutorial-01", "tutorial-03", "tutorial-02")
                .stream().filter(id -> !completed.contains(id)).toList());
    }

    private String actions(String tutorialId) {
        var lesson = tutorContentCatalog.findTutorial(tutorialId).orElseThrow();
        return json.writeValueAsString(Map.of("actions", lesson.steps().stream()
                .filter(step -> step.type() == StepType.ACTION).map(step -> step.solution()).toList()));
    }

    private long complete(MemberClient member, String tutorialId) {
        var result = member.client().post().uri("/api/me/tutor/tutorials/{id}/completions", tutorialId)
                .contentType(MediaType.APPLICATION_JSON).header("X-CSRF-TOKEN", member.token())
                .body(actions(tutorialId)).retrieve().toEntity(String.class);
        assertThat(result.getHeaders().getCacheControl()).contains("no-store");
        return json.readTree(result.getBody()).at("/data/completionId").asLong();
    }

    private JsonNode grade(MemberClient member, long completionId, boolean correct) {
        var questions = tutorContentCatalog.findTutorial("tutorial-01").orElseThrow().quiz().questions();
        var answers = questions.stream().map(question -> {
            String choice = correct ? question.answerId() : question.choices().stream()
                    .filter(option -> !option.id().equals(question.answerId())).findFirst().orElseThrow().id();
            return new QuizAnswerRequest(question.id(), choice);
        }).toList();
        return submit(member.client(), member.token(), "/api/me/tutor/tutorial-completions/" + completionId
                + "/quiz-attempt", Map.of("answers", answers));
    }

    private RestClient.RequestHeadersSpec<?> completionRequest(MemberClient member) {
        return member.client().post().uri(COMPLETE).contentType(MediaType.APPLICATION_JSON)
                .header("X-CSRF-TOKEN", member.token()).body(actions("tutorial-01"));
    }

    private void assertError(RestClient.RequestHeadersSpec<?> request, int status, String code) {
        request.exchange((sent, response) -> {
            assertThat(response.getStatusCode().value()).isEqualTo(status);
            assertThat(response.getHeaders().getCacheControl()).contains("no-store");
            var body = json.readTree(response.getBody());
            assertThat(body.path("success").asBoolean()).isFalse();
            assertThat(body.path("data").isNull()).isTrue();
            assertThat(body.at("/error/code").asString()).isEqualTo(code);
            assertThat(body.at("/error/message").isString()).isTrue();
            assertThat(body.at("/error/message").asString()).isNotEmpty();
            return null;
        });
    }

    private int completionCount(MemberClient member) {
        return jdbc.queryForObject("SELECT COUNT(*) FROM tutorial_completions WHERE member_id = ?",
                Integer.class, member.id());
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    @DisplayName("중단하거나 상세 저장이 실패해도 홈 상태가 유지되고 재시도한 회차만 추가된다")
    void complete_preservesHome_stepSaveFailure(boolean repeated) {
        // given
        var member = login();
        if (repeated) {
            complete(member, "tutorial-01");
        }
        String[] previous = repeated ? new String[] {"tutorial-01"} : new String[0];
        int before = completionCount(member);
        assertHome(member, previous);
        var lesson = tutorContentCatalog.findTutorial("tutorial-01").orElseThrow();
        var first = lesson.steps().stream().filter(step -> step.type() == StepType.ACTION).findFirst().orElseThrow();
        submit(member.client(), member.token(), "/api/me/tutor/tutorials/tutorial-01/checkpoints",
                Map.of("actions", List.of(first.solution())));
        assertHome(member, previous);
        assertThat(completionCount(member)).isEqualTo(before);
        doAnswer(invocation -> {
            invocation.callRealMethod();
            throw new IllegalStateException("step save failure");
        }).doCallRealMethod().when(tutorialStepResultRepository).saveAll(anyLong(), anyList());

        // when
        assertError(completionRequest(member), 500, "INTERNAL_ERROR");
        assertThat(completionCount(member)).isEqualTo(before);
        assertHome(member, previous);
        long retry = complete(member, "tutorial-01");

        // then
        assertThat(completionCount(member)).isEqualTo(before + 1);
        assertThat(stepCount(retry)).isEqualTo(2);
        assertHome(member, "tutorial-01");
    }

    @Test
    @DisplayName("목록에서 빠진 수업과 과거 합계만 있는 회차는 보존하고 재수강에만 상세 결과를 저장한다")
    void complete_addsStepsOnlyToNewCompletion_legacyHistory() {
        // given
        var member = login();
        String insert = """
                INSERT INTO tutorial_completions
                    (member_id, tutorial_id, first_try_correct_count, exhausted_count, completed_at)
                VALUES (?, ?, 2, 0, NOW())
                """;
        jdbc.update(insert, member.id(), "removed");
        assertHome(member);
        jdbc.update(insert, member.id(), "tutorial-01");
        long legacyId = jdbc.queryForObject("""
                SELECT id FROM tutorial_completions WHERE tutorial_id = 'tutorial-01' AND member_id = ?
                """, Long.class, member.id());
        assertHome(member, "tutorial-01");

        // when
        long newId = complete(member, "tutorial-01");

        // then
        assertThat(completionCount(member)).isEqualTo(3);
        assertThat(newId).isNotEqualTo(legacyId);
        assertThat(stepCount(legacyId)).isZero();
        assertThat(stepCount(newId)).isEqualTo(2);
        assertHome(member, "tutorial-01");
    }

    private int stepCount(long completionId) {
        return jdbc.queryForObject("SELECT COUNT(*) FROM tutorial_step_results WHERE tutorial_completion_id = ?",
                Integer.class, completionId);
    }
}
