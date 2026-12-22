package com.trade101.domain.tutor.content;

import static org.assertj.core.api.Assertions.assertThat;

import com.trade101.domain.tutor.content.model.LearningArea;
import com.trade101.domain.tutor.content.model.StepType;
import com.trade101.domain.tutor.content.model.Tutorial;
import com.trade101.domain.tutor.evaluation.EvaluationTargetFactory;
import com.trade101.domain.tutor.evaluation.model.EvaluationConcept;
import com.trade101.domain.tutor.evaluation.model.EvaluationTarget;
import com.trade101.domain.tutor.evaluation.model.ItemKind;
import com.trade101.domain.tutor.sandbox.StepOutcome;
import com.trade101.domain.tutor.sandbox.StepResult;
import com.trade101.domain.tutor.sandbox.TutorialSandbox;
import java.util.List;
import java.util.Set;
import java.util.stream.Stream;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;
import tools.jackson.databind.json.JsonMapper;

class PackagedTutorialContentTest {
    private static final Set<LearningArea> EVALUATED_AREAS = Set.of(LearningArea.PORTFOLIO);
    private static final TutorContentCatalog CATALOG =
            new TutorContentCatalog(new TutorContentLoader(JsonMapper.builder().build()));

    @ParameterizedTest(name = "{0}")
    @MethodSource("tutorialIds")
    @DisplayName("실제 콘텐츠의 모범 경로는 모든 실습이 정답이고 완료된다")
    void replaySolutions_marksAllPracticesCorrect_packagedTutorial(String tutorialId) {
        // given
        Tutorial tutorial = CATALOG.findTutorial(tutorialId).orElseThrow();

        // when
        var result = new TutorialSandbox().replaySolutions(tutorial);

        // then
        assertThat(result.outcomes()).hasSize((int) tutorial.steps().stream()
                .filter(step -> step.type() != StepType.INFO).count())
                .extracting(StepOutcome::result).containsOnly(StepResult.CORRECT);
        assertThat(result.allPracticesFinished()).isTrue();
    }

    private static Stream<String> tutorialIds() {
        return CATALOG.tutorialsInOrder().stream().map(Tutorial::id);
    }

    @Test
    @DisplayName("포트폴리오의 각 개념에는 독립 평가 문항이 세 개 이상이고 퀴즈가 포함된다")
    void create_providesMasterableItemCounts_portfolioConcepts() {
        // given
        List<EvaluationConcept> concepts = CATALOG.evaluationConcepts().stream()
                .filter(concept -> EVALUATED_AREAS.contains(concept.area())).toList();

        // when
        List<EvaluationTarget> independentItems = new EvaluationTargetFactory().create(CATALOG).stream()
                .filter(target -> !target.guided()).toList();

        // then
        for (EvaluationConcept concept : concepts) {
            List<EvaluationTarget> conceptItems = independentItems.stream()
                    .filter(target -> target.conceptId().equals(concept.conceptId())).toList();
            assertThat(conceptItems).as(concept.conceptId()).hasSizeGreaterThanOrEqualTo(3)
                    .anyMatch(target -> target.itemKey().kind() == ItemKind.QUIZ);
        }
    }
}
