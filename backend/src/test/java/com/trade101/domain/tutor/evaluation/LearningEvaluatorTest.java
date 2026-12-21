package com.trade101.domain.tutor.evaluation;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.tuple;

import com.trade101.domain.tutor.content.model.LearningArea;
import com.trade101.domain.tutor.evaluation.model.AreaEvaluation;
import com.trade101.domain.tutor.evaluation.model.ConceptEvaluation;
import com.trade101.domain.tutor.evaluation.model.EvaluationInput;
import com.trade101.domain.tutor.evaluation.model.ItemEvaluation;
import com.trade101.domain.tutor.evaluation.model.ItemKind;
import com.trade101.domain.tutor.evaluation.model.ItemOutcome;
import com.trade101.domain.tutor.evaluation.model.LearningEvaluation;
import com.trade101.domain.tutor.evaluation.model.MasteryReason;
import com.trade101.domain.tutor.evaluation.model.MasteryStatus;
import com.trade101.domain.tutor.evaluation.model.PracticeFinalResult;
import com.trade101.domain.tutor.evaluation.model.Ratio;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Random;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.ValueSource;

class LearningEvaluatorTest {
    private final LearningEvaluator learningEvaluator = new LearningEvaluator();

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    @DisplayName("독립 실습 두 개와 퀴즈 하나가 모두 정답이면 재시도 정답도 숙달로 인정한다")
    void evaluate_returnsMastered_allConditionsMet(boolean retry) {
        // given
        var fixtures = standardConcept().firstTry("t1", "s1").quizResult("t1", "q1", true);
        if (retry) {
            fixtures.retry("t1", "s2");
        } else {
            fixtures.firstTry("t1", "s2");
        }

        // when
        var result = concept(learningEvaluator.evaluate(fixtures.build()), "a");

        // then
        assertThat(result.area()).isEqualTo(LearningArea.ORDER);
        assertThat(result.progress()).isEqualTo(Ratio.of(3, 3));
        assertThat(result.finalAccuracy()).isEqualTo(Ratio.of(3, 3));
        assertThat(result.judgedIndependentItemCount()).isEqualTo(3);
        assertThat(result.correctQuizCount()).isEqualTo(1);
        assertThat(result.status()).isEqualTo(MasteryStatus.MASTERED);
        assertThat(result.reasons()).containsExactly(MasteryReason.ALL_CONDITIONS_MET);
    }

    @Test
    @DisplayName("독립 실습의 정답 적용은 수행으로 세지만 최종 정답률에서 오답으로 센다")
    void evaluate_returnsInProgress_exhaustedPractice() {
        // given
        var input = standardConcept().firstTry("t1", "s1").exhausted("t1", "s2")
                .quizResult("t1", "q1", true).build();

        // when
        var result = concept(learningEvaluator.evaluate(input), "a");

        // then
        assertThat(result.progress()).isEqualTo(Ratio.of(3, 3));
        assertThat(result.finalAccuracy()).isEqualTo(Ratio.of(2, 3));
        assertThat(result.status()).isEqualTo(MasteryStatus.IN_PROGRESS);
        assertThat(result.reasons()).containsExactly(MasteryReason.FINAL_ACCURACY_NOT_PERFECT);
    }

    @Test
    @DisplayName("모두 정답이어도 서로 다른 독립 문항이 두 개뿐이면 숙달하지 않는다")
    void evaluate_requiresThreeIndependentItems_onlyTwoJudged() {
        // given
        var input = new EvaluationFixtures().concept("a", LearningArea.BASIC)
                .practice("t1", "s1", "a", false).quiz("t1", "q1", "a")
                .firstTry("t1", "s1").quizResult("t1", "q1", true).build();

        // when
        var result = concept(learningEvaluator.evaluate(input), "a");

        // then
        assertThat(result.judgedIndependentItemCount()).isEqualTo(2);
        assertThat(result.status()).isEqualTo(MasteryStatus.IN_PROGRESS);
        assertThat(result.reasons()).containsExactly(MasteryReason.INSUFFICIENT_INDEPENDENT_ITEMS);
    }

    @Test
    @DisplayName("퀴즈 세 문항만 배정되어도 모두 맞히면 독립 평가 문항 조건을 충족해 숙달한다")
    void evaluate_returnsMastered_onlyThreeQuizzes() {
        // given
        var input = new EvaluationFixtures().concept("a", LearningArea.ORDER)
                .quiz("t1", "q1", "a").quiz("t1", "q2", "a").quiz("t1", "q3", "a")
                .quizResult("t1", "q1", true).quizResult("t1", "q2", true).quizResult("t1", "q3", true).build();

        // when
        var result = concept(learningEvaluator.evaluate(input), "a");

        // then
        assertThat(result.progress()).isEqualTo(Ratio.of(3, 3));
        assertThat(result.finalAccuracy()).isEqualTo(Ratio.of(3, 3));
        assertThat(result.judgedIndependentItemCount()).isEqualTo(3);
        assertThat(result.correctQuizCount()).isEqualTo(3);
        assertThat(result.status()).isEqualTo(MasteryStatus.MASTERED);
        assertThat(result.reasons()).containsExactly(MasteryReason.ALL_CONDITIONS_MET);
    }

    @Test
    @DisplayName("독립 실습 세 개를 모두 맞혀도 정답 퀴즈가 없으면 학습 중이다")
    void evaluate_requiresCorrectQuiz_onlyPracticesCorrect() {
        // given
        var input = new EvaluationFixtures().concept("a", LearningArea.ORDER)
                .practice("t1", "s1", "a", false).practice("t1", "s2", "a", false)
                .practice("t1", "s3", "a", false)
                .firstTry("t1", "s1").firstTry("t1", "s2").firstTry("t1", "s3").build();

        // when
        var result = concept(learningEvaluator.evaluate(input), "a");

        // then
        assertThat(result.finalAccuracy()).isEqualTo(Ratio.of(3, 3));
        assertThat(result.correctQuizCount()).isZero();
        assertThat(result.status()).isEqualTo(MasteryStatus.IN_PROGRESS);
        assertThat(result.reasons()).containsExactly(MasteryReason.NO_CORRECT_QUIZ);
    }

    @Test
    @DisplayName("같은 퀴즈의 오답·정답·오답 이력에서는 최신 오답 하나만 반영한다")
    void evaluate_usesLatestQuizAnswer_repeatedSubmissions() {
        // given
        var input = standardConcept().firstTry("t1", "s1").firstTry("t1", "s2")
                .quizResult("t1", "q1", false, EvaluationFixtures.TIME, 90)
                .quizResult("t1", "q1", false, EvaluationFixtures.TIME.plusSeconds(2), 1)
                .quizResult("t1", "q1", true, EvaluationFixtures.TIME.plusSeconds(1), 100).build();

        // when
        var result = concept(learningEvaluator.evaluate(input), "a");

        // then
        assertThat(result.progress()).isEqualTo(Ratio.of(3, 3));
        assertThat(result.finalAccuracy()).isEqualTo(Ratio.of(2, 3));
        assertThat(result.correctQuizCount()).isZero();
        assertThat(result.status()).isEqualTo(MasteryStatus.IN_PROGRESS);
        assertThat(result.reasons()).containsExactly(MasteryReason.FINAL_ACCURACY_NOT_PERFECT,
                MasteryReason.NO_CORRECT_QUIZ);
    }

    @Test
    @DisplayName("미제출 퀴즈는 진척도와 정답률 분자·분모에 포함하지 않는다")
    void evaluate_excludesUnsubmittedQuiz_onlyPracticesJudged() {
        // given
        var input = standardConcept().firstTry("t1", "s1").firstTry("t1", "s2").build();

        // when
        var result = concept(learningEvaluator.evaluate(input), "a");

        // then
        assertThat(result.progress()).isEqualTo(Ratio.of(2, 3));
        assertThat(result.finalAccuracy()).isEqualTo(Ratio.of(2, 2));
        assertThat(result.judgedIndependentItemCount()).isEqualTo(2);
        assertThat(result.reasons()).containsExactly(MasteryReason.PROGRESS_INCOMPLETE,
                MasteryReason.INSUFFICIENT_INDEPENDENT_ITEMS, MasteryReason.NO_CORRECT_QUIZ);
    }

    @Test
    @DisplayName("따라 하기만 모두 수행하면 진척도 100과 정답률 평가 전이며 숙달하지 않는다")
    void evaluate_excludesGuidedAccuracy_onlyGuidedPracticesDone() {
        // given
        var input = new EvaluationFixtures().concept("a", LearningArea.CHART)
                .practice("t1", "s1", "a", true).practice("t1", "s2", "a", true)
                .firstTry("t1", "s1").exhausted("t1", "s2").build();

        // when
        var result = concept(learningEvaluator.evaluate(input), "a");

        // then
        assertThat(result.progress()).isEqualTo(Ratio.of(2, 2));
        assertThat(result.finalAccuracy()).isNull();
        assertThat(result.judgedIndependentItemCount()).isZero();
        assertThat(result.correctQuizCount()).isZero();
        assertThat(result.status()).isEqualTo(MasteryStatus.IN_PROGRESS);
        assertThat(result.reasons()).containsExactly(MasteryReason.INSUFFICIENT_INDEPENDENT_ITEMS,
                MasteryReason.NO_CORRECT_QUIZ);
    }

    @Test
    @DisplayName("따라 하기 수행은 독립 문항의 정답률과 판정 문항 수에 섞이지 않는다")
    void evaluate_countsOnlyIndependentAccuracy_guidedAndIndependentMixed() {
        // given
        var input = standardConcept().practice("t1", "guided", "a", true)
                .exhausted("t1", "guided").exhausted("t1", "s1").quizResult("t1", "q1", true).build();

        // when
        var result = concept(learningEvaluator.evaluate(input), "a");

        // then
        assertThat(result.progress()).isEqualTo(Ratio.of(3, 4));
        assertThat(result.finalAccuracy()).isEqualTo(Ratio.of(1, 2));
        assertThat(result.judgedIndependentItemCount()).isEqualTo(2);
        assertThat(result.correctQuizCount()).isEqualTo(1);
    }

    @Test
    @DisplayName("한 개념의 두 튜토리얼 수행 문항을 합산하여 3/5로 계산한다")
    void evaluate_sumsTargetsAcrossTutorials_sameConcept() {
        // given
        var input = new EvaluationFixtures().concept("a", LearningArea.ORDER)
                .practice("x", "s1", "a", false).quiz("x", "q1", "a")
                .practice("y", "s1", "a", false).practice("y", "s2", "a", false).quiz("y", "q1", "a")
                .firstTry("x", "s1").quizResult("x", "q1", true).firstTry("y", "s1").build();

        // when
        var result = concept(learningEvaluator.evaluate(input), "a");

        // then
        assertThat(result.progress()).isEqualTo(Ratio.of(3, 5));
        assertThat(result.finalAccuracy()).isEqualTo(Ratio.of(3, 3));
        assertThat(result.reasons()).containsExactly(MasteryReason.PROGRESS_INCOMPLETE);
    }

    @Test
    @DisplayName("배정 문항이 없는 개념은 평가 대상 없음 사유의 미학습으로 반환한다")
    void evaluate_returnsNoEvaluationItems_noAssignedTargets() {
        // given
        var input = new EvaluationFixtures().concept("empty", LearningArea.PORTFOLIO).build();

        // when
        var result = concept(learningEvaluator.evaluate(input), "empty");

        // then
        assertThat(result.area()).isEqualTo(LearningArea.PORTFOLIO);
        assertThat(result.progress()).isNull();
        assertThat(result.finalAccuracy()).isNull();
        assertThat(result.judgedIndependentItemCount()).isZero();
        assertThat(result.correctQuizCount()).isZero();
        assertThat(result.status()).isEqualTo(MasteryStatus.NOT_STARTED);
        assertThat(result.reasons()).containsExactly(MasteryReason.NO_EVALUATION_ITEMS);
    }

    @Test
    @DisplayName("평가 개념 밖 문항과 현재 콘텐츠에 없는 실습·퀴즈 기록은 무시한다")
    void evaluate_ignoresUnmatchedData_outsideCurrentEvaluation() {
        // given
        var input = standardConcept().practice("t1", "legacy", "legacy-concept", false)
                .quiz("t1", "legacy-q", "legacy-concept")
                .firstTry("t1", "legacy").quizResult("t1", "legacy-q", true)
                .firstTry("deleted", "s1").quizResult("deleted", "q1", true).build();

        // when
        var evaluation = learningEvaluator.evaluate(input);
        var result = concept(evaluation, "a");

        // then
        assertThat(evaluation.concepts()).extracting(ConceptEvaluation::conceptId).containsExactly("a");
        assertThat(result.progress()).isEqualTo(Ratio.of(0, 3));
        assertThat(result.finalAccuracy()).isNull();
        assertThat(result.judgedIndependentItemCount()).isZero();
        assertThat(result.correctQuizCount()).isZero();
        assertThat(result.status()).isEqualTo(MasteryStatus.NOT_STARTED);
        assertThat(result.reasons()).containsExactly(MasteryReason.NOT_STARTED);
    }

    @Test
    @DisplayName("같은 q1이라도 튜토리얼이 다르면 별개의 문항으로 평가한다")
    void evaluate_distinguishesTutorials_sameQuizId() {
        // given
        var input = new EvaluationFixtures().concept("a", LearningArea.ORDER)
                .quiz("x", "q1", "a").quiz("y", "q1", "a")
                .quizResult("x", "q1", true).quizResult("y", "q1", false).build();

        // when
        var result = concept(learningEvaluator.evaluate(input), "a");

        // then
        assertThat(result.progress()).isEqualTo(Ratio.of(2, 2));
        assertThat(result.finalAccuracy()).isEqualTo(Ratio.of(1, 2));
        assertThat(result.judgedIndependentItemCount()).isEqualTo(2);
        assertThat(result.correctQuizCount()).isEqualTo(1);
    }

    @Test
    @DisplayName("같은 튜토리얼의 실습과 퀴즈는 문항 ID가 같아도 구분한다")
    void evaluate_distinguishesItemKinds_sameTutorialAndItemId() {
        // given
        var input = new EvaluationFixtures().concept("a", LearningArea.BASIC)
                .practice("t1", "q1", "a", false).quiz("t1", "q1", "a")
                .exhausted("t1", "q1").quizResult("t1", "q1", true).build();

        // when
        var result = concept(learningEvaluator.evaluate(input), "a");

        // then
        assertThat(result.progress()).isEqualTo(Ratio.of(2, 2));
        assertThat(result.finalAccuracy()).isEqualTo(Ratio.of(1, 2));
    }

    @Test
    @DisplayName("문항에 현재 배정된 개념별로 집계하고 배정이 없는 다른 개념도 결과에 보존한다")
    void evaluate_groupsByCurrentConcept_multipleConcepts() {
        // given
        var input = standardConcept().firstTry("t1", "s1").firstTry("t1", "s2")
                .quizResult("t1", "q1", true).concept("b", LearningArea.CHART)
                .concept("empty", LearningArea.BASIC)
                .quiz("t2", "q1", "b").quizResult("t2", "q1", false).build();

        // when
        var evaluation = learningEvaluator.evaluate(input);
        var result = concept(evaluation, "b");

        // then
        assertThat(evaluation.concepts()).hasSize(3);
        assertThat(concept(evaluation, "a").status()).isEqualTo(MasteryStatus.MASTERED);
        assertThat(concept(evaluation, "empty").reasons()).containsExactly(MasteryReason.NO_EVALUATION_ITEMS);
        assertThat(result.area()).isEqualTo(LearningArea.CHART);
        assertThat(result.progress()).isEqualTo(Ratio.of(1, 1));
        assertThat(result.finalAccuracy()).isEqualTo(Ratio.of(0, 1));
        assertThat(result.judgedIndependentItemCount()).isEqualTo(1);
        assertThat(result.correctQuizCount()).isZero();
        assertThat(result.status()).isEqualTo(MasteryStatus.IN_PROGRESS);
    }

    @ParameterizedTest
    @CsvSource({"1,33", "2,67"})
    @DisplayName("개념 진척도와 정답률은 개수를 보존하고 1/3과 2/3을 반올림한다")
    void evaluate_roundsConceptRatios_fractionalCounts(int correctCount, int expectedPercent) {
        // given
        var fixtures = standardConcept().firstTry("t1", "s1");
        if (correctCount == 2) {
            fixtures.firstTry("t1", "s2");
        }
        var partialInput = fixtures.build();
        if (correctCount == 1) {
            fixtures.exhausted("t1", "s2");
        }
        fixtures.quizResult("t1", "q1", false);

        // when
        var partial = concept(learningEvaluator.evaluate(partialInput), "a");
        var completed = concept(learningEvaluator.evaluate(fixtures.build()), "a");

        // then
        assertThat(partial.progress()).isEqualTo(new Ratio(correctCount, 3, expectedPercent));
        assertThat(completed.finalAccuracy()).isEqualTo(new Ratio(correctCount, 3, expectedPercent));
    }

    @Test
    @DisplayName("배정은 있으나 이력이 없으면 진척도 0과 정답률 평가 전의 미학습이다")
    void evaluate_returnsNotStarted_noHistory() {
        // given
        var input = standardConcept().build();

        // when
        var result = concept(learningEvaluator.evaluate(input), "a");

        // then
        assertThat(result.progress()).isEqualTo(Ratio.of(0, 3));
        assertThat(result.finalAccuracy()).isNull();
        assertThat(result.status()).isEqualTo(MasteryStatus.NOT_STARTED);
        assertThat(result.reasons()).containsExactly(MasteryReason.NOT_STARTED);
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    @DisplayName("시각이 같으면 실습과 퀴즈 모두 큰 순번의 결과를 선택한다")
    void evaluate_usesHigherSequence_sameTimestamp(boolean latestCorrect) {
        // given
        var input = standardConcept().firstTry("t1", "s2")
                .practiceResult("t1", "s1", latestCorrect,
                        latestCorrect ? PracticeFinalResult.CORRECT : PracticeFinalResult.EXHAUSTED,
                        EvaluationFixtures.TIME, 2)
                .practiceResult("t1", "s1", !latestCorrect,
                        latestCorrect ? PracticeFinalResult.EXHAUSTED : PracticeFinalResult.CORRECT,
                        EvaluationFixtures.TIME, 1)
                .quizResult("t1", "q1", latestCorrect, EvaluationFixtures.TIME, 2)
                .quizResult("t1", "q1", !latestCorrect, EvaluationFixtures.TIME, 1).build();

        // when
        var result = concept(learningEvaluator.evaluate(input), "a");

        // then
        assertThat(result.progress()).isEqualTo(Ratio.of(3, 3));
        assertThat(result.finalAccuracy()).isEqualTo(Ratio.of(latestCorrect ? 3 : 1, 3));
        assertThat(result.correctQuizCount()).isEqualTo(latestCorrect ? 1 : 0);
        assertThat(result.status()).isEqualTo(latestCorrect ? MasteryStatus.MASTERED : MasteryStatus.IN_PROGRESS);
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    @DisplayName("실습 완료 시각은 순번보다 우선하며 최신 정답과 오답을 각각 반영한다")
    void evaluate_prioritizesPracticeTimestamp_conflictingSequence(boolean latestCorrect) {
        // given
        var input = standardConcept().firstTry("t1", "s2").quizResult("t1", "q1", true)
                .practiceResult("t1", "s1", latestCorrect,
                        latestCorrect ? PracticeFinalResult.CORRECT : PracticeFinalResult.EXHAUSTED,
                        EvaluationFixtures.TIME.plusSeconds(1), 1)
                .practiceResult("t1", "s1", !latestCorrect,
                        latestCorrect ? PracticeFinalResult.EXHAUSTED : PracticeFinalResult.CORRECT,
                        EvaluationFixtures.TIME, 100).build();

        // when
        var result = concept(learningEvaluator.evaluate(input), "a");

        // then
        assertThat(result.progress()).isEqualTo(Ratio.of(3, 3));
        assertThat(result.finalAccuracy()).isEqualTo(Ratio.of(latestCorrect ? 3 : 2, 3));
        assertThat(result.status()).isEqualTo(latestCorrect ? MasteryStatus.MASTERED : MasteryStatus.IN_PROGRESS);
    }

    @Test
    @DisplayName("진척도 199/200이 표시상 100이어도 다른 숙달 조건을 충족한 채 학습 중이다")
    void evaluate_requiresExactProgress_roundedToHundred() {
        // given
        var fixtures = new EvaluationFixtures().concept("a", LearningArea.ORDER)
                .quiz("t1", "q1", "a").quizResult("t1", "q1", true);
        for (int i = 0; i < 199; i++) {
            fixtures.practice("t1", "s" + i, "a", false);
            if (i < 198) {
                fixtures.firstTry("t1", "s" + i);
            }
        }

        // when
        var result = concept(learningEvaluator.evaluate(fixtures.build()), "a");

        // then
        assertThat(result.progress()).isEqualTo(new Ratio(199, 200, 100));
        assertThat(result.finalAccuracy()).isEqualTo(Ratio.of(199, 199));
        assertThat(result.judgedIndependentItemCount()).isEqualTo(199);
        assertThat(result.correctQuizCount()).isEqualTo(1);
        assertThat(result.status()).isEqualTo(MasteryStatus.IN_PROGRESS);
        assertThat(result.reasons()).containsExactly(MasteryReason.PROGRESS_INCOMPLETE);
    }

    @Test
    @DisplayName("최종 정답률 199/200이 표시상 100이어도 숙달하지 않는다")
    void evaluate_requiresExactAccuracy_roundedToHundred() {
        // given
        var fixtures = new EvaluationFixtures().concept("a", LearningArea.ORDER)
                .quiz("t1", "q1", "a").quizResult("t1", "q1", true);
        for (int i = 0; i < 199; i++) {
            fixtures.practice("t1", "s" + i, "a", false);
            if (i == 0) {
                fixtures.exhausted("t1", "s" + i);
            } else {
                fixtures.firstTry("t1", "s" + i);
            }
        }

        // when
        var result = concept(learningEvaluator.evaluate(fixtures.build()), "a");

        // then
        assertThat(result.progress()).isEqualTo(Ratio.of(200, 200));
        assertThat(result.finalAccuracy()).isEqualTo(new Ratio(199, 200, 100));
        assertThat(result.judgedIndependentItemCount()).isEqualTo(200);
        assertThat(result.correctQuizCount()).isEqualTo(1);
        assertThat(result.status()).isEqualTo(MasteryStatus.IN_PROGRESS);
        assertThat(result.reasons()).containsExactly(MasteryReason.FINAL_ACCURACY_NOT_PERFECT);
    }

    @Test
    @DisplayName("미충족 숙달 조건이 여러 개면 모든 사유를 조건 순서대로 반환한다")
    void evaluate_returnsAllReasonsInOrder_multipleConditionsUnmet() {
        // given
        var input = standardConcept().exhausted("t1", "s1").build();

        // when
        var result = concept(learningEvaluator.evaluate(input), "a");

        // then
        assertThat(result.status()).isEqualTo(MasteryStatus.IN_PROGRESS);
        assertThat(result.reasons()).containsExactly(MasteryReason.PROGRESS_INCOMPLETE,
                MasteryReason.FINAL_ACCURACY_NOT_PERFECT,
                MasteryReason.INSUFFICIENT_INDEPENDENT_ITEMS, MasteryReason.NO_CORRECT_QUIZ);
    }

    @Test
    @DisplayName("평가 개념이 전혀 없으면 결과 개념 목록은 비어 있다")
    void evaluate_returnsEmptyConcepts_noEvaluationConcepts() {
        // given
        var input = new EvaluationFixtures().practice("t1", "s1", "legacy", false)
                .firstTry("t1", "s1").build();

        // when
        var evaluation = learningEvaluator.evaluate(input);

        // then
        assertThat(evaluation.concepts()).isEmpty();
    }

    @ParameterizedTest
    @EnumSource(ItemKind.class)
    @DisplayName("재학습한 개념만 숙달·학습 중·숙달로 바뀌고 진척도와 다른 개념은 유지된다")
    void evaluate_rejudgesOnlyRelearnedConcept_latestIncorrectThenCorrect(ItemKind kind) {
        // given
        var fixtures = standardConcept().firstTry("t1", "s1").firstTry("t1", "s2")
                .quizResult("t1", "q1", true)
                .concept("b", LearningArea.ORDER)
                .practice("t2", "s1", "b", false).practice("t2", "s2", "b", false).quiz("t2", "q1", "b")
                .firstTry("t2", "s1").firstTry("t2", "s2").quizResult("t2", "q1", true);
        var masteredInput = fixtures.build();
        if (kind == ItemKind.QUIZ) {
            fixtures.quizResult("t1", "q1", false, EvaluationFixtures.TIME.plusSeconds(1), 2);
        } else {
            fixtures.practiceResult("t1", "s1", false, PracticeFinalResult.EXHAUSTED,
                    EvaluationFixtures.TIME.plusSeconds(1), 2);
        }
        var incorrectInput = fixtures.build();
        if (kind == ItemKind.QUIZ) {
            fixtures.quizResult("t1", "q1", true, EvaluationFixtures.TIME.plusSeconds(2), 3);
        } else {
            fixtures.practiceResult("t1", "s1", true, PracticeFinalResult.CORRECT,
                    EvaluationFixtures.TIME.plusSeconds(2), 3);
        }
        var recoveredInput = fixtures.build();

        // when
        var mastered = learningEvaluator.evaluate(masteredInput);
        var incorrect = learningEvaluator.evaluate(incorrectInput);
        var recovered = learningEvaluator.evaluate(recoveredInput);
        var repeatedIncorrect = learningEvaluator.evaluate(incorrectInput);
        var repeatedMastered = learningEvaluator.evaluate(masteredInput);

        // then
        var initialConcept = concept(mastered, "a");
        var incorrectConcept = concept(incorrect, "a");
        var recoveredConcept = concept(recovered, "a");
        assertThat(initialConcept.status()).isEqualTo(MasteryStatus.MASTERED);
        assertThat(initialConcept.reasons()).containsExactly(MasteryReason.ALL_CONDITIONS_MET);
        assertThat(initialConcept.progress()).isEqualTo(Ratio.of(3, 3));
        assertThat(incorrectConcept.progress()).isEqualTo(initialConcept.progress());
        assertThat(incorrectConcept.finalAccuracy()).isEqualTo(Ratio.of(2, 3));
        assertThat(incorrectConcept.judgedIndependentItemCount()).isEqualTo(3);
        assertThat(incorrectConcept.correctQuizCount()).isEqualTo(kind == ItemKind.QUIZ ? 0 : 1);
        assertThat(incorrectConcept.status()).isEqualTo(MasteryStatus.IN_PROGRESS);
        if (kind == ItemKind.QUIZ) {
            assertThat(incorrectConcept.reasons()).containsExactly(MasteryReason.FINAL_ACCURACY_NOT_PERFECT,
                    MasteryReason.NO_CORRECT_QUIZ);
        } else {
            assertThat(incorrectConcept.reasons()).containsExactly(MasteryReason.FINAL_ACCURACY_NOT_PERFECT);
        }
        assertThat(recoveredConcept.progress()).isEqualTo(initialConcept.progress());
        assertThat(recoveredConcept.finalAccuracy()).isEqualTo(Ratio.of(3, 3));
        assertThat(recoveredConcept.judgedIndependentItemCount()).isEqualTo(3);
        assertThat(recoveredConcept.correctQuizCount()).isEqualTo(1);
        assertThat(recoveredConcept.status()).isEqualTo(MasteryStatus.MASTERED);
        assertThat(recoveredConcept.reasons()).containsExactly(MasteryReason.ALL_CONDITIONS_MET);
        assertThat(concept(mastered, "b").status()).isEqualTo(MasteryStatus.MASTERED);
        assertThat(concept(incorrect, "b")).isEqualTo(concept(mastered, "b"));
        assertThat(concept(recovered, "b")).isEqualTo(concept(mastered, "b"));
        assertThat(repeatedIncorrect).isEqualTo(incorrect);
        assertThat(repeatedMastered).isEqualTo(mastered);
    }

    @Test
    @DisplayName("숙달 후 독립 실습을 다시 풀어 재시도로 맞혀도 숙달과 진척도를 유지한다")
    void evaluate_keepsMastery_relearnedPracticeCorrectOnRetry() {
        // given
        var fixtures = standardConcept().firstTry("t1", "s1").firstTry("t1", "s2")
                .quizResult("t1", "q1", true);
        var masteredInput = fixtures.build();
        var retriedInput = fixtures.practiceResult("t1", "s1", false, PracticeFinalResult.CORRECT,
                EvaluationFixtures.TIME.plusSeconds(1), 2).build();

        // when
        var before = concept(learningEvaluator.evaluate(masteredInput), "a");
        var after = concept(learningEvaluator.evaluate(retriedInput), "a");

        // then
        assertThat(before.status()).isEqualTo(MasteryStatus.MASTERED);
        assertThat(after.progress()).isEqualTo(Ratio.of(3, 3));
        assertThat(after.finalAccuracy()).isEqualTo(Ratio.of(3, 3));
        assertThat(after.judgedIndependentItemCount()).isEqualTo(3);
        assertThat(after.correctQuizCount()).isEqualTo(1);
        assertThat(after.status()).isEqualTo(MasteryStatus.MASTERED);
        assertThat(after.reasons()).containsExactly(MasteryReason.ALL_CONDITIONS_MET);
    }

    @Test
    @DisplayName("영역 진척도는 문항이 배정된 개념의 100·80·60을 평균하여 80으로 계산한다")
    void evaluate_averagesConceptProgress_threeAssignedConcepts() {
        // given
        var fixtures = new EvaluationFixtures();
        withProgress(fixtures, "a", LearningArea.ORDER, 5, 5);
        withProgress(fixtures, "b", LearningArea.ORDER, 4, 5);
        withProgress(fixtures, "c", LearningArea.ORDER, 3, 5);

        // when
        var evaluation = learningEvaluator.evaluate(fixtures.build());

        // then
        assertThat(area(evaluation, LearningArea.ORDER).progressPercent()).isEqualTo(80);
        assertThat(area(evaluation, LearningArea.ORDER).conceptIds()).containsExactly("a", "b", "c");
        assertThat(evaluation.overallProgressPercent()).isEqualTo(80);
    }

    @Test
    @DisplayName("배정 없는 개념은 평균에서 빼고 이력이 없는 배정 개념은 0으로 포함한다")
    void evaluate_excludesUnassignedAndIncludesUnstarted_mixedTargets() {
        // given
        var fixtures = new EvaluationFixtures().concept("empty", LearningArea.ORDER);
        withProgress(fixtures, "done", LearningArea.ORDER, 1, 1);
        withProgress(fixtures, "unstarted", LearningArea.ORDER, 0, 1);

        // when
        var evaluation = learningEvaluator.evaluate(fixtures.build());

        // then
        assertThat(area(evaluation, LearningArea.ORDER).progressPercent()).isEqualTo(50);
        assertThat(area(evaluation, LearningArea.ORDER).conceptIds()).containsExactly("done", "empty", "unstarted");
        assertThat(evaluation.overallProgressPercent()).isEqualTo(50);
        assertThat(concept(evaluation, "empty").progress()).isNull();
        assertThat(concept(evaluation, "unstarted").progress()).isEqualTo(Ratio.of(0, 1));
    }

    @Test
    @DisplayName("모든 개념의 배정이 없으면 다섯 영역과 개념 ID를 보존하고 모든 평균은 null이다")
    void evaluate_returnsAllAreasWithoutProgress_noAssignedTargets() {
        // given
        var input = new EvaluationFixtures().concept("z", LearningArea.ORDER)
                .concept("a", LearningArea.ORDER).concept("b", LearningArea.CHART).build();

        // when
        var evaluation = learningEvaluator.evaluate(input);

        // then
        assertThat(evaluation.areas()).extracting(AreaEvaluation::area).containsExactly(LearningArea.values());
        assertThat(evaluation.areas()).allSatisfy(result -> assertThat(result.progressPercent()).isNull());
        assertThat(area(evaluation, LearningArea.ORDER).conceptIds()).containsExactly("a", "z");
        assertThat(area(evaluation, LearningArea.CHART).conceptIds()).containsExactly("b");
        assertThat(area(evaluation, LearningArea.BASIC).conceptIds()).isEmpty();
        assertThat(evaluation.overallProgressPercent()).isNull();
    }

    @Test
    @DisplayName("평가 개념이 아예 없어도 다섯 영역을 평균 null과 빈 개념 목록으로 반환한다")
    void evaluate_returnsAllEmptyAreas_noConcepts() {
        // given
        var input = new EvaluationFixtures().build();

        // when
        var evaluation = learningEvaluator.evaluate(input);

        // then
        assertThat(evaluation.areas()).extracting(AreaEvaluation::area).containsExactly(LearningArea.values());
        assertThat(evaluation.areas()).allSatisfy(result -> {
            assertThat(result.progressPercent()).isNull();
            assertThat(result.conceptIds()).isEmpty();
        });
        assertThat(evaluation.overallProgressPercent()).isNull();
    }

    @Test
    @DisplayName("튜토리얼 ID에 관계없이 개념 자체의 영역으로만 진척도를 집계한다")
    void evaluate_usesConceptArea_tutorialAssociatedWithAnotherArea() {
        // given
        var input = new EvaluationFixtures().concept("order", LearningArea.ORDER)
                .concept("chart", LearningArea.CHART)
                .practice("chart-tutorial", "s1", "order", false).firstTry("chart-tutorial", "s1")
                .practice("order-tutorial", "s1", "chart", false).build();

        // when
        var evaluation = learningEvaluator.evaluate(input);

        // then
        assertThat(area(evaluation, LearningArea.ORDER).progressPercent()).isEqualTo(100);
        assertThat(area(evaluation, LearningArea.ORDER).conceptIds()).containsExactly("order");
        assertThat(area(evaluation, LearningArea.CHART).progressPercent()).isZero();
        assertThat(area(evaluation, LearningArea.CHART).conceptIds()).containsExactly("chart");
        assertThat(evaluation.overallProgressPercent()).isEqualTo(50);
    }

    @Test
    @DisplayName("1/6과 1/2 진척도의 평균은 반올림한 퍼센트 평균 34가 아닌 33이다")
    void evaluate_roundsExactMean_fractionalConceptProgress() {
        // given
        var fixtures = new EvaluationFixtures();
        withProgress(fixtures, "a", LearningArea.ORDER, 1, 6);
        withProgress(fixtures, "b", LearningArea.ORDER, 1, 2);

        // when
        var evaluation = learningEvaluator.evaluate(fixtures.build());

        // then
        assertThat(concept(evaluation, "a").progress()).isEqualTo(new Ratio(1, 6, 17));
        assertThat(concept(evaluation, "b").progress()).isEqualTo(new Ratio(1, 2, 50));
        assertThat(area(evaluation, LearningArea.ORDER).progressPercent()).isEqualTo(33);
        assertThat(evaluation.overallProgressPercent()).isEqualTo(33);
    }

    @Test
    @DisplayName("전체 진척도는 영역별 평균이 아니라 모든 배정 개념을 동일 가중치로 평균한다")
    void evaluate_averagesAllConcepts_unequalConceptCountsPerArea() {
        // given
        var fixtures = new EvaluationFixtures();
        withProgress(fixtures, "a", LearningArea.BASIC, 1, 1);
        withProgress(fixtures, "b", LearningArea.ORDER, 0, 1);
        withProgress(fixtures, "c", LearningArea.ORDER, 0, 1);

        // when
        var evaluation = learningEvaluator.evaluate(fixtures.build());

        // then
        assertThat(area(evaluation, LearningArea.BASIC).progressPercent()).isEqualTo(100);
        assertThat(area(evaluation, LearningArea.ORDER).progressPercent()).isZero();
        assertThat(evaluation.overallProgressPercent()).isEqualTo(33);
    }

    @Test
    @DisplayName("네 입력 목록을 12회 섞어도 결과와 개념·영역의 정해진 순서가 동일하다")
    void evaluate_returnsIdenticalOrderedResults_shuffledInputLists() {
        // given
        var input = standardConcept().firstTry("t1", "s1").quizResult("t1", "q1", true)
                .practiceResult("t1", "s1", false, PracticeFinalResult.EXHAUSTED,
                        EvaluationFixtures.TIME.plusSeconds(1), 2)
                .quizResult("t1", "q1", false, EvaluationFixtures.TIME.plusSeconds(1), 2)
                .concept("z", LearningArea.BASIC).quiz("t2", "q1", "z").quizResult("t2", "q1", true)
                .concept("c", LearningArea.CHART).practice("t4", "s1", "c", false)
                .concept("b", LearningArea.ORDER).practice("t3", "s1", "b", true).firstTry("t3", "s1").build();
        var random = new Random(172);
        var evaluations = new ArrayList<LearningEvaluation>();

        // when
        var expected = learningEvaluator.evaluate(input);
        for (int iteration = 0; iteration < 12; iteration++) {
            var concepts = new ArrayList<>(input.concepts());
            var targets = new ArrayList<>(input.targets());
            var practices = new ArrayList<>(input.practiceRecords());
            var quizzes = new ArrayList<>(input.quizRecords());
            Collections.shuffle(concepts, random);
            Collections.shuffle(targets, random);
            Collections.shuffle(practices, random);
            Collections.shuffle(quizzes, random);
            evaluations.add(learningEvaluator.evaluate(new EvaluationInput(concepts, targets, practices, quizzes)));
        }

        // then
        assertThat(expected.concepts()).extracting(ConceptEvaluation::conceptId).containsExactly("z", "a", "b", "c");
        assertThat(expected.areas()).extracting(AreaEvaluation::area).containsExactly(LearningArea.values());
        assertThat(area(expected, LearningArea.ORDER).conceptIds()).containsExactly("a", "b");
        assertThat(evaluations).allSatisfy(result -> assertThat(result).isEqualTo(expected));
    }

    @Test
    @DisplayName("최종 정답률이 같아도 다섯 실습의 첫 시도·재시도 결과에 따라 보조 지표가 달라진다")
    void evaluate_distinguishesFirstTryAndRetry_sameFinalAccuracy() {
        // given
        var firstTryFixtures = new EvaluationFixtures().concept("a", LearningArea.ORDER);
        var retryFixtures = new EvaluationFixtures().concept("a", LearningArea.ORDER);
        for (int index = 0; index < 5; index++) {
            var itemId = "s" + index;
            firstTryFixtures.practice("t1", itemId, "a", false).firstTry("t1", itemId);
            retryFixtures.practice("t1", itemId, "a", false);
            if (index < 2) {
                retryFixtures.firstTry("t1", itemId);
            } else {
                retryFixtures.retry("t1", itemId);
            }
        }

        // when
        var firstTry = concept(learningEvaluator.evaluate(firstTryFixtures.build()), "a");
        var retried = concept(learningEvaluator.evaluate(retryFixtures.build()), "a");

        // then
        assertThat(firstTry.finalAccuracy()).isEqualTo(Ratio.of(5, 5));
        assertThat(retried.finalAccuracy()).isEqualTo(firstTry.finalAccuracy());
        assertThat(firstTry.firstTryAccuracy()).isEqualTo(Ratio.of(5, 5));
        assertThat(firstTry.retrySuccessRate()).isNull();
        assertThat(retried.firstTryAccuracy()).isEqualTo(Ratio.of(2, 5));
        assertThat(retried.retrySuccessRate()).isEqualTo(Ratio.of(3, 3));
    }

    @Test
    @DisplayName("전체 보조 지표는 개념별 비율 평균이 아닌 분자·분모 합계이며 따라 하기와 평가 밖 문항은 제외한다")
    void evaluate_sumsAuxiliaryCounts_unequalDenominatorsAndExcludedTargets() {
        // given
        var input = new EvaluationFixtures().concept("a", LearningArea.BASIC).concept("b", LearningArea.ORDER)
                .practice("t1", "s1", "a", false).firstTry("t1", "s1")
                .practice("t1", "s2", "a", false).retry("t1", "s2")
                .practice("t2", "s1", "b", false).firstTry("t2", "s1")
                .practice("t2", "s2", "b", false).retry("t2", "s2")
                .practice("t2", "s3", "b", false).exhausted("t2", "s3")
                .practice("t2", "s4", "b", false).exhausted("t2", "s4")
                .practice("t1", "guided-first", "a", true).firstTry("t1", "guided-first")
                .practice("t2", "guided-retry", "b", true).retry("t2", "guided-retry")
                .practice("t3", "outside", "legacy", false).firstTry("t3", "outside")
                .quiz("t1", "q1", "a").quizResult("t1", "q1", true).build();

        // when
        var evaluation = learningEvaluator.evaluate(input);

        // then
        assertThat(concept(evaluation, "a").firstTryAccuracy()).isEqualTo(Ratio.of(1, 2));
        assertThat(concept(evaluation, "a").retrySuccessRate()).isEqualTo(Ratio.of(1, 1));
        assertThat(concept(evaluation, "b").firstTryAccuracy()).isEqualTo(Ratio.of(1, 4));
        assertThat(concept(evaluation, "b").retrySuccessRate()).isEqualTo(Ratio.of(1, 3));
        assertThat(evaluation.overallFirstTryAccuracy()).isEqualTo(Ratio.of(2, 6));
        assertThat(evaluation.overallRetrySuccessRate()).isEqualTo(Ratio.of(2, 4));
    }

    @Test
    @DisplayName("배정된 모든 문항을 튜토리얼·종류·ID 순서로 반환하고 일곱 결과와 미제출·미수행을 구분한다")
    void evaluate_classifiesAllAssignedItems_mixedLatestOutcomes() {
        // given
        var input = new EvaluationFixtures().concept("a", LearningArea.ORDER)
                .practice("t2", "s1", "a", false)
                .quiz("t1", "q2", "a").quiz("t1", "q1", "a")
                .practice("t1", "s6", "a", false).practice("t1", "s5", "a", true)
                .practice("t1", "s4", "a", true).exhausted("t1", "s4")
                .practice("t1", "s3", "a", false).exhausted("t1", "s3")
                .practice("t1", "s2", "a", false).retry("t1", "s2")
                .practice("t1", "s1", "a", false).firstTry("t1", "s1")
                .quiz("t0", "q1", "a").quizResult("t0", "q1", true)
                .quizResult("t1", "q1", true)
                .quizResult("t1", "q1", false, EvaluationFixtures.TIME.plusSeconds(1), 2).build();

        // when
        var result = concept(learningEvaluator.evaluate(input), "a");

        // then
        assertThat(result.items()).extracting(
                item -> item.itemKey().tutorialId() + ":" + item.itemKey().kind() + ":" + item.itemKey().itemId(),
                ItemEvaluation::guided, ItemEvaluation::outcome).containsExactly(
                tuple("t0:QUIZ:q1", false, ItemOutcome.QUIZ_CORRECT),
                tuple("t1:PRACTICE:s1", false, ItemOutcome.FIRST_TRY_CORRECT),
                tuple("t1:PRACTICE:s2", false, ItemOutcome.RETRY_CORRECT),
                tuple("t1:PRACTICE:s3", false, ItemOutcome.EXHAUSTED),
                tuple("t1:PRACTICE:s4", true, ItemOutcome.GUIDED_DONE),
                tuple("t1:PRACTICE:s5", true, ItemOutcome.NOT_ATTEMPTED),
                tuple("t1:PRACTICE:s6", false, ItemOutcome.NOT_ATTEMPTED),
                tuple("t1:QUIZ:q1", false, ItemOutcome.QUIZ_INCORRECT),
                tuple("t1:QUIZ:q2", false, ItemOutcome.NOT_ATTEMPTED),
                tuple("t2:PRACTICE:s1", false, ItemOutcome.NOT_ATTEMPTED));
        assertThat(result.progress()).isEqualTo(Ratio.of(6, 10));
        assertThat(result.finalAccuracy()).isEqualTo(Ratio.of(3, 5));
        assertThat(result.firstTryAccuracy()).isEqualTo(Ratio.of(1, 3));
        assertThat(result.retrySuccessRate()).isEqualTo(Ratio.of(1, 2));
    }

    @Test
    @DisplayName("실습 재수행의 최신 결과로 개념별·전체 보조 지표와 문항 분류를 함께 갱신한다")
    void evaluate_updatesAuxiliaryMetrics_latestPracticeResults() {
        // given
        var fixtures = standardConcept().firstTry("t1", "s1").retry("t1", "s2")
                .quizResult("t1", "q1", true);
        var initialInput = fixtures.build();
        var exhaustedInput = fixtures.practiceResult("t1", "s1", false, PracticeFinalResult.EXHAUSTED,
                EvaluationFixtures.TIME, 2).build();
        var firstTryInput = fixtures.practiceResult("t1", "s2", true, PracticeFinalResult.CORRECT,
                EvaluationFixtures.TIME.plusSeconds(1), 1).build();
        var recoveredInput = fixtures.practiceResult("t1", "s1", false, PracticeFinalResult.CORRECT,
                EvaluationFixtures.TIME.plusSeconds(2), 1).build();

        // when
        var initial = learningEvaluator.evaluate(initialInput);
        var exhausted = learningEvaluator.evaluate(exhaustedInput);
        var firstTry = learningEvaluator.evaluate(firstTryInput);
        var recovered = learningEvaluator.evaluate(recoveredInput);

        // then
        assertThat(concept(initial, "a").firstTryAccuracy()).isEqualTo(Ratio.of(1, 2));
        assertThat(concept(initial, "a").retrySuccessRate()).isEqualTo(Ratio.of(1, 1));
        assertThat(concept(exhausted, "a").firstTryAccuracy()).isEqualTo(Ratio.of(0, 2));
        assertThat(concept(exhausted, "a").retrySuccessRate()).isEqualTo(Ratio.of(1, 2));
        assertThat(concept(firstTry, "a").firstTryAccuracy()).isEqualTo(Ratio.of(1, 2));
        assertThat(concept(firstTry, "a").retrySuccessRate()).isEqualTo(Ratio.of(0, 1));
        assertThat(concept(recovered, "a").firstTryAccuracy()).isEqualTo(Ratio.of(1, 2));
        assertThat(concept(recovered, "a").retrySuccessRate()).isEqualTo(Ratio.of(1, 1));
        assertThat(concept(exhausted, "a").items()).extracting(ItemEvaluation::outcome)
                .containsExactly(ItemOutcome.EXHAUSTED, ItemOutcome.RETRY_CORRECT, ItemOutcome.QUIZ_CORRECT);
        assertThat(concept(recovered, "a").items()).extracting(ItemEvaluation::outcome)
                .containsExactly(ItemOutcome.RETRY_CORRECT, ItemOutcome.FIRST_TRY_CORRECT, ItemOutcome.QUIZ_CORRECT);
        assertThat(exhausted.overallFirstTryAccuracy()).isEqualTo(Ratio.of(0, 2));
        assertThat(exhausted.overallRetrySuccessRate()).isEqualTo(Ratio.of(1, 2));
        assertThat(firstTry.overallFirstTryAccuracy()).isEqualTo(Ratio.of(1, 2));
        assertThat(firstTry.overallRetrySuccessRate()).isEqualTo(Ratio.of(0, 1));
        assertThat(recovered.overallFirstTryAccuracy()).isEqualTo(Ratio.of(1, 2));
        assertThat(recovered.overallRetrySuccessRate()).isEqualTo(Ratio.of(1, 1));
    }

    @Test
    @DisplayName("따라 하기와 퀴즈만 판정되면 개념별·전체 실습 보조 지표는 평가 전이다")
    void evaluate_returnsNullAuxiliaryMetrics_noJudgedIndependentPractice() {
        // given
        var input = new EvaluationFixtures().concept("a", LearningArea.ORDER)
                .practice("t1", "guided", "a", true).firstTry("t1", "guided")
                .practiceResult("t1", "guided", false, PracticeFinalResult.EXHAUSTED,
                        EvaluationFixtures.TIME.plusSeconds(1), 2)
                .practice("t1", "unstarted", "a", false)
                .quiz("t1", "q1", "a").quizResult("t1", "q1", true).build();

        // when
        var evaluation = learningEvaluator.evaluate(input);

        // then
        assertThat(concept(evaluation, "a").firstTryAccuracy()).isNull();
        assertThat(concept(evaluation, "a").retrySuccessRate()).isNull();
        assertThat(evaluation.overallFirstTryAccuracy()).isNull();
        assertThat(evaluation.overallRetrySuccessRate()).isNull();
        assertThat(concept(evaluation, "a").items()).extracting(ItemEvaluation::outcome)
                .containsExactly(ItemOutcome.GUIDED_DONE, ItemOutcome.NOT_ATTEMPTED, ItemOutcome.QUIZ_CORRECT);
    }

    private void withProgress(EvaluationFixtures fixtures, String conceptId, LearningArea area,
                              int performed, int assigned) {
        fixtures.concept(conceptId, area);
        for (int index = 0; index < assigned; index++) {
            fixtures.practice("tutorial-" + conceptId, "s" + index, conceptId, false);
            if (index < performed) {
                fixtures.firstTry("tutorial-" + conceptId, "s" + index);
            }
        }
    }

    private AreaEvaluation area(LearningEvaluation evaluation, LearningArea area) {
        return evaluation.areas().stream().filter(result -> result.area() == area).findFirst().orElseThrow();
    }

    private EvaluationFixtures standardConcept() {
        return new EvaluationFixtures().concept("a", LearningArea.ORDER)
                .practice("t1", "s1", "a", false).practice("t1", "s2", "a", false).quiz("t1", "q1", "a");
    }

    private ConceptEvaluation concept(LearningEvaluation evaluation, String conceptId) {
        return evaluation.concepts().stream().filter(result -> result.conceptId().equals(conceptId))
                .findFirst().orElseThrow();
    }
}
