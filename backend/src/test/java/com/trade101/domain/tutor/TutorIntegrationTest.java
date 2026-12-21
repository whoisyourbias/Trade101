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
import com.trade101.domain.tutor.sandbox.StepFinalResult;
import com.trade101.domain.tutor.sandbox.StepFinalResult.FinalResult;
import com.trade101.domain.tutor.sandbox.StepResult;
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

    @Test
    @DisplayName("다섯 번의 답변을 실습별 최종 결과 세 건과 한 회차의 집계로 저장한다")
    void complete_storesFinalSteps_fiveAttempts() {
        // given
        var answers = fiveAttempts();

        // when
        var completion = tutorialProgressService.complete(memberId, "t25", answers);

        // then
        assertCounts(completion.completionId(), 1, 1);
        assertThat(storedSteps(completion.completionId())).hasSize(3).containsExactly(
                new StepFinalResult("s1", StepType.ANSWER, "order-type", false, true, FinalResult.CORRECT),
                new StepFinalResult("s2", StepType.ANSWER, "order-type", false, false, FinalResult.CORRECT),
                new StepFinalResult("s3", StepType.ANSWER, "order-amend-cancel", false, false, FinalResult.EXHAUSTED));
    }

    @Test
    @DisplayName("기본 수업은 설명을 건너뛰고 따라 하기 행동만 각각 2개, 3개, 3개 저장한다")
    void complete_storesGuidedActions_defaultTutorials() {
        // given
        for (int index = 1; index <= 3; index++) {
            tutorial = tutorContentCatalog.findTutorial("tutorial-0" + index).orElseThrow();
            var actions = solutions();

            // when
            var result = tutorialProgressService.complete(memberId, tutorial.id(), actions);

            // then
            var steps = storedSteps(result.completionId());
            assertCounts(result.completionId(), actions.size(), 0);
            assertThat(steps).hasSize(index == 1 ? 2 : 3).allMatch(step -> step.guided()
                    && step.stepType() == StepType.ACTION && step.firstTryCorrect()
                    && step.finalResult() == FinalResult.CORRECT);
            assertThat(steps).extracting(StepFinalResult::stepId)
                    .containsExactlyElementsOf(actions.stream().map(SandboxAction::stepId).toList());
        }
    }

    private List<Attempt> fiveAttempts() {
        return List.of(new Attempt.Submission("s1", new Answer(Type.SELECT, "sell-price", null, null, null)),
                new Attempt.Submission("s2", new Answer(Type.CHOICE, null, "wrong-bid", null, null)),
                new Attempt.Submission("s2", new Answer(Type.CHOICE, null, "prior-bid", null, null)),
                number("s3", 1, "주"), number("s3", 2, "주"));
    }

    private void assertCounts(long completionId, int correct, int exhausted) {
        assertThat(jdbc.queryForMap("""
                SELECT first_try_correct_count, exhausted_count FROM tutorial_completions
                WHERE id = ? AND member_id = ?
                """, completionId, memberId))
                .containsEntry("first_try_correct_count", correct).containsEntry("exhausted_count", exhausted);
    }

    private List<StepFinalResult> storedSteps(long completionId) {
        return jdbc.query("""
                SELECT * FROM tutorial_step_results WHERE tutorial_completion_id = ? ORDER BY step_order
                """, (row, index) -> {
            assertThat(row.getInt("step_order")).isEqualTo(index + 1);
            return new StepFinalResult(row.getString("step_id"), StepType.valueOf(row.getString("step_type")),
                    row.getString("concept_id"), row.getBoolean("guided"), row.getBoolean("first_try_correct"),
                    FinalResult.valueOf(row.getString("final_result")));
        }, completionId);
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
        assertCounts(result.completionId(), 4, 0);
        assertThat(storedSteps(result.completionId())).containsExactly(
                new StepFinalResult("a", StepType.ACTION, "deposit-and-orderable-cash", true, true, FinalResult.CORRECT),
                new StepFinalResult("b", StepType.ANSWER, "deposit-and-orderable-cash", false, true, FinalResult.CORRECT),
                new StepFinalResult("c", StepType.ACTION, "cash-and-holding-change", true, true, FinalResult.CORRECT),
                new StepFinalResult("d", StepType.ANSWER, "deposit-and-orderable-cash", false, true, FinalResult.CORRECT));
        assertThat(result.quiz().questions()).hasSize(1);
    }

    @Test
    @DisplayName("4-1 대기 매수 체결 후 평균단가와 평가금액을 같은 잔고로 재시도하고 완료한다")
    void complete_preservesValuation_pendingBuyAndRetries() {
        // given
        var steps = tutorContentCatalog.findTutorial("pnl41").orElseThrow().steps();
        var history = new ArrayList<Attempt>(List.of(steps.get(0).solution(), steps.get(1).solution()));
        var pending = tutorialProgressService.check("pnl41", history).portfolio();

        // when
        var entry = tutorialProgressService.getStepPortfolio("pnl41", "averagePrice", history).portfolio();
        history.add(number("averagePrice", 9000, "원"));
        var wrongAverage = tutorialProgressService.check("pnl41", history);
        history.add(number("averagePrice", 8500, "원"));
        var average = tutorialProgressService.check("pnl41", history);
        history.add(number("marketValue", 420000, "원"));
        var wrongValue = tutorialProgressService.check("pnl41", history);
        history.add(number("marketValue", 360000, "원"));
        var value = tutorialProgressService.check("pnl41", history);
        var completion = tutorialProgressService.complete(memberId, "pnl41", history);

        // then
        assertThat(pending.reservedCash()).isEqualTo(240000);
        assertThat(entry.reservedCash()).isZero();
        assertThat(entry.holdings().get(0).averagePrice()).isEqualTo(8500);
        assertThat(entry.totalMarketValue()).isEqualTo(360000);
        assertThat(entry.totalAssets()).isEqualTo(420000);
        for (var wrong : List.of(wrongAverage, wrongValue)) {
            assertThat(wrong.result()).isEqualTo(StepResult.INCORRECT);
            assertThat(wrong.canRetry()).isTrue();
            assertThat(wrong.portfolio()).isEqualTo(entry);
        }
        for (var corrected : List.of(average, value)) {
            assertThat(corrected.result()).isEqualTo(StepResult.CORRECT);
            assertThat(corrected.attempt()).isEqualTo(2);
            assertThat(corrected.portfolio()).isEqualTo(entry);
        }
        assertThat(completion.firstTryCorrectCount()).isEqualTo(2);
        assertThat(completion.exhaustedCount()).isZero();
    }

    @Test
    @DisplayName("4-2 첫 오답 재전송은 소진되지 않고 실현손익과 평가손익을 구분하여 완료한다")
    void complete_distinguishesProfit_repeatedWrongAnswer() {
        // given
        var steps = tutorContentCatalog.findTutorial("pnl42").orElseThrow().steps();
        var history = new ArrayList<Attempt>(List.of(steps.get(0).solution(), steps.get(1).solution()));
        var entry = tutorialProgressService.getStepPortfolio("pnl42", "profit", history).portfolio();
        var wrong = number("profit", 12000, "원");
        history.add(wrong);

        // when
        var first = tutorialProgressService.check("pnl42", history);
        var repeated = tutorialProgressService.check("pnl42", history);
        assertError(() -> tutorialProgressService.getStepPortfolio("pnl42", "loss", history),
                ErrorCode.TUTOR_ACTION_LOG_INVALID);
        history.add(wrong);
        var exhausted = tutorialProgressService.check("pnl42", history);
        var down = tutorialProgressService.getStepPortfolio("pnl42", "loss", history).portfolio();
        history.add(number("loss", -6000, "원"));
        var completion = tutorialProgressService.complete(memberId, "pnl42", history);

        // then
        assertThat(first).isEqualTo(repeated);
        assertThat(first.canRetry()).isTrue();
        assertThat(first.revealedAnswer()).isNull();
        assertThat(first.portfolio()).isEqualTo(entry);
        assertThat(exhausted.portfolio()).isEqualTo(entry);
        assertThat(exhausted.revealedAnswer().value()).isEqualByComparingTo("8000");
        assertThat(down.realizedPnl()).isEqualTo(8000);
        assertThat(down.totalUnrealizedPnl()).isEqualTo(-6000);
        assertThat(completion.firstTryCorrectCount()).isEqualTo(3);
        assertThat(completion.exhaustedCount()).isOne();
    }

    private Attempt.Submission number(String step, long value, String unit) {
        return new Attempt.Submission(step, new Answer(Type.NUMBER, null, null, BigDecimal.valueOf(value), unit));
    }

    @Test
    @DisplayName("4-4 손익률과 비중은 현금을 제외하고 미보유 종목에서도 계좌 합계를 읽는다")
    void complete_usesPortfolioValues_twoStocks() {
        // given
        var steps = tutorContentCatalog.findTutorial("pnl44").orElseThrow().steps();
        var history = new ArrayList<Attempt>(List.of(steps.get(0).solution(), steps.get(1).solution()));
        var wrong = new Attempt.Submission("rate", new Answer(Type.NUMBER, null, null, new BigDecimal("-0.1"), "%"));

        // when
        history.add(wrong);
        var first = tutorialProgressService.check("pnl44", history);
        history.add(number("rate", -10, "%"));
        history.add(steps.get(3).solution());
        var entry = tutorialProgressService.getStepPortfolio("pnl44", "weight", history);
        history.add(new Attempt.Submission("weight", new Answer(Type.NUMBER, null, null, new BigDecimal("52.17"), "%")));
        var wrongWeight = tutorialProgressService.check("pnl44", history);
        history.add(number("weight", 80, "%"));
        var corrected = tutorialProgressService.check("pnl44", history);
        history.add(steps.get(5).solution());
        history.add(number("amount", 240000, "원"));
        history.add(number("empty", 0, "%"));
        var completion = tutorialProgressService.complete(memberId, "pnl44", history);

        // then
        assertThat(first.canRetry()).isTrue();
        assertThat(first.portfolio().totalReturnRate()).isEqualByComparingTo("-10");
        assertThat(wrongWeight.canRetry()).isTrue();
        assertThat(corrected.portfolio()).isEqualTo(entry.portfolio());
        assertThat(corrected.portfolio().realizedPnl()).isEqualTo(10000);
        assertThat(completion.firstTryCorrectCount()).isEqualTo(6);
        assertThat(completion.exhaustedCount()).isZero();
    }
}
