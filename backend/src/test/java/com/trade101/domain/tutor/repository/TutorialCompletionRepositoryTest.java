package com.trade101.domain.tutor.repository;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.jdbc.core.JdbcTemplate;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.mysql.MySQLContainer;

@Testcontainers
@SpringBootTest(properties = {
        "trade101.kiwoom.app-key=test-app-key",
        "trade101.kiwoom.secret-key=test-secret-key",
        "trade101.gms.api-key="
})
class TutorialCompletionRepositoryTest {
    @Container
    @ServiceConnection
    static final MySQLContainer MYSQL = new MySQLContainer("mysql:8.4");

    @Autowired TutorialCompletionRepository tutorialCompletionRepository;
    @Autowired JdbcTemplate jdbc;

    @Test
    @DisplayName("상세와 퀴즈가 없어도 회원별로 정확히 같은 수업 ID만 합친다")
    void findCompletedTutorialIds_distinguishesExactIds_legacyCompletions() {
        // given
        long first = createMember();
        long second = createMember();
        for (String id : List.of("cafe", "cafe", "Cafe", "café", "cafe ")) {
            complete(first, id);
        }
        complete(second, "Cafe");
        complete(second, "other");

        // when
        var firstIds = tutorialCompletionRepository.findCompletedTutorialIds(first);
        var secondIds = tutorialCompletionRepository.findCompletedTutorialIds(second);

        // then
        assertThat(firstIds).containsExactlyInAnyOrder("cafe", "Cafe", "café", "cafe ");
        assertThat(secondIds).containsExactlyInAnyOrder("Cafe", "other");
    }

    private long createMember() {
        String email = UUID.randomUUID() + "@test.example";
        jdbc.update("INSERT INTO members (email_delivery, email_lookup) VALUES (?, ?)", email, email);
        return jdbc.queryForObject("SELECT id FROM members WHERE email_lookup = ?", Long.class, email);
    }

    private void complete(long memberId, String tutorialId) {
        jdbc.update("""
                INSERT INTO tutorial_completions
                    (member_id, tutorial_id, first_try_correct_count, exhausted_count, completed_at)
                VALUES (?, ?, 1, 0, NOW())
                """, memberId, tutorialId);
    }
}
