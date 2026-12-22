package com.trade101.domain.tutor.report;

import static java.util.stream.Collectors.toSet;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.catchThrowable;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.authentication;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.trade101.domain.member.service.MemberSessionService.Identity;
import com.trade101.domain.member.service.MemberSessionService;
import com.trade101.domain.tutor.content.TutorContentCatalog;
import com.trade101.domain.tutor.content.model.LearningArea;
import com.trade101.domain.tutor.content.model.StepType;
import com.trade101.domain.tutor.dto.LearningReportResponse;
import com.trade101.domain.tutor.entity.QuizAttempt;
import com.trade101.domain.tutor.entity.QuizAttemptAnswer;
import com.trade101.domain.tutor.entity.TutorialCompletion;
import com.trade101.domain.tutor.evaluation.LearningEvaluator;
import com.trade101.domain.tutor.gateway.LearningReportWriter;
import com.trade101.domain.tutor.gateway.ReportWritingFailure.FailureType;
import com.trade101.domain.tutor.gateway.ReportWritingFailure;
import com.trade101.domain.tutor.repository.LearningReportRepository;
import com.trade101.domain.tutor.repository.QuizAttemptRepository;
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
import java.util.stream.Stream;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.MethodSource;
import org.mockito.ArgumentCaptor;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import org.springframework.test.web.servlet.MockMvc;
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
    @Autowired LearningReportProperties learningReportProperties;
    @Autowired ReportPromptBuilder reportPromptBuilder;
    @Autowired LearningHistoryReader learningHistoryReader;
    @Autowired LearningReportRepository learningReportRepository;
    @Autowired TutorialCompletionRepository tutorialCompletionRepository;
    @Autowired QuizAttemptRepository quizAttemptRepository;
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

    @Test
    @DisplayName("완료 이력이 없으면 외부 호출과 저장 없이 발행 불가 오류를 반환한다")
    void generate_rejectsRequest_noCompletions() {
        // given
        assertThat(learningReportRepository.findByMemberId(memberId)).isEmpty();

        // when
        var failure = catchThrowable(() -> learningReportService.generate(memberId));

        // then
        assertThat(failure).isInstanceOfSatisfying(BusinessException.class,
                exception -> assertThat(exception.getErrorCode()).isEqualTo(ErrorCode.TUTOR_REPORT_NOT_ELIGIBLE));
        verifyNoInteractions(learningReportWriter);
        assertThat(learningReportRepository.findByMemberId(memberId)).isEmpty();
    }

    @ParameterizedTest
    @EnumSource(FailureType.class)
    @DisplayName("모든 리포트 작성 실패 유형은 생성 실패로 변환하고 저장하지 않는다")
    @ExtendWith(OutputCaptureExtension.class)
    void generate_returnsGenerationFailed_writerFailure(FailureType type, CapturedOutput output) {
        // given
        complete();
        when(learningReportWriter.write(anyString(), anyString(), anyInt())).thenThrow(new ReportWritingFailure(type));

        // when
        var failure = catchThrowable(() -> learningReportService.generate(memberId));

        // then
        assertGenerationFailed(failure);
        assertThat(learningReportRepository.findByMemberId(memberId)).isEmpty();
        assertThat(output.getAll()).contains("type=" + type.name()).doesNotContain("종합 평가", "학습 조언");
    }

    @ParameterizedTest
    @MethodSource("invalidNarratives")
    @DisplayName("빈 필수 문장이나 상한 초과 문장은 생성 실패이며 저장하지 않는다")
    void generate_returnsGenerationFailed_invalidNarrative(ReportNarrative narrative) {
        // given
        complete();
        complete();
        when(learningReportWriter.write(anyString(), anyString(), anyInt())).thenReturn(narrative);

        // when
        var failure = catchThrowable(() -> learningReportService.generate(memberId));

        // then
        assertGenerationFailed(failure);
        assertThat(learningReportRepository.findByMemberId(memberId)).isEmpty();
    }

    @Test
    @DisplayName("새 이력의 리포트 작성 실패나 검증 실패는 기존 저장본과 발행 기준을 보존한다")
    void generate_preservesStoredReport_regenerationFails() {
        // given
        complete();
        var original = learningReportService.generate(memberId);
        var saved = learningReportRepository.findByMemberId(memberId).orElseThrow();
        complete();
        when(clock.instant()).thenReturn(NOW.plusSeconds(60));
        when(learningReportWriter.write(anyString(), anyString(), anyInt()))
                .thenThrow(new ReportWritingFailure(FailureType.TIMEOUT))
                .thenReturn(new ReportNarrative("", "강점", "보완점", null, "조언"));

        // when
        var writerFailure = catchThrowable(() -> learningReportService.generate(memberId));
        var validationFailure = catchThrowable(() -> learningReportService.generate(memberId));

        // then
        assertGenerationFailed(writerFailure);
        assertGenerationFailed(validationFailure);
        assertThat(learningReportService.findLatest(memberId)).isEqualTo(original);
        var unchanged = learningReportRepository.findByMemberId(memberId).orElseThrow();
        assertThat(unchanged.getId()).isEqualTo(saved.getId());
        assertThat(unchanged.getLastCompletionId()).isEqualTo(saved.getLastCompletionId());
        assertThat(unchanged.getLastQuizAttemptId()).isEqualTo(saved.getLastQuizAttemptId());
        assertThat(unchanged.getEvaluation()).isEqualTo(saved.getEvaluation());
        assertThat(unchanged.getNarrative()).isEqualTo(saved.getNarrative());
    }

    @Test
    @DisplayName("입력 상한 초과는 외부 호출과 저장 없이 생성 실패를 반환한다")
    void generate_rejectsInput_reportInputTooLong() {
        // given
        complete();
        int originalLimit = learningReportProperties.getMaxInputLength();
        learningReportProperties.setMaxInputLength(1);

        // when
        Throwable failure;
        try {
            failure = catchThrowable(() -> learningReportService.generate(memberId));
        } finally {
            learningReportProperties.setMaxInputLength(originalLimit);
        }

        // then
        assertGenerationFailed(failure);
        verifyNoInteractions(learningReportWriter);
        assertThat(learningReportRepository.findByMemberId(memberId)).isEmpty();
    }

    @Test
    @DisplayName("지시문과 입력의 코드 포인트 합계가 상한과 같으면 생성할 수 있다")
    void generate_acceptsInput_exactInputLimit() {
        // given
        complete();
        var history = learningHistoryReader.read(memberId);
        var evaluation = new LearningEvaluator().evaluate(history.evaluationInput());
        String input = reportPromptBuilder.learningDataJson(reportPromptBuilder.build(history, evaluation));
        String instructions = reportPromptBuilder.instructions();
        int inputLength = input.codePointCount(0, input.length())
                + instructions.codePointCount(0, instructions.length());
        int originalLimit = learningReportProperties.getMaxInputLength();
        learningReportProperties.setMaxInputLength(inputLength);

        // when
        LearningReportResponse report;
        try {
            report = learningReportService.generate(memberId);
        } finally {
            learningReportProperties.setMaxInputLength(originalLimit);
        }

        // then
        assertThat(report.sections()).isNotEmpty();
        verify(learningReportWriter).write(instructions, input, inputLength);
    }

    @Test
    @DisplayName("완료와 퀴즈 제출이 그대로면 발행 시각과 본문을 보존하고 작성기를 다시 호출하지 않는다")
    void generate_reusesStoredReport_unchangedHistory() {
        // given
        complete();
        when(clock.instant()).thenReturn(NOW.plusNanos(123456789));
        var first = learningReportService.generate(memberId);
        when(clock.instant()).thenReturn(NOW.plusSeconds(60));

        // when
        var second = learningReportService.generate(memberId);

        // then
        assertThat(second).isEqualTo(first);
        assertThat(second.generatedAt()).isEqualTo(NOW.plusNanos(123456000));
        verify(learningReportWriter, times(1)).write(anyString(), anyString(), anyInt());
        assertThat(learningReportRepository.findByMemberId(memberId).orElseThrow().getLastQuizAttemptId()).isNull();
    }

    @Test
    @DisplayName("완료만 추가되면 같은 행을 갱신하고 새 발행 시각과 성장 기록을 제공한다")
    void generate_regeneratesReport_newCompletion() {
        // given
        complete();
        var first = learningReportService.generate(memberId);
        long reportId = learningReportRepository.findByMemberId(memberId).orElseThrow().getId();
        var completion = complete();
        when(clock.instant()).thenReturn(NOW.plusSeconds(60));

        // when
        var second = learningReportService.generate(memberId);

        // then
        assertThat(second.generatedAt()).isEqualTo(NOW.plusSeconds(60)).isNotEqualTo(first.generatedAt());
        assertThat(second.sections()).extracting(section -> section.key())
                .containsExactly("SUMMARY", "STRENGTHS", "IMPROVEMENTS", "GROWTH", "ADVICE");
        verify(learningReportWriter, times(2)).write(anyString(), anyString(), anyInt());
        var saved = learningReportRepository.findByMemberId(memberId).orElseThrow();
        assertThat(saved.getId()).isEqualTo(reportId);
        assertThat(saved.getLastCompletionId()).isEqualTo(completion.getId());
        assertThat(saved.getLastQuizAttemptId()).isNull();
    }

    @Test
    @DisplayName("퀴즈만 제출해도 새 리포트를 만들고 그 뒤에는 새 저장본을 재사용한다")
    void generate_regeneratesReport_newQuizAttemptOnly() {
        // given
        var completion = complete();
        var first = learningReportService.generate(memberId);
        var tutorial = tutorContentCatalog.findTutorial(completion.getTutorialId()).orElseThrow();
        var answers = tutorial.quiz().questions().stream()
                .map(question -> new QuizAttemptAnswer(question.id(), question.answerId(), true, question.concept()))
                .collect(toSet());
        var quiz = quizAttemptRepository.saveAndFlush(new QuizAttempt(completion, answers.size(), answers.size(),
                true, NOW.plusSeconds(30), answers));
        when(clock.instant()).thenReturn(NOW.plusSeconds(60));

        // when
        var second = learningReportService.generate(memberId);
        when(clock.instant()).thenReturn(NOW.plusSeconds(120));
        var third = learningReportService.generate(memberId);

        // then
        assertThat(second.generatedAt()).isEqualTo(NOW.plusSeconds(60)).isNotEqualTo(first.generatedAt());
        assertThat(third).isEqualTo(second);
        assertThat(second.evaluation()).isEqualTo(ReportSnapshot.from(new LearningEvaluator().evaluate(
                learningHistoryReader.read(memberId).evaluationInput()), tutorContentCatalog).evaluation());
        assertThat(second.evaluation()).isNotEqualTo(first.evaluation());
        verify(learningReportWriter, times(2)).write(anyString(), anyString(), anyInt());
        var saved = learningReportRepository.findByMemberId(memberId).orElseThrow();
        assertThat(saved.getLastCompletionId()).isEqualTo(completion.getId());
        assertThat(saved.getLastQuizAttemptId()).isEqualTo(quiz.getId());
    }

    @Test
    @DisplayName("다른 회원의 새 학습 이력은 기존 회원의 리포트를 다시 만들지 않는다")
    void generate_reusesStoredReport_otherMemberHistoryChanges() {
        // given
        complete();
        var original = learningReportService.generate(memberId);
        String email = UUID.randomUUID() + "@test.example";
        jdbcTemplate.update("INSERT INTO members (email_delivery, email_lookup) VALUES (?, ?)", email, email);
        long otherId = jdbcTemplate.queryForObject("SELECT id FROM members WHERE email_lookup = ?", Long.class, email);
        tutorialCompletionRepository.saveAndFlush(new TutorialCompletion(otherId, "tutorial-2-5", 3, 0, NOW));

        // when
        var reused = learningReportService.generate(memberId);

        // then
        assertThat(reused).isEqualTo(original);
        verify(learningReportWriter, times(1)).write(anyString(), anyString(), anyInt());
    }

    @Test
    @DisplayName("작성 중 추가된 완료는 발행 기준에 포함하지 않고 다음 요청에서 반영한다")
    void generate_keepsReadHistoryVersion_completionAddedDuringWriting() {
        // given
        var completion = complete();
        when(learningReportWriter.write(anyString(), anyString(), anyInt())).thenAnswer(invocation -> {
            complete();
            when(clock.instant()).thenReturn(NOW.plusSeconds(60));
            return new ReportNarrative("요약", "강점", "보완점", null, "조언");
        }).thenReturn(new ReportNarrative("요약", "강점", "보완점", "성장", "조언"));

        // when
        var first = learningReportService.generate(memberId);
        long reflectedCompletion = learningReportRepository.findByMemberId(memberId).orElseThrow().getLastCompletionId();
        when(clock.instant()).thenReturn(NOW.plusSeconds(120));
        var second = learningReportService.generate(memberId);

        // then
        assertThat(reflectedCompletion).isEqualTo(completion.getId());
        assertThat(first.generatedAt()).isEqualTo(NOW.plusSeconds(60));
        assertThat(second.generatedAt()).isEqualTo(NOW.plusSeconds(120));
        assertThat(learningReportRepository.findByMemberId(memberId).orElseThrow().getLastCompletionId())
                .isGreaterThan(reflectedCompletion);
        verify(learningReportWriter, times(2)).write(anyString(), anyString(), anyInt());
    }

    private static Stream<ReportNarrative> invalidNarratives() {
        return Stream.of(null,
                new ReportNarrative(" ", "강점", "보완점", null, "조언"),
                new ReportNarrative("요약", null, "보완점", null, "조언"),
                new ReportNarrative("요약", "강점", "\u00a0", null, "조언"),
                new ReportNarrative("요약", "강점", "보완점", null, ""),
                new ReportNarrative("가".repeat(101), "강점", "보완점", null, "조언"),
                new ReportNarrative("요약", "가".repeat(401), "보완점", null, "조언"),
                new ReportNarrative("요약", "강점", "가".repeat(401), null, "조언"),
                new ReportNarrative("요약", "강점", "보완점", null, "가".repeat(201)),
                new ReportNarrative("요약", "강점", "보완점", "가".repeat(401), "조언"));
    }

    private void assertGenerationFailed(Throwable failure) {
        assertThat(failure).isInstanceOfSatisfying(BusinessException.class,
                exception -> assertThat(exception.getErrorCode()).isEqualTo(ErrorCode.TUTOR_REPORT_GENERATION_FAILED));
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
