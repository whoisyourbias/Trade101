package com.trade101.domain.tutor.sandbox;

import static org.assertj.core.api.Assertions.assertThat;

import com.trade101.domain.tutor.content.CurriculumCatalog;
import com.trade101.domain.tutor.content.TutorContentCatalog;
import com.trade101.domain.tutor.content.model.Material;
import com.trade101.domain.tutor.content.model.Step;
import com.trade101.domain.tutor.content.model.StepType;
import com.trade101.domain.tutor.dto.AppliedActionResponse;
import com.trade101.domain.tutor.dto.CheckpointResponse;
import com.trade101.domain.tutor.dto.PortfolioResponse;
import com.trade101.domain.tutor.service.TutorialProgressService;
import com.trade101.domain.tutor.support.CurationPaths;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.stream.IntStream;
import java.util.stream.Stream;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import tools.jackson.databind.json.JsonMapper;

class CurationPracticeTest {
    private static final TutorContentCatalog CATALOG = CurriculumCatalog.all("classpath:tutor/");
    private final TutorialProgressService progress = new TutorialProgressService(CATALOG, null, null);

    private record Practice(String tutorialId, Step step, List<Attempt> prior, Attempt right) {
        @Override
        public String toString() {
            return tutorialId.substring("tutorial-".length()) + "/" + step.id();
        }
    }

    private static Stream<Practice> practices() {
        return CATALOG.tutorialsInOrder().stream().flatMap(lesson -> {
            var steps = CurationPaths.practices(lesson);
            var correct = TutorialAttempts.correct(lesson);
            return IntStream.range(0, steps.size()).mapToObj(index -> new Practice(lesson.id(), steps.get(index),
                    correct.subList(0, index), correct.get(index)));
        });
    }

    private static Stream<Practice> orders() {
        return practices().filter(item -> item.right() instanceof SandboxAction);
    }

    private static Stream<Arguments> options() {
        return practices().filter(item -> item.right() instanceof Attempt.Submission)
                .flatMap(item -> CurationPaths.options(item.step()).stream().map(option -> Arguments.of(item, option)));
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("practices")
    @DisplayName("각 실습에서 첫 정답, 재시도 성공, 소진에 따라 피드백과 정답 공개 시점이 달라진다")
    void check_preservesPortfolioAndRevealsOnlyOnExhaustion_eachPractice(Practice item) {
        // given
        Step step = item.step();
        var right = item.right();
        var wrong = CurationPaths.wrong(step, right);
        var entry = entry(item);

        // when
        var first = check(item, right);
        var hint = check(item, wrong);
        var retry = check(item, wrong, right);
        var exhausted = check(item, wrong, wrong);

        // then
        assertThat(first.attempt()).isOne();
        assertThat(first.result()).isEqualTo(StepResult.CORRECT);
        assertThat(first.feedback()).isEqualTo(step.feedback().correct());
        assertThat(hint.attempt()).isOne();
        assertThat(hint.result()).isEqualTo(StepResult.INCORRECT);
        assertThat(hint.feedback()).isEqualTo(step.feedback().incorrect());
        assertThat(hint.canRetry()).isTrue();
        assertThat(hint.portfolio()).isEqualTo(entry);
        assertThat(retry.attempt()).isEqualTo(2);
        assertThat(retry.result()).isEqualTo(StepResult.CORRECT);
        assertThat(retry.feedback()).isEqualTo(first.feedback());
        assertThat(retry.portfolio()).isEqualTo(first.portfolio());
        assertThat(exhausted.attempt()).isEqualTo(2);
        assertThat(exhausted.result()).isEqualTo(StepResult.EXHAUSTED);
        assertThat(exhausted.feedback()).isEqualTo(step.feedback().exhausted());
        assertThat(exhausted.portfolio()).isEqualTo(first.portfolio());
        assertThat(List.of(first, hint, retry)).allSatisfy(result -> {
            assertThat(result.revealedAnswer()).isNull();
            assertThat(result.appliedSolution()).isNull();
        });
        assertThat(List.of(first, retry, exhausted)).noneMatch(CheckpointResponse::canRetry);

        if (right instanceof SandboxAction order) {
            assertThat(exhausted.revealedAnswer()).isNull();
            assertThat(exhausted.appliedSolution()).isEqualTo(new AppliedActionResponse(step.id(),
                    order.action(), order.symbol(), order.orderType(), order.quantity(), order.limitPrice()));
        } else {
            assertThat(first.portfolio()).isEqualTo(entry);
            assertThat(exhausted.revealedAnswer()).isEqualTo(((Attempt.Submission) right).answer());
            assertThat(exhausted.appliedSolution()).isNull();
        }
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("orders")
    @DisplayName("잔고 부족 주문은 거절하고 회원이 거절 기록을 제외해 다시 주문하면 첫 시도에 성공한다")
    void check_preservesFirstAttempt_afterRejectedOrder(Practice item) {
        // given
        var order = (SandboxAction) item.right();
        var tooLarge = new SandboxAction(order.stepId(), order.action(), order.symbol(), order.orderType(),
                Integer.MAX_VALUE, order.limitPrice());
        var entry = entry(item);

        // when
        var rejected = check(item, tooLarge);
        var accepted = check(item, order);

        // then
        assertThat(rejected.result()).isEqualTo(StepResult.REJECTED);
        assertThat(rejected.attempt()).isOne();
        assertThat(rejected.canRetry()).isTrue();
        assertThat(rejected.portfolio()).isEqualTo(entry);
        assertThat(accepted.attempt()).isOne();
        assertThat(accepted.result()).isEqualTo(StepResult.CORRECT);
    }

    @ParameterizedTest(name = "{0} / {1}")
    @MethodSource("options")
    @DisplayName("공개된 모든 실습 칸과 보기를 각각 제출하면 등록된 답만 맞고 잔고는 그대로 유지된다")
    void check_gradesWithoutChangingBalance_eachOption(Practice item, Attempt.Submission option) {
        // given
        var entry = entry(item);
        var expected = option.equals(item.right()) ? StepResult.CORRECT : StepResult.INCORRECT;

        // when
        var selected = check(item, option);

        // then
        assertThat(selected.result()).isEqualTo(expected);
        assertThat(selected.portfolio()).isEqualTo(entry);
    }

    @Test
    @DisplayName("내 잔고 문항은 앞선 모범 행동만 재생한 진입 잔고를 답변 전후에 동일하게 제공한다")
    void getStepPortfolio_preservesEntryBalance_dynamicQuestions() throws IOException {
        // given
        var dynamic = practices().filter(item -> item.step().material() != null
                && item.step().material().source() == Material.Source.PORTFOLIO).toList();
        var snapshots = new LinkedHashMap<String, PortfolioResponse>();

        // when
        for (var item : dynamic) {
            snapshots.put(item.toString(), entry(item));
        }

        // then
        assertThat(snapshots).hasSize(19);
        for (var item : dynamic) {
            assertThat(check(item, item.right()).portfolio()).isEqualTo(snapshots.get(item.toString()));
        }
        // 독립 풀이자에게 공개할 입력이므로 정답과 피드백을 포함하는 체크포인트 응답은 내보내지 않는다.
        var directory = Files.createDirectories(Path.of("build/reports/tutor-curation"));
        var mapper = JsonMapper.builder().build();
        Files.writeString(directory.resolve("portfolio.json"), mapper.writerWithDefaultPrettyPrinter()
                .writeValueAsString(snapshots));
    }

    @Test
    @DisplayName("전체 수업의 단계별 화면 잔고는 실습 진입 시점과 안내 직전의 판정 결과를 따른다")
    void getStepPortfolio_exportsVisibleBalances_allLessonSteps() throws IOException {
        // given
        var snapshots = new LinkedHashMap<String, PortfolioResponse>();

        // when
        for (var lesson : CATALOG.tutorialsInOrder()) {
            var attempts = TutorialAttempts.correct(lesson);
            var steps = CurationPaths.practices(lesson);
            PortfolioResponse visible = null;
            int index = 0;
            for (var step : lesson.steps()) {
                // 첫 안내에서는 다음 실습의 잔고를 읽고, 이후 안내에서는 직전 판정 잔고를 유지한다.
                boolean practice = step.type() != StepType.INFO;
                if (practice || visible == null) {
                    visible = progress.getStepPortfolio(lesson.id(), steps.get(index).id(),
                            attempts.subList(0, index)).portfolio();
                }
                snapshots.put(lesson.id().substring("tutorial-".length()) + "/" + step.id(), visible);
                if (practice) {
                    index++;
                    visible = progress.check(lesson.id(), attempts.subList(0, index)).portfolio();
                }
            }
        }

        // then
        assertThat(snapshots).hasSize(87).doesNotContainValue(null);
        var firstStep = CATALOG.findTutorial("tutorial-1-1").orElseThrow().steps().get(0);
        assertThat(snapshots.get("1-1/" + firstStep.id()).cash()).isEqualTo(100_000);
        var directory = Files.createDirectories(Path.of("build/reports/tutor-curation"));
        Files.writeString(directory.resolve("entries.json"), JsonMapper.builder().build()
                .writerWithDefaultPrettyPrinter().writeValueAsString(snapshots));
    }

    private PortfolioResponse entry(Practice item) {
        return progress.getStepPortfolio(item.tutorialId(), item.step().id(), item.prior()).portfolio();
    }

    private CheckpointResponse check(Practice item, Attempt... attempts) {
        var history = new ArrayList<>(item.prior());
        history.addAll(List.of(attempts));
        return progress.check(item.tutorialId(), history);
    }
}
