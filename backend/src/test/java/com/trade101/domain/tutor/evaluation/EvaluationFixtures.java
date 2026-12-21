package com.trade101.domain.tutor.evaluation;

import com.trade101.domain.tutor.content.model.LearningArea;
import com.trade101.domain.tutor.evaluation.model.EvaluationConcept;
import com.trade101.domain.tutor.evaluation.model.EvaluationInput;
import com.trade101.domain.tutor.evaluation.model.EvaluationTarget;
import com.trade101.domain.tutor.evaluation.model.ItemKey;
import com.trade101.domain.tutor.evaluation.model.ItemKind;
import com.trade101.domain.tutor.evaluation.model.PracticeFinalResult;
import com.trade101.domain.tutor.evaluation.model.PracticeRecord;
import com.trade101.domain.tutor.evaluation.model.QuizRecord;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;

final class EvaluationFixtures {
    static final Instant TIME = Instant.parse("2026-12-21T00:00:00Z");

    private final List<EvaluationConcept> concepts = new ArrayList<>();
    private final List<EvaluationTarget> targets = new ArrayList<>();
    private final List<PracticeRecord> practiceRecords = new ArrayList<>();
    private final List<QuizRecord> quizRecords = new ArrayList<>();

    EvaluationFixtures concept(String conceptId, LearningArea area) {
        concepts.add(new EvaluationConcept(conceptId, area));
        return this;
    }

    EvaluationFixtures practice(String tutorialId, String itemId, String conceptId, boolean guided) {
        targets.add(new EvaluationTarget(new ItemKey(tutorialId, ItemKind.PRACTICE, itemId), conceptId, guided));
        return this;
    }

    EvaluationFixtures quiz(String tutorialId, String itemId, String conceptId) {
        targets.add(new EvaluationTarget(new ItemKey(tutorialId, ItemKind.QUIZ, itemId), conceptId, false));
        return this;
    }

    EvaluationFixtures firstTry(String tutorialId, String itemId) {
        return practiceResult(tutorialId, itemId, true, PracticeFinalResult.CORRECT, TIME, 1);
    }

    EvaluationFixtures retry(String tutorialId, String itemId) {
        return practiceResult(tutorialId, itemId, false, PracticeFinalResult.CORRECT, TIME, 1);
    }

    EvaluationFixtures exhausted(String tutorialId, String itemId) {
        return practiceResult(tutorialId, itemId, false, PracticeFinalResult.EXHAUSTED, TIME, 1);
    }

    EvaluationFixtures practiceResult(String tutorialId, String itemId, boolean firstTryCorrect,
                                      PracticeFinalResult result, Instant time, long sequence) {
        practiceRecords.add(new PracticeRecord(new ItemKey(tutorialId, ItemKind.PRACTICE, itemId),
                firstTryCorrect, result, time, sequence));
        return this;
    }

    EvaluationFixtures quizResult(String tutorialId, String itemId, boolean correct) {
        return quizResult(tutorialId, itemId, correct, TIME, 1);
    }

    EvaluationFixtures quizResult(String tutorialId, String itemId, boolean correct, Instant time, long sequence) {
        quizRecords.add(new QuizRecord(new ItemKey(tutorialId, ItemKind.QUIZ, itemId), correct, time, sequence));
        return this;
    }

    EvaluationInput build() {
        return new EvaluationInput(concepts, targets, practiceRecords, quizRecords);
    }
}
