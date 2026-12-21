package com.trade101.domain.tutor.evaluation.model;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.trade101.domain.tutor.content.model.LearningArea;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;

class EvaluationInputTest {
    private static final EvaluationConcept CONCEPT = new EvaluationConcept("order-type", LearningArea.ORDER);
    private static final ItemKey PRACTICE = new ItemKey("tutorial-01", ItemKind.PRACTICE, "s1");
    private static final ItemKey QUIZ = new ItemKey("tutorial-01", ItemKind.QUIZ, "q1");
    private static final Instant TIME = Instant.parse("2026-12-21T00:00:00Z");

    @Test
    @DisplayName("동일한 개념 ID가 서로 다른 영역에 있어도 중복으로 거절한다")
    void constructor_rejectsDuplicateConceptId_differentAreas() {
        // given
        var duplicate = new EvaluationConcept(CONCEPT.conceptId(), LearningArea.BASIC);

        // when
        // then
        assertThatThrownBy(() -> new EvaluationInput(List.of(CONCEPT, duplicate), List.of(), List.of(), List.of()))
                .isInstanceOf(IllegalArgumentException.class).hasMessageContaining("개념 ID 중복");
    }

    @Test
    @DisplayName("문항 키가 같으면 서로 다른 개념에 배정되어도 거절한다")
    void constructor_rejectsDuplicateTargetKey_differentConcepts() {
        // given
        var targets = List.of(new EvaluationTarget(PRACTICE, CONCEPT.conceptId(), false),
                new EvaluationTarget(PRACTICE, "other-concept", true));

        // when
        // then
        assertThatThrownBy(() -> new EvaluationInput(List.of(CONCEPT), targets, List.of(), List.of()))
                .isInstanceOf(IllegalArgumentException.class).hasMessageContaining("문항 키 중복");
    }

    @ParameterizedTest
    @EnumSource(ItemKind.class)
    @DisplayName("판정 기록과 문항 키의 종류가 다르면 거절한다")
    void constructor_rejectsRecordKind_keyKindMismatched(ItemKind recordKind) {
        // given
        var practiceRecords = recordKind == ItemKind.PRACTICE ? List.of(practice(QUIZ, TIME, 1)) : List.<PracticeRecord>of();
        var quizRecords = recordKind == ItemKind.QUIZ ? List.of(quiz(PRACTICE, TIME, 1)) : List.<QuizRecord>of();

        // when
        // then
        assertThatThrownBy(() -> new EvaluationInput(List.of(), List.of(), practiceRecords, quizRecords))
                .isInstanceOf(IllegalArgumentException.class).hasMessageContaining("기록 종류 불일치");
    }

    @ParameterizedTest
    @EnumSource(ItemKind.class)
    @DisplayName("같은 문항의 시각과 순번이 모두 같은 기록은 결과가 달라도 거절한다")
    void constructor_rejectsDuplicateRecord_sameKeyTimeAndSequence(ItemKind kind) {
        // given
        var practiceRecords = kind == ItemKind.PRACTICE
                ? List.of(practice(PRACTICE, TIME, 1), new PracticeRecord(PRACTICE, false, PracticeFinalResult.EXHAUSTED, TIME, 1))
                : List.<PracticeRecord>of();
        var quizRecords = kind == ItemKind.QUIZ
                ? List.of(quiz(QUIZ, TIME, 1), new QuizRecord(QUIZ, false, TIME, 1)) : List.<QuizRecord>of();

        // when
        // then
        assertThatThrownBy(() -> new EvaluationInput(List.of(), List.of(), practiceRecords, quizRecords))
                .isInstanceOf(IllegalArgumentException.class).hasMessageContaining("시각·순번 중복");
    }

    @Test
    @DisplayName("문항·시각·순번 중 하나라도 다르면 서로 다른 기록으로 받는다")
    void constructor_acceptsDistinctRecords_keyTimeOrSequenceDiffers() {
        // given
        var otherPractice = new ItemKey("tutorial-02", ItemKind.PRACTICE, "s1");
        var otherQuiz = new ItemKey("tutorial-02", ItemKind.QUIZ, "q1");
        var practiceRecords = List.of(practice(PRACTICE, TIME, 1), practice(PRACTICE, TIME, 2),
                practice(PRACTICE, TIME.plusSeconds(1), 1), practice(otherPractice, TIME, 1));
        var quizRecords = List.of(quiz(QUIZ, TIME, 1), quiz(QUIZ, TIME, 2),
                quiz(QUIZ, TIME.plusSeconds(1), 1), quiz(otherQuiz, TIME, 1));

        // when
        var input = new EvaluationInput(List.of(CONCEPT), List.of(
                new EvaluationTarget(PRACTICE, CONCEPT.conceptId(), false),
                new EvaluationTarget(QUIZ, CONCEPT.conceptId(), false)), practiceRecords, quizRecords);

        // then
        assertThat(input.practiceRecords()).containsExactlyElementsOf(practiceRecords);
        assertThat(input.quizRecords()).containsExactlyElementsOf(quizRecords);
    }

    @Test
    @DisplayName("평가 밖 개념의 문항과 현재 대상에 없는 이력도 입력 오류로 거절하지 않는다")
    void constructor_acceptsUnmatchedData_targetOrConceptMissing() {
        // given
        var target = new EvaluationTarget(PRACTICE, "legacy-concept", false);
        var quizRecord = quiz(QUIZ, TIME, 1);

        // when
        var input = new EvaluationInput(List.of(CONCEPT), List.of(target), List.of(), List.of(quizRecord));

        // then
        assertThat(input.targets()).containsExactly(target);
        assertThat(input.quizRecords()).containsExactly(quizRecord);
    }

    @Test
    @DisplayName("네 입력 목록은 원본 변경과 반환 목록 변경으로부터 보호된다")
    void constructor_copiesImmutableLists_mutableSources() {
        // given
        var concepts = new ArrayList<>(List.of(CONCEPT));
        var targets = new ArrayList<>(List.of(new EvaluationTarget(PRACTICE, CONCEPT.conceptId(), false)));
        var practices = new ArrayList<>(List.of(practice(PRACTICE, TIME, 1)));
        var quizzes = new ArrayList<>(List.of(quiz(QUIZ, TIME, 1)));

        // when
        var input = new EvaluationInput(concepts, targets, practices, quizzes);
        concepts.clear();
        targets.clear();
        practices.clear();
        quizzes.clear();

        // then
        assertThat(input.concepts()).hasSize(1);
        assertThat(input.targets()).hasSize(1);
        assertThat(input.practiceRecords()).hasSize(1);
        assertThat(input.quizRecords()).hasSize(1);
        assertThatThrownBy(() -> input.concepts().clear()).isInstanceOf(UnsupportedOperationException.class);
        assertThatThrownBy(() -> input.targets().clear()).isInstanceOf(UnsupportedOperationException.class);
        assertThatThrownBy(() -> input.practiceRecords().clear()).isInstanceOf(UnsupportedOperationException.class);
        assertThatThrownBy(() -> input.quizRecords().clear()).isInstanceOf(UnsupportedOperationException.class);
    }

    @Test
    @DisplayName("빈 이력과 빈 평가 대상을 허용한다")
    void constructor_acceptsEmptyInput_allListsEmpty() {
        // given
        // when
        var input = new EvaluationInput(List.of(), List.of(), List.of(), List.of());

        // then
        assertThat(input.concepts()).isEmpty();
        assertThat(input.targets()).isEmpty();
        assertThat(input.practiceRecords()).isEmpty();
        assertThat(input.quizRecords()).isEmpty();
    }

    @Test
    @DisplayName("첫 시도 정답과 최종 정답 적용이 모순되면 실습 기록 생성을 거절한다")
    void constructor_rejectsContradiction_firstTryCorrectAndExhausted() {
        // given
        // when
        // then
        assertThatThrownBy(() -> new PracticeRecord(PRACTICE, true, PracticeFinalResult.EXHAUSTED, TIME, 1))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    @DisplayName("따라 하기 퀴즈는 대상 문항으로 생성할 수 없다")
    void constructor_rejectsGuidedQuiz_quizTarget() {
        // given
        // when
        // then
        assertThatThrownBy(() -> new EvaluationTarget(QUIZ, CONCEPT.conceptId(), true))
                .isInstanceOf(IllegalArgumentException.class);
    }

    private static PracticeRecord practice(ItemKey key, Instant time, long sequence) {
        return new PracticeRecord(key, true, PracticeFinalResult.CORRECT, time, sequence);
    }

    private static QuizRecord quiz(ItemKey key, Instant time, long sequence) {
        return new QuizRecord(key, true, time, sequence);
    }
}
