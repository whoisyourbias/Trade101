package com.trade101;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.trade101.domain.tutor.content.CurriculumExpectations;
import com.trade101.domain.tutor.sandbox.Answer;
import com.trade101.domain.tutor.sandbox.Attempt;
import com.trade101.domain.tutor.sandbox.TutorialAttempts;
import com.trade101.domain.tutor.support.CurationPaths;
import com.trade101.domain.tutor.support.TutorialAssessmentFixtures;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.regex.Pattern;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.springframework.http.MediaType;
import org.springframework.web.client.RestClient;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.node.ObjectNode;

class TutorApiDocumentationTest extends TutorHttpSupport {
    private static final Pattern GRADING_MARKER =
            Pattern.compile("(?i)(?<![a-z0-9])(correct|incorrect|wrong|정답|오답)(?![a-z0-9])");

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
        JsonNode detailProperties = schemas.at("/TutorialDetailResponse/properties");
        String exampleId = detailProperties.at("/id/example").asString();
        String exampleTitle = detailProperties.at("/title/example").asString();
        assertThat(tutorContentCatalog.findTutorial(exampleId)).hasValueSatisfying(
                tutorial -> assertThat(tutorial.title()).isEqualTo(exampleTitle));
        assertThat(detailProperties.has("quiz")).isFalse();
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
        assertThat(schemas.at("/FinalFeedbackResponse/properties").has("reviewConcepts")).isTrue();
    }

    @Test
    @DisplayName("모든 활성 수업에서 퀴즈를 미제출하거나 통과점에 미달해도 실습 완료를 유지한다")
    void submit_keepsCompletion_quizBoundary() {
        // given
        RestClient client = authenticatedClient();
        String token = csrf(client);
        for (var row : CurriculumExpectations.LESSONS) {
            var tutorial = tutorContentCatalog.findTutorial(row.id()).orElseThrow();
            String base = "/api/me/tutor/tutorials/" + tutorial.id();
            var actions = TutorialAttempts.correct(tutorial);

            // when
            var detail = client.get().uri(base).retrieve().toEntity(String.class);
            assertThat(detail.getHeaders().getCacheControl()).isEqualTo("no-store");
            assertThat(detail.getBody()).doesNotContain("\"expected\"", "\"expectedAnswer\"", "\"solution\"",
                    "\"feedback\"", "\"quiz\"");
            assertNeutralOptionIds(json.readTree(detail.getBody()).get("data"));
            if (row.order() == 205 || row.order() == 301 || row.order() == 101) {
                checkSteps(client, token, base, actions);
            }
            var pending = submit(client, token, base + "/completions", Map.of("actions", actions));
            assertThat(pending.get("firstTryCorrectCount").asInt()).isEqualTo(actions.size());
            assertThat(pending.get("exhaustedCount").asInt()).isZero();
            assertThat(pending.get("quiz").toString()).doesNotContain("\"finalFeedback\"", "\"answerId\"", "\"explanation\"");
            for (int score : List.of(row.passScore(), row.passScore() - 1)) {
                var completed = submit(client, token, base + "/completions", Map.of("actions", actions));
                var path = "/api/me/tutor/tutorial-completions/" + completed.get("completionId").asLong() + "/quiz-attempt";
                var body = Map.of("answers", TutorialAssessmentFixtures.score(tutorial, score));
                var graded = submit(client, token, path, body);

                // then
                assertThat(graded.get("score").asInt()).isEqualTo(score);
                assertThat(graded.get("passed").asBoolean()).isEqualTo(score == row.passScore());
                assertThat(graded.at("/finalFeedback/source").asString()).isEqualTo("TEMPLATE");
                if (score < tutorial.quiz().questions().size()) {
                    assertThat(graded.at("/finalFeedback/reviewConcepts").size()).isPositive();
                }
                for (var result : graded.get("results")) {
                    assertThat(result.get("answerId").asString()).isNotBlank();
                    assertThat(result.get("explanation").asString()).isNotBlank();
                }
                assertThat(status(client, token, path, body)).isEqualTo(409);
            }
            assertThat(jdbc.queryForObject("""
                    SELECT COUNT(*) FROM tutorial_completions c LEFT JOIN quiz_attempts q
                    ON q.tutorial_completion_id = c.id WHERE c.member_id = ? AND c.tutorial_id = ?
                    """, Integer.class, memberId, row.id())).isEqualTo(3);
            assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM quiz_attempts WHERE tutorial_completion_id = ?",
                    Integer.class, pending.get("completionId").asLong())).isZero();
        }
    }

    @ParameterizedTest
    @CsvSource({
            "1-1, s7, choices, wrong-price",
            "1-1, s7, choices, price-wrong",
            "2-1, s1, targets, price-correct",
            "2-1, s1, targets, INCORRECT_price"
    })
    @DisplayName("보기와 선택 대상의 ID에 정오 표시가 붙으면 공개 응답 검사가 실패한다")
    void assertNeutralOptionIds_rejectsGradingMarkers_modifiedDetail(String code, String stepId,
            String field, String markedId) {
        // given
        var client = authenticatedClient();
        var detail = json.readTree(client.get().uri("/api/me/tutor/tutorials/tutorial-" + code)
                .retrieve().body(String.class)).get("data");
        var step = detail.get("steps").values().stream()
                .filter(item -> item.get("id").asString().equals(stepId)).findFirst().orElseThrow();
        var option = (ObjectNode) step.get("answerSpec").get(field).get(0);

        // when
        option.put("id", markedId);

        // then
        assertThatThrownBy(() -> assertNeutralOptionIds(detail))
                .isInstanceOf(AssertionError.class)
                .hasMessageContaining("tutorial-" + code).hasMessageContaining(stepId).hasMessageContaining(markedId);
    }

    private void assertNeutralOptionIds(JsonNode detail) {
        JsonNode steps = detail.get("steps");
        assertThat(steps.values()).isNotEmpty();
        for (JsonNode step : steps) {
            JsonNode spec = step.path("answerSpec");
            for (String field : List.of("choices", "targets")) {
                for (JsonNode option : spec.path(field)) {
                    assertThat(option.get("id").asString())
                            .as("%s %s %s 공개 ID", detail.get("id").asString(), step.get("id").asString(), field)
                            .isNotBlank().doesNotContainPattern(GRADING_MARKER);
                }
            }
        }
    }

    private void checkSteps(RestClient client, String token, String base, List<Attempt> log) {
        for (int i = 0; i < log.size(); i++) {
            var entry = submit(client, token, base + "/portfolio",
                    Map.of("actions", log.subList(0, i), "stepId", log.get(i).stepId())).get("portfolio");
            var checked = submit(client, token, base + "/checkpoints", Map.of("actions", log.subList(0, i + 1)));
            assertThat(checked.get("result").asString()).isEqualTo("CORRECT");
            if (log.get(i) instanceof Attempt.Submission) {
                assertThat(checked.get("portfolio")).isEqualTo(entry);
            }
            if (base.endsWith("1-1") && i == 3) {
                assertThat(entry.get("totalMarketValue").asLong()).isEqualTo(52500);
                assertThat(entry.get("totalAssets").asLong()).isEqualTo(102500);
                assertThat(entry.get("totalReturnRate").asDouble()).isEqualTo(5);
                assertThat(entry.at("/holdings/0/averagePrice").asLong()).isEqualTo(10000);
            }
        }
    }

    @Test
    @DisplayName("5-1에서 등락률 지문은 일봉의 방향을 밝히지 않고 제출한 뒤 두 판단의 근거를 공개한다")
    void submit_hidesCandleDirectionUntilGraded_chartQuiz() {
        // given
        var client = authenticatedClient();
        var token = csrf(client);
        var lesson = tutorContentCatalog.findTutorial("tutorial-5-1").orElseThrow();
        var answers = List.of(Map.of("questionId", lesson.quiz().questions().get(0).id(), "choiceId", "a"),
                Map.of("questionId", "q2", "choiceId", "d"));

        // when
        var completed = submit(client, token, "/api/me/tutor/tutorials/tutorial-5-1/completions",
                Map.of("actions", TutorialAttempts.correct(lesson)));
        var quiz = completed.get("quiz");
        var candle = quiz.at("/questions/0");
        var change = quiz.at("/questions/1");
        var path = "/api/me/tutor/tutorial-completions/" + completed.get("completionId").asLong() + "/quiz-attempt";
        var graded = submit(client, token, path, Map.of("answers", answers));

        // then
        assertThat(quiz.get("passScore").asInt()).isEqualTo(2);
        assertThat(quiz.get("questions").size()).isEqualTo(2);
        assertThat(quiz.toString()).doesNotContain("\"answerId\"", "\"explanation\"", "\"finalFeedback\"");
        assertThat(candle.get("question").asString()).contains("시가 9,500원", "종가 9,800원")
                .doesNotContain("양봉", "음봉");
        assertThat(change.get("question").asString()).contains("전일 종가 10,000원", "종가 9,800원", "−2%");
        assertThat(change.toString()).doesNotContain("양봉", "음봉");
        assertThat(graded.get("passed").asBoolean()).isTrue();
        assertThat(graded.at("/results/0/explanation").asString()).contains("종가", "시가", "높아", "양봉");
        assertThat(graded.at("/results/1/explanation").asString()).contains("전일 종가", "오늘 종가");
    }

    @Test
    @DisplayName("4-1에서 평가금액에 단위를 빠뜨리면 저장하지 않고 올바른 원 단위 답을 첫 시도로 판정한다")
    void check_preservesFirstAttempt_missingNumberUnit() {
        // given
        String base = "/api/me/tutor/tutorials/tutorial-4-1";
        var client = authenticatedClient();
        var token = csrf(client);
        var lesson = tutorContentCatalog.findTutorial("tutorial-4-1").orElseThrow();
        var correct = TutorialAttempts.correct(lesson);
        int index = correct.stream().map(Attempt::stepId).toList().indexOf("s7");
        assertThat(index).isNotNegative();
        var noUnit = Map.of("stepId", "s7", "answer", Map.of("type", "NUMBER", "value", 360000));
        var log = new ArrayList<Object>(correct.subList(0, index));
        log.add(noUnit);
        var invalid = Map.of("actions", log);

        // when
        JsonNode error = client.post().uri(base + "/checkpoints").contentType(MediaType.APPLICATION_JSON)
                .header("X-CSRF-TOKEN", token).body(json.writeValueAsString(invalid))
                .exchange((request, response) -> {
                    assertThat(response.getStatusCode().value()).isEqualTo(400);
                    return json.readTree(response.getBody()).get("error");
                });
        int completionStatus = status(client, token, base + "/completions", invalid);
        var corrected = submit(client, token, base + "/checkpoints", Map.of("actions", correct.subList(0, index + 1)));

        // then
        assertThat(error.get("code").asString()).isEqualTo("INVALID_INPUT");
        assertThat(error.get("message").asString()).isEqualTo("문항에 표시된 단위로 입력해 주세요.");
        assertThat(completionStatus).isEqualTo(400);
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM tutorial_completions WHERE member_id = ?",
                Integer.class, memberId)).isZero();
        assertThat(corrected.get("result").asString()).isEqualTo("CORRECT");
        assertThat(corrected.get("attempt").asInt()).isOne();
    }

    @Test
    @DisplayName("운영 2-5는 체결가를 미리 알리지 않고 비인증·토큰 누락·잘못된 입력을 거부한다")
    void check_rejectsInvalidRequests_orderLesson() {
        // given
        String base = "/api/me/tutor/tutorials/tutorial-2-5";
        var guest = RestClient.create("http://localhost:" + port);
        var client = authenticatedClient();
        var token = csrf(client);
        var lesson = tutorContentCatalog.findTutorial("tutorial-2-5").orElseThrow();
        var correct = TutorialAttempts.correct(lesson);

        // when
        int unauthorized = guest.get().uri(base).exchange((request, response) -> response.getStatusCode().value());
        var detail = json.readTree(client.get().uri(base).retrieve().body(String.class));
        int forbidden = client.post().uri(base + "/checkpoints").contentType(MediaType.APPLICATION_JSON)
                .body(json.writeValueAsString(Map.of("actions", correct)))
                .exchange((request, response) -> response.getStatusCode().value());

        // then
        assertThat(detail.at("/data/steps/1/instruction").asString()).doesNotContain("10,500", "10500");
        assertThat(unauthorized).isEqualTo(401);
        assertThat(forbidden).isEqualTo(403);
        for (var invalid : List.of(Map.of("type", "CHOICE"), Map.of("type", "CHOICE", "choiceId", "unknown"),
                Map.of("type", "CHOICE", "choiceId", "a", "value", 0))) {
            var last = Map.of("stepId", correct.get(2).stepId(), "answer", invalid);
            var body = Map.of("actions", List.of(correct.get(0), correct.get(1), last));
            assertThat(status(client, token, base + "/checkpoints", body)).isEqualTo(400);
        }
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM tutorial_completions WHERE member_id = ?",
                Integer.class, memberId)).isZero();
    }

    @ParameterizedTest(name = "{1} 정답과 판단 근거의 공개 시점")
    @CsvSource(delimiter = '|', value = {
            "0 | 10,600원 | 10,100원 지정가 | 11,000원",
            "1 | 10,500원 | 먼저 대기한 매수호가 | 10주가 체결",
            "2 | 5주 | 대기 중인 8주 | 3주가 계속 대기"
    })
    @DisplayName("운영 2-5는 첫 단서에 정답을 숨기고 첫 정답·재시도 정답·소진 시 근거를 설명한다")
    void check_protectsAnswers_orderQuestions(int index, String answer, String reason, String evidence) {
        // given
        String base = "/api/me/tutor/tutorials/tutorial-2-5";
        String path = base + "/checkpoints";
        var client = authenticatedClient();
        var token = csrf(client);
        var lesson = tutorContentCatalog.findTutorial("tutorial-2-5").orElseThrow();
        var correct = TutorialAttempts.correct(lesson);
        var right = (Attempt.Submission) correct.get(index);
        var wrong = CurationPaths.wrong(lesson.steps().get(index), right);
        var missing = new ArrayList<>(correct);
        missing.remove(index);
        var log = new ArrayList<>(correct.subList(0, index));

        // when
        int incomplete = status(client, token, base + "/completions", Map.of("actions", missing));
        log.add(right);
        var first = submit(client, token, path, Map.of("actions", log));
        log.set(index, wrong);
        var hint = submit(client, token, path, Map.of("actions", log));
        int interrupted = status(client, token, base + "/completions", Map.of("actions", log));
        log.add(right);
        var retry = submit(client, token, path, Map.of("actions", log));
        log.set(index + 1, wrong);
        var exhausted = submit(client, token, path, Map.of("actions", log));

        // then
        assertThat(incomplete).isEqualTo(400);
        assertThat(interrupted).isEqualTo(400);
        assertThat(first.get("result").asString()).isEqualTo("CORRECT");
        assertThat(first.get("attempt").asInt()).isOne();
        assertThat(hint.has("revealedAnswer")).isFalse();
        assertThat(hint.get("result").asString()).isEqualTo("INCORRECT");
        assertThat(hint.get("canRetry").asBoolean()).isTrue();
        String clue = hint.get("feedback").asString();
        assertThat(clue).isNotBlank().isNotEqualTo(exhausted.get("feedback").asString());
        String digits = answer.replaceAll("\\D", "");
        assertThat(clue.replaceAll("[,\\s]", "")).as("%s 첫 단서의 정답 %s 노출", right.stepId(), answer)
                .doesNotContainPattern("(?<!\\d)" + digits + "(?!\\d)");
        assertThat(retry.get("attempt").asInt()).isEqualTo(2);
        assertThat(retry.get("result").asString()).isEqualTo("CORRECT");
        assertThat(exhausted.get("result").asString()).isEqualTo("EXHAUSTED");
        assertThat(json.treeToValue(exhausted.get("revealedAnswer"), Answer.class)).isEqualTo(right.answer());
        assertThat(exhausted.get("portfolio")).isEqualTo(first.get("portfolio"));
        for (var result : List.of(first, retry, exhausted)) {
            assertThat(result.get("feedback").asString()).as("%s %s %d회차 해설",
                    right.stepId(), result.get("result").asString(), result.get("attempt").asInt())
                    .contains(answer, reason, evidence);
        }
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM tutorial_completions WHERE member_id = ?",
                Integer.class, memberId)).isZero();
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
}
