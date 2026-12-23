package com.trade101.domain.tutor.report;

import static org.assertj.core.api.Assertions.assertThat;
import com.trade101.domain.tutor.evaluation.LearningEvaluator;
import com.trade101.domain.tutor.evaluation.model.ItemKind;
import com.trade101.domain.tutor.evaluation.model.ItemOutcome;
import com.trade101.domain.tutor.evaluation.model.MasteryReason;
import java.util.List;
import java.util.stream.Stream;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.json.JsonMapper;

class ReportPromptBuilderTest {
    private final JsonMapper objectMapper = JsonMapper.builder().build();
    private final ReportPromptBuilder reportPromptBuilder = new ReportPromptBuilder(ReportTestFixtures.CATALOG,
            objectMapper, new LearningReportProperties());

    @Test
    @DisplayName("해설 비교 설정을 켰을 때만 퀴즈 해설을 입력에 포함한다")
    void build_includesQuizExplanation_onlyWhenEnabled() {
        // given
        var properties = new LearningReportProperties();
        var builder = new ReportPromptBuilder(ReportTestFixtures.CATALOG, objectMapper, properties);
        var history = ReportTestFixtures.history(2, true, false);
        var evaluation = new LearningEvaluator().evaluate(history.evaluationInput());

        // when
        String without = builder.learningDataJson(builder.build(history, evaluation));
        properties.setIncludeExplanation(true);
        var included = builder.build(history, evaluation);
        String with = builder.learningDataJson(included);
        properties.setIncludeExplanation(false);
        String disabledAgain = builder.learningDataJson(builder.build(history, evaluation));

        // then
        assertThat(without).doesNotContain("\"explanation\"");
        assertThat(with).contains("\"explanation\"");
        assertThat(disabledAgain).isEqualTo(without);
        assertThat(items(included).filter(item -> item.kind() == ItemKind.PRACTICE))
                .isNotEmpty().allSatisfy(item -> assertThat(item.explanation()).isNull());
        assertThat(items(included).filter(item -> item.kind() == ItemKind.QUIZ))
                .isNotEmpty().allSatisfy(item -> {
                    var tutorial = ReportTestFixtures.CATALOG.tutorialsInOrder().stream()
                            .filter(value -> value.title().equals(item.tutorial())).findFirst().orElseThrow();
                    var question = tutorial.quiz().questions().stream()
                            .filter(value -> value.question().equals(item.text())).findFirst().orElseThrow();
                    assertThat(item.explanation()).isEqualTo(question.explanation());
                });
    }

    @Test
    @DisplayName("판정 횟수를 보존하고 첫·직전·최신 결과만 압축하며 최신 결과와 직전 대비 변화를 계산한다")
    void build_selectsFirstPreviousLatest_oneTwoThreeFiveResults() {
        // given
        for (int runs : List.of(1, 2, 3, 5)) {
            var history = ReportTestFixtures.history(runs, true, false);
            var evaluation = new LearningEvaluator().evaluate(history.evaluationInput());
            var expected = runs == 1 ? List.of("FIRST_TRY_CORRECT")
                    : runs == 2 ? List.of("FIRST_TRY_CORRECT", "EXHAUSTED")
                    : runs == 3 ? List.of("FIRST_TRY_CORRECT", "EXHAUSTED", "RETRY_CORRECT")
                    : List.of("FIRST_TRY_CORRECT", "FIRST_TRY_CORRECT", "EXHAUSTED");
            var expectedChange = runs == 1 ? null
                    : runs == 3 ? ReportLearningData.ItemChange.IMPROVED : ReportLearningData.ItemChange.WORSENED;

            // when
            var data = reportPromptBuilder.build(history, evaluation);

            // then
            assertThat(data.hasComparableHistory()).isEqualTo(runs >= 2);
            assertThat(items(data)).isNotEmpty().allSatisfy(item -> {
                assertThat(item.attempts()).isEqualTo(runs);
                assertThat(item.history()).hasSize(Math.min(runs, 3));
                if (item.kind() == ItemKind.PRACTICE) {
                    assertThat(item.history()).isEqualTo(expected);
                    assertThat(item.latest()).isEqualTo(expected.get(expected.size() - 1));
                    assertThat(item.change()).isEqualTo(expectedChange);
                } else {
                    var latest = (ReportLearningData.QuizResult) item.history().get(item.history().size() - 1);
                    assertThat(latest.result()).isEqualTo(runs % 2 == 1 ? "CORRECT" : "INCORRECT");
                    assertThat(item.latest()).isEqualTo(latest.result());
                    assertThat(item.submission()).isEqualTo(ReportLearningData.QuizSubmission.SUBMITTED);
                }
            });
            assertThat(evaluation.concepts().stream().flatMap(concept -> concept.items().stream())
                    .filter(item -> !item.guided() && item.itemKey().kind() == ItemKind.PRACTICE))
                    .allMatch(item -> item.outcome().name().equals(expected.get(expected.size() - 1)));
        }
    }

    @Test
    @DisplayName("따라 하기와 미수행은 제외하고 한 번도 안 낸 퀴즈와 최신 회차 미제출을 구별한다")
    void build_preservesNotSubmitted_guidedAndUnattemptedItems() {
        // given
        var neverSubmitted = ReportTestFixtures.history(1, false, false);
        var latestUnsubmitted = ReportTestFixtures.history(2, false, false);

        // when
        var never = reportPromptBuilder.build(neverSubmitted,
                new LearningEvaluator().evaluate(neverSubmitted.evaluationInput()));
        var latest = reportPromptBuilder.build(latestUnsubmitted,
                new LearningEvaluator().evaluate(latestUnsubmitted.evaluationInput()));

        // then
        assertThat(items(never).filter(item -> item.kind() == ItemKind.QUIZ)).isNotEmpty().allSatisfy(item -> {
            assertThat(item.attempts()).isZero();
            assertThat(item.history()).isEqualTo(List.of("NOT_SUBMITTED"));
            assertThat(item.submission()).isEqualTo(ReportLearningData.QuizSubmission.NEVER_SUBMITTED);
            assertThat(item.latest()).isNull();
            assertThat(item.change()).isNull();
        });
        assertThat(items(latest).filter(item -> item.kind() == ItemKind.QUIZ)).isNotEmpty().allSatisfy(item -> {
            assertThat(item.attempts()).isEqualTo(1);
            assertThat(item.submission()).isEqualTo(ReportLearningData.QuizSubmission.NOT_SUBMITTED_LATEST);
            assertThat(item.latest()).isEqualTo("CORRECT");
            assertThat(((ReportLearningData.QuizResult) item.history().get(0)).result()).isEqualTo("CORRECT");
        });
        assertThat(items(never).filter(item -> item.kind() == ItemKind.PRACTICE))
                .noneMatch(item -> item.history().contains("GUIDED_DONE") || item.history().contains("NOT_ATTEMPTED"));
        var legacy = ReportTestFixtures.history(1, false, true);
        assertThat(reportPromptBuilder.build(legacy, new LearningEvaluator().evaluate(legacy.evaluationInput()))
                .concepts()).isEmpty();
    }

    @Test
    @DisplayName("입력에는 식별자·시각·정답·해설·원본 자료가 없고 선택 문구만 포함한다")
    void learningDataJson_containsOnlyAllowedFields_fullHistory() {
        // given
        var history = ReportTestFixtures.history(1, true, false);
        var data = reportPromptBuilder.build(history, new LearningEvaluator().evaluate(history.evaluationInput()));

        // when
        String json = reportPromptBuilder.learningDataJson(data);

        // then
        assertThat(json).doesNotContain("tutorial-0", "conceptId", "itemId", "memberId", "completedAt",
                "answerId", "explanation", "expectedAnswer", "material", "2026-12-22");
        assertThat(objectMapper.readTree(json).properties()).hasSize(3);
        assertThat(items(data).filter(item -> item.kind() == ItemKind.QUIZ))
                .allSatisfy(item -> assertThat(((ReportLearningData.QuizResult) item.history().get(0)).chosen())
                        .isNotBlank());
        assertThat(reportPromptBuilder.instructions()).contains("추측", "NOT_SUBMITTED", "수치", "매매 권유", "~해요");
    }

    @Test
    @DisplayName("판정 이유 코드와 같은 순서로 화면과 같은 한글 설명을 입력에 넣는다")
    void build_addsReasonDescriptionsInReasonOrder_inProgressConcept() {
        // given
        var history = ReportTestFixtures.history(2, true, false);
        var evaluation = new LearningEvaluator().evaluate(history.evaluationInput());

        // when
        var data = reportPromptBuilder.build(history, evaluation);
        String json = reportPromptBuilder.learningDataJson(data);

        // then
        assertThat(data.concepts()).isNotEmpty().allSatisfy(concept -> assertThat(concept.reasonDescriptions())
                .isEqualTo(concept.reasons().stream().map(MasteryReason::description).toList()));
        assertThat(data.concepts()).anySatisfy(concept -> assertThat(concept.reasons())
                .contains(MasteryReason.FINAL_ACCURACY_NOT_PERFECT));
        assertThat(json).contains("\"reasonDescriptions\"", "최종적으로 틀린 문항이 있어요");
    }

    @Test
    @DisplayName("개념의 판정된 실습이 모두 최신 첫 시도 정답일 때만 allPracticeFirstTry가 true다")
    void build_marksAllPracticeFirstTry_onlyWhenEveryPracticeIsFirstTry() {
        // given
        var firstTryOnly = ReportTestFixtures.history(1, true, false);
        var latestExhausted = ReportTestFixtures.history(2, true, false);

        // when
        var firstTryData = reportPromptBuilder.build(firstTryOnly,
                new LearningEvaluator().evaluate(firstTryOnly.evaluationInput()));
        var exhaustedData = reportPromptBuilder.build(latestExhausted,
                new LearningEvaluator().evaluate(latestExhausted.evaluationInput()));

        // then
        assertThat(firstTryData.concepts()).filteredOn(concept -> hasPractice(concept)).isNotEmpty()
                .allSatisfy(concept -> assertThat(concept.allPracticeFirstTry()).isTrue());
        assertThat(exhaustedData.concepts()).filteredOn(concept -> hasPractice(concept)).isNotEmpty()
                .allSatisfy(concept -> assertThat(concept.allPracticeFirstTry()).isFalse());
        assertThat(firstTryData.concepts()).filteredOn(concept -> !hasPractice(concept))
                .allSatisfy(concept -> assertThat(concept.allPracticeFirstTry()).isNull());
    }

    @Test
    @DisplayName("현재 콘텐츠에서 찾지 못한 선택 ID는 chosen을 생략한다")
    void build_omitsChosen_removedChoice() {
        // given
        var history = ReportTestFixtures.history(1, true, false);
        var changed = new java.util.HashMap<>(history.judgements());
        changed.replaceAll((key, values) -> key.kind() == ItemKind.QUIZ
                ? List.of(new LearningHistory.Judgement(ItemOutcome.QUIZ_CORRECT, "removed")) : values);
        var unknownChoice = new LearningHistory(history.evaluationInput(), changed, history.latestCompletionIds(),
                history.submittedCompletionIds(), history.lastCompletionId(), history.lastQuizAttemptId());

        // when
        String json = reportPromptBuilder.learningDataJson(reportPromptBuilder.build(unknownChoice,
                new LearningEvaluator().evaluate(unknownChoice.evaluationInput())));

        // then
        assertThat(json).doesNotContain("chosen", "removed");
    }

    @Test
    @DisplayName("모든 튜토리얼을 스무 번 완료한 입력도 리포트 상한 안에 든다")
    void learningDataJson_staysWithinReportLimit_twentyRuns() {
        // given
        var history = ReportTestFixtures.history(20, true, false);
        var data = reportPromptBuilder.build(history, new LearningEvaluator().evaluate(history.evaluationInput()));

        // when
        String fullInput = reportPromptBuilder.instructions() + reportPromptBuilder.learningDataJson(data);
        int length = fullInput.codePointCount(0, fullInput.length());

        // then
        System.out.println("Report input code points (all tutorials, 20 runs): " + length);
        assertThat(length).isLessThanOrEqualTo(new LearningReportProperties().getMaxInputLength());
        assertThat(items(data)).allSatisfy(item -> {
            assertThat(item.attempts()).isEqualTo(20);
            assertThat(item.history()).hasSize(3);
        });
    }

    @Test
    @DisplayName("해설을 넣고 모든 튜토리얼을 스무 번 완료한 입력도 리포트 상한 안에 든다")
    void learningDataJson_staysWithinReportLimit_twentyRunsWithExplanation() {
        // given
        var properties = new LearningReportProperties();
        properties.setIncludeExplanation(true);
        var builder = new ReportPromptBuilder(ReportTestFixtures.CATALOG, objectMapper, properties);
        var history = ReportTestFixtures.history(20, true, false);
        var data = builder.build(history, new LearningEvaluator().evaluate(history.evaluationInput()));

        // when
        String fullInput = builder.instructions() + builder.learningDataJson(data);
        int length = fullInput.codePointCount(0, fullInput.length());

        // then
        System.out.println("Report input code points (all tutorials, 20 runs, explanation): " + length);
        assertThat(length).isLessThanOrEqualTo(properties.getMaxInputLength());
    }

    private boolean hasPractice(ReportLearningData.ConceptData concept) {
        return concept.items().stream().anyMatch(item -> item.kind() == ItemKind.PRACTICE);
    }

    private Stream<ReportLearningData.ItemData> items(ReportLearningData data) {
        return data.concepts().stream().flatMap(concept -> concept.items().stream());
    }
}
