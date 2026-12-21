package com.trade101.domain.tutor.evaluation;

import com.trade101.domain.tutor.content.model.LearningArea;
import com.trade101.domain.tutor.evaluation.model.AreaEvaluation;
import com.trade101.domain.tutor.evaluation.model.ConceptEvaluation;
import com.trade101.domain.tutor.evaluation.model.EvaluationConcept;
import com.trade101.domain.tutor.evaluation.model.EvaluationInput;
import com.trade101.domain.tutor.evaluation.model.EvaluationTarget;
import com.trade101.domain.tutor.evaluation.model.ItemEvaluation;
import com.trade101.domain.tutor.evaluation.model.ItemKey;
import com.trade101.domain.tutor.evaluation.model.ItemKind;
import com.trade101.domain.tutor.evaluation.model.ItemOutcome;
import com.trade101.domain.tutor.evaluation.model.LearningEvaluation;
import com.trade101.domain.tutor.evaluation.model.MasteryReason;
import com.trade101.domain.tutor.evaluation.model.MasteryStatus;
import com.trade101.domain.tutor.evaluation.model.PracticeFinalResult;
import com.trade101.domain.tutor.evaluation.model.PracticeRecord;
import com.trade101.domain.tutor.evaluation.model.QuizRecord;
import com.trade101.domain.tutor.evaluation.model.Ratio;
import java.math.BigInteger;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Function;
import java.util.stream.Collectors;

public class LearningEvaluator {
    private static final Comparator<PracticeRecord> PRACTICE_ORDER = Comparator
            .comparing(PracticeRecord::judgedAt).thenComparingLong(PracticeRecord::sequence);
    private static final Comparator<QuizRecord> QUIZ_ORDER = Comparator
            .comparing(QuizRecord::submittedAt).thenComparingLong(QuizRecord::sequence);
    private static final Comparator<ItemKey> ITEM_ORDER = Comparator.comparing(ItemKey::tutorialId)
            .thenComparing(ItemKey::kind).thenComparing(ItemKey::itemId);

    public LearningEvaluation evaluate(EvaluationInput input) {
        Map<String, List<EvaluationTarget>> targetsByConcept = input.targets().stream()
                .collect(Collectors.groupingBy(EvaluationTarget::conceptId));
        Map<ItemKey, PracticeRecord> latestPractices = latestPractices(input.practiceRecords());
        Map<ItemKey, QuizRecord> latestQuizzes = latestQuizzes(input.quizRecords());

        List<ConceptEvaluation> concepts = input.concepts().stream()
                .sorted(Comparator.comparing(EvaluationConcept::area).thenComparing(EvaluationConcept::conceptId))
                .map(concept -> evaluateConcept(concept, targetsByConcept.getOrDefault(concept.conceptId(), List.of()),
                        latestPractices, latestQuizzes))
                .toList();
        List<AreaEvaluation> areas = Arrays.stream(LearningArea.values())
                .map(area -> evaluateArea(area, concepts)).toList();

        return new LearningEvaluation(averageProgress(concepts),
                combineRatios(concepts, ConceptEvaluation::firstTryAccuracy),
                combineRatios(concepts, ConceptEvaluation::retrySuccessRate), areas, concepts);
    }

    private AreaEvaluation evaluateArea(LearningArea area, List<ConceptEvaluation> concepts) {
        List<ConceptEvaluation> areaConcepts = concepts.stream().filter(concept -> concept.area() == area).toList();
        List<String> conceptIds = areaConcepts.stream().map(ConceptEvaluation::conceptId).toList();
        return new AreaEvaluation(area, averageProgress(areaConcepts), conceptIds);
    }

    private Integer averageProgress(List<ConceptEvaluation> concepts) {
        BigInteger numerator = BigInteger.ZERO;
        BigInteger denominator = BigInteger.ONE;
        int assignedConceptCount = 0;
        for (ConceptEvaluation concept : concepts) {
            Ratio progress = concept.progress();
            if (progress == null) {
                continue;
            }
            BigInteger conceptDenominator = BigInteger.valueOf(progress.denominator());
            numerator = numerator.multiply(conceptDenominator)
                    .add(BigInteger.valueOf(progress.numerator()).multiply(denominator));
            denominator = denominator.multiply(conceptDenominator);
            BigInteger commonDivisor = numerator.gcd(denominator);
            numerator = numerator.divide(commonDivisor);
            denominator = denominator.divide(commonDivisor);
            assignedConceptCount++;
        }
        if (assignedConceptCount == 0) {
            return null;
        }

        // 반올림 오차가 누적되지 않도록 정확한 분수의 평균을 마지막에 한 번만 반올림한다.
        BigInteger meanDenominator = denominator.multiply(BigInteger.valueOf(assignedConceptCount));
        return numerator.multiply(BigInteger.valueOf(200)).add(meanDenominator)
                .divide(meanDenominator.multiply(BigInteger.TWO)).intValueExact();
    }

    private Ratio combineRatios(List<ConceptEvaluation> concepts, Function<ConceptEvaluation, Ratio> ratioExtractor) {
        int numerator = 0;
        int denominator = 0;
        for (ConceptEvaluation concept : concepts) {
            Ratio ratio = ratioExtractor.apply(concept);
            if (ratio != null) {
                numerator += ratio.numerator();
                denominator += ratio.denominator();
            }
        }
        return Ratio.of(numerator, denominator);
    }

    private Map<ItemKey, PracticeRecord> latestPractices(List<PracticeRecord> practiceRecords) {
        Map<ItemKey, PracticeRecord> latestPractices = new HashMap<>();
        for (PracticeRecord practiceRecord : practiceRecords) {
            latestPractices.merge(practiceRecord.itemKey(), practiceRecord,
                    (previous, candidate) -> PRACTICE_ORDER.compare(previous, candidate) > 0 ? previous : candidate);
        }
        return latestPractices;
    }

    private Map<ItemKey, QuizRecord> latestQuizzes(List<QuizRecord> quizRecords) {
        Map<ItemKey, QuizRecord> latestQuizzes = new HashMap<>();
        for (QuizRecord quizRecord : quizRecords) {
            latestQuizzes.merge(quizRecord.itemKey(), quizRecord,
                    (previous, candidate) -> QUIZ_ORDER.compare(previous, candidate) > 0 ? previous : candidate);
        }
        return latestQuizzes;
    }

    private ConceptEvaluation evaluateConcept(EvaluationConcept concept, List<EvaluationTarget> targets,
                                              Map<ItemKey, PracticeRecord> latestPractices,
                                              Map<ItemKey, QuizRecord> latestQuizzes) {
        List<ItemEvaluation> items = targets.stream()
                .sorted(Comparator.comparing(EvaluationTarget::itemKey, ITEM_ORDER))
                .map(target -> evaluateItem(target, latestPractices, latestQuizzes)).toList();
        int performedCount = 0;
        int firstTryCorrectCount = 0;
        int retryCorrectCount = 0;
        int exhaustedCount = 0;
        int correctQuizCount = 0;
        int incorrectQuizCount = 0;

        for (ItemEvaluation item : items) {
            if (item.outcome() != ItemOutcome.NOT_ATTEMPTED) {
                performedCount++;
            }
            switch (item.outcome()) {
                case FIRST_TRY_CORRECT -> firstTryCorrectCount++;
                case RETRY_CORRECT -> retryCorrectCount++;
                case EXHAUSTED -> exhaustedCount++;
                case QUIZ_CORRECT -> correctQuizCount++;
                case QUIZ_INCORRECT -> incorrectQuizCount++;
                case GUIDED_DONE, NOT_ATTEMPTED -> {
                }
            }
        }

        int judgedPracticeCount = firstTryCorrectCount + retryCorrectCount + exhaustedCount;
        int judgedIndependentItemCount = judgedPracticeCount + correctQuizCount + incorrectQuizCount;
        int correctCount = firstTryCorrectCount + retryCorrectCount + correctQuizCount;
        Ratio progress = Ratio.of(performedCount, targets.size());
        Ratio finalAccuracy = Ratio.of(correctCount, judgedIndependentItemCount);
        Ratio firstTryAccuracy = Ratio.of(firstTryCorrectCount, judgedPracticeCount);
        Ratio retrySuccessRate = Ratio.of(retryCorrectCount, retryCorrectCount + exhaustedCount);
        List<MasteryReason> reasons = masteryReasons(progress, finalAccuracy, judgedIndependentItemCount, correctQuizCount);
        MasteryStatus status = switch (reasons.get(0)) {
            case NO_EVALUATION_ITEMS, NOT_STARTED -> MasteryStatus.NOT_STARTED;
            case ALL_CONDITIONS_MET -> MasteryStatus.MASTERED;
            default -> MasteryStatus.IN_PROGRESS;
        };
        return new ConceptEvaluation(concept.conceptId(), concept.area(), progress, finalAccuracy, status, reasons,
                judgedIndependentItemCount, correctQuizCount, firstTryAccuracy, retrySuccessRate, items);
    }

    private ItemEvaluation evaluateItem(EvaluationTarget target, Map<ItemKey, PracticeRecord> latestPractices,
                                        Map<ItemKey, QuizRecord> latestQuizzes) {
        ItemOutcome outcome;
        if (target.itemKey().kind() == ItemKind.PRACTICE) {
            outcome = practiceOutcome(target, latestPractices.get(target.itemKey()));
        } else {
            QuizRecord quizRecord = latestQuizzes.get(target.itemKey());
            if (quizRecord == null) {
                outcome = ItemOutcome.NOT_ATTEMPTED;
            } else {
                outcome = quizRecord.correct() ? ItemOutcome.QUIZ_CORRECT : ItemOutcome.QUIZ_INCORRECT;
            }
        }
        return new ItemEvaluation(target.itemKey(), target.guided(), outcome);
    }

    private ItemOutcome practiceOutcome(EvaluationTarget target, PracticeRecord practiceRecord) {
        if (practiceRecord == null) {
            return ItemOutcome.NOT_ATTEMPTED;
        }
        if (target.guided()) {
            return ItemOutcome.GUIDED_DONE;
        }
        if (practiceRecord.firstTryCorrect()) {
            return ItemOutcome.FIRST_TRY_CORRECT;
        }
        return practiceRecord.finalResult() == PracticeFinalResult.CORRECT
                ? ItemOutcome.RETRY_CORRECT : ItemOutcome.EXHAUSTED;
    }

    private List<MasteryReason> masteryReasons(Ratio progress, Ratio finalAccuracy,
                                              int judgedIndependentItemCount, int correctQuizCount) {
        if (progress == null) {
            return List.of(MasteryReason.NO_EVALUATION_ITEMS);
        }
        if (progress.numerator() == 0) {
            return List.of(MasteryReason.NOT_STARTED);
        }

        List<MasteryReason> reasons = new ArrayList<>();
        if (progress.numerator() < progress.denominator()) {
            reasons.add(MasteryReason.PROGRESS_INCOMPLETE);
        }
        if (finalAccuracy != null && finalAccuracy.numerator() < finalAccuracy.denominator()) {
            reasons.add(MasteryReason.FINAL_ACCURACY_NOT_PERFECT);
        }
        if (judgedIndependentItemCount < 3) {
            reasons.add(MasteryReason.INSUFFICIENT_INDEPENDENT_ITEMS);
        }
        if (correctQuizCount == 0) {
            reasons.add(MasteryReason.NO_CORRECT_QUIZ);
        }
        return reasons.isEmpty() ? List.of(MasteryReason.ALL_CONDITIONS_MET) : List.copyOf(reasons);
    }
}
