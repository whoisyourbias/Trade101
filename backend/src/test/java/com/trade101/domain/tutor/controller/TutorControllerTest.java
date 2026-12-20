package com.trade101.domain.tutor.controller;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.authentication;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.trade101.domain.member.service.MemberSessionService;
import com.trade101.domain.member.service.MemberSessionService.Identity;
import com.trade101.domain.tutor.content.TutorContentCatalog;
import com.trade101.domain.tutor.content.model.Tutorial;
import com.trade101.domain.tutor.service.TutorialProgressService;
import com.trade101.domain.tutor.repository.TutorialCompletionRepository;
import com.trade101.domain.tutor.support.TutorContentFixtures;
import com.trade101.global.config.SecurityConfig;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.context.annotation.Import;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.config.annotation.web.configuration.EnableWebSecurity;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.RequestPostProcessor;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

@WebMvcTest(TutorController.class)
@Import({SecurityConfig.class, TutorialProgressService.class, TutorControllerTest.SecurityTestConfig.class})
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
    private final Identity identity = new Identity(7, 1, "session");
    private static final String BASE = "/api/me/tutor/tutorials/";
    private static final String ACTIONS = """
            {"actions":[{"stepId":"s1","action":"BUY","symbol":"AAA","orderType":"MARKET","quantity":1}]}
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
                .andExpect(jsonPath("$.data.portfolio.holdings[0].quantity").value(1));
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

    private RequestPostProcessor member() {
        return authentication(new UsernamePasswordAuthenticationToken(identity, null, List.of()));
    }
}
