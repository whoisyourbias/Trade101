package com.trade101.domain.tutor.report;

import com.trade101.domain.tutor.content.TutorContentCatalog;
import com.trade101.domain.tutor.entity.QuizAttempt;
import com.trade101.domain.tutor.entity.QuizAttemptAnswer;
import com.trade101.domain.tutor.entity.TutorialCompletion;
import com.trade101.domain.tutor.evaluation.EvaluationTargetFactory;
import com.trade101.domain.tutor.evaluation.model.EvaluationInput;
import com.trade101.domain.tutor.evaluation.model.ItemKey;
import com.trade101.domain.tutor.evaluation.model.ItemKind;
import com.trade101.domain.tutor.evaluation.model.ItemOutcome;
import com.trade101.domain.tutor.evaluation.model.PracticeFinalResult;
import com.trade101.domain.tutor.evaluation.model.PracticeRecord;
import com.trade101.domain.tutor.evaluation.model.QuizRecord;
import com.trade101.domain.tutor.repository.QuizAttemptRepository;
import com.trade101.domain.tutor.repository.TutorialCompletionRepository;
import com.trade101.domain.tutor.repository.TutorialStepResultRepository;
import com.trade101.domain.tutor.repository.TutorialStepResultRepository.HistoryRow;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

@Component
public class LearningHistoryReader {
    private final TutorContentCatalog tutorContentCatalog;
    private final TutorialStepResultRepository tutorialStepResultRepository;
    private final TutorialCompletionRepository tutorialCompletionRepository;
    private final QuizAttemptRepository quizAttemptRepository;

    public LearningHistoryReader(TutorContentCatalog tutorContentCatalog,
            TutorialStepResultRepository tutorialStepResultRepository,
            TutorialCompletionRepository tutorialCompletionRepository, QuizAttemptRepository quizAttemptRepository) {
        this.tutorContentCatalog = tutorContentCatalog;
        this.tutorialStepResultRepository = tutorialStepResultRepository;
        this.tutorialCompletionRepository = tutorialCompletionRepository;
        this.quizAttemptRepository = quizAttemptRepository;
    }

    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public LearningHistory read(long memberId) {
        List<TutorialCompletion> completions = tutorialCompletionRepository
                .findByMemberIdOrderByCompletedAtAscIdAsc(memberId);
        List<HistoryRow> steps = tutorialStepResultRepository.findHistoryByMemberId(memberId);
        List<QuizAttempt> quizzes = quizAttemptRepository.findHistoryByMemberId(memberId);
        Map<ItemKey, List<LearningHistory.Judgement>> judgements = new HashMap<>();
        List<PracticeRecord> practices = new ArrayList<>();
        List<QuizRecord> quizRecords = new ArrayList<>();
        for (HistoryRow step : steps) {
            ItemKey key = new ItemKey(step.tutorialId(), ItemKind.PRACTICE, step.stepId());
            PracticeFinalResult result = PracticeFinalResult.valueOf(step.finalResult());
            practices.add(new PracticeRecord(key, step.firstTryCorrect(), result, step.completedAt(),
                    step.completionId()));
            ItemOutcome outcome = result == PracticeFinalResult.EXHAUSTED ? ItemOutcome.EXHAUSTED
                    : step.firstTryCorrect() ? ItemOutcome.FIRST_TRY_CORRECT : ItemOutcome.RETRY_CORRECT;
            judgements.computeIfAbsent(key, ignored -> new ArrayList<>())
                    .add(new LearningHistory.Judgement(outcome, null));
        }
        Set<Long> submittedCompletionIds = new HashSet<>();
        for (QuizAttempt quiz : quizzes) {
            submittedCompletionIds.add(quiz.getTutorialCompletionId());
            for (QuizAttemptAnswer answer : quiz.getAnswers()) {
                ItemKey key = new ItemKey(quiz.getTutorialId(), ItemKind.QUIZ, answer.getQuestionId());
                quizRecords.add(new QuizRecord(key, answer.isCorrect(), quiz.getSubmittedAt(), quiz.getId()));
                judgements.computeIfAbsent(key, ignored -> new ArrayList<>()).add(new LearningHistory.Judgement(
                        answer.isCorrect() ? ItemOutcome.QUIZ_CORRECT : ItemOutcome.QUIZ_INCORRECT,
                        answer.getChoiceId()));
            }
        }
        Map<String, Long> latestCompletionIds = new HashMap<>();
        completions.forEach(completion -> latestCompletionIds.put(completion.getTutorialId(), completion.getId()));
        EvaluationInput input = new EvaluationInput(tutorContentCatalog.evaluationConcepts(),
                new EvaluationTargetFactory().create(tutorContentCatalog), practices, quizRecords);
        return new LearningHistory(input, judgements, latestCompletionIds, submittedCompletionIds,
                completions.stream().map(TutorialCompletion::getId).max(Long::compareTo).orElse(null),
                quizzes.stream().map(QuizAttempt::getId).max(Long::compareTo).orElse(null));
    }
}
