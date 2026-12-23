package com.trade101.domain.tutor.sandbox;

import static org.assertj.core.api.Assertions.assertThat;

import com.trade101.domain.tutor.content.CurriculumCatalog;
import com.trade101.domain.tutor.content.model.ActionType;
import com.trade101.domain.tutor.content.model.OrderType;
import com.trade101.domain.tutor.support.CurationPaths;
import java.io.IOException;
import java.nio.file.Path;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class OrderTutorialReplayTest {
    @TempDir
    Path directory;
    private final TutorialSandbox sandbox = new TutorialSandbox();

    @Test
    @DisplayName("거절은 시도를 소모하지 않고 두 번 틀려도 모범 매도만 한 번 체결된다")
    void replay_preservesAttempts_rejectedSell() throws IOException {
        // given
        var lesson = CurriculumCatalog.lesson("2-4", directory);
        var actions = TutorialAttempts.correct(lesson);
        var log = new java.util.ArrayList<>(actions.subList(0, 3));
        log.add(new SandboxAction("s4", ActionType.SELL, "AAA", OrderType.MARKET, 5, null));

        // when
        var rejected = sandbox.replay(lesson, log);
        log.remove(3);
        var wrong = new SandboxAction("s4", ActionType.HOLD, null, null, null, null);
        log.add(wrong);
        var retry = sandbox.replay(lesson, log);
        log.add(wrong);
        log.addAll(actions.subList(4, 6));
        var exhausted = sandbox.replay(lesson, log);
        var direct = sandbox.replay(lesson, actions);

        // then
        assertThat(rejected.outcomes().get(3).result()).isEqualTo(StepResult.REJECTED);
        assertThat(retry.portfolio()).isEqualTo(rejected.portfolio());
        assertThat(retry.outcomes().get(3).attempt()).isOne();
        assertThat(direct.firstTryCorrectCount()).isEqualTo(6);
        assertThat(exhausted.exhaustedCount()).isOne();
        assertThat(exhausted.portfolio()).isEqualTo(direct.portfolio());
        assertThat(direct.portfolio().cash()).isEqualTo(91200);
        assertThat(direct.portfolio().holdings().get(0).reservedQuantity()).isEqualTo(6);
        assertThat(direct.portfolio().holdings().get(0).quantity()).isEqualTo(6);
    }

    @Test
    @DisplayName("부분체결 자료는 실습 잔고에 반영하지 않으며 세 답변 중 하나라도 없으면 완료할 수 없다")
    void replay_requiresAllAnswers_exampleOnly() throws IOException {
        // given
        var buy = CurriculumCatalog.lesson("2-1", directory);
        var read = CurriculumCatalog.lesson("2-5", directory);
        var actions = TutorialAttempts.correct(read);

        // when
        var result = sandbox.replaySolutions(buy);
        var log = new java.util.ArrayList<>(actions.subList(0, 1));
        log.add(CurationPaths.wrong(read.steps().get(1), actions.get(1)));
        var incorrect = sandbox.replay(read, log);

        // then
        assertThat(result.portfolio().cash()).isEqualTo(70000);
        assertThat(result.portfolio().holdings().get(0).quantity()).isEqualTo(3);
        assertThat(incorrect.outcomes().get(1).result()).isEqualTo(StepResult.INCORRECT);
        assertThat(incorrect.allPracticesFinished()).isFalse();
        assertThat(sandbox.replay(read, actions.subList(0, 2)).allPracticesFinished()).isFalse();
        for (int i : java.util.List.of(0, 1)) {
            var missing = new java.util.ArrayList<>(actions);
            missing.remove(i);
            org.assertj.core.api.Assertions.assertThatThrownBy(() -> sandbox.replay(read, missing))
                    .isInstanceOf(ActionLogViolation.class);
        }
        for (String id : java.util.List.of("2-2", "2-3", "2-5")) {
            var example = CurriculumCatalog.lesson(id, directory);
            assertThat(sandbox.replaySolutions(example).allPracticesFinished()).isTrue();
            assertThat(TutorialAttempts.correct(example)).allMatch(Attempt.Submission.class::isInstance);
        }
    }
}
