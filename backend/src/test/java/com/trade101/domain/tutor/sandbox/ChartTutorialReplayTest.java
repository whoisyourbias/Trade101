package com.trade101.domain.tutor.sandbox;

import static org.assertj.core.api.Assertions.assertThat;

import com.trade101.domain.tutor.content.CurriculumCatalog;
import com.trade101.domain.tutor.content.model.AnswerSpec.Type;
import java.io.IOException;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class ChartTutorialReplayTest {
    @TempDir
    Path directory;
    private final TutorialSandbox sandbox = new TutorialSandbox();

    @Test
    @DisplayName("등락률 첫 단서는 비교할 두 가격을 감추고 재시도 정답과 소진 시 두 비교 기준을 설명한다")
    void replay_explainsPricePairs_retriedComparison() throws IOException {
        // given
        var lesson = CurriculumCatalog.lesson("5-1", directory);
        var last = lesson.steps().get(3);
        var material = last.material().data().rows();
        var actions = new ArrayList<>(TutorialAttempts.correct(lesson).subList(0, 3));
        var wrong = new Attempt.Submission(last.id(), new Answer(Type.CHOICE, null, "a", null, null));
        var right = new Attempt.Submission(last.id(), new Answer(Type.CHOICE, null, "b", null, null));

        // when
        actions.add(wrong);
        var first = sandbox.replay(lesson, actions);
        actions.add(right);
        var retry = sandbox.replay(lesson, actions);
        actions.set(4, wrong);
        var exhausted = sandbox.replay(lesson, actions);

        // then
        assertThat(first.outcomes().get(3).result()).isEqualTo(StepResult.INCORRECT);
        assertThat(first.outcomes().get(3).revealedAnswer()).isNull();
        assertThat(last.feedback().incorrect()).doesNotContain(
                "10,000", "10,200", "10,400", "전일 종가", "거래를 마친 가격", "마감 가격");
        assertThat(retry.outcomes().get(4).result()).isEqualTo(StepResult.CORRECT);
        assertThat(retry.outcomes().get(4).attempt()).isEqualTo(2);
        assertThat(exhausted.outcomes().get(4).revealedAnswer()).isEqualTo(right.answer());
        for (String explanation : List.of(last.feedback().correct(), last.feedback().exhausted())) {
            assertThat(explanation).contains("시가 10,000원", "종가 10,200원", "양봉", "전일 종가 10,400원", "−1.92%");
        }
        assertThat(exhausted.exhaustedCount()).isOne();
        assertThat(material.get(0).path("close").asInt()).isEqualTo(10400);
        assertThat(material.get(1).path("open").asInt()).isEqualTo(10000);
        assertThat(material.get(1).path("close").asInt()).isEqualTo(10200);
    }

    @Test
    @DisplayName("차트 수업 세 개는 주문과 관망 없이 답변만으로 완료한다")
    void replay_finishesWithoutOrders_chartLessons() throws IOException {
        for (var id : List.of("5-1", "5-2", "5-3")) {
            // given
            var chart = CurriculumCatalog.lesson(id, directory);

            // when
            var attempts = TutorialAttempts.correct(chart);
            var result = sandbox.replay(chart, attempts);

            // then
            assertThat(attempts).allMatch(Attempt.Submission.class::isInstance);
            assertThat(result.allPracticesFinished()).isTrue();
        }
    }
}
