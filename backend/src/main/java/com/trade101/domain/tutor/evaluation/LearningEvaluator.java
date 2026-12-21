package com.trade101.domain.tutor.evaluation;

import com.trade101.domain.tutor.content.model.LearningArea;
import com.trade101.domain.tutor.evaluation.model.AreaEvaluation;
import com.trade101.domain.tutor.evaluation.model.ConceptEvaluation;
import com.trade101.domain.tutor.evaluation.model.EvaluationConcept;
import com.trade101.domain.tutor.evaluation.model.EvaluationInput;
import com.trade101.domain.tutor.evaluation.model.EvaluationTarget;
import com.trade101.domain.tutor.evaluation.model.ItemKey;
import com.trade101.domain.tutor.evaluation.model.ItemKind;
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
import java.util.stream.Collectors;

public class LearningEvaluator {
    private static final Comparator<PracticeRecord> PRACTICE_ORDER = Comparator
            .comparing(PracticeRecord::judgedAt).thenComparingLong(PracticeRecord::sequence);
    private static final Comparator<QuizRecord> QUIZ_ORDER = Comparator
            .comparing(QuizRecord::submittedAt).thenComparingLong(QuizRecord::sequence);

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

        // 리포트 보조 지표가 완성되기 전에는 외부 연동용 결과로 제공하지 않는다.
        return new LearningEvaluation(averageProgress(concepts), null, null, areas, concepts);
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
        int performedCount = 0;
        int judgedIndependentItemCount = 0;
        int correctCount = 0;
        int correctQuizCount = 0;

        for (EvaluationTarget target : targets) {
            if (target.itemKey().kind() == ItemKind.PRACTICE) {
                PracticeRecord practiceRecord = latestPractices.get(target.itemKey());
                if (practiceRecord == null) {
                    continue;
                }
                performedCount++;
                if (!target.guided()) {
                    judgedIndependentItemCount++;
                    if (practiceRecord.finalResult() == PracticeFinalResult.CORRECT) {
                        correctCount++;
                    }
                }
            } else {
                QuizRecord quizRecord = latestQuizzes.get(target.itemKey());
                if (quizRecord == null) {
                    continue;
                }
                performedCount++;
                judgedIndependentItemCount++;
                if (quizRecord.correct()) {
                    correctCount++;
                    correctQuizCount++;
                }
            }
        }

        Ratio progress = Ratio.of(performedCount, targets.size());
        Ratio finalAccuracy = Ratio.of(correctCount, judgedIndependentItemCount);
        List<MasteryReason> reasons = masteryReasons(progress, finalAccuracy, judgedIndependentItemCount, correctQuizCount);
        MasteryStatus status = switch (reasons.get(0)) {
            case NO_EVALUATION_ITEMS, NOT_STARTED -> MasteryStatus.NOT_STARTED;
            case ALL_CONDITIONS_MET -> MasteryStatus.MASTERED;
            default -> MasteryStatus.IN_PROGRESS;
        };
        return new ConceptEvaluation(concept.conceptId(), concept.area(), progress, finalAccuracy, status, reasons,
                judgedIndependentItemCount, correctQuizCount, null, null, List.of());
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
