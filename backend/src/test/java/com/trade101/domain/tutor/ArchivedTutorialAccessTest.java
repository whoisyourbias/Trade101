package com.trade101;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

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
class ArchivedTutorialAccessTest {
    @Autowired JdbcTemplate jdbc;
    @Autowired TutorialProgressService progress;
    @Autowired TutorQuizService quiz;
    @Autowired TutorContentCatalog catalog;

    @Test
    @DisplayName("보관 이력이 있는 회원도 옛 수업과 퀴즈를 진행할 수 없고 기존 행은 바뀌지 않는다")
    void access_preservesRows_archivedTutorials() {
        // given
        long member = ArchivedHistoryFixtures.member(jdbc);
        long other = ArchivedHistoryFixtures.member(jdbc);
        var ids = ArchivedHistoryFixtures.seed(jdbc, member);
        var before = ArchivedHistoryFixtures.snapshot(jdbc, member);
        var log = TutorialAssessmentFixtures.correct();

        // when
        for (var id : ArchivedHistoryFixtures.IDS) {
            missing(() -> progress.getTutorial(id));
            missing(() -> progress.check(id, log));
            missing(() -> progress.getStepPortfolio(id, "s1", List.of()));
            missing(() -> progress.complete(member, id, log));
        }
        for (var completion : ids) {
            missing(() -> quiz.submit(member, completion, ArchivedHistoryFixtures.answers()));
            missing(() -> quiz.submit(other, completion, ArchivedHistoryFixtures.answers()));
        }

        // then
        assertThat(ArchivedHistoryFixtures.snapshot(jdbc, member)).isEqualTo(before);
        for (var lesson : catalog.tutorialsInOrder()) {
            assertThat(ArchivedHistoryFixtures.count(jdbc, member, lesson.id()))
                    .isEqualTo(ArchivedHistoryFixtures.count(jdbc, other, lesson.id())).isZero();
        }
    }

    private void missing(Runnable action) {
        assertThatThrownBy(action::run).isInstanceOfSatisfying(BusinessException.class,
                error -> assertThat(error.getErrorCode()).isEqualTo(ErrorCode.NOT_FOUND));
    }
}
