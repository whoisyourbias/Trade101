package com.trade101;

import static org.assertj.core.api.Assertions.assertThat;

import com.trade101.domain.tutor.content.model.Tutorial;
import com.trade101.domain.tutor.dto.QuizAnswerRequest;
import com.trade101.domain.tutor.dto.QuizResultResponse;
import com.trade101.domain.tutor.evaluation.EvaluationTargetFactory;
import com.trade101.domain.tutor.evaluation.LearningEvaluator;
import com.trade101.domain.tutor.evaluation.model.ConceptEvaluation;
import com.trade101.domain.tutor.evaluation.model.EvaluationInput;
import com.trade101.domain.tutor.evaluation.model.ItemKey;
import com.trade101.domain.tutor.evaluation.model.ItemKind;
import com.trade101.domain.tutor.evaluation.model.LearningEvaluation;
import com.trade101.domain.tutor.evaluation.model.MasteryStatus;
import com.trade101.domain.tutor.evaluation.model.PracticeFinalResult;
import com.trade101.domain.tutor.evaluation.model.PracticeRecord;
import com.trade101.domain.tutor.evaluation.model.QuizRecord;
import com.trade101.domain.tutor.evaluation.model.Ratio;
import com.trade101.domain.tutor.service.TutorialProgressService;
import com.trade101.domain.tutor.service.TutorQuizService;
import com.trade101.domain.tutor.support.ArchivedHistoryFixtures;
import com.trade101.domain.tutor.support.CurationPaths;
import com.trade101.domain.tutor.support.CurationPaths.Path;
import com.trade101.domain.tutor.support.TutorialAssessmentFixtures;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.transaction.annotation.Transactional;

@Transactional
class CurationHistoryIntegrationTest extends TutorHttpSupport {
    @Autowired TutorialProgressService progress;
    @Autowired TutorQuizService quiz;

    @Test
    @DisplayName("모든 수업에서 새 회차마다 다른 보기를 제출하면 문항별 채점과 저장 답안이 일치한다")
    void submit_gradesAndStoresEveryOption_separateCompletions() {
        // given
        long member = ArchivedHistoryFixtures.member(jdbc);
        int submitted = 0;
        for (Tutorial lesson : tutorContentCatalog.tutorialsInOrder()) {
            var questions = lesson.quiz().questions();
            assertThat(questions).allSatisfy(question -> assertThat(question.choices()).hasSize(4));
            var attempts = CurationPaths.attempts(lesson, Path.FIRST_TRY);

            // 한 회차에는 수업의 전체 퀴즈를 한 번만 제출할 수 있다.
            for (int index = 0; index < 4; index++) {
                var completion = progress.complete(member, lesson.id(), attempts);
                var answers = new ArrayList<QuizAnswerRequest>();
                var expected = new ArrayList<QuizResultResponse>();
                for (var question : questions) {
                    String choice = question.choices().get(index).id();
                    answers.add(new QuizAnswerRequest(question.id(), choice));
                    expected.add(new QuizResultResponse(question.id(), choice, choice.equals(question.answerId()),
                            question.answerId(), question.explanation()));
                }

                // when
                var result = quiz.submit(member, completion.completionId(), answers);

                // then
                assertThat(result.results()).as("%s / 보기 %s", lesson.id(), index + 1)
                        .containsExactlyElementsOf(expected);
                long score = expected.stream().filter(QuizResultResponse::correct).count();
                assertThat(result.score()).isEqualTo((int) score);
                assertThat(result.passed()).isEqualTo(score >= lesson.quiz().passScore());
                var stored = jdbc.query("""
                        SELECT question_id, choice_id, correct
                        FROM quiz_attempt_answers WHERE quiz_attempt_id = ?
                        """, (row, i) -> List.of(row.getString(1), row.getString(2), row.getBoolean(3)),
                        result.attemptId());
                assertThat(stored).containsExactlyInAnyOrderElementsOf(expected.stream()
                        .map(item -> List.of(item.questionId(), item.choiceId(), item.correct())).toList());
                submitted += stored.size();
            }
        }
        assertThat(submitted).isEqualTo(164);
    }

    @Test
    @DisplayName("P09 모든 실습을 두 번째에 해결하면 첫 시도 정답률은 0%이고 전체 개념은 숙달한다")
    void evaluate_mastersAfterRetry_allPracticesRetried() {
        // given
        long member = ArchivedHistoryFixtures.member(jdbc);

        // when
        var evaluation = finishCourse(member, Path.RETRY);

        // then
        assertThat(evaluation.overallFirstTryAccuracy()).isEqualTo(Ratio.of(0, 61));
        assertThat(evaluation.overallRetrySuccessRate()).isEqualTo(Ratio.of(61, 61));
        assertMastered(evaluation);
    }

    @Test
    @DisplayName("P10 모범 답안을 본 뒤 재수강에서 스스로 맞히면 문항 수를 늘리지 않고 숙달한다")
    void evaluate_replacesExhaustedResults_firstTryOnRetake() {
        // given
        long member = ArchivedHistoryFixtures.member(jdbc);

        // when
        var exhausted = finishCourse(member, Path.EXHAUSTED);
        var retaken = finishCourse(member, Path.FIRST_TRY);

        // then
        assertThat(exhausted.overallProgressPercent()).isEqualTo(100);
        assertThat(exhausted.overallRetrySuccessRate()).isEqualTo(Ratio.of(0, 61));
        assertThat(exhausted.concepts()).extracting(ConceptEvaluation::status).containsOnly(MasteryStatus.IN_PROGRESS);
        assertThat(retaken.overallFirstTryAccuracy()).isEqualTo(Ratio.of(61, 61));
        assertMastered(retaken);
    }

    @Test
    @DisplayName("P11 숙달 후 2-5 q3만 틀리면 정정·취소만 학습 중이 되고 다시 맞히면 회복한다")
    void evaluate_recalculatesOnlyAffectedConcept_lastQuizAnswerChanged() {
        // given
        long member = ArchivedHistoryFixtures.member(jdbc);
        var mastered = finishCourse(member, Path.FIRST_TRY);
        var lesson = tutorContentCatalog.findTutorial("tutorial-2-5").orElseThrow();
        assertThat(lesson.quiz().questions().get(2).id()).matches("q3-r[0-9a-f]{12}");

        // when
        finishLesson(member, lesson, Path.FIRST_TRY, 2);
        var missed = evaluate(member);
        finishLesson(member, lesson, Path.FIRST_TRY, 3);
        var restored = evaluate(member);

        // then
        assertMastered(mastered);
        assertThat(missed.overallProgressPercent()).isEqualTo(100);
        assertThat(missed.concepts()).filteredOn(concept -> concept.status() != MasteryStatus.MASTERED)
                .singleElement().satisfies(concept -> {
                    assertThat(concept.conceptId()).isEqualTo("order-amend-cancel");
                    assertThat(concept.status()).isEqualTo(MasteryStatus.IN_PROGRESS);
                    assertThat(concept.finalAccuracy()).isEqualTo(Ratio.of(4, 5));
                });
        assertThat(restored).isEqualTo(mastered);
    }

    @Test
    @DisplayName("P12 전체 과정에서 첫 시도에 맞히면 독립 실습 61개와 퀴즈 41개로 20개 개념을 숙달한다")
    void evaluate_mastersAllConcepts_firstTryThroughout() {
        // given
        long member = ArchivedHistoryFixtures.member(jdbc);

        // when
        var evaluation = finishCourse(member, Path.FIRST_TRY);

        // then
        assertThat(evaluation.overallFirstTryAccuracy()).isEqualTo(Ratio.of(61, 61));
        assertThat(evaluation.overallRetrySuccessRate()).isNull();
        assertMastered(evaluation);
    }

    private void assertMastered(LearningEvaluation evaluation) {
        assertThat(evaluation.overallProgressPercent()).isEqualTo(100);
        assertThat(evaluation.concepts()).hasSize(20).allSatisfy(concept -> {
            assertThat(concept.status()).isEqualTo(MasteryStatus.MASTERED);
            assertThat(concept.judgedIndependentItemCount()).isGreaterThanOrEqualTo(3);
            assertThat(concept.correctQuizCount()).isPositive();
        });
        assertThat(evaluation.concepts().stream().mapToInt(ConceptEvaluation::judgedIndependentItemCount).sum())
                .isEqualTo(102);
        assertThat(evaluation.concepts().stream().mapToInt(ConceptEvaluation::correctQuizCount).sum()).isEqualTo(41);
    }

    private LearningEvaluation finishCourse(long member, Path path) {
        for (var lesson : tutorContentCatalog.tutorialsInOrder()) {
            finishLesson(member, lesson, path, lesson.quiz().questions().size());
        }
        return evaluate(member);
    }

    private void finishLesson(long member, Tutorial lesson, Path path, int score) {
        var completion = progress.complete(member, lesson.id(), CurationPaths.attempts(lesson, path));
        var response = quiz.submit(member, completion.completionId(), TutorialAssessmentFixtures.score(lesson, score));
        assertThat(response.score()).isEqualTo(score);
    }

    private LearningEvaluation evaluate(long member) {
        var practices = jdbc.query("""
                SELECT c.id, c.tutorial_id, c.completed_at, s.step_id, s.first_try_correct, s.final_result
                FROM tutorial_step_results s JOIN tutorial_completions c ON c.id = s.tutorial_completion_id
                WHERE c.member_id = ?
                """, (row, i) -> new PracticeRecord(
                        new ItemKey(row.getString("tutorial_id"), ItemKind.PRACTICE, row.getString("step_id")),
                        row.getBoolean("first_try_correct"), PracticeFinalResult.valueOf(row.getString("final_result")),
                        row.getTimestamp("completed_at").toInstant(), row.getLong("id")), member);
        var quizzes = jdbc.query("""
                SELECT a.id, a.tutorial_id, a.submitted_at, q.question_id, q.correct
                FROM quiz_attempt_answers q JOIN quiz_attempts a ON a.id = q.quiz_attempt_id
                WHERE a.member_id = ?
                """, (row, i) -> new QuizRecord(
                        new ItemKey(row.getString("tutorial_id"), ItemKind.QUIZ, row.getString("question_id")),
                        row.getBoolean("correct"), row.getTimestamp("submitted_at").toInstant(), row.getLong("id")), member);
        var targets = new EvaluationTargetFactory().create(tutorContentCatalog);
        return new LearningEvaluator().evaluate(new EvaluationInput(tutorContentCatalog.evaluationConcepts(),
                targets, practices, quizzes));
    }
}
