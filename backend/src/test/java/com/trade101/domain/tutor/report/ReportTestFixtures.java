package com.trade101.domain.tutor.report;

import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;
import com.trade101.domain.tutor.content.TutorContentCatalog;
import com.trade101.domain.tutor.content.TutorContentLoader;
import com.trade101.domain.tutor.content.model.StepType;
import com.trade101.domain.tutor.entity.QuizAttempt;
import com.trade101.domain.tutor.entity.QuizAttemptAnswer;
import com.trade101.domain.tutor.entity.TutorialCompletion;
import com.trade101.domain.tutor.repository.QuizAttemptRepository;
import com.trade101.domain.tutor.repository.TutorialCompletionRepository;
import com.trade101.domain.tutor.repository.TutorialStepResultRepository;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import org.springframework.test.util.ReflectionTestUtils;
import tools.jackson.databind.json.JsonMapper;

final class ReportTestFixtures {
    static final TutorContentCatalog CATALOG = new TutorContentCatalog(new TutorContentLoader(
            JsonMapper.builder().build()));
    static final Instant NOW = Instant.parse("2026-12-22T00:00:00Z");

    static LearningHistory history(int runs, boolean submitLatest, boolean legacy) {
        var completions = new ArrayList<TutorialCompletion>();
        var steps = new ArrayList<TutorialStepResultRepository.HistoryRow>();
        var quizzes = new ArrayList<QuizAttempt>();
        long id = 0;
        for (int run = 0; run < runs; run++) {
            for (var tutorial : CATALOG.tutorialsInOrder()) {
                var time = NOW.plusSeconds(++id);
                var completion = new TutorialCompletion(7, tutorial.id(), 0, 0, time);
                ReflectionTestUtils.setField(completion, "id", id);
                completions.add(completion);
                if (!legacy) {
                    for (var step : tutorial.steps()) {
                        if (step.type() != StepType.INFO) {
                            steps.add(new TutorialStepResultRepository.HistoryRow(id, tutorial.id(), step.id(),
                                    run % 3 == 0, run % 3 == 1 ? "EXHAUSTED" : "CORRECT", time));
                        }
                    }
                }
                if (run < runs - 1 || submitLatest) {
                    var answers = new HashSet<QuizAttemptAnswer>();
                    for (var question : tutorial.quiz().questions()) {
                        answers.add(new QuizAttemptAnswer(question.id(), question.choices().get(0).id(),
                                run % 2 == 0, question.concept()));
                    }
                    var quiz = new QuizAttempt(completion, 0, answers.size(), false, time, answers);
                    ReflectionTestUtils.setField(quiz, "id", id);
                    quizzes.add(quiz);
                }
            }
        }
        return reader(completions, steps, quizzes).read(7);
    }

    static LearningHistoryReader reader(List<TutorialCompletion> completions,
            List<TutorialStepResultRepository.HistoryRow> steps, List<QuizAttempt> quizzes) {
        var completionRepository = mock(TutorialCompletionRepository.class);
        var stepRepository = mock(TutorialStepResultRepository.class);
        var quizRepository = mock(QuizAttemptRepository.class);
        when(completionRepository.findByMemberIdOrderByCompletedAtAscIdAsc(7)).thenReturn(completions);
        when(stepRepository.findHistoryByMemberId(7)).thenReturn(steps);
        when(quizRepository.findHistoryByMemberId(7)).thenReturn(quizzes);
        return new LearningHistoryReader(CATALOG, stepRepository, completionRepository, quizRepository);
    }
}
