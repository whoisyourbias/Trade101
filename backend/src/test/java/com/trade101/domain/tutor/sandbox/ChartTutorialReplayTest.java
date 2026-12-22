package com.trade101.domain.tutor.sandbox;

import static org.assertj.core.api.Assertions.assertThat;

import com.trade101.domain.tutor.content.CurriculumCatalog;
import com.trade101.domain.tutor.content.model.AnswerSpec.Type;
import java.io.IOException;
import java.nio.file.Path;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class ChartTutorialReplayTest {
    @TempDir
    Path directory;
    private final TutorialSandbox sandbox = new TutorialSandbox();

    @Test
    @DisplayName("세 수업 모두 답변만으로 완료되며 재시도와 소진에도 일봉이 유지된다")
    void replay_preservesCandles_exhaustedComparison() throws IOException {
        // given
        var lesson = CurriculumCatalog.lesson("5-1", directory);
        var last = lesson.steps().get(3);
        var material = last.material().data().rows();
        var actions = new java.util.ArrayList<>(TutorialAttempts.correct(lesson).subList(0, 3));
        var wrong = new Attempt.Submission("s4", new Answer(Type.CHOICE, null, "open", null, null));

        // when
        actions.add(wrong);
        var first = sandbox.replay(lesson, actions);
        actions.add(wrong);
        var exhausted = sandbox.replay(lesson, actions);

        // then
        assertThat(first.outcomes().get(3).revealedAnswer()).isNull();
        assertThat(last.feedback().incorrect()).doesNotContain("10,000", "10,300", "10,500");
        assertThat(last.feedback().exhausted()).contains("10,000", "10,300", "10,500", "+3%");
        assertThat(exhausted.exhaustedCount()).isOne();
        assertThat(lesson.steps()).allSatisfy(step -> assertThat(step.material().data().rows()).isEqualTo(material));
        for (var id : java.util.List.of("5-1", "5-2", "5-3")) {
            var chart = CurriculumCatalog.lesson(id, directory);
            assertThat(TutorialAttempts.correct(chart)).allMatch(Attempt.Submission.class::isInstance);
            assertThat(sandbox.replaySolutions(chart).allPracticesFinished()).isTrue();
        }
    }
}
