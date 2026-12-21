package com.trade101;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.doAnswer;

import com.trade101.domain.tutor.content.PracticeCatalog;
import com.trade101.domain.tutor.content.TutorContentCatalog;
import com.trade101.domain.tutor.content.model.ActionType;
import com.trade101.domain.tutor.content.model.AnswerSpec.Type;
import com.trade101.domain.tutor.content.model.StepType;
import com.trade101.domain.tutor.content.model.Tutorial;
import com.trade101.domain.tutor.dto.QuizAnswerRequest;
import com.trade101.domain.tutor.repository.QuizAttemptRepository;
import com.trade101.domain.tutor.sandbox.Answer;
import com.trade101.domain.tutor.sandbox.Attempt;
import com.trade101.domain.tutor.sandbox.SandboxAction;
import com.trade101.domain.tutor.service.TutorQuizService;
import com.trade101.domain.tutor.service.TutorialProgressService;
import com.trade101.global.error.BusinessException;
import com.trade101.global.error.ErrorCode;
import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.context.annotation.Primary;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;

@Import({TestcontainersConfiguration.class, TutorIntegrationTest.CatalogConfig.class})
@SpringBootTest(properties = {
        "trade101.kiwoom.app-key=test-app-key",
        "trade101.kiwoom.secret-key=test-secret-key",
        "trade101.gms.api-key="
})
class TutorIntegrationTest {
    @Autowired TutorialProgressService tutorialProgressService;
    @Autowired TutorQuizService tutorQuizService;
    @Autowired TutorContentCatalog tutorContentCatalog;
    @Autowired JdbcTemplate jdbc;
    @MockitoSpyBean QuizAttemptRepository quizAttemptRepository;
    private Tutorial tutorial;
    private long memberId;

    @BeforeEach
    void setUp() {
        tutorial = tutorContentCatalog.findTutorial("tutorial-01").orElseThrow();
        String email = UUID.randomUUID() + "@test.example";
        jdbc.update("INSERT INTO members (email_delivery, email_lookup) VALUES (?, ?)", email, email);
        memberId = jdbc.queryForObject("SELECT id FROM members WHERE email_lookup = ?", Long.class, email);
    }

    @Test
    @DisplayName("완료할 때마다 새 행을 저장하고 미완료·위반 기록은 저장하지 않는다")
    void complete_createsNewRowsOnly_finishedLogs() {
        // given
        var actions = solutions();

        // when
        var first = tutorialProgressService.complete(memberId, tutorial.id(), actions);
        var second = tutorialProgressService.complete(memberId, tutorial.id(), actions);

        // then
        assertThat(first.completionId()).isNotEqualTo(second.completionId());
        assertThat(countCompletions()).isEqualTo(2);
        assertThat(first.firstTryCorrectCount()).isEqualTo(actions.size());
        assertThat(first.exhaustedCount()).isZero();
        assertThat(jdbc.queryForObject("SELECT first_try_correct_count FROM tutorial_completions WHERE id = ?",
                Integer.class, first.completionId())).isEqualTo(actions.size());
        assertError(() -> tutorialProgressService.complete(memberId, tutorial.id(), List.of()),
                ErrorCode.TUTOR_ACTION_LOG_INVALID);
        assertError(() -> tutorialProgressService.complete(memberId, tutorial.id(), actions.subList(0, 1)),
                ErrorCode.TUTOR_ACTION_LOG_INVALID);
        assertThat(countCompletions()).isEqualTo(2);
    }

    @Test
    @DisplayName("퀴즈 제출은 시도와 개념을 포함한 답안을 함께 저장하며 재제출은 잠긴다")
    void submit_savesAttemptAndAnswersAndLocks_finishedCompletion() {
        // given
        var completion = tutorialProgressService.complete(memberId, tutorial.id(), solutions());
        var answers = correctAnswers();

        // when
        var result = tutorQuizService.submit(memberId, completion.completionId(), answers);

        // then
        assertThat(result.attemptId()).isNotNull();
        assertThat(result.score()).isEqualTo(tutorial.quiz().questions().size());
        assertThat(result.passed()).isTrue();
        assertThat(countAttempts(completion.completionId())).isEqualTo(1);
        var saved = jdbc.queryForMap("SELECT * FROM quiz_attempts WHERE id = ?", result.attemptId());
        assertThat(((Number) saved.get("member_id")).longValue()).isEqualTo(memberId);
        assertThat(saved.get("tutorial_id")).isEqualTo(tutorial.id());
        assertThat(((Number) saved.get("score")).intValue()).isEqualTo(result.score());
        var savedAnswers = jdbc.queryForList("SELECT * FROM quiz_attempt_answers WHERE quiz_attempt_id = ?", result.attemptId());
        assertThat(savedAnswers).hasSize(answers.size());
        for (var question : tutorial.quiz().questions()) {
            assertThat(savedAnswers).anySatisfy(answer -> {
                assertThat(answer.get("question_id")).isEqualTo(question.id());
                assertThat(answer.get("choice_id")).isEqualTo(question.answerId());
                assertThat(answer.get("concept_id")).isEqualTo(question.concept());
                assertThat(answer.get("correct")).isEqualTo(true);
            });
        }
        assertError(() -> tutorQuizService.submit(memberId, completion.completionId(), answers),
                ErrorCode.TUTOR_QUIZ_LOCKED);
        assertThat(countAttempts(completion.completionId())).isEqualTo(1);
    }

    @Test
    @DisplayName("다른 회원의 완료와 없는 완료는 NOT_FOUND이며 잘못된 답안은 저장하지 않는다")
    void submit_doesNotSave_otherMemberOrInvalidAnswers() {
        // given
        var completion = tutorialProgressService.complete(memberId, tutorial.id(), solutions());

        // when
        // then
        assertError(() -> tutorQuizService.submit(memberId + 1, completion.completionId(), correctAnswers()), ErrorCode.NOT_FOUND);
        assertError(() -> tutorQuizService.submit(memberId, Long.MAX_VALUE, correctAnswers()), ErrorCode.NOT_FOUND);
        assertError(() -> tutorQuizService.submit(memberId, completion.completionId(), List.of()), ErrorCode.INVALID_INPUT);
        assertThat(countAttempts(completion.completionId())).isZero();
    }

    @Test
    @DisplayName("같은 완료에 두 스레드가 동시에 제출하면 하나만 저장되고 다른 하나는 잠긴다")
    void submit_savesOnlyOneAttempt_concurrentSubmissions() throws Exception {
        // given
        var completion = tutorialProgressService.complete(memberId, tutorial.id(), solutions());
        var answers = correctAnswers();
        var ready = new CountDownLatch(2);
        var start = new CountDownLatch(1);
        var checked = new CountDownLatch(2);
        // 두 요청이 사전 검사를 모두 통과한 경합을 만들어 DB 고유 제약을 검증한다.
        doAnswer(invocation -> {
            checked.countDown();
            if (!checked.await(10, TimeUnit.SECONDS)) {
                throw new IllegalStateException("중복 제출 사전 검사 시간 초과");
            }
            return false;
        }).when(quizAttemptRepository).existsByTutorialCompletionId(completion.completionId());
        var executor = Executors.newFixedThreadPool(2);
        Callable<String> submit = () -> {
            ready.countDown();
            if (!start.await(10, TimeUnit.SECONDS)) {
                throw new IllegalStateException("동시 제출 시작 시간 초과");
            }
            try {
                tutorQuizService.submit(memberId, completion.completionId(), answers);
                return "SAVED";
            } catch (BusinessException exception) {
                return exception.getErrorCode().name();
            }
        };

        // when
        try {
            var first = executor.submit(submit);
            var second = executor.submit(submit);
            assertThat(ready.await(10, TimeUnit.SECONDS)).isTrue();
            start.countDown();
            var results = List.of(first.get(20, TimeUnit.SECONDS), second.get(20, TimeUnit.SECONDS));

            // then
            assertThat(results).containsExactlyInAnyOrder("SAVED", "TUTOR_QUIZ_LOCKED");
            assertThat(countAttempts(completion.completionId())).isEqualTo(1);
            assertThat(jdbc.queryForObject("""
                    SELECT COUNT(*) FROM quiz_attempt_answers a JOIN quiz_attempts q ON a.quiz_attempt_id = q.id
                    WHERE q.tutorial_completion_id = ?
                    """, Integer.class, completion.completionId())).isEqualTo(answers.size());
        } finally {
            start.countDown();
            executor.shutdownNow();
        }
    }

    private List<SandboxAction> solutions() {
        return tutorial.steps().stream().filter(step -> step.type() == StepType.ACTION).map(step -> step.solution()).toList();
    }

    private List<QuizAnswerRequest> correctAnswers() {
        return tutorial.quiz().questions().stream().map(question -> new QuizAnswerRequest(question.id(), question.answerId())).toList();
    }

    private int countCompletions() {
        return jdbc.queryForObject("SELECT COUNT(*) FROM tutorial_completions WHERE member_id = ?", Integer.class, memberId);
    }

    private int countAttempts(long completionId) {
        return jdbc.queryForObject("SELECT COUNT(*) FROM quiz_attempts WHERE tutorial_completion_id = ?", Integer.class, completionId);
    }

    private void assertError(Runnable operation, ErrorCode code) {
        assertThatThrownBy(operation::run).isInstanceOfSatisfying(BusinessException.class,
                exception -> assertThat(exception.getErrorCode()).isEqualTo(code));
    }

    @TestConfiguration
    static class CatalogConfig {
        @Bean
        @Primary
        TutorContentCatalog practiceCatalog() {
            return PracticeCatalog.load();
        }
    }

    @Test
    @DisplayName("주문 없이 세 답변을 마쳐야 완료되며 한 회차의 퀴즈는 한 번만 제출한다")
    void complete_requiresAllAnswers_answerOnly() {
        // given
        tutorial = tutorContentCatalog.findTutorial("t25").orElseThrow();
        var answers = List.<Attempt>of(
                new Attempt.Submission("s1", new Answer(Type.SELECT, "sell-price", null, null, null)),
                new Attempt.Submission("s2", new Answer(Type.CHOICE, null, "prior-bid", null, null)),
                new Attempt.Submission("s3", new Answer(Type.NUMBER, null, null, BigDecimal.ZERO, "주")));

        // when
        for (int index = 0; index < answers.size(); index++) {
            var missing = new ArrayList<>(answers);
            missing.remove(index);
            assertError(() -> tutorialProgressService.complete(memberId, "t25", missing),
                    ErrorCode.TUTOR_ACTION_LOG_INVALID);
        }
        assertError(() -> tutorialProgressService.complete(memberId, "t25", List.of(
                new SandboxAction("s1", ActionType.HOLD, null, null, null, null))),
                ErrorCode.TUTOR_ACTION_LOG_INVALID);
        assertThat(countCompletions()).isZero();
        var completion = tutorialProgressService.complete(memberId, "t25", answers);
        var quiz = tutorQuizService.submit(memberId, completion.completionId(), correctAnswers());

        // then
        assertThat(countCompletions()).isOne();
        assertThat(completion.firstTryCorrectCount()).isEqualTo(3);
        assertThat(quiz.passed()).isTrue();
        assertError(() -> tutorQuizService.submit(memberId, completion.completionId(), correctAnswers()),
                ErrorCode.TUTOR_QUIZ_LOCKED);
    }

    @Test
    @DisplayName("예약 사유와 예시 취소를 답해도 대기 주문은 유지되며 마지막 답까지 있어야 완료된다")
    void complete_replaysMixedSteps_exampleCancellation() {
        // given
        var lesson = tutorContentCatalog.findTutorial("t31").orElseThrow();
        var history = List.<Attempt>of(lesson.steps().get(0).solution(),
                new Attempt.Submission("b", new Answer(Type.CHOICE, null, "cash-reserved", null, null)),
                lesson.steps().get(2).solution(),
                new Attempt.Submission("d", new Answer(Type.CHOICE, null, "released-in-example", null, null)));

        // when
        for (int index : List.of(1, 3)) {
            var entry = tutorialProgressService.getStepPortfolio("t31", history.get(index).stepId(),
                    history.subList(0, index)).portfolio();
            var result = tutorialProgressService.check("t31", history.subList(0, index + 1));
            assertThat(result.portfolio()).isEqualTo(entry);
            assertThat(entry.cash() - entry.reservedCash()).isEqualTo(index == 1 ? 62000 : 2000);
            assertThat(entry.pendingOrders()).hasSize(1);
        }
        assertError(() -> tutorialProgressService.complete(memberId, "t31", history.subList(0, 3)),
                ErrorCode.TUTOR_ACTION_LOG_INVALID);
        assertError(() -> tutorialProgressService.complete(memberId, "t31", history.subList(1, 4)),
                ErrorCode.TUTOR_ACTION_LOG_INVALID);
        var result = tutorialProgressService.complete(memberId, "t31", history);

        // then
        assertThat(countCompletions()).isOne();
        assertThat(result.firstTryCorrectCount()).isEqualTo(4);
        assertThat(result.quiz().questions()).hasSize(1);
    }
}
