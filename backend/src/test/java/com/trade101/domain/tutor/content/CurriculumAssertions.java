package com.trade101.domain.tutor.content;

import static org.assertj.core.api.Assertions.assertThat;

import com.trade101.domain.tutor.content.model.Question;
import com.trade101.domain.tutor.content.model.StepType;
import com.trade101.domain.tutor.content.model.Tutorial;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;

public final class CurriculumAssertions {
    private CurriculumAssertions() {
    }

    public static void check(Tutorial lesson) {
        var expected = CurriculumExpectations.LESSONS.stream().filter(row -> row.id().equals(lesson.id()))
                .findFirst().orElseThrow();
        assertThat(lesson.title()).isEqualTo(expected.title());
        assertThat(lesson.order()).isEqualTo(expected.order());
        assertThat(lesson.area()).isEqualTo(expected.area());
        assertThat(lesson.description()).contains("가상");
        assertThat(lesson.concepts()).containsExactlyInAnyOrderElementsOf(expected.concepts());
        assertThat(lesson.quiz().passScore()).isEqualTo(expected.passScore());
        assertThat(lesson.quiz().finalFeedback().passed()).isNotBlank();
        assertThat(lesson.quiz().finalFeedback().failed()).isNotBlank();
        assertThat(lesson.quiz().questions()).extracting(Question::concept).containsOnly(expected.concepts().toArray(String[]::new));
        for (var step : lesson.steps()) {
            assertThat(step.id()).hasSizeLessThanOrEqualTo(50);
            assertThat(step.instruction()).isNotBlank();
            assertThat(expected.concepts()).contains(step.concept());
            if (step.type() != StepType.INFO) {
                assertThat(step.guided()).isNotNull();
                assertThat(step.feedback().incorrect()).isNotEqualTo(step.feedback().exhausted());
            }
        }
        for (var question : lesson.quiz().questions()) {
            assertThat(question.id()).hasSizeLessThanOrEqualTo(50);
            assertThat(question.question()).isNotBlank();
            assertThat(question.explanation()).isNotBlank();
            assertThat(question.choices()).extracting(choice -> choice.text()).doesNotHaveDuplicates();
            question.choices().forEach(choice -> assertThat(choice.id()).hasSizeLessThanOrEqualTo(50));
        }
    }

    static Set<String> missingQuizPairs(Map<String, Set<String>> quizzes) {
        Set<String> gaps = new TreeSet<>();
        for (var lesson : CurriculumExpectations.LESSONS) {
            for (String concept : lesson.concepts()) {
                if (!quizzes.getOrDefault(lesson.id(), Set.of()).contains(concept)) {
                    gaps.add(lesson.id() + "/" + concept);
                }
            }
        }
        return gaps;
    }
}
