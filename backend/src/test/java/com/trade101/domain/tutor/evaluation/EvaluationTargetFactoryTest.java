package com.trade101.domain.tutor.evaluation;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.trade101.domain.tutor.content.TutorContentCatalog;
import com.trade101.domain.tutor.content.TutorContentLoader;
import com.trade101.domain.tutor.content.model.Step;
import com.trade101.domain.tutor.content.model.StepType;
import com.trade101.domain.tutor.evaluation.model.EvaluationTarget;
import com.trade101.domain.tutor.evaluation.model.ItemKey;
import com.trade101.domain.tutor.evaluation.model.ItemKind;
import com.trade101.domain.tutor.support.TutorContentFixtures;
import java.util.List;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.json.JsonMapper;

class EvaluationTargetFactoryTest {
    @Test
    @DisplayName("안내를 제외하고 주문·답변·퀴즈의 키와 개념 및 따라 하기를 콘텐츠에서 읽는다")
    void create_mapsContentItems_mixedStepTypesAndGuidance() {
        // given
        TutorContentCatalog catalog = mock(TutorContentCatalog.class);
        when(catalog.tutorialsInOrder()).thenReturn(List.of(TutorContentFixtures.tutorial()
                .steps(List.of(step("info", StepType.INFO, null),
                        step("guided-action", StepType.ACTION, true),
                        step("independent-action", StepType.ACTION, false),
                        step("guided-answer", StepType.ANSWER, true),
                        step("independent-answer", StepType.ANSWER, false)))
                .build(), TutorContentFixtures.tutorial().id("second").build()));

        // when
        List<EvaluationTarget> targets = new EvaluationTargetFactory().create(catalog);

        // then
        assertThat(targets).containsExactly(
                target("tutorial-test", ItemKind.PRACTICE, "guided-action", true),
                target("tutorial-test", ItemKind.PRACTICE, "independent-action", false),
                target("tutorial-test", ItemKind.PRACTICE, "guided-answer", true),
                target("tutorial-test", ItemKind.PRACTICE, "independent-answer", false),
                target("tutorial-test", ItemKind.QUIZ, "q1", false),
                target("second", ItemKind.PRACTICE, "s1", true),
                target("second", ItemKind.PRACTICE, "s2", true),
                target("second", ItemKind.QUIZ, "q1", false));
        assertThatThrownBy(targets::clear).isInstanceOf(UnsupportedOperationException.class);
    }

    @Test
    @DisplayName("기존 01~03 실습의 생략된 따라 하기 값은 카탈로그 기본값을 따른다")
    void create_usesLegacyGuidanceDefault_packagedTutorials() {
        // given
        TutorContentCatalog catalog = new TutorContentCatalog(new TutorContentLoader(JsonMapper.builder().build()));

        // when
        List<EvaluationTarget> targets = new EvaluationTargetFactory().create(catalog).stream()
                .filter(target -> List.of("tutorial-01", "tutorial-02", "tutorial-03")
                        .contains(target.itemKey().tutorialId()))
                .toList();

        // then
        assertThat(targets).hasSize(17);
        assertThat(targets).filteredOn(target -> target.itemKey().kind() == ItemKind.PRACTICE)
                .hasSize(8).allMatch(EvaluationTarget::guided);
        assertThat(targets).filteredOn(target -> target.itemKey().kind() == ItemKind.QUIZ)
                .hasSize(9).noneMatch(EvaluationTarget::guided);
        for (EvaluationTarget target : targets) {
            var tutorial = catalog.findTutorial(target.itemKey().tutorialId()).orElseThrow();
            String concept = target.itemKey().kind() == ItemKind.PRACTICE
                    ? tutorial.steps().stream().filter(step -> step.id().equals(target.itemKey().itemId()))
                            .findFirst().orElseThrow().concept()
                    : tutorial.quiz().questions().stream().filter(question -> question.id().equals(target.itemKey().itemId()))
                            .findFirst().orElseThrow().concept();
            assertThat(target.conceptId()).isEqualTo(concept);
        }
    }

    private Step step(String id, StepType type, Boolean guided) {
        return new Step(id, type, 0, "market-order", "안내", null, null, null, null,
                guided, null, null, null);
    }

    private EvaluationTarget target(String tutorialId, ItemKind kind, String itemId, boolean guided) {
        return new EvaluationTarget(new ItemKey(tutorialId, kind, itemId), "market-order", guided);
    }
}
