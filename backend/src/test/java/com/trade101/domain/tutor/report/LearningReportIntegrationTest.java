package com.trade101.domain.tutor.report;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.doReturn;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.authentication;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.mockito.Mockito.when;

import com.trade101.domain.tutor.content.TutorContentCatalog;
import com.trade101.domain.member.service.MemberSessionService;
import com.trade101.domain.member.service.MemberSessionService.Identity;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import com.trade101.domain.tutor.content.model.LearningArea;
import com.trade101.domain.tutor.content.model.StepType;
import com.trade101.domain.tutor.entity.TutorialCompletion;
import com.trade101.domain.tutor.evaluation.LearningEvaluator;
import com.trade101.domain.tutor.gateway.LearningReportWriter;
import com.trade101.domain.tutor.repository.LearningReportRepository;
import com.trade101.domain.tutor.repository.TutorialCompletionRepository;
import com.trade101.domain.tutor.repository.TutorialStepResultRepository;
import com.trade101.domain.tutor.sandbox.StepFinalResult;
import com.trade101.domain.tutor.service.LearningReportService;
import com.trade101.global.error.BusinessException;
import com.trade101.global.error.ErrorCode;
import java.time.Clock;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.web.client.RestClient;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.mysql.MySQLContainer;
import tools.jackson.databind.ObjectMapper;

@Testcontainers
@AutoConfigureMockMvc
@DirtiesContext
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT, properties = {
        "trade101.kiwoom.app-key=test-app-key", "trade101.kiwoom.secret-key=test-secret-key", "trade101.gms.api-key="
})
class LearningReportIntegrationTest {
    @Container @ServiceConnection
    static final MySQLContainer MYSQL = new MySQLContainer("mysql:8.4");
    private static final Instant NOW = Instant.parse("2026-12-22T00:00:00Z");
    @Autowired LearningReportService learningReportService;
    @Autowired LearningHistoryReader learningHistoryReader;
    @Autowired LearningReportRepository learningReportRepository;
    @Autowired TutorialCompletionRepository tutorialCompletionRepository;
    @Autowired TutorialStepResultRepository tutorialStepResultRepository;
    @MockitoSpyBean TutorContentCatalog tutorContentCatalog;
    @Autowired MockMvc mvc;
    @MockitoBean MemberSessionService memberSessionService;
    @Autowired JdbcTemplate jdbcTemplate;
    @Autowired ObjectMapper objectMapper;
    @MockitoBean LearningReportWriter learningReportWriter;
    @MockitoBean Clock clock;
    @LocalServerPort int port;
    private long memberId;

    @BeforeEach
    void setUp() {
        String email = UUID.randomUUID() + "@test.example";
        jdbcTemplate.update("INSERT INTO members (email_delivery, email_lookup) VALUES (?, ?)", email, email);
        memberId = jdbcTemplate.queryForObject("SELECT id FROM members WHERE email_lookup = ?", Long.class, email);
        when(clock.instant()).thenReturn(NOW);
        when(learningReportWriter.write(anyString(), anyString(), anyInt())).thenAnswer(invocation -> {
            assertThat(TransactionSynchronizationManager.isActualTransactionActive()).isFalse();
            return new ReportNarrative("종합 평가", "강점", "보완점", "성장 기록", "학습 조언");
        });
    }

    @Test
    @DisplayName("실습만 완료해도 생성하고 동일한 평가 수치와 미제출 입력 및 저장본을 제공한다")
    void generate_persistsEvaluationAndNarrative_completedPracticeWithoutQuiz() {
        // given
        var completion = complete();
        var expected = ReportSnapshot.from(new LearningEvaluator().evaluate(
                learningHistoryReader.read(memberId).evaluationInput()), tutorContentCatalog);

        // when
        var generated = learningReportService.generate(memberId);
        var latest = learningReportService.findLatest(memberId);

        // then
        assertThat(generated).isEqualTo(latest);
        assertThat(generated.generatedAt()).isEqualTo(NOW);
        assertThat(generated.evaluation()).isEqualTo(expected.evaluation());
        assertThat(generated.conceptNames()).isEqualTo(expected.conceptNames());
        assertThat(generated.sections()).extracting(section -> section.key())
                .containsExactly("SUMMARY", "STRENGTHS", "IMPROVEMENTS", "ADVICE");
        assertThat(generated.evaluation().areas()).hasSize(5);
        var saved = learningReportRepository.findByMemberId(memberId).orElseThrow();
        assertThat(saved.getLastCompletionId()).isEqualTo(completion.getId());
        assertThat(saved.getLastQuizAttemptId()).isNull();
        assertThat(saved.getFormatVersion()).isOne();
        assertThat(objectMapper.readTree(saved.getNarrative()).path("growth").isNull()).isTrue();
        var input = ArgumentCaptor.forClass(String.class);
        verify(learningReportWriter).write(anyString(), input.capture(), anyInt());
        assertThat(input.getValue()).contains("NOT_SUBMITTED");
    }

    @Test
    @DisplayName("평가 개념이 없는 영역도 null 진척도로 응답하고 저장한다")
    void generate_preservesNullProgress_areaWithoutEvaluationTargets() {
        // given
        complete();
        var concepts = tutorContentCatalog.evaluationConcepts().stream()
                .filter(concept -> concept.area() != LearningArea.PORTFOLIO).toList();
        doReturn(concepts).when(tutorContentCatalog).evaluationConcepts();

        // when
        var report = learningReportService.generate(memberId);

        // then
        assertThat(report.evaluation().areas()).filteredOn(area -> area.area() == LearningArea.PORTFOLIO)
                .singleElement().satisfies(area -> {
                    assertThat(area.progressPercent()).isNull();
                    assertThat(area.conceptIds()).isEmpty();
                });
        assertThat(learningReportService.findLatest(memberId)).isEqualTo(report);
    }

    @Test
    @DisplayName("실제 생성 API가 저장한 리포트를 조회 API에서 동일하게 반환한다")
    void generate_returnsStoredReport_postThenGet() throws Exception {
        // given
        complete();
        var identity = new Identity(memberId, 1, "session");
        when(memberSessionService.touch(identity)).thenReturn(true);
        var authentication = new UsernamePasswordAuthenticationToken(identity, null, List.of());

        // when
        var generated = mvc.perform(post("/api/me/tutor/reports").with(authentication(authentication)).with(csrf()))
                .andExpect(status().isOk()).andExpect(header().string("Cache-Control", "no-store"))
                .andReturn().getResponse();
        var latest = mvc.perform(get("/api/me/tutor/reports/latest").with(authentication(authentication)))
                .andExpect(status().isOk()).andExpect(header().string("Cache-Control", "no-store"))
                .andReturn().getResponse();

        // then
        assertThat(objectMapper.readTree(latest.getContentAsByteArray()))
                .isEqualTo(objectMapper.readTree(generated.getContentAsByteArray()));
    }

    @Test
    @DisplayName("저장본이 없는 회원은 조회 오류를 받고 다른 회원의 리포트를 볼 수 없다")
    void findLatest_returnsNotFound_noMemberReport() {
        // given
        complete();
        learningReportService.generate(memberId);

        // when
        var latest = learningReportService.findLatest(memberId);

        // then
        assertThat(latest.sections()).isNotEmpty();
        assertThatThrownBy(() -> learningReportService.findLatest(memberId + 100000))
                .isInstanceOfSatisfying(BusinessException.class,
                        exception -> assertThat(exception.getErrorCode()).isEqualTo(ErrorCode.TUTOR_REPORT_NOT_FOUND));
    }

    @Test
    @DisplayName("실행 중인 Swagger는 생성·조회 경로와 응답 및 세션 인증을 제공한다")
    void getApiDocs_describesReports_runningServer() {
        // given
        var client = RestClient.create("http://localhost:" + port);

        // when
        var document = objectMapper.readTree(client.get().uri("/v3/api-docs").retrieve().body(String.class));

        // then
        var latest = document.at("/paths/~1api~1me~1tutor~1reports~1latest/get");
        var generate = document.at("/paths/~1api~1me~1tutor~1reports/post");
        for (var operation : List.of(latest, generate)) {
            assertThat(operation.at("/security/0/memberSession").isArray()).isTrue();
            assertThat(operation.at("/responses/200/content/application~1json/schema").isMissingNode()).isFalse();
            assertThat(operation.has("requestBody")).isFalse();
            assertThat(operation.path("parameters").size()).isZero();
        }
        assertThat(latest.path("responses").propertyNames()).contains("200", "401", "404");
        assertThat(generate.path("responses").propertyNames()).contains("200", "401", "403", "409", "422", "502");
        assertThat(document.at("/components/schemas/LearningReportResponse/properties").propertyNames())
                .containsExactlyInAnyOrder("generatedAt", "conceptNames", "sections", "evaluation");
    }

    private TutorialCompletion complete() {
        var tutorial = tutorContentCatalog.findTutorial("tutorial-2-5").orElseThrow();
        var completion = tutorialCompletionRepository.saveAndFlush(new TutorialCompletion(
                memberId, tutorial.id(), 3, 0, NOW));
        var results = tutorial.steps().stream().filter(step -> step.type() == StepType.ANSWER)
                .map(step -> new StepFinalResult(step.id(), step.type(), step.concept(),
                        Boolean.TRUE.equals(step.guided()), true, StepFinalResult.FinalResult.CORRECT)).toList();
        tutorialStepResultRepository.saveAll(completion.getId(), results);
        return completion;
    }
}
