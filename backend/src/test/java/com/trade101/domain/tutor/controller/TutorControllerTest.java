package com.trade101.domain.tutor.controller;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.authentication;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.trade101.domain.member.service.MemberSessionService.Identity;
import com.trade101.domain.member.service.MemberSessionService;
import com.trade101.domain.tutor.content.PracticeCatalog;
import com.trade101.domain.tutor.content.TutorContentCatalog;
import com.trade101.domain.tutor.content.model.Tutorial;
import com.trade101.domain.tutor.entity.QuizAttempt;
import com.trade101.domain.tutor.entity.TutorialCompletion;
import com.trade101.domain.tutor.repository.QuizAttemptRepository;
import com.trade101.domain.tutor.repository.TutorialCompletionRepository;
import com.trade101.domain.tutor.repository.TutorialStepResultRepository;
import com.trade101.domain.tutor.service.TutorQuizService;
import com.trade101.domain.tutor.service.TutorialProgressService;
import com.trade101.domain.tutor.support.TutorContentFixtures;
import com.trade101.global.config.SecurityConfig;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import org.hamcrest.Matchers;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.context.annotation.Import;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.config.annotation.web.configuration.EnableWebSecurity;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.request.RequestPostProcessor;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

@WebMvcTest(TutorController.class)
@Import({SecurityConfig.class, TutorialProgressService.class, TutorQuizService.class,
        TutorControllerTest.SecurityTestConfig.class})
class TutorControllerTest {
    @TestConfiguration
    @EnableWebSecurity
    static class SecurityTestConfig {
    }

    @Autowired MockMvc mvc;
    @Autowired ObjectMapper json;
    @MockitoBean MemberSessionService memberSessionService;
    @MockitoBean TutorContentCatalog tutorContentCatalog;
    @MockitoBean TutorialCompletionRepository tutorialCompletionRepository;
    @MockitoBean TutorialStepResultRepository tutorialStepResultRepository;
    @MockitoBean QuizAttemptRepository quizAttemptRepository;
    private final Identity identity = new Identity(7, 1, "session");
    private static final String BASE = "/api/me/tutor/tutorials/";
    private static final String ACTIONS = """
            {"actions":[{"stepId":"s1","action":"BUY","symbol":"AAA","orderType":"MARKET","quantity":1}]}
            """;

    private static final String FINISHED = """
            {"actions":[
              {"stepId":"s1","action":"BUY","symbol":"AAA","orderType":"MARKET","quantity":1},
              {"stepId":"s2","action":"SELL","symbol":"AAA","orderType":"MARKET","quantity":1}
            ]}
            """;

    @BeforeEach
    void setUp() {
        when(memberSessionService.touch(identity)).thenReturn(true);
        Tutorial tutorial = TutorContentFixtures.tutorial().build();
        when(tutorContentCatalog.findTutorial(tutorial.id())).thenReturn(Optional.of(tutorial));
    }

    @Test
    @DisplayName("상세 응답은 공개 필드만 포함하고 캐시하지 않는다")
    void getTutorial_returnsPublicFields_authenticatedMember() throws Exception {
        // given
        String path = BASE + "tutorial-test";

        // when
        var result = mvc.perform(get(path).with(member()));

        // then
        var response = result.andExpect(status().isOk()).andExpect(header().string("Cache-Control", "no-store"))
                .andExpect(jsonPath("$.data.id").value("tutorial-test")).andReturn();
        JsonNode data = json.readTree(response.getResponse().getContentAsString()).get("data");
        assertThat(data.has("quiz")).isFalse();
        for (JsonNode step : data.get("steps")) {
            for (String key : List.of("expected", "solution", "feedback", "quiz")) {
                assertThat(step.has(key)).isFalse();
            }
        }
    }

    @Test
    @DisplayName("상세 비회원 요청은 인증 오류다")
    void getTutorial_rejectsRequest_anonymousMember() throws Exception {
        // given
        String path = BASE + "tutorial-test";

        // when
        var result = mvc.perform(get(path));

        // then
        result.andExpect(status().isUnauthorized()).andExpect(jsonPath("$.error.code").value("AUTH_REQUIRED"));
        verifyNoInteractions(tutorContentCatalog);
    }

    @Test
    @DisplayName("체크포인트 비회원 요청과 CSRF 없는 요청은 거절한다")
    void check_rejectsRequest_missingAuthenticationOrCsrf() throws Exception {
        // given
        String path = BASE + "tutorial-test/checkpoints";

        // when
        var anonymous = mvc.perform(post(path).contentType("application/json").content(ACTIONS));
        var noCsrf = mvc.perform(post(path).with(member()).contentType("application/json").content(ACTIONS));

        // then
        anonymous.andExpect(status().isUnauthorized()).andExpect(jsonPath("$.error.code").value("AUTH_REQUIRED"));
        noCsrf.andExpect(status().isForbidden()).andExpect(jsonPath("$.error.code").value("CSRF_INVALID"));
        verifyNoInteractions(tutorContentCatalog);
    }

    @Test
    @DisplayName("인증한 체크포인트는 판정과 잔고를 반환하고 캐시하지 않는다")
    void check_returnsOutcome_authenticatedMember() throws Exception {
        // given
        String path = BASE + "tutorial-test/checkpoints";

        // when
        var result = mvc.perform(post(path).with(member()).with(csrf().asHeader())
                .contentType("application/json").content(ACTIONS));

        // then
        result.andExpect(status().isOk()).andExpect(header().string("Cache-Control", "no-store"))
                .andExpect(jsonPath("$.data.result").value("CORRECT"))
                .andExpect(jsonPath("$.data.portfolio.cash").value(90_000))
                .andExpect(jsonPath("$.data.portfolio.holdings[0].purchaseAmount").value(10000))
                .andExpect(jsonPath("$.data.portfolio.holdings[0].averagePrice").value(10000))
                .andExpect(jsonPath("$.data.portfolio.holdings[0].marketValue").value(10000))
                .andExpect(jsonPath("$.data.portfolio.holdings[0].weight").value(100))
                .andExpect(jsonPath("$.data.portfolio.totalAssets").value(100000))
                .andExpect(jsonPath("$.data.portfolio.realizedPnl").value(0))
                .andExpect(jsonPath("$.data.canRetry").value(false));
    }

    @ParameterizedTest
    @ValueSource(strings = {"{\"actions\":[]}", "{\"actions\":[null]}",
            "{\"actions\":[{\"stepId\":\"s2\",\"action\":\"HOLD\"}]}",
            "{\"actions\":[{\"stepId\":\"s1\",\"action\":\"BUY\"}]}"})
    @DisplayName("빈 기록과 순서·행동 필드 위반은 진행 기록 오류다")
    void check_returnsActionLogInvalid_invalidLog(String body) throws Exception {
        // given
        String path = BASE + "tutorial-test/checkpoints";

        // when
        var result = mvc.perform(post(path).with(member()).with(csrf().asHeader())
                .contentType("application/json").content(body));

        // then
        result.andExpect(status().isBadRequest()).andExpect(header().string("Cache-Control", "no-store"))
                .andExpect(jsonPath("$.error.code").value("TUTOR_ACTION_LOG_INVALID"));
    }

    @ParameterizedTest
    @ValueSource(strings = {"{}", "{\"actions\":null}", "{\"actions\":[{\"stepId\":\"s1\",\"action\":\"UNKNOWN\"}]}",
            "{\"actions\":[{\"stepId\":\"s1\",\"action\":\"BUY\",\"orderType\":\"UNKNOWN\"}]}"})
    @DisplayName("누락한 actions와 잘못된 enum은 입력 오류다")
    void check_returnsInvalidInput_malformedRequest(String body) throws Exception {
        // given
        String path = BASE + "tutorial-test/checkpoints";

        // when
        var result = mvc.perform(post(path).with(member()).with(csrf().asHeader())
                .contentType("application/json").content(body));

        // then
        result.andExpect(status().isBadRequest()).andExpect(header().string("Cache-Control", "no-store"))
                .andExpect(jsonPath("$.error.code").value("INVALID_INPUT"));
    }

    @Test
    @DisplayName("없는 튜토리얼의 상세와 체크포인트는 NOT_FOUND다")
    void getTutorialAndCheck_returnNotFound_tutorialMissing() throws Exception {
        // given
        String path = BASE + "missing";

        // when
        var detail = mvc.perform(get(path).with(member()));
        var checkpoint = mvc.perform(post(path + "/checkpoints").with(member()).with(csrf().asHeader())
                .contentType("application/json").content(ACTIONS));

        // then
        detail.andExpect(status().isNotFound()).andExpect(jsonPath("$.error.code").value("NOT_FOUND"));
        checkpoint.andExpect(status().isNotFound()).andExpect(jsonPath("$.error.code").value("NOT_FOUND"));
    }

    @Test
    @DisplayName("단계 진입 잔고도 로그인과 CSRF 토큰이 필요하다")
    void getStepPortfolio_rejectsRequest_missingAuthenticationOrCsrf() throws Exception {
        // given
        String path = BASE + "tutorial-test/portfolio";
        String body = "{\"stepId\":\"s1\",\"actions\":[]}";

        // when
        var anonymous = mvc.perform(post(path).contentType("application/json").content(body));
        var noCsrf = mvc.perform(post(path).with(member()).contentType("application/json").content(body));

        // then
        anonymous.andExpect(status().isUnauthorized()).andExpect(jsonPath("$.error.code").value("AUTH_REQUIRED"));
        noCsrf.andExpect(status().isForbidden()).andExpect(jsonPath("$.error.code").value("CSRF_INVALID"));
        verifyNoInteractions(tutorContentCatalog);
    }

    @Test
    @DisplayName("첫 실습 단계 앞의 빈 기록은 초기 잔고를 반환하고 캐시하지 않는다")
    void getStepPortfolio_returnsInitialPortfolio_emptyLogBeforeFirstAction() throws Exception {
        // given
        String body = "{\"stepId\":\"s1\",\"actions\":[]}";

        // when
        var result = mvc.perform(post(BASE + "tutorial-test/portfolio").with(member()).with(csrf().asHeader())
                .contentType("application/json").content(body));

        // then
        result.andExpect(status().isOk()).andExpect(header().string("Cache-Control", "no-store"))
                .andExpect(jsonPath("$.data.stepId").value("s1"))
                .andExpect(jsonPath("$.data.portfolio.tick").value(0))
                .andExpect(jsonPath("$.data.portfolio.cash").value(100_000))
                .andExpect(jsonPath("$.data.portfolio.holdings").isEmpty())
                .andExpect(jsonPath("$.data.portfolio.totalReturnRate").value(0))
                .andExpect(jsonPath("$.data.portfolio.pendingOrders").isEmpty());
    }

    @Test
    @DisplayName("완료한 이전 단계 기록으로 대상 단계 tick의 잔고를 반환한다")
    void getStepPortfolio_returnsTargetPortfolio_previousActionFinished() throws Exception {
        // given
        String body = ACTIONS.replace("{\"actions\"", "{\"stepId\":\"s2\",\"actions\"");

        // when
        var result = mvc.perform(post(BASE + "tutorial-test/portfolio").with(member()).with(csrf().asHeader())
                .contentType("application/json").content(body));

        // then
        result.andExpect(status().isOk()).andExpect(header().string("Cache-Control", "no-store"))
                .andExpect(jsonPath("$.data.stepId").value("s2"))
                .andExpect(jsonPath("$.data.portfolio.tick").value(3))
                .andExpect(jsonPath("$.data.portfolio.cash").value(90_000))
                .andExpect(jsonPath("$.data.portfolio.holdings[0].quantity").value(1))
                .andExpect(jsonPath("$.data.portfolio.holdings[0].unrealizedPnl").value(2000))
                .andExpect(jsonPath("$.data.portfolio.holdings[0].returnRate").value(20))
                .andExpect(jsonPath("$.data.portfolio.totalMarketValue").value(12000))
                .andExpect(jsonPath("$.data.portfolio.totalPurchaseAmount").value(10000))
                .andExpect(jsonPath("$.data.portfolio.totalUnrealizedPnl").value(2000))
                .andExpect(jsonPath("$.data.portfolio.totalReturnRate").value(20));
    }

    @ParameterizedTest
    @ValueSource(strings = {"{\"actions\":[]}", "{\"stepId\":\" \",\"actions\":[]}",
            "{\"stepId\":\"s1\"}", "{\"stepId\":\"s1\",\"actions\":null}",
            "{\"stepId\":\"missing\",\"actions\":[]}"})
    @DisplayName("대상 단계 누락·공백·없는 ID 또는 actions 누락은 입력 오류다")
    void getStepPortfolio_returnsInvalidInput_invalidRequest(String body) throws Exception {
        // given
        String path = BASE + "tutorial-test/portfolio";

        // when
        var result = mvc.perform(post(path).with(member()).with(csrf().asHeader())
                .contentType("application/json").content(body));

        // then
        result.andExpect(status().isBadRequest()).andExpect(header().string("Cache-Control", "no-store"))
                .andExpect(jsonPath("$.error.code").value("INVALID_INPUT"));
    }

    @ParameterizedTest
    @ValueSource(strings = {"{\"stepId\":\"s2\",\"actions\":[]}",
            "{\"stepId\":\"s2\",\"actions\":[{\"stepId\":\"s1\",\"action\":\"HOLD\"}]}",
            "{\"stepId\":\"s1\",\"actions\":[{\"stepId\":\"s1\",\"action\":\"HOLD\"}]}",
            "{\"stepId\":\"s2\",\"actions\":[{\"stepId\":\"s1\",\"action\":\"BUY\",\"symbol\":\"AAA\",\"orderType\":\"MARKET\",\"quantity\":11}]}"})
    @DisplayName("이전 단계 미완료·대상 단계 시도·잔고 부족은 진행 기록 오류다")
    void getStepPortfolio_returnsActionLogInvalid_invalidProgress(String body) throws Exception {
        // given
        String path = BASE + "tutorial-test/portfolio";

        // when
        var result = mvc.perform(post(path).with(member()).with(csrf().asHeader())
                .contentType("application/json").content(body));

        // then
        result.andExpect(status().isBadRequest()).andExpect(header().string("Cache-Control", "no-store"))
                .andExpect(jsonPath("$.error.code").value("TUTOR_ACTION_LOG_INVALID"));
    }

    @Test
    @DisplayName("없는 튜토리얼의 단계 진입 잔고는 NOT_FOUND다")
    void getStepPortfolio_returnsNotFound_tutorialMissing() throws Exception {
        // given
        String body = "{\"stepId\":\"s1\",\"actions\":[]}";

        // when
        var result = mvc.perform(post(BASE + "missing/portfolio").with(member()).with(csrf().asHeader())
                .contentType("application/json").content(body));

        // then
        result.andExpect(status().isNotFound()).andExpect(jsonPath("$.error.code").value("NOT_FOUND"));
    }

    @Test
    @DisplayName("완료 응답은 정답·해설·최종 피드백 없는 퀴즈를 반환하고 캐시하지 않는다")
    void complete_returnsPublicQuiz_authenticatedMember() throws Exception {
        // given
        when(tutorialCompletionRepository.save(any())).thenAnswer(invocation -> {
            TutorialCompletion completion = invocation.getArgument(0);
            ReflectionTestUtils.setField(completion, "id", 12L);
            return completion;
        });
        String body = FINISHED;

        // when
        var result = mvc.perform(post(BASE + "tutorial-test/completions").with(member()).with(csrf().asHeader())
                .contentType("application/json").content(body));

        // then
        var response = result.andExpect(status().isOk()).andExpect(header().string("Cache-Control", "no-store"))
                .andExpect(jsonPath("$.data.completionId").value(12))
                .andExpect(jsonPath("$.data.firstTryCorrectCount").value(2))
                .andExpect(jsonPath("$.data.exhaustedCount").value(0))
                .andExpect(jsonPath("$.data.quiz.passScore").value(1)).andReturn();
        JsonNode data = json.readTree(response.getResponse().getContentAsString()).get("data");
        assertThat(data.propertyNames()).containsExactlyInAnyOrder(
                "completionId", "firstTryCorrectCount", "exhaustedCount", "completedAt", "quiz");
        JsonNode quiz = data.get("quiz");
        assertThat(quiz.propertyNames()).containsExactlyInAnyOrder("passScore", "questions");
        assertThat(quiz.get("questions").size()).isEqualTo(1);
        for (JsonNode question : quiz.get("questions")) {
            assertThat(question.propertyNames()).containsExactlyInAnyOrder("id", "concept", "question", "choices");
            for (JsonNode choice : question.get("choices")) {
                assertThat(choice.propertyNames()).containsExactlyInAnyOrder("id", "text");
            }
            assertThat(question.get("choices").size()).isEqualTo(4);
        }
    }

    @Test
    @DisplayName("상세 저장 실패 시 회차와 퀴즈 또는 예외 내용이 응답에 남지 않는다")
    @ExtendWith(OutputCaptureExtension.class)
    void complete_returnsInternalError_stepSaveFailure(CapturedOutput output) throws Exception {
        // given
        when(tutorialCompletionRepository.save(any())).thenAnswer(invocation -> {
            TutorialCompletion saved = invocation.getArgument(0);
            ReflectionTestUtils.setField(saved, "id", 12L);
            return saved;
        });
        doThrow(new IllegalStateException("private failure")).when(tutorialStepResultRepository).saveAll(eq(12L), anyList());

        // when
        var result = mvc.perform(post(BASE + "tutorial-test/completions").with(member()).with(csrf().asHeader())
                .contentType("application/json").content(FINISHED));

        // then
        var response = result.andExpect(status().isInternalServerError())
                .andExpect(header().string("Cache-Control", "no-store"))
                .andExpect(jsonPath("$.success").value(false))
                .andExpect(jsonPath("$.error.code").value("INTERNAL_ERROR")).andReturn().getResponse();
        assertThat(json.readTree(response.getContentAsString()).path("data").isNull()).isTrue();
        assertThat(response.getContentAsString()).doesNotContain("private failure");
        assertThat(output.getAll()).contains("IllegalStateException", "/api/me/tutor/tutorials/{tutorialId}/completions")
                .doesNotContain("private failure");
    }

    @Test
    @DisplayName("완료도 로그인과 CSRF 토큰이 필요하다")
    void complete_rejectsRequest_missingAuthenticationOrCsrf() throws Exception {
        // given
        String path = BASE + "tutorial-test/completions";

        // when
        var anonymous = mvc.perform(post(path).contentType("application/json").content(ACTIONS));
        var noCsrf = mvc.perform(post(path).with(member()).contentType("application/json").content(ACTIONS));

        // then
        anonymous.andExpect(status().isUnauthorized()).andExpect(jsonPath("$.error.code").value("AUTH_REQUIRED"));
        noCsrf.andExpect(status().isForbidden()).andExpect(jsonPath("$.error.code").value("CSRF_INVALID"));
        when(memberSessionService.touch(identity)).thenReturn(false);
        mvc.perform(post(path).with(member()).with(csrf().asHeader()).contentType("application/json").content(FINISHED))
                .andExpect(status().isUnauthorized()).andExpect(jsonPath("$.error.code").value("AUTH_REQUIRED"));
        verifyNoInteractions(tutorContentCatalog, tutorialCompletionRepository, tutorialStepResultRepository);
    }

    @Test
    @DisplayName("미완료 기록은 진행 기록 오류이고 누락 본문은 입력 오류이며 없는 튜토리얼은 NOT_FOUND다")
    void complete_returnsErrors_invalidCompletionRequest() throws Exception {
        // given
        String path = BASE + "tutorial-test/completions";

        // when
        var incomplete = mvc.perform(post(path).with(member()).with(csrf().asHeader())
                .contentType("application/json").content(ACTIONS));
        var invalid = mvc.perform(post(path).with(member()).with(csrf().asHeader())
                .contentType("application/json").content("{}"));
        var missing = mvc.perform(post(BASE + "missing/completions").with(member()).with(csrf().asHeader())
                .contentType("application/json").content(ACTIONS));

        // then
        incomplete.andExpect(status().isBadRequest()).andExpect(header().string("Cache-Control", "no-store"))
                .andExpect(jsonPath("$.error.code").value("TUTOR_ACTION_LOG_INVALID"));
        invalid.andExpect(status().isBadRequest()).andExpect(jsonPath("$.error.code").value("INVALID_INPUT"));
        missing.andExpect(status().isNotFound()).andExpect(jsonPath("$.error.code").value("NOT_FOUND"));
        verifyNoInteractions(tutorialCompletionRepository);
    }

    @Test
    @DisplayName("퀴즈 제출은 점수·정답·해설·템플릿 피드백을 반환하고 캐시하지 않는다")
    void submit_returnsGrading_authenticatedOwner() throws Exception {
        // given
        stubCompletion();
        when(quizAttemptRepository.saveAndFlush(any())).thenAnswer(invocation -> {
            QuizAttempt attempt = invocation.getArgument(0);
            ReflectionTestUtils.setField(attempt, "id", 8L);
            return attempt;
        });

        // when
        var result = mvc.perform(post("/api/me/tutor/tutorial-completions/12/quiz-attempt")
                .with(member()).with(csrf().asHeader()).contentType("application/json")
                .content("{\"answers\":[{\"questionId\":\"q1\",\"choiceId\":\"a\"}]}"));

        // then
        result.andExpect(status().isOk()).andExpect(header().string("Cache-Control", "no-store"))
                .andExpect(jsonPath("$.data.attemptId").value(8))
                .andExpect(jsonPath("$.data.score").value(1))
                .andExpect(jsonPath("$.data.questionCount").value(1))
                .andExpect(jsonPath("$.data.passed").value(true))
                .andExpect(jsonPath("$.data.results[0].correct").value(true))
                .andExpect(jsonPath("$.data.results[0].answerId").value("a"))
                .andExpect(jsonPath("$.data.results[0].explanation").isString())
                .andExpect(jsonPath("$.data.finalFeedback.source").value("TEMPLATE"))
                .andExpect(jsonPath("$.data.finalFeedback.reviewConcepts").isEmpty());
    }

    @ParameterizedTest
    @ValueSource(strings = {"{}", "{\"answers\":null}", "{\"answers\":[]}", "{\"answers\":[null]}",
            "{\"answers\":[{}]}", "{\"answers\":[{\"questionId\":\"q1\",\"choiceId\":\"missing\"}]}",
            "{\"answers\":[{\"questionId\":\"missing\",\"choiceId\":\"a\"}]}",
            "{\"answers\":[{\"questionId\":\"q1\",\"choiceId\":\"a\"},{\"questionId\":\"q1\",\"choiceId\":\"a\"}]}"})
    @DisplayName("퀴즈 답안 누락·중복·없는 문항·보기 ID는 입력 오류다")
    void submit_returnsInvalidInput_invalidAnswers(String body) throws Exception {
        // given
        stubCompletion();

        // when
        var result = mvc.perform(post("/api/me/tutor/tutorial-completions/12/quiz-attempt")
                .with(member()).with(csrf().asHeader()).contentType("application/json").content(body));

        // then
        result.andExpect(status().isBadRequest()).andExpect(header().string("Cache-Control", "no-store"))
                .andExpect(jsonPath("$.error.code").value("INVALID_INPUT"));
        verifyNoInteractions(quizAttemptRepository);
    }

    @Test
    @DisplayName("없는 완료와 다른 회원의 완료는 NOT_FOUND이고 이미 제출한 완료는 퀴즈 잠김 오류다")
    void submit_returnsNotFoundOrLocked_unavailableCompletion() throws Exception {
        // given
        stubCompletion();
        when(quizAttemptRepository.existsByTutorialCompletionId(12)).thenReturn(true);
        String body = "{\"answers\":[{\"questionId\":\"q1\",\"choiceId\":\"a\"}]}";

        // when
        var missing = mvc.perform(post("/api/me/tutor/tutorial-completions/99/quiz-attempt")
                .with(member()).with(csrf().asHeader()).contentType("application/json").content(body));
        var locked = mvc.perform(post("/api/me/tutor/tutorial-completions/12/quiz-attempt")
                .with(member()).with(csrf().asHeader()).contentType("application/json").content(body));

        // then
        missing.andExpect(status().isNotFound()).andExpect(header().string("Cache-Control", "no-store"))
                .andExpect(jsonPath("$.error.code").value("NOT_FOUND"));
        locked.andExpect(status().isConflict()).andExpect(header().string("Cache-Control", "no-store"))
                .andExpect(jsonPath("$.error.code").value("TUTOR_QUIZ_LOCKED"));
    }

    @Test
    @DisplayName("퀴즈 제출도 로그인과 CSRF 토큰이 필요하다")
    void submit_rejectsRequest_missingAuthenticationOrCsrf() throws Exception {
        // given
        String path = "/api/me/tutor/tutorial-completions/12/quiz-attempt";
        String body = "{\"answers\":[{\"questionId\":\"q1\",\"choiceId\":\"a\"}]}";

        // when
        var anonymous = mvc.perform(post(path).contentType("application/json").content(body));
        var noCsrf = mvc.perform(post(path).with(member()).contentType("application/json").content(body));

        // then
        anonymous.andExpect(status().isUnauthorized()).andExpect(jsonPath("$.error.code").value("AUTH_REQUIRED"));
        noCsrf.andExpect(status().isForbidden()).andExpect(jsonPath("$.error.code").value("CSRF_INVALID"));
        verifyNoInteractions(tutorContentCatalog, tutorialCompletionRepository, quizAttemptRepository);
    }

    private void stubCompletion() {
        var completion = mock(TutorialCompletion.class);
        when(completion.getId()).thenReturn(12L);
        when(completion.getMemberId()).thenReturn(identity.memberId());
        when(completion.getTutorialId()).thenReturn("tutorial-test");
        when(tutorialCompletionRepository.findByIdAndMemberId(12, identity.memberId())).thenReturn(Optional.of(completion));
    }

    private RequestPostProcessor member() {
        return authentication(new UsernamePasswordAuthenticationToken(identity, null, List.of()));
    }

    @Test
    @DisplayName("답변 상세는 판정 자료를 숨기고 이번 입력 오류와 과거 기록 오류를 구별한다")
    void check_classifiesInvalidAnswer_cumulativeHistory() throws Exception {
        // given
        when(tutorContentCatalog.findTutorial("t25")).thenReturn(PracticeCatalog.load().findTutorial("t25"));
        String invalid = """
                {"stepId":"s1","answer":{"type":"SELECT","targetId":"unknown"}}
                """;

        // when
        var detail = mvc.perform(get(BASE + "t25").with(member()));
        var current = submitHistory("t25", invalid);

        // then
        detail.andExpect(jsonPath("$.data.steps[0].answerSpec.targets[0].id").value("sell-price"))
                .andExpect(jsonPath("$..expected").doesNotExist()).andExpect(jsonPath("$..feedback").doesNotExist())
                .andExpect(jsonPath("$..expectedAnswer").doesNotExist()).andExpect(jsonPath("$..quiz").doesNotExist());
        current.andExpect(status().isBadRequest()).andExpect(jsonPath("$.error.code").value("INVALID_INPUT"))
                .andExpect(jsonPath("$.error.message").value("현재 문항에 있는 항목을 선택해 주세요."));
        for (String endpoint : List.of("checkpoints", "portfolio", "completions")) {
            String body = endpoint.equals("portfolio") ? """
                    {"stepId":"s2","actions":[%s]}
                    """.formatted(invalid) : """
                    {"actions":[%s,{"stepId":"s2","answer":{"type":"CHOICE","choiceId":"prior-bid"}}]}
                    """.formatted(invalid);
            mvc.perform(post(BASE + "t25/" + endpoint).with(member()).with(csrf().asHeader())
                    .contentType("application/json").content(body)).andExpect(status().isBadRequest())
                    .andExpect(jsonPath("$.error.code").value("TUTOR_ACTION_LOG_INVALID"));
        }
    }

    private ResultActions submitHistory(String tutorialId, String history)
            throws Exception {
        return mvc.perform(post(BASE + tutorialId + "/checkpoints").with(member()).with(csrf().asHeader())
                .contentType("application/json").content("""
                        {"actions":[%s]}
                        """.formatted(history)));
    }

    @Test
    @DisplayName("수치 답변의 누락·복수 값·단위 오류는 시도에 포함하지 않는다")
    void check_preservesAttempt_invalidNumber() throws Exception {
        // given
        when(tutorContentCatalog.findTutorial("t25")).thenReturn(PracticeCatalog.load().findTutorial("t25"));
        String prefix = """
                {"stepId":"s1","answer":{"type":"SELECT","targetId":"sell-price"}},
                {"stepId":"s2","answer":{"type":"CHOICE","choiceId":"prior-bid"}},
                {"stepId":"s3","answer":{"type":"NUMBER",%s}}
                """;
        var invalid = Map.of(
                "\"unit\":\"주\"", "답을 입력해 주세요.",
                "\"value\":0,\"choiceId\":\"a\",\"unit\":\"주\"", "답을 하나만 제출해 주세요.",
                "\"value\":0,\"unit\":\"원\"", "문항에 표시된 단위로 입력해 주세요.");

        // when
        for (var entry : invalid.entrySet()) {
            String history = prefix.formatted(entry.getKey());
            submitHistory("t25", history).andExpect(status().isBadRequest())
                    .andExpect(jsonPath("$.error.code").value("INVALID_INPUT"))
                    .andExpect(jsonPath("$.error.message").value(entry.getValue()));
            submitHistory("t25", history + "," + """
                    {"stepId":"s3","answer":{"type":"NUMBER","value":0,"unit":"주"}}
                    """)
                    .andExpect(status().isBadRequest())
                    .andExpect(jsonPath("$.error.code").value("TUTOR_ACTION_LOG_INVALID"));
        }

        // then
        submitHistory("t25", prefix.formatted("\"value\":\"0\",\"unit\":\"주\""))
                .andExpect(status().isBadRequest());
        submitHistory("t25", prefix.formatted("\"value\":0,\"unit\":\"주\""))
                .andExpect(jsonPath("$.data.attempt").value(1)).andExpect(jsonPath("$.data.result").value("CORRECT"));
    }

    @Test
    @DisplayName("직전 거래일과 당일 일봉을 공개하고 소진 시에만 해당 비교 근거와 정답을 공개한다")
    void check_revealsOnlyExhaustedAnswer_chart() throws Exception {
        // given
        when(tutorContentCatalog.findTutorial("t51")).thenReturn(PracticeCatalog.load().findTutorial("t51"));
        String direction = """
                {"stepId":"direction","answer":{"type":"CHOICE","choiceId":"down"}}
                """;
        String wrong = """
                {"stepId":"rate","answer":{"type":"CHOICE","choiceId":"negative"}}
                """;

        // when
        var detail = mvc.perform(get(BASE + "t51").with(member()));
        var first = submitHistory("t51", direction + "," + wrong);
        var last = submitHistory("t51", direction + "," + wrong + "," + wrong);

        // then
        detail.andExpect(jsonPath("$.data.steps[1].material.data.rows[0].close").value(10000))
                .andExpect(jsonPath("$.data.steps[1].material.data.rows[1].open").value(10500))
                .andExpect(jsonPath("$.data.steps[1].material.data.rows[1].close").value(10300))
                .andExpect(jsonPath("$..expectedAnswer").doesNotExist()).andExpect(jsonPath("$..feedback").doesNotExist());
        first.andExpect(jsonPath("$.data.canRetry").value(true)).andExpect(jsonPath("$.data.revealedAnswer").doesNotExist())
                .andExpect(jsonPath("$.data.feedback").value("봉의 방향과 등락률에서 비교하는 두 가격쌍을 찾아보세요."));
        last.andExpect(jsonPath("$.data.canRetry").value(false))
                .andExpect(jsonPath("$.data.revealedAnswer.choiceId").value("positive"))
                .andExpect(jsonPath("$.data.feedback").value("시가 10,500원보다 종가 10,300원이 낮아 음봉이지만 전일 종가 10,000원보다 300원 높아 +3%입니다."));
    }

    @Test
    @DisplayName("빈 수치는 이번 답변이면 시도를 유지하고 과거 기록이면 진행을 거부한다")
    void check_distinguishesMissingNumber_blankInput() throws Exception {
        // given
        when(tutorContentCatalog.findTutorial("live")).thenReturn(PracticeCatalog.load().findTutorial("live"));
        String order = """
                {"stepId":"a","action":"BUY","symbol":"AAA","orderType":"LIMIT","limitPrice":9500,"quantity":4}
                """;
        String blank = """
                {"stepId":"e","answer":{"type":"NUMBER","value":"","unit":"주"}}
                """;
        String valid = """
                {"stepId":"e","answer":{"type":"NUMBER","value":4,"unit":"주"}}
                """;
        String history = order + "," + blank;

        // when
        var current = submitHistory("live", history);
        var corrected = submitHistory("live", order + "," + valid);

        // then
        current.andExpect(status().isBadRequest()).andExpect(jsonPath("$.error.code").value("INVALID_INPUT"))
                .andExpect(jsonPath("$.error.message").value("답을 입력해 주세요."));
        corrected.andExpect(status().isOk()).andExpect(jsonPath("$.data.attempt").value(1))
                .andExpect(jsonPath("$.data.result").value("CORRECT"));
        submitHistory("live", history + "," + valid).andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error.code").value("TUTOR_ACTION_LOG_INVALID"));
        for (String endpoint : List.of("portfolio", "completions")) {
            String body = endpoint.equals("portfolio") ? """
                    {"stepId":"f","actions":[%s]}
                    """.formatted(history) : """
                    {"actions":[%s]}
                    """.formatted(history);
            mvc.perform(post(BASE + "live/" + endpoint).with(member()).with(csrf().asHeader())
                    .contentType("application/json").content(body)).andExpect(status().isBadRequest())
                    .andExpect(jsonPath("$.error.code").value("TUTOR_ACTION_LOG_INVALID"));
        }
        submitHistory("live", "{").andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error.code").value("INVALID_INPUT"));
        verifyNoInteractions(tutorialCompletionRepository);
    }

    @Test
    @DisplayName("가격 입력과 체결가 판단은 첫 단서에서 정답을 숨기고 판정 후에만 근거를 설명한다")
    void check_explainsPrices_orderConfirmation() throws Exception {
        // given
        when(tutorContentCatalog.findTutorial("t25")).thenReturn(PracticeCatalog.load().findTutorial("t25"));
        String price = """
                {"stepId":"s1","answer":{"type":"SELECT","targetId":"sell-price"}}
                """;
        String bid = """
                {"stepId":"s2","answer":{"type":"CHOICE","choiceId":"prior-bid"}}
                """;

        // when
        var detail = mvc.perform(get(BASE + "t25").with(member()));

        // then
        detail.andExpect(jsonPath("$.data.steps[0].instruction").value(Matchers.containsString("11,000원")))
                .andExpect(jsonPath("$..expected").doesNotExist()).andExpect(jsonPath("$..feedback").doesNotExist());
        assertFeedback("t25", "", price, price.replace("sell-price", "sell-qty"),
                "11,000원 대신 10,100원", "sell-price");
        assertFeedback("t25", price + ",", bid, bid.replace("prior-bid", "wrong-bid"),
                "먼저 접수된 매수호가 10,500원", "prior-bid");
    }

    @Test
    @DisplayName("잔고 예약과 예시 취소의 단서와 해설을 구분한다")
    void check_explainsReservedCash_mixedLesson() throws Exception {
        // given
        when(tutorContentCatalog.findTutorial("t31")).thenReturn(PracticeCatalog.load().findTutorial("t31"));
        String buy = """
                {"stepId":"a","action":"BUY","symbol":"AAA","orderType":"LIMIT","quantity":4,"limitPrice":9500},
                """;
        String reserved = """
                {"stepId":"b","answer":{"type":"CHOICE","choiceId":"cash-reserved"}}
                """;
        String market = """
                ,{"stepId":"c","action":"BUY","symbol":"AAA","orderType":"MARKET","quantity":6},
                """;
        String release = """
                {"stepId":"d","answer":{"type":"CHOICE","choiceId":"released-in-example"}}
                """;

        // when
        var detail = mvc.perform(get(BASE + "t31").with(member()));

        // then
        detail.andExpect(jsonPath("$..expectedAnswer").doesNotExist()).andExpect(jsonPath("$..feedback").doesNotExist());
        assertFeedback("t31", buy, reserved, reserved.replace("cash-reserved", "filled"),
                "38,000원이 예약", "cash-reserved");
        assertFeedback("t31", buy + reserved + market, release, release.replace("released-in-example", "filled"),
                "예시 주문을 취소해", "released-in-example");
    }

    private void assertFeedback(String id, String prefix, String right, String wrong, String reason, String answerId)
            throws Exception {
        var first = submitHistory(id, prefix + wrong).andExpect(status().isOk())
                .andExpect(jsonPath("$.data.result").value("INCORRECT"))
                .andExpect(jsonPath("$.data.revealedAnswer").doesNotExist()).andReturn();
        String hint = json.readTree(first.getResponse().getContentAsByteArray()).at("/data/feedback").asString();
        assertThat(hint).isNotBlank().doesNotContain(reason, answerId);
        submitHistory(id, prefix + right).andExpect(jsonPath("$.data.result").value("CORRECT"))
                .andExpect(jsonPath("$.data.feedback").value(Matchers.containsString(reason)));
        submitHistory(id, prefix + wrong + "," + wrong).andExpect(jsonPath("$.data.result").value("EXHAUSTED"))
                .andExpect(jsonPath("$.data.feedback").value(Matchers.containsString(reason)))
                .andExpect(jsonPath("$.data.revealedAnswer.*").value(Matchers.hasItem(answerId)));
    }
}
