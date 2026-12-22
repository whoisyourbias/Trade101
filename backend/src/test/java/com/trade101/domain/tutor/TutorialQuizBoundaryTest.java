package com.trade101;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Primary;
import com.trade101.domain.tutor.content.TutorContentCatalog;
import com.trade101.domain.tutor.service.TutorialProgressService;
import com.trade101.domain.tutor.service.TutorQuizService;
import com.trade101.domain.tutor.support.ArchivedHistoryFixtures;
import com.trade101.domain.tutor.support.TutorialAssessmentFixtures;
import com.trade101.global.error.BusinessException;
import com.trade101.global.error.ErrorCode;
import java.util.List;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.JdbcTemplate;

@Import({TestcontainersConfiguration.class, TutorialQuizBoundaryTest.QuizConfig.class})
@SpringBootTest(properties = {
        "trade101.kiwoom.app-key=test-app-key",
        "trade101.kiwoom.secret-key=test-secret-key",
        "trade101.gms.api-key="
})
class TutorialQuizBoundaryTest {
    @TestConfiguration
    static class QuizConfig {
        @Bean
        @Primary
        TutorContentCatalog assessments() {
            return TutorialAssessmentFixtures.catalog();
        }
    }

    @Autowired JdbcTemplate jdbc;
    @Autowired TutorialProgressService progress;
    @Autowired TutorQuizService quiz;
    @Autowired TutorContentCatalog catalog;

    @Test
    @DisplayName("퀴즈 미제출과 불통과에도 완료 이력이 유지되며 통과 후에도 오답 개념이 남는다")
    void submit_preservesCompletion_multipleAttempts() {
        // given
        long member = ArchivedHistoryFixtures.member(jdbc);
        var log = TutorialAssessmentFixtures.mixed();
        var lesson = catalog.findTutorial("t25").orElseThrow();
        var answers = TutorialAssessmentFixtures.score(lesson, 2);
        assertThatThrownBy(() -> progress.complete(member, "t25", log.subList(0, 4)))
                .isInstanceOf(BusinessException.class);

        // when
        var pending = progress.complete(member, "t25", log);
        var failed = progress.complete(member, "t25", log);
        var passed = progress.complete(member, "t25", log);
        assertThatThrownBy(() -> quiz.submit(member, pending.completionId(), List.of()))
                .isInstanceOf(BusinessException.class);
        var low = quiz.submit(member, failed.completionId(), TutorialAssessmentFixtures.score(lesson, 1));
        var high = quiz.submit(member, passed.completionId(), answers);

        // then
        assertThat(pending.firstTryCorrectCount()).isOne();
        assertThat(pending.exhaustedCount()).isOne();
        assertThat(pending.quiz().questions()).hasSize(3);
        assertThat(low.passed()).isFalse();
        assertThat(high.passed()).isTrue();
        assertThat(high.finalFeedback().reviewConcepts()).hasSize(1);
        assertThat(high.results().get(2).explanation()).isNotBlank();
        assertThatThrownBy(() -> quiz.submit(member, passed.completionId(), answers))
                .isInstanceOfSatisfying(BusinessException.class,
                        error -> assertThat(error.getErrorCode()).isEqualTo(ErrorCode.TUTOR_QUIZ_LOCKED));
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM tutorial_completions WHERE member_id = ?",
                Integer.class, member)).isEqualTo(3);
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM quiz_attempts WHERE member_id = ?",
                Integer.class, member)).isEqualTo(2);
    }
}
