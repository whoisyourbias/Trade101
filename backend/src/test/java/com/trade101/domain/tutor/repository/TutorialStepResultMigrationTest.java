package com.trade101.domain.tutor.repository;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.dao.DataAccessException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.testcontainers.mysql.MySQLContainer;
import org.testcontainers.utility.DockerImageName;

class TutorialStepResultMigrationTest {
    private static final String INSERT_STEP = """
            INSERT INTO tutorial_step_results
                (tutorial_completion_id, step_order, step_id, step_type, concept_id, guided, first_try_correct, final_result)
            VALUES (?, ?, ?, ?, 'concept', ?, ?, ?)
            """;

    @Test
    @DisplayName("V9의 완료·퀴즈·답안은 그대로 남고 실습 결과를 추정해 만들지 않는다")
    void migrate_preservesHistory_existingV9() {
        // given
        try (var mysql = new MySQLContainer(DockerImageName.parse("mysql:8.4"))) {
            mysql.start();
            var source = new DriverManagerDataSource(mysql.getJdbcUrl(), mysql.getUsername(), mysql.getPassword());
            Flyway.configure().dataSource(source).target("9").load().migrate();
            var jdbc = new JdbcTemplate(source);
            insertCompletion(jdbc);
            jdbc.update("INSERT INTO quiz_attempts VALUES (1, 1, 1, 't25', 1, 1, true, NOW())");
            jdbc.update("INSERT INTO quiz_attempt_answers VALUES (1, 'q', 'a', true, 'concept')");

            // when
            var flyway = Flyway.configure().dataSource(source).load();
            flyway.migrate();
            flyway.validate();

            // then
            assertThat(jdbc.queryForObject("""
                    SELECT c.first_try_correct_count FROM tutorial_completions c
                    JOIN quiz_attempts q ON q.tutorial_completion_id = c.id
                    JOIN quiz_attempt_answers a ON a.quiz_attempt_id = q.id
                    WHERE c.tutorial_id = 't25' AND q.passed AND a.correct AND a.choice_id = 'a'
                    """, Integer.class)).isOne();
            assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM tutorial_step_results", Integer.class)).isZero();
        }
    }

    @Test
    @DisplayName("빈 DB에서 실습 순번과 단계의 고유성 및 종료 판정 제약을 적용한다")
    void migrate_enforcesStepConstraints_emptyDatabase() {
        // given
        try (var mysql = new MySQLContainer(DockerImageName.parse("mysql:8.4"))) {
            mysql.start();
            var source = new DriverManagerDataSource(mysql.getJdbcUrl(), mysql.getUsername(), mysql.getPassword());
            var jdbc = new JdbcTemplate(source);

            // when
            Flyway.configure().dataSource(source).load().migrate();
            insertCompletion(jdbc);
            jdbc.update(INSERT_STEP, 1, 1, "s", "ACTION", 1, 1, "CORRECT");
            jdbc.update(INSERT_STEP, 1, 2, "S", "ANSWER", 0, 0, "EXHAUSTED");

            // then
            assertThat(jdbc.<String>queryForObject("SHOW CREATE TABLE tutorial_step_results",
                    (rs, row) -> rs.getString(2))).contains("fk_tutorial_step_results_completion", "utf8mb4_0900_bin");
            assertThat(jdbc.query("SHOW INDEX FROM tutorial_step_results",
                    (rs, row) -> rs.getString("Key_name") + "/" + rs.getInt("Seq_in_index") + "/" + rs.getString("Column_name")))
                    .containsExactlyInAnyOrder("PRIMARY/1/tutorial_completion_id", "PRIMARY/2/step_order",
                            "uq_tutorial_step_results_completion_step/1/tutorial_completion_id",
                            "uq_tutorial_step_results_completion_step/2/step_id");
            assertRejected(jdbc, 2, 3, "x", "ANSWER", 0, 0, "CORRECT");
            assertRejected(jdbc, 1, 1, "x", "ANSWER", 0, 0, "CORRECT");
            assertRejected(jdbc, 1, 3, "s", "ANSWER", 0, 0, "CORRECT");
            assertRejected(jdbc, 1, 0, "x", "ANSWER", 0, 0, "CORRECT");
            assertRejected(jdbc, 1, 3, "x", "INFO", 0, 0, "CORRECT");
            assertRejected(jdbc, 1, 3, "x", "ANSWER", 2, 0, "CORRECT");
            assertRejected(jdbc, 1, 3, "x", "ANSWER", 0, 2, "CORRECT");
            assertRejected(jdbc, 1, 3, "x", "ANSWER", 0, 1, "EXHAUSTED");
            assertRejected(jdbc, 1, 3, "x", "ANSWER", 0, 0, "INCORRECT");
        }
    }

    private void insertCompletion(JdbcTemplate jdbc) {
        jdbc.update("INSERT INTO members (id, email_delivery, email_lookup) VALUES (1, 'a@test.com', 'a@test.com')");
        jdbc.update("INSERT INTO tutorial_completions VALUES (1, 1, 't25', 1, 1, NOW())");
    }

    private void assertRejected(JdbcTemplate jdbc, Object... values) {
        assertThatThrownBy(() -> jdbc.update(INSERT_STEP, values)).isInstanceOf(DataAccessException.class);
    }
}
