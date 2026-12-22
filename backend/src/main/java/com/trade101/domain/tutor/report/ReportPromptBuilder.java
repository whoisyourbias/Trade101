package com.trade101.domain.tutor.report;

import com.trade101.domain.tutor.content.TutorContentCatalog;
import com.trade101.domain.tutor.content.model.Concept;
import com.trade101.domain.tutor.content.model.Question;
import com.trade101.domain.tutor.content.model.Tutorial;
import com.trade101.domain.tutor.evaluation.model.ConceptEvaluation;
import com.trade101.domain.tutor.evaluation.model.ItemEvaluation;
import com.trade101.domain.tutor.evaluation.model.ItemKey;
import com.trade101.domain.tutor.evaluation.model.ItemKind;
import com.trade101.domain.tutor.evaluation.model.ItemOutcome;
import com.trade101.domain.tutor.evaluation.model.LearningEvaluation;
import com.trade101.domain.tutor.evaluation.model.MasteryReason;
import com.trade101.domain.tutor.evaluation.model.Ratio;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import org.springframework.core.io.ClassPathResource;
import org.springframework.stereotype.Component;
import tools.jackson.databind.ObjectMapper;

@Component
public class ReportPromptBuilder {
    private final TutorContentCatalog tutorContentCatalog;
    private final ObjectMapper objectMapper;
    private final String instructions;
    private final LearningReportProperties learningReportProperties;

    public ReportPromptBuilder(TutorContentCatalog tutorContentCatalog, ObjectMapper objectMapper,
            LearningReportProperties learningReportProperties) {
        this.learningReportProperties = learningReportProperties;
        this.tutorContentCatalog = tutorContentCatalog;
        this.objectMapper = objectMapper;
        try {
            this.instructions = new ClassPathResource("tutor/report-instructions.md")
                    .getContentAsString(StandardCharsets.UTF_8);
        } catch (IOException exception) {
            throw new UncheckedIOException("학습 리포트 지시문을 읽을 수 없습니다.", exception);
        }
    }

    public String instructions() {
        return instructions;
    }

    public String learningDataJson(ReportLearningData learningData) {
        return objectMapper.writeValueAsString(learningData);
    }

    public ReportLearningData build(LearningHistory history, LearningEvaluation evaluation) {
        List<ReportLearningData.ConceptData> concepts = new ArrayList<>();
        List<String> notStarted = new ArrayList<>();
        for (ConceptEvaluation evaluated : evaluation.concepts()) {
            Concept concept = tutorContentCatalog.findConcept(evaluated.conceptId()).orElseThrow();
            boolean judged = evaluated.items().stream().anyMatch(item -> !item.guided()
                    && item.outcome() != ItemOutcome.NOT_ATTEMPTED);
            if (!judged) {
                notStarted.add(concept.name());
                continue;
            }
            List<ReportLearningData.ItemData> items = new ArrayList<>();
            for (ItemEvaluation item : evaluated.items()) {
                if (include(item, history)) {
                    items.add(itemData(item, history));
                }
            }
            List<String> reasonDescriptions = evaluated.reasons().stream().map(MasteryReason::description).toList();
            concepts.add(new ReportLearningData.ConceptData(concept.name(), concept.summary(), evaluated.status(),
                    evaluated.reasons(), reasonDescriptions, allPracticeFirstTry(items),
                    ratio(evaluated.firstTryAccuracy()), ratio(evaluated.retrySuccessRate()), items));
        }
        boolean comparable = concepts.stream().flatMap(concept -> concept.items().stream())
                .anyMatch(item -> item.attempts() >= 2);
        return new ReportLearningData(concepts, notStarted, comparable);
    }

    /**
     * 모델이 재시도 문항이 섞인 개념을 "첫 시도에 해결"로 묶어 쓰지 않게, 개념 단위 판단을 코드가 미리 내린다.
     * 판정된 실습이 없으면 비교할 근거가 없으므로 넣지 않는다.
     */
    private Boolean allPracticeFirstTry(List<ReportLearningData.ItemData> items) {
        List<ReportLearningData.ItemData> practiceItems = items.stream()
                .filter(item -> item.kind() == ItemKind.PRACTICE).toList();
        if (practiceItems.isEmpty()) {
            return null;
        }
        return practiceItems.stream()
                .allMatch(item -> ItemOutcome.FIRST_TRY_CORRECT.name().equals(item.latest()));
    }

    private boolean include(ItemEvaluation item, LearningHistory history) {
        if (item.guided()) {
            return false;
        }
        return item.outcome() != ItemOutcome.NOT_ATTEMPTED || (item.itemKey().kind() == ItemKind.QUIZ
                && history.latestCompletionIds().containsKey(item.itemKey().tutorialId()));
    }

    private ReportLearningData.ItemData itemData(ItemEvaluation item, LearningHistory history) {
        ItemKey key = item.itemKey();
        Tutorial tutorial = tutorContentCatalog.findTutorial(key.tutorialId()).orElseThrow();
        List<LearningHistory.Judgement> results = history.judgements().getOrDefault(key, List.of());
        if (key.kind() == ItemKind.PRACTICE) {
            return practiceItemData(item, tutorial, results);
        }
        return quizItemData(item, tutorial, results, history);
    }

    private ReportLearningData.ItemData practiceItemData(ItemEvaluation item, Tutorial tutorial,
                                                         List<LearningHistory.Judgement> results) {
        String text = tutorial.steps().stream().filter(step -> step.id().equals(item.itemKey().itemId()))
                .findFirst().orElseThrow().instruction();
        List<ItemOutcome> outcomes = new ArrayList<>();
        for (int index : selectedIndices(results.size())) {
            outcomes.add(index == results.size() - 1 ? item.outcome() : results.get(index).outcome());
        }

        List<String> outcomeNames = outcomes.stream().map(ItemOutcome::name).toList();
        String latest = outcomeNames.isEmpty() ? null : outcomeNames.get(outcomeNames.size() - 1);
        return new ReportLearningData.ItemData(ItemKind.PRACTICE, tutorial.title(), text, results.size(), null,
                latest, change(outcomes.stream().map(this::practiceRank).toList()), outcomeNames, null);
    }

    private ReportLearningData.ItemData quizItemData(ItemEvaluation item, Tutorial tutorial,
                                                     List<LearningHistory.Judgement> results, LearningHistory history) {
        Question question = tutorial.quiz().questions().stream()
                .filter(value -> value.id().equals(item.itemKey().itemId())).findFirst().orElseThrow();
        List<ReportLearningData.QuizResult> outcomes = new ArrayList<>();
        for (int index : selectedIndices(results.size())) {
            LearningHistory.Judgement result = results.get(index);
            ItemOutcome outcome = index == results.size() - 1 ? item.outcome() : result.outcome();
            String chosen = question.choices().stream().filter(choice -> choice.id().equals(result.choiceId()))
                    .map(choice -> choice.text()).findFirst().orElse(null);
            outcomes.add(new ReportLearningData.QuizResult(outcome == ItemOutcome.QUIZ_CORRECT
                    ? "CORRECT" : "INCORRECT", chosen));
        }

        String explanation = learningReportProperties.isIncludeExplanation() ? question.explanation() : null;
        if (outcomes.isEmpty()) {
            return new ReportLearningData.ItemData(ItemKind.QUIZ, tutorial.title(), question.question(), 0,
                    ReportLearningData.QuizSubmission.NEVER_SUBMITTED, null, null, List.of("NOT_SUBMITTED"),
                    explanation);
        }
        ReportLearningData.QuizSubmission submission = history.latestRunNotSubmitted(item.itemKey().tutorialId())
                ? ReportLearningData.QuizSubmission.NOT_SUBMITTED_LATEST
                : ReportLearningData.QuizSubmission.SUBMITTED;
        String latest = outcomes.get(outcomes.size() - 1).result();
        List<Integer> ranks = outcomes.stream().map(result -> "CORRECT".equals(result.result()) ? 1 : 0).toList();
        return new ReportLearningData.ItemData(ItemKind.QUIZ, tutorial.title(), question.question(), results.size(),
                submission, latest, change(ranks), outcomes, explanation);
    }

    private int practiceRank(ItemOutcome outcome) {
        return switch (outcome) {
            case FIRST_TRY_CORRECT -> 2;
            case RETRY_CORRECT -> 1;
            default -> 0;
        };
    }

    private ReportLearningData.ItemChange change(List<Integer> ranks) {
        if (ranks.size() < 2) {
            return null;
        }
        int previous = ranks.get(ranks.size() - 2);
        int latest = ranks.get(ranks.size() - 1);
        if (latest > previous) {
            return ReportLearningData.ItemChange.IMPROVED;
        }
        if (latest < previous) {
            return ReportLearningData.ItemChange.WORSENED;
        }
        return ReportLearningData.ItemChange.UNCHANGED;
    }

    private List<Integer> selectedIndices(int size) {
        if (size == 0) {
            return List.of();
        }
        if (size == 1) {
            return List.of(0);
        }
        if (size == 2) {
            return List.of(0, 1);
        }
        return List.of(0, size - 2, size - 1);
    }

    private String ratio(Ratio ratio) {
        return ratio == null ? null : ratio.numerator() + "/" + ratio.denominator();
    }
}
