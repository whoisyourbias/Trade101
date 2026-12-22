package com.trade101.domain.tutor.content;

import com.trade101.domain.tutor.content.model.LearningArea;
import com.trade101.domain.tutor.evaluation.EvaluationTargetFactory;
import com.trade101.domain.tutor.evaluation.model.EvaluationConcept;
import com.trade101.domain.tutor.evaluation.model.EvaluationTarget;
import com.trade101.domain.tutor.evaluation.model.ItemKey;
import com.trade101.domain.tutor.evaluation.model.ItemKind;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;

public final class ConceptCoverage {
    public record Count(LearningArea area, Set<ItemKey> keys) {
        public Count {
            keys = Set.copyOf(keys);
        }

        public int total() {
            return keys.size();
        }

        public int practices() {
            return (int) keys.stream().filter(key -> key.kind() == ItemKind.PRACTICE).count();
        }

        public int quizzes() {
            return total() - practices();
        }

        public int missing() {
            return Math.max(0, 3 - total());
        }

        public int missingQuiz() {
            return Math.max(0, 1 - quizzes());
        }

        public boolean complete() {
            return missing() == 0 && missingQuiz() == 0;
        }
    }

    private ConceptCoverage() {
    }

    public static Map<String, Count> inspect(TutorContentCatalog catalog, Set<String> lessons,
            Map<String, LearningArea> expected, Set<LearningArea> areas) {
        for (String lesson : lessons) {
            if (catalog.findTutorial(lesson).isEmpty()) {
                throw new IllegalArgumentException("등록되지 않은 수업 " + lesson);
            }
        }
        var targets = new EvaluationTargetFactory().create(catalog).stream()
                .filter(target -> lessons.contains(target.itemKey().tutorialId()))
                .toList();
        return inspect(lessons, targets, catalog.evaluationConcepts(), expected, areas);
    }

    static Map<String, Count> inspect(Set<String> lessons, List<EvaluationTarget> targets,
            List<EvaluationConcept> registered, Map<String, LearningArea> expected, Set<LearningArea> areas) {
        var actual = registered.stream().collect(Collectors.toMap(EvaluationConcept::conceptId, EvaluationConcept::area));
        Map<String, Set<ItemKey>> keys = new HashMap<>();
        expected.forEach((id, area) -> {
            if (areas.contains(area)) {
                if (actual.get(id) != area) {
                    throw new IllegalArgumentException("개념 등록 또는 영역 오류 " + id);
                }
                keys.put(id, new HashSet<>());
            }
        });
        Map<ItemKey, String> seen = new HashMap<>();
        for (var target : targets) {
            var key = target.itemKey();
            String concept = target.conceptId();
            if (!lessons.contains(key.tutorialId()) || !expected.containsKey(concept)
                    || actual.get(concept) != expected.get(concept)) {
                throw new IllegalArgumentException("예상 밖 수업 또는 개념 " + target);
            }
            String previous = seen.putIfAbsent(key, concept);
            if (previous != null && !previous.equals(concept)) {
                throw new IllegalArgumentException("문항에 여러 개념 " + key);
            }
            if (!target.guided() && keys.containsKey(concept)) {
                keys.get(concept).add(key);
            }
        }
        return keys.entrySet().stream().collect(Collectors.toUnmodifiableMap(Map.Entry::getKey,
                entry -> new Count(expected.get(entry.getKey()), entry.getValue())));
    }
}
