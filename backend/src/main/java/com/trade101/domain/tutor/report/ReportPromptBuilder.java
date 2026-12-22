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
                    evaluated.reasons(), reasonDescriptions, ratio(evaluated.firstTryAccuracy()),
                    ratio(evaluated.retrySuccessRate()), items));
        }
        boolean comparable = concepts.stream().flatMap(concept -> concept.items().stream())
                .anyMatch(item -> item.attempts() >= 2);
        return new ReportLearningData(concepts, notStarted, comparable);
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
            String text = tutorial.steps().stream().filter(step -> step.id().equals(key.itemId()))
                    .findFirst().orElseThrow().instruction();
            List<String> outcomes = new ArrayList<>();
            for (int index : selectedIndices(results.size())) {
                outcomes.add((index == results.size() - 1 ? item.outcome() : results.get(index).outcome()).name());
            }
            return new ReportLearningData.ItemData(key.kind(), tutorial.title(), text, results.size(), null, outcomes, null);
        }
        Question question = tutorial.quiz().questions().stream().filter(value -> value.id().equals(key.itemId()))
                .findFirst().orElseThrow();
        List<ReportLearningData.QuizResult> outcomes = new ArrayList<>();
        for (int index : selectedIndices(results.size())) {
            LearningHistory.Judgement result = results.get(index);
            ItemOutcome outcome = index == results.size() - 1 ? item.outcome() : result.outcome();
            String chosen = question.choices().stream().filter(choice -> choice.id().equals(result.choiceId()))
                    .map(choice -> choice.text()).findFirst().orElse(null);
            outcomes.add(new ReportLearningData.QuizResult(outcome == ItemOutcome.QUIZ_CORRECT
                    ? "CORRECT" : "INCORRECT", chosen));
        }
        List<?> quizHistory = outcomes.isEmpty() ? List.of("NOT_SUBMITTED") : outcomes;
        return new ReportLearningData.ItemData(key.kind(), tutorial.title(), question.question(), results.size(),
                history.latestRunNotSubmitted(key.tutorialId()) ? Boolean.TRUE : null, quizHistory,
                learningReportProperties.isIncludeExplanation() ? question.explanation() : null);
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
