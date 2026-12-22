package com.trade101;

import static org.assertj.core.api.Assertions.assertThat;

import com.trade101.domain.tutor.support.ArchivedHistoryFixtures;
import com.trade101.domain.tutor.support.TutorialAssessmentFixtures;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class PackagedArchiveIntegrationTest extends TutorHttpSupport {
    @Test
    @DisplayName("보관 수업과 퀴즈 요청은 404이며 기존 단계 결과를 바꾸거나 합계만 있는 회차에 추가하지 않는다")
    void access_returnsNotFound_archivedCompletion() {
        // given
        var client = authenticatedClient();
        long owner = memberId;
        var token = csrf(client);
        var ids = ArchivedHistoryFixtures.seed(jdbc, owner);
        var before = ArchivedHistoryFixtures.snapshot(jdbc, owner);
        var other = authenticatedClient();
        var otherToken = csrf(other);
        var log = Map.of("actions", TutorialAssessmentFixtures.correct());

        // when
        for (String id : ArchivedHistoryFixtures.IDS) {
            String base = "/api/me/tutor/tutorials/" + id;
            int detail = client.get().uri(base).exchange((request, response) -> response.getStatusCode().value());
            assertThat(detail).isEqualTo(404);
            assertThat(status(client, token, base + "/portfolio", Map.of("stepId", "s1", "actions", List.of())))
                    .isEqualTo(404);
            assertThat(status(client, token, base + "/checkpoints", log)).isEqualTo(404);
            assertThat(status(client, token, base + "/completions", log)).isEqualTo(404);
        }
        for (var id : ids) {
            String path = "/api/me/tutor/tutorial-completions/" + id + "/quiz-attempt";
            var body = Map.of("answers", ArchivedHistoryFixtures.answers());
            assertThat(status(client, token, path, body)).isEqualTo(404);
            assertThat(status(other, otherToken, path, body)).isEqualTo(404);
        }

        // then
        assertThat(before.stepCounts()).containsExactly(2, 0, 3, 0, 3, 0);
        assertThat(ArchivedHistoryFixtures.snapshot(jdbc, owner)).isEqualTo(before);
        for (var lesson : tutorContentCatalog.tutorialsInOrder()) {
            assertThat(ArchivedHistoryFixtures.count(jdbc, owner, lesson.id())).isZero();
        }
    }
}
