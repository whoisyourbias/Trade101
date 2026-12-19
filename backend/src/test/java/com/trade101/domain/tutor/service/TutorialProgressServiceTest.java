package com.trade101.domain.tutor.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.trade101.domain.tutor.content.TutorContentCatalog;
import com.trade101.domain.tutor.content.model.Step;
import com.trade101.domain.tutor.content.model.StepType;
import com.trade101.domain.tutor.content.model.Tutorial;
import com.trade101.domain.tutor.dto.TutorialDetailResponse;
import com.trade101.domain.tutor.support.TutorContentFixtures;
import com.trade101.global.error.BusinessException;
import com.trade101.global.error.ErrorCode;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

class TutorialProgressServiceTest {
    private final TutorContentCatalog tutorContentCatalog = mock(TutorContentCatalog.class);
    private final TutorialProgressService tutorialProgressService = new TutorialProgressService(tutorContentCatalog);

    @Test
    @DisplayName("없는 튜토리얼을 상세 조회하면 NOT_FOUND 오류를 반환한다")
    void getTutorial_throwsNotFound_tutorialMissing() {
        // given
        when(tutorContentCatalog.findTutorial("missing")).thenReturn(Optional.empty());

        // when
        // then
        assertThatThrownBy(() -> tutorialProgressService.getTutorial("missing"))
                .isInstanceOfSatisfying(BusinessException.class,
                        exception -> assertThat(exception.getErrorCode()).isEqualTo(ErrorCode.NOT_FOUND));
    }

    @Test
    @DisplayName("상세 조회는 시나리오와 INFO·ACTION 단계의 공개 필드만 순서대로 변환한다")
    void getTutorial_returnsPublicFields_tutorialPresent() {
        // given
        Step info = TutorContentFixtures.actionStep().id("info").type(StepType.INFO)
                .allowedActions(null).expected(null).solution(null).feedback(null).build();
        Tutorial tutorial = TutorContentFixtures.tutorial().steps(List.of(info, TutorContentFixtures.actionStep().build())).build();
        when(tutorContentCatalog.findTutorial(tutorial.id())).thenReturn(Optional.of(tutorial));

        // when
        TutorialDetailResponse result = tutorialProgressService.getTutorial(tutorial.id());
        JsonNode json = JsonMapper.builder().build().valueToTree(result);

        // then
        assertThat(result.id()).isEqualTo(tutorial.id());
        assertThat(result.title()).isEqualTo(tutorial.title());
        assertThat(result.scenario().initialCash()).isEqualTo(tutorial.scenario().initialCash());
        assertThat(result.scenario().stocks()).hasSize(1);
        assertThat(result.scenario().stocks().get(0).symbol()).isEqualTo("AAA");
        assertThat(result.scenario().stocks().get(0).name()).isEqualTo("가상전자");
        assertThat(result.scenario().stocks().get(0).prices()).containsExactly(10_000L, 11_000L, 9_000L, 12_000L);
        assertThat(result.steps()).extracting("id").containsExactly("info", "s1");
        assertThat(result.steps().get(0).type()).isEqualTo(StepType.INFO);
        assertThat(result.steps().get(0).allowedActions()).isNull();
        assertThat(result.steps().get(1).type()).isEqualTo(StepType.ACTION);
        assertThat(result.steps().get(1).tick()).isZero();
        assertThat(result.steps().get(1).concept()).isEqualTo(tutorial.steps().get(1).concept());
        assertThat(result.steps().get(1).instruction()).isEqualTo(tutorial.steps().get(1).instruction());
        assertThat(result.steps().get(1).allowedActions()).isEqualTo(tutorial.steps().get(1).allowedActions());
        assertThat(json.size()).isEqualTo(4);
        assertThat(json.has("quiz")).isFalse();
        for (JsonNode step : json.get("steps")) {
            assertThat(step.size()).isEqualTo(6);
            assertThat(step.has("expected")).isFalse();
            assertThat(step.has("solution")).isFalse();
            assertThat(step.has("feedback")).isFalse();
            assertThat(step.has("quiz")).isFalse();
        }
        assertThatThrownBy(() -> result.steps().clear()).isInstanceOf(UnsupportedOperationException.class);
        assertThatThrownBy(() -> result.scenario().stocks().clear()).isInstanceOf(UnsupportedOperationException.class);
        assertThatThrownBy(() -> result.scenario().stocks().get(0).prices().clear()).isInstanceOf(UnsupportedOperationException.class);
        assertThatThrownBy(() -> result.steps().get(1).allowedActions().clear()).isInstanceOf(UnsupportedOperationException.class);
    }
}
