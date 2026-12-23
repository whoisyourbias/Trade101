package com.trade101.domain.tutor.report.eval;

import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.trade101.domain.tutor.content.TutorContentCatalog;
import com.trade101.domain.tutor.content.model.Question;
import com.trade101.domain.tutor.content.model.Step;
import com.trade101.domain.tutor.content.model.StepType;
import com.trade101.domain.tutor.content.model.Tutorial;
import com.trade101.domain.tutor.entity.QuizAttempt;
import com.trade101.domain.tutor.entity.QuizAttemptAnswer;
import com.trade101.domain.tutor.entity.TutorialCompletion;
import com.trade101.domain.tutor.report.LearningHistory;
import com.trade101.domain.tutor.report.LearningHistoryReader;
import com.trade101.domain.tutor.repository.QuizAttemptRepository;
import com.trade101.domain.tutor.repository.TutorialCompletionRepository;
import com.trade101.domain.tutor.repository.TutorialStepResultRepository;
import com.trade101.domain.tutor.repository.TutorialStepResultRepository.HistoryRow;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;
import org.springframework.test.util.ReflectionTestUtils;

/**
 * 페르소나를 저장소가 돌려줄 행으로 바꾼 뒤 실제 {@link LearningHistoryReader}로 읽는다.
 * DB 없이도 서비스와 같은 변환 경로를 거치게 하려고 저장소만 대역으로 둔다.
 */
final class PersonaLearningHistoryFactory {
    private static final long MEMBER_ID = 7;
    private static final Instant FIRST_COMPLETED_AT = Instant.parse("2026-12-01T00:00:00Z");

    private final TutorContentCatalog tutorContentCatalog;

    PersonaLearningHistoryFactory(TutorContentCatalog tutorContentCatalog) {
        this.tutorContentCatalog = tutorContentCatalog;
    }

    LearningHistory create(ReportEvalPersona persona) {
        var completions = new ArrayList<TutorialCompletion>();
        var stepRows = new ArrayList<HistoryRow>();
        var quizAttempts = new ArrayList<QuizAttempt>();
        long completionId = 0;
        for (ReportEvalPersona.Run run : persona.history()) {
            completionId++;
            String where = persona.id() + " 회차 " + completionId;
            Tutorial tutorial = tutorContentCatalog.findTutorial(run.tutorial())
                    .orElseThrow(() -> new IllegalArgumentException(where + ": 없는 튜토리얼 " + run.tutorial()));
            Instant completedAt = FIRST_COMPLETED_AT.plus(Duration.ofHours(completionId));

            List<HistoryRow> rows = stepRows(where, tutorial, run.steps(), completionId, completedAt);
            stepRows.addAll(rows);
            var completion = new TutorialCompletion(MEMBER_ID, tutorial.id(),
                    (int) rows.stream().filter(HistoryRow::firstTryCorrect).count(),
                    (int) rows.stream().filter(row -> row.finalResult().equals("EXHAUSTED")).count(), completedAt);
            ReflectionTestUtils.setField(completion, "id", completionId);
            completions.add(completion);

            if (run.quiz() != null) {
                quizAttempts.add(quizAttempt(where, tutorial, run.quiz(), completion, completedAt.plusSeconds(1)));
            }
        }
        return reader(completions, stepRows, quizAttempts).read(MEMBER_ID);
    }

    private List<HistoryRow> stepRows(String where, Tutorial tutorial, Map<String, String> outcomes,
            long completionId, Instant completedAt) {
        List<Step> judgedSteps = tutorial.steps().stream().filter(step -> step.type() != StepType.INFO).toList();
        Set<String> independentStepIds = judgedSteps.stream().filter(step -> !Boolean.TRUE.equals(step.guided()))
                .map(Step::id).collect(Collectors.toSet());
        // 완료 회차에는 판정 단계가 모두 기록되므로 독립 단계 결과가 빠지거나 남으면 잘못 쓴 페르소나다.
        if (!independentStepIds.equals(outcomes.keySet())) {
            throw new IllegalArgumentException(where + ": " + tutorial.id() + " 독립 실습 키는 "
                    + independentStepIds + "여야 함. 받은 키 " + outcomes.keySet());
        }

        var rows = new ArrayList<HistoryRow>();
        for (Step step : judgedSteps) {
            String outcome = Boolean.TRUE.equals(step.guided()) ? "FIRST_TRY_CORRECT" : outcomes.get(step.id());
            rows.add(switch (outcome) {
                case "FIRST_TRY_CORRECT" -> new HistoryRow(completionId, tutorial.id(), step.id(), true, "CORRECT",
                        completedAt);
                case "RETRY_CORRECT" -> new HistoryRow(completionId, tutorial.id(), step.id(), false, "CORRECT",
                        completedAt);
                case "EXHAUSTED" -> new HistoryRow(completionId, tutorial.id(), step.id(), false, "EXHAUSTED",
                        completedAt);
                default -> throw new IllegalArgumentException(where + ": 알 수 없는 실습 결과 " + outcome);
            });
        }
        return rows;
    }

    private QuizAttempt quizAttempt(String where, Tutorial tutorial, Map<String, ReportEvalPersona.QuizAnswer> quiz,
            TutorialCompletion completion, Instant submittedAt) {
        Set<String> questionIds = tutorial.quiz().questions().stream().map(Question::id).collect(Collectors.toSet());
        if (!questionIds.equals(quiz.keySet())) {
            throw new IllegalArgumentException(where + ": " + tutorial.id() + " 퀴즈 키는 " + questionIds
                    + "여야 함. 받은 키 " + quiz.keySet());
        }

        var answers = new HashSet<QuizAttemptAnswer>();
        for (Question question : tutorial.quiz().questions()) {
            String choiceId = quiz.get(question.id()).choice();
            boolean choiceExists = question.choices().stream().anyMatch(choice -> choice.id().equals(choiceId));
            if (!choiceExists) {
                throw new IllegalArgumentException(where + ": " + question.id() + "에 없는 보기 " + choiceId);
            }
            answers.add(new QuizAttemptAnswer(question.id(), choiceId, question.answerId().equals(choiceId),
                    question.concept()));
        }
        int score = (int) answers.stream().filter(QuizAttemptAnswer::isCorrect).count();
        var quizAttempt = new QuizAttempt(completion, score, answers.size(), score == answers.size(), submittedAt,
                answers);
        ReflectionTestUtils.setField(quizAttempt, "id", completion.getId());
        return quizAttempt;
    }

    private LearningHistoryReader reader(List<TutorialCompletion> completions, List<HistoryRow> stepRows,
            List<QuizAttempt> quizAttempts) {
        var completionRepository = mock(TutorialCompletionRepository.class);
        var stepResultRepository = mock(TutorialStepResultRepository.class);
        var quizAttemptRepository = mock(QuizAttemptRepository.class);
        when(completionRepository.findByMemberIdOrderByCompletedAtAscIdAsc(MEMBER_ID)).thenReturn(completions);
        when(stepResultRepository.findHistoryByMemberId(MEMBER_ID)).thenReturn(stepRows);
        when(quizAttemptRepository.findHistoryByMemberId(MEMBER_ID)).thenReturn(quizAttempts);
        return new LearningHistoryReader(tutorContentCatalog, stepResultRepository, completionRepository,
                quizAttemptRepository);
    }
}
