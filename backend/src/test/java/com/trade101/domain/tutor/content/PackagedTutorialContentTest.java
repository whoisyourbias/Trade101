package com.trade101.domain.tutor.content;

import static org.assertj.core.api.Assertions.assertThat;

import com.trade101.domain.tutor.content.model.StepType;
import com.trade101.domain.tutor.content.model.Tutorial;
import com.trade101.domain.tutor.sandbox.StepOutcome;
import com.trade101.domain.tutor.sandbox.StepResult;
import com.trade101.domain.tutor.sandbox.TutorialSandbox;
import java.util.stream.Stream;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;
import tools.jackson.databind.json.JsonMapper;

class PackagedTutorialContentTest {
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
}
