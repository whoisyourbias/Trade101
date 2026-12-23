package com.trade101.domain.tutor.repository;

import static org.assertj.core.api.Assertions.assertThat;
import com.trade101.domain.tutor.content.model.StepType;
import com.trade101.domain.tutor.entity.QuizAttempt;
import com.trade101.domain.tutor.entity.QuizAttemptAnswer;
import com.trade101.domain.tutor.sandbox.StepFinalResult;
import java.time.Instant;
import java.util.List;
import java.util.Set;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class LearningHistoryRepositoryTest extends ReportRepositoryTestSupport {
    @Test
    @DisplayName("실습과 답안은 회원에 한정하고 회차·제출 시각과 ID 순으로 읽으며 최대 ID를 별도로 구한다")
    void findHistoryByMemberId_filtersAndOrders_mixedMembersAndTimes() {
        // given
        long memberId = member();
        long other = member();
        Instant now = Instant.parse("2026-12-22T00:00:00Z");
        long later = complete(memberId, now.plusSeconds(10));
        long earlier = complete(memberId, now);
        long otherCompletion = complete(other, now);
        long tied = complete(memberId, now);
        for (long completionId : List.of(later, earlier, tied, otherCompletion)) {
            tutorialStepResultRepository.saveAll(completionId, List.of(new StepFinalResult("s1", StepType.ANSWER,
                    "order-type", false, true, StepFinalResult.FinalResult.CORRECT)));
        }
        var completion = tutorialCompletionRepository.findById(earlier).orElseThrow();
        var attempt = quizAttemptRepository.saveAndFlush(new QuizAttempt(completion, 1, 1, true, now,
                Set.of(new QuizAttemptAnswer("q1", "c2", true, "order-type"))));

        var tiedCompletion = tutorialCompletionRepository.findById(tied).orElseThrow();
        var laterAttempt = quizAttemptRepository.saveAndFlush(new QuizAttempt(tiedCompletion, 0, 1, false,
                now.plusSeconds(1), Set.of(new QuizAttemptAnswer("q1", "c1", false, "order-type"))));
        var otherRun = tutorialCompletionRepository.findById(otherCompletion).orElseThrow();
        quizAttemptRepository.saveAndFlush(new QuizAttempt(otherRun, 0, 1, false, now,
                Set.of(new QuizAttemptAnswer("q1", "c1", false, "order-type"))));

        // when
        var steps = tutorialStepResultRepository.findHistoryByMemberId(memberId);
        var quizzes = quizAttemptRepository.findHistoryByMemberId(memberId);

        // then
        assertThat(steps).extracting(TutorialStepResultRepository.HistoryRow::completionId)
                .containsExactly(earlier, tied, later);
        assertThat(quizzes).extracting(QuizAttempt::getId).containsExactly(attempt.getId(), laterAttempt.getId());
        assertThat(tutorialCompletionRepository.findByMemberIdOrderByCompletedAtAscIdAsc(memberId))
                .extracting(com.trade101.domain.tutor.entity.TutorialCompletion::getId)
                .containsExactly(earlier, tied, later);
        assertThat(quizzes.get(0).getAnswers()).singleElement().satisfies(answer -> {
            assertThat(answer.getQuestionId()).isEqualTo("q1");
            assertThat(answer.getChoiceId()).isEqualTo("c2");
            assertThat(answer.isCorrect()).isTrue();
        });
        assertThat(quizAttemptRepository.findHistoryByMemberId(other)).hasSize(1);
        assertThat(quizAttemptRepository.findHistoryByMemberId(member())).isEmpty();
        assertThat(tutorialStepResultRepository.findHistoryByMemberId(other)).hasSize(1);
        assertThat(tutorialStepResultRepository.findHistoryByMemberId(member())).isEmpty();
        assertThat(tutorialCompletionRepository.findMaxIdByMemberId(memberId)).isEqualTo(tied);
        assertThat(quizAttemptRepository.findMaxIdByMemberId(memberId)).isEqualTo(laterAttempt.getId());
        assertThat(quizAttemptRepository.findMaxIdByMemberId(member())).isNull();
        assertThat(tutorialCompletionRepository.findMaxIdByMemberId(member())).isNull();
    }
}
