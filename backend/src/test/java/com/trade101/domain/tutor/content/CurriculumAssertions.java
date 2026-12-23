package com.trade101.domain.tutor.content;

import static org.assertj.core.api.Assertions.assertThat;

import com.trade101.domain.tutor.content.CurriculumExpectations.Practice;
import com.trade101.domain.tutor.content.model.AnswerSpec;
import com.trade101.domain.tutor.content.model.Step;
import com.trade101.domain.tutor.content.model.StepType;
import com.trade101.domain.tutor.content.model.Tutorial;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import tools.jackson.databind.JsonNode;

public final class CurriculumAssertions {
    private CurriculumAssertions() {
    }

    public static void check(Tutorial lesson) {
        var expected = CurriculumExpectations.LESSONS.stream().filter(row -> row.id().equals(lesson.id()))
                .findFirst().orElseThrow();
        assertThat(lesson.title()).isEqualTo(expected.title());
        assertThat(lesson.order()).isEqualTo(expected.order());
        assertThat(lesson.area()).as("%s 수업 영역", lesson.id()).isEqualTo(expected.area());
        assertThat(lesson.description()).contains("가상");
        assertThat(lesson.concepts()).containsExactlyInAnyOrderElementsOf(expected.concepts());
        assertThat(lesson.quiz().passScore()).isEqualTo(expected.passScore());
        assertThat(lesson.quiz().finalFeedback().passed()).isNotBlank();
        assertThat(lesson.quiz().finalFeedback().failed()).isNotBlank();
        assertThat(lesson.steps()).filteredOn(step -> step.type() != StepType.INFO)
                .as("%s 실습 배정", lesson.id())
                .extracting(step -> new Practice(step.type() == StepType.ANSWER ? originalId(step.id()) : step.id(),
                        step.concept(), step.type(), step.guided()))
                .containsExactlyElementsOf(expected.practices());
        for (var step : lesson.steps()) {
            assertThat(step.id()).hasSizeLessThanOrEqualTo(50);
            assertThat(step.instruction()).isNotBlank();
            assertThat(expected.concepts()).contains(step.concept());
            if (step.type() != StepType.INFO) {
                assertThat(step.guided()).isNotNull();
                assertThat(step.feedback().incorrect()).isNotEqualTo(step.feedback().exhausted());
            }
        }
        var questions = lesson.quiz().questions();
        assertThat(questions).as("%s 퀴즈 문항 수", lesson.id()).hasSameSizeAs(expected.quizConcepts());
        for (int index = 0; index < questions.size(); index++) {
            var question = questions.get(index);
            String id = "q" + (index + 1);
            assertThat(originalId(question.id())).as("%s 퀴즈 ID", lesson.id()).isEqualTo(id);
            assertThat(question.concept()).as("%s %s 개념", lesson.id(), id).isEqualTo(expected.quizConcepts().get(index));
            assertThat(question.id()).hasSizeLessThanOrEqualTo(50);
            assertThat(question.question()).isNotBlank();
            assertThat(question.explanation()).isNotBlank();
            assertThat(question.choices()).extracting(choice -> choice.text()).doesNotHaveDuplicates();
            question.choices().forEach(choice -> assertThat(choice.id()).hasSizeLessThanOrEqualTo(50));
        }
    }

    // 문항 배정은 수정 전 위치로 확인한다. 채점과 이력은 버전을 포함한 전체 ID를 사용한다.
    private static String originalId(String id) {
        return id.replaceFirst("-r[0-9a-f]{12}$", "");
    }

    static void assertTarget(Step step, JsonNode row, String field) {
        String rowId = row.path("id").asString();
        assertThat(row.has(field)).as("%s %s.%s 공개 항목", step.id(), rowId, field).isTrue();
        assertThat(step.answerSpec().targets())
                .as("%s %s.%s 정답 대상", step.id(), rowId, field)
                .filteredOn(target -> target.rowId().equals(rowId) && target.field().equals(field))
                .extracting(AnswerSpec.Target::id)
                .containsExactly(step.expectedAnswer().targetId());
    }

    static void assertChoice(Step step, String id, String... evidence) {
        assertThat(step.expectedAnswer().choiceId()).as("%s 정답 보기", step.id()).isEqualTo(id);
        assertThat(step.answerSpec().choices()).filteredOn(choice -> choice.id().equals(id))
                .singleElement().satisfies(choice -> assertThat(choice.text()).contains(evidence));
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
