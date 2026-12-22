package com.trade101.domain.tutor.sandbox;

import static org.assertj.core.api.Assertions.assertThat;

import com.trade101.domain.tutor.content.CurriculumCatalog;
import com.trade101.domain.tutor.content.model.ActionType;
import com.trade101.domain.tutor.content.model.AnswerSpec.Type;
import com.trade101.domain.tutor.content.model.OrderType;
import java.io.IOException;
import java.nio.file.Path;
import java.util.ArrayList;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

class BasicTutorialReplayTest {
    @TempDir
    Path directory;
    private final TutorialSandbox sandbox = new TutorialSandbox();

    @Test
    @DisplayName("두 수업을 역순으로 풀고 매수 소진 뒤 한 번만 체결되는지 확인한다")
    void replay_appliesSolutionOnce_exhaustedBuy() throws IOException {
        // given
        var quote = CurriculumCatalog.lesson("1-2", directory);
        var trade = CurriculumCatalog.lesson("1-1", directory);
        var actions = new ArrayList<>(TutorialAttempts.correct(trade));
        var wrong = new SandboxAction("s3", ActionType.HOLD, null, null, null, null);
        var initial = sandbox.replay(trade, actions.subList(0, 2));
        actions.set(2, wrong);
        actions.add(2, wrong);

        // when
        var read = sandbox.replaySolutions(quote);
        var bought = sandbox.replay(trade, actions.subList(0, 4));
        var sold = sandbox.replay(trade, actions);

        // then
        assertThat(read.allPracticesFinished()).isTrue();
        assertThat(TutorialAttempts.correct(quote)).allMatch(Attempt.Submission.class::isInstance);
        assertThat(initial.portfolio().cash()).isEqualTo(100000);
        assertThat(bought.portfolio().cash()).isEqualTo(50000);
        assertThat(bought.portfolio().holdings().get(0).quantity()).isEqualTo(5);
        assertThat(sold.exhaustedCount()).isOne();
        assertThat(sold.portfolio().cash()).isEqualTo(71000);
        assertThat(sold.portfolio().holdings().get(0).quantity()).isEqualTo(3);
    }

    @ParameterizedTest
    @CsvSource({"s4,buy,sell", "s5,three,two"})
    @DisplayName("방향이나 수량을 두 번 틀려도 해설을 확인한 뒤 한 번만 매도한다")
    void replay_sellsOnce_exhaustedDecision(String stepId, String wrongId, String revealedId) throws IOException {
        // given
        var lesson = CurriculumCatalog.lesson("1-1", directory);
        var correct = TutorialAttempts.correct(lesson);
        int index = stepId.equals("s4") ? 3 : 4;
        var decision = lesson.steps().get(index);
        var order = lesson.steps().get(5);
        var log = new ArrayList<>(correct.subList(0, index));
        var wrong = new Attempt.Submission(stepId, new Answer(Type.CHOICE, null, wrongId, null, null));
        var before = sandbox.portfolioAt(lesson, log, decision);

        // when
        log.add(wrong);
        var first = sandbox.replay(lesson, log);
        log.add(wrong);
        var exhausted = sandbox.replay(lesson, log);
        log.addAll(correct.subList(index + 1, 5));
        var entry = sandbox.portfolioAt(lesson, log, order);
        log.add(new SandboxAction("s6", ActionType.SELL, "AAA", OrderType.MARKET, 2, null));
        var sold = sandbox.replay(lesson, log);

        // then
        assertThat(first.portfolio()).isEqualTo(before);
        assertThat(exhausted.portfolio()).isEqualTo(before);
        var outcome = exhausted.outcomes().get(exhausted.outcomes().size() - 1);
        assertThat(outcome.result()).isEqualTo(StepResult.EXHAUSTED);
        assertThat(outcome.revealedAnswer().choiceId()).isEqualTo(revealedId);
        assertThat(entry).isEqualTo(before);
        assertThat(sold.exhaustedCount()).isOne();
        assertThat(sold.outcomes().get(log.size() - 1).result()).isEqualTo(StepResult.CORRECT);
        assertThat(sold.portfolio().cash()).isEqualTo(71000);
        assertThat(sold.portfolio().holdings().get(0).quantity()).isEqualTo(3);
        assertThat(order.instruction()).contains("해설", "방향", "수량").doesNotContain("매도", "2주");
        assertThat(order.feedback().incorrect()).contains("해설").doesNotContain("매도", "2주");
    }
}
