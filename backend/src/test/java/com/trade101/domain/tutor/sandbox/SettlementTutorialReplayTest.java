package com.trade101.domain.tutor.sandbox;

import static org.assertj.core.api.Assertions.assertThat;

import com.trade101.domain.tutor.content.CurriculumCatalog;
import com.trade101.domain.tutor.content.model.AnswerSpec.Type;
import java.io.IOException;
import java.nio.file.Path;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class SettlementTutorialReplayTest {
    @TempDir
    Path directory;
    private final TutorialSandbox sandbox = new TutorialSandbox();

    @Test
    @DisplayName("실제 매수 대기와 예시 취소를 구분하고 답변을 다시 해도 예약액을 유지한다")
    void replay_keepsReservation_retryAndExhaustion() throws IOException {
        // given
        var lesson = CurriculumCatalog.lesson("3-1", directory);
        var history = TutorialAttempts.correct(lesson);
        assertThat(history).extracting(Attempt::stepId)
                .containsExactly("a", lesson.steps().get(1).id(), "c", lesson.steps().get(3).id());

        for (int index : java.util.List.of(1, 3)) {
            var step = lesson.steps().get(index);
            var other = step.answerSpec().choices().stream()
                    .filter(choice -> !choice.id().equals(step.expectedAnswer().choiceId())).findFirst().orElseThrow();
            var wrong = new Attempt.Submission(step.id(), new Answer(Type.CHOICE, null, other.id(), null, null));
            var log = new java.util.ArrayList<>(history.subList(0, index));

            // when
            var entry = sandbox.portfolioAt(lesson, log, step);
            var first = sandbox.replay(lesson, history.subList(0, index + 1));
            log.add(wrong);
            var retry = sandbox.replay(lesson, log);
            log.add(history.get(index));
            var corrected = sandbox.replay(lesson, log);
            log.set(index + 1, wrong);
            var exhausted = sandbox.replay(lesson, log);

            // then
            assertThat(entry.cash() - entry.reservedCash()).isEqualTo(index == 1 ? 62000 : 2000);
            assertThat(entry.reservedCash()).isEqualTo(38000);
            assertThat(entry.pendingOrders()).hasSize(1);
            assertThat(first.portfolio()).isEqualTo(entry);
            assertThat(retry.portfolio()).isEqualTo(entry);
            assertThat(corrected.portfolio()).isEqualTo(entry);
            assertThat(exhausted.portfolio()).isEqualTo(entry);
            assertThat(exhausted.exhaustedCount()).isOne();
            assertThat(corrected.firstTryCorrectCount()).isEqualTo(index);
        }
        assertThat(sandbox.replaySolutions(lesson).portfolio().holdings().get(0).quantity()).isEqualTo(6);
    }
}
